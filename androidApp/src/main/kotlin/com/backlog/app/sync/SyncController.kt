package com.backlog.app.sync

import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import androidx.activity.result.contract.ActivityResultContract
import com.backlog.LocalData
import com.backlog.sync.ConnectionTest
import com.backlog.sync.ForgetDeviceResult
import com.backlog.sync.SyncEngine
import com.backlog.sync.SyncedDevices
import com.backlog.sync.SyncErrorKind
import com.backlog.sync.SyncReport
import com.backlog.sync.SyncSecret
import com.backlog.sync.SyncStatus
import com.backlog.sync.SyncTransportKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Pairing and unpairing, while they're going on. */
sealed interface PairingState {
    data object Idle : PairingState

    /** Asking the Worker whether it accepts the code's secret. */
    data object Checking : PairingState

    /** Stopping, so that nothing pairs meanwhile. */
    data object Unpairing : PairingState

    /** A link with no Worker (6.3): waiting for the Syncthing folder to be picked. */
    data object ChoosingFolder : PairingState

    /** Checking a picked folder, then switching to it, or back to the Worker. */
    data object Switching : PairingState

    data class Failed(val message: String) : PairingState
}

/**
 * Sync on Android: pairing (D19), the engine for the chosen transport, and
 * when it runs. One per process, made with the graph. Main thread only.
 *
 * One secret serves both transports (D18): the Cloudflare Worker (4.5) and a
 * Syncthing folder picked with the Storage Access Framework (6.3). Both
 * places are remembered in [SyncRecord]; one syncs at a time.
 *
 * It syncs (D38):
 * - when the app opens, and every [Timing.whileOpen] while it's on screen;
 * - [Timing.debounce] after the last of a burst of local changes there;
 * - with Syncthing, [Timing.folderSettle] after another device's files
 *   change in the folder while the app is on screen;
 * - in the background, about every 15 minutes, and soon after a change that
 *   was made there or hadn't been sent when the app was left.
 *
 * The engine runs one cycle at a time and folds overlapping calls, so these
 * can overlap freely.
 *
 * @param afterCycle runs after each cycle that ran, failed or not: the old
 *   completed tasks' sweep (5.22).
 */
class SyncController(
    private val data: LocalData,
    private val system: SyncSystem,
    private val record: SyncRecord,
    private val appScope: CoroutineScope,
    private val timing: Timing = Timing(),
    private val afterCycle: suspend () -> Unit = {},
) {
    class Timing(
        val debounce: Duration = 2.seconds,
        val whileOpen: Duration = 30.seconds,
        val folderSettle: Duration = 1.seconds,
    )

    /** What's set up, for Settings: the transport in use, and both places, synced through or not. */
    data class Setup(val transport: SyncTransportKind, val workerUrl: String?, val folderName: String?)

    /** [scope] ends with the connection, and takes a running cycle with it. */
    private class Connection(val kind: SyncTransportKind, val engine: SyncEngine, val scope: CoroutineScope)

    private val connection = MutableStateFlow<Connection?>(null)
    private val _setup = MutableStateFlow<Setup?>(null)

    /** What's set up; null when this phone isn't. */
    val setup: StateFlow<Setup?> = _setup.asStateFlow()

    /** The Worker this phone is paired with, synced through or not; null when it isn't. */
    val workerUrl: StateFlow<String?> =
        _setup.map { it?.workerUrl }.stateIn(appScope, SharingStarted.Eagerly, null)

    /** The transport it syncs through; null when it isn't set up. */
    val transport: StateFlow<SyncTransportKind?> =
        _setup.map { it?.transport }.stateIn(appScope, SharingStarted.Eagerly, null)

    /** What the engine is doing; null when not paired. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val status: StateFlow<SyncStatus?> =
        connection.flatMapLatest { it?.engine?.status ?: flowOf(null) }.stateIn(appScope, SharingStarted.Eagerly, null)

    private val _pairing = MutableStateFlow<PairingState>(PairingState.Idle)

    /** It lives here, not in a screen, so leaving Settings halfway doesn't stop it. */
    val pairing: StateFlow<PairingState> = _pairing.asStateFlow()

    /** Settings launches it to pick the Syncthing folder, then calls [useSyncthing]. */
    val folderPicker: ActivityResultContract<Uri?, Uri?> get() = system.folderPicker

    /** The folder picked last, to open the picker there. */
    val folderUri: Uri? get() = record.folderUri?.toUri()

    /** The secret in use, once set up. */
    private var secret: SyncSecret? = null

    /** A link's secret with no Worker, until its folder is picked (6.3). */
    private var pendingSecret: SyncSecret? = null

    /** The newest local change, and the newest known to have been sent (`LocalData.localChanges`). */
    private var latestChange = 0L
    private var sentThrough = 0L
    private var debounced: Job? = null
    private var settling: Job? = null

    /** Picks up the pairing saved earlier, if there is one. Never throws, except to cancel. */
    suspend fun start() {
        recordedKind() ?: return
        try {
            val secret = withContext(Dispatchers.IO) { SyncSecret.load(system.secrets) }
            if (secret != null) return connect(secret)
            record.clear()
            system.cancelWork()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Couldn’t pick up the pairing", e)
            _pairing.value = PairingState.Failed("Couldn’t read the sync secret, so this phone isn’t syncing. Pair it again. (${e.message ?: e})")
        }
    }

    /** What [SyncRecord] says this phone syncs through; a phone paired before 6.3 has only a Worker. */
    private fun recordedKind(): SyncTransportKind? =
        SyncTransportKind.entries.firstOrNull { it.recordName == record.transport }
            ?: if (record.workerUrl != null) SyncTransportKind.CLOUDFLARE else null

    // Pairing -------------------------------------------------------------------

    /**
     * Pairs with what a QR code or a pasted link says: tests the connection,
     * then keeps the secret and starts. A link with no Worker is for a
     * Syncthing folder (6.3): it waits in [PairingState.ChoosingFolder] for
     * Settings to pick one and call [useSyncthing].
     */
    fun pair(text: String) {
        if (busy() || connection.value != null) return
        val link = PairingLink.parse(text)
            ?: return cannotPair("That isn’t a pairing code. On the Mac, it’s in BackLog’s Settings › Sync.")
        val url = link.workerUrl
        if (url == null) {
            pendingSecret = link.secret
            _pairing.value = PairingState.ChoosingFolder
            return
        }
        _pairing.value = PairingState.Checking
        appScope.launch {
            _pairing.value = try {
                when (val test = data.testCloudflare(url, link.secret)) {
                    is ConnectionTest.Connected -> {
                        withContext(Dispatchers.IO) { link.secret.save(system.secrets) }
                        // This phone starts with this Worker as a new device.
                        data.restartSyncTransport(SyncTransportKind.CLOUDFLARE)
                        record.clear()
                        record.workerUrl = url
                        record.transport = SyncTransportKind.CLOUDFLARE.recordName
                        connect(link.secret)
                        PairingState.Idle
                    }
                    is ConnectionTest.Refused -> PairingState.Failed(describe(test.kind, test.message, pairing = true))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Pairing failed", e)
                PairingState.Failed("Couldn’t finish pairing. ${e.message ?: e}")
            }
        }
    }

    private fun busy() = _pairing.value.let {
        it == PairingState.Checking || it == PairingState.Unpairing || it == PairingState.Switching
    }

    /** The scanner didn't open, or read something else. */
    fun cannotPair(message: String) {
        _pairing.value = PairingState.Failed(message)
    }

    // Choosing a transport (6.3) ---------------------------------------------------

    /**
     * Syncs through [folder], just picked: a folder Syncthing shares with the
     * other devices. Starts afresh there, reading every other device's files
     * and writing all of this phone's. With a link's secret waiting, this
     * finishes pairing. A null [folder] (the picker was closed) cancels that.
     */
    fun useSyncthing(folder: Uri?) {
        val waiting = pendingSecret
        if (folder == null) {
            if (_pairing.value == PairingState.ChoosingFolder) _pairing.value = PairingState.Idle
            pendingSecret = null
            return
        }
        val secret = waiting ?: secret ?: return
        if (busy()) return
        _pairing.value = PairingState.Switching
        appScope.launch {
            _pairing.value = try {
                if (!system.keepFolder(folder)) {
                    PairingState.Failed("Android didn’t let BackLog keep using that folder. Choose it again.")
                } else {
                    // A folder that can't be read fails here, before anything changes.
                    withContext(Dispatchers.IO) { system.folderStore(folder).list("") }
                    disconnect()
                    if (waiting != null) {
                        withContext(Dispatchers.IO) { waiting.save(system.secrets) }
                        record.clear()
                    }
                    // Another folder holds other files: no cursor into the last one counts.
                    data.restartSyncTransport(SyncTransportKind.SYNCTHING)
                    record.folderUri?.takeIf { it != folder.toString() }?.let { system.releaseFolder(it.toUri()) }
                    record.folderUri = folder.toString()
                    record.transport = SyncTransportKind.SYNCTHING.recordName
                    pendingSecret = null
                    connect(secret)
                    PairingState.Idle
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Switching to the folder failed", e)
                PairingState.Failed("Couldn’t use that folder. ${e.message ?: e}")
            }
        }
    }

    /** Switches back to the Worker this phone was paired with, starting afresh there. */
    fun useCloudflare() {
        val secret = secret ?: return
        if (record.workerUrl == null || busy() || connection.value?.kind == SyncTransportKind.CLOUDFLARE) return
        _pairing.value = PairingState.Switching
        appScope.launch {
            _pairing.value = try {
                disconnect()
                data.selectSyncTransport(SyncTransportKind.CLOUDFLARE)
                record.transport = SyncTransportKind.CLOUDFLARE.recordName
                connect(secret)
                PairingState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Switching to the Worker failed", e)
                PairingState.Failed("Couldn’t switch to the Worker. ${e.message ?: e}")
            }
        }
    }

    /**
     * Stops syncing and forgets the secret, the Worker and the folder. Tasks
     * stay on this phone, and on the Worker or in the folder; pairing again
     * sends everything again, which changes nothing.
     */
    fun unpair() {
        if (_setup.value == null || busy()) return
        _pairing.value = PairingState.Unpairing
        appScope.launch {
            _pairing.value = try {
                // First, since a running cycle would still write to the record and the sync state.
                disconnect()
                _setup.value = null
                secret = null
                system.clearProblem()
                record.folderUri?.let { system.releaseFolder(it.toUri()) }
                record.clear()
                withContext(Dispatchers.IO) { SyncSecret.forget(system.secrets) }
                data.selectSyncTransport(null)
                PairingState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unpairing failed", e)
                PairingState.Failed("Couldn’t finish unpairing. ${e.message ?: e}")
            }
        }
    }

    /** Stops the engine and its work; what's set up stays. */
    private suspend fun disconnect() {
        val ending = connection.value ?: return
        connection.value = null
        ending.scope.coroutineContext.job.cancelAndJoin()
        system.cancelWork()
    }

    /** Starts the engine for the transport [record] names, with its triggers. */
    private suspend fun connect(secret: SyncSecret) {
        val kind = recordedKind() ?: return
        val folder = record.folderUri?.toUri()
        val engine = when (kind) {
            SyncTransportKind.CLOUDFLARE -> data.cloudflareSync(record.workerUrl ?: return, secret, MAX_BACKOFF_MILLIS)
            SyncTransportKind.SYNCTHING -> data.syncthingSync(system.folderStore(folder ?: return), secret, MAX_BACKOFF_MILLIS)
        }
        // The database agrees with the record: a phone paired before 6.3 has
        // no choice recorded there, and one that disagrees starts afresh.
        data.selectSyncTransport(kind)
        data.setDeviceName(system.deviceName)
        this.secret = secret
        val folderName = folder?.let { withContext(Dispatchers.IO) { system.folderName(it) } }
        _setup.value = Setup(kind, record.workerUrl, folderName)
        // Before this returns, and so before anyone can write: a receiver's
        // change in a process it started must count as new.
        latestChange = data.localChanges.first()
        sentThrough = latestChange
        val scope = appScope + SupervisorJob(appScope.coroutineContext.job)
        connection.value = Connection(kind, engine, scope)
        val needsNetwork = kind == SyncTransportKind.CLOUDFLARE
        system.syncPeriodically(needsNetwork)
        scope.launch {
            data.localChanges.collect { change ->
                if (change > latestChange) {
                    latestChange = change
                    changed(scope, needsNetwork)
                }
            }
        }
        scope.launch {
            system.inForeground.collectLatest { open ->
                if (open) {
                    while (true) {
                        sync()
                        delay(timing.whileOpen)
                    }
                } else if (latestChange > sentThrough) {
                    system.syncSoon(needsNetwork)
                }
            }
        }
        if (folder != null && kind == SyncTransportKind.SYNCTHING) {
            scope.launch {
                system.inForeground.collectLatest { open ->
                    if (!open) return@collectLatest
                    val watch = system.watchFolder(folder, data.deviceId) { folderChanged(scope) } ?: return@collectLatest
                    try {
                        awaitCancellation()
                    } finally {
                        watch.close()
                    }
                }
            }
        }
    }

    // Syncing -------------------------------------------------------------------

    private fun changed(scope: CoroutineScope, needsNetwork: Boolean) {
        // Off screen, the process may stop at any moment, so WorkManager sees to it.
        if (!system.inForeground.value) return system.syncSoon(needsNetwork)
        debounced?.cancel()
        debounced = scope.launch {
            delay(timing.debounce)
            sync()
        }
    }

    /** Another device's files changed in the Syncthing folder: sync once they settle. */
    private fun folderChanged(scope: CoroutineScope) {
        settling?.cancel()
        settling = scope.launch {
            delay(timing.folderSettle)
            sync()
        }
    }

    /** "Sync now": ignores a refused token and any wait, except the daily limit's. */
    fun syncNow() {
        appScope.launch { sync(force = true) }
    }

    /**
     * Runs a cycle, unless the engine is waiting after a failure. Having had no
     * network is no reason to wait (D38). Cancelling the caller leaves the cycle running.
     *
     * @return null when not paired, or unpaired meanwhile.
     */
    suspend fun sync(force: Boolean = false): SyncReport? {
        val current = connection.value ?: return null
        val cycle = current.scope.async {
            val through = latestChange
            val wasOffline = (current.engine.status.value as? SyncStatus.Failed)?.kind == SyncErrorKind.NETWORK
            // Opening and sealing values is work for another thread.
            val report = withContext(Dispatchers.Default) { current.engine.sync(force || wasOffline) }
            if (report.ran) afterCycle()
            if (report.status is SyncStatus.Failed) {
                if (record.failingSince == null) record.failingSince = data.nowMillis()
            } else {
                sentThrough = maxOf(sentThrough, through)
                record.failingSince = null
                if (record.toldOfProblem) {
                    record.toldOfProblem = false
                    system.clearProblem()
                }
            }
            report
        }
        return try {
            cycle.await()
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    // Devices (6.1) -------------------------------------------------------------

    /** The devices the Worker waits for before it purges old tombstones (D27); null when not paired. */
    suspend fun devices(): SyncedDevices? {
        val engine = connection.value?.engine ?: return null
        return withContext(Dispatchers.Default) { engine.devices() }
    }

    /** "Forget": the Worker stops waiting for [deviceId] (D27); null when not paired. */
    suspend fun forgetDevice(deviceId: String): ForgetDeviceResult? {
        val engine = connection.value?.engine ?: return null
        return withContext(Dispatchers.Default) { engine.forgetDevice(deviceId) }
    }

    /**
     * A cycle for `SyncWorker`, which also tells of a failure that lasts:
     * nobody may be looking at the dot.
     *
     * @return whether trying again soon may help.
     */
    suspend fun syncInBackground(): Boolean {
        val failed = sync()?.status as? SyncStatus.Failed ?: return false
        val passing = failed.kind in PASSING
        val since = record.failingSince ?: return passing
        val patience = if (passing || failed.kind == SyncErrorKind.RATE_LIMITED) DAY_MILLIS else HOUR_MILLIS
        if (!record.toldOfProblem && data.nowMillis() - since >= patience) {
            record.toldOfProblem = system.showProblem(describe(failed))
        }
        return passing
    }

    /** A failure in words, as the transport in use has it. */
    fun describe(failed: SyncStatus.Failed): String =
        if (connection.value?.kind == SyncTransportKind.SYNCTHING) describeFolder(failed.kind, failed.message) else describe(failed.kind, failed.message)

    companion object {
        private const val TAG = "Sync"
        private const val HOUR_MILLIS = 60 * 60_000L
        private const val DAY_MILLIS = 24 * HOUR_MILLIS

        /** Android's sync interval, which caps the engine's backoff (D17). */
        private const val MAX_BACKOFF_MILLIS = 15 * 60_000L

        /** Failures that tend to clear up by themselves. */
        private val PASSING = setOf(SyncErrorKind.NETWORK, SyncErrorKind.SERVER)

        /** A failure in words, for Settings › Sync and the notification; [pairing] when a code was refused. */
        fun describe(kind: SyncErrorKind, message: String, pairing: Boolean = false): String = when (kind) {
            SyncErrorKind.NETWORK -> "Can’t reach the Worker. $message"
            SyncErrorKind.SERVER -> "The Worker had a problem. $message"
            SyncErrorKind.RATE_LIMITED -> "Cloudflare’s free daily limit is used up. Sync resumes after midnight UTC."
            SyncErrorKind.UNAUTHORIZED ->
                if (pairing) "The Worker refused this code. Check that the Mac still syncs, then scan the code it shows now."
                else "The Worker refused this phone. It may have been given another secret. Unpair, then scan the Mac’s code again."
            SyncErrorKind.NOT_CONFIGURED -> "The Worker has no token. Set it up in BackLog on the Mac, in Settings › Sync."
            SyncErrorKind.CLOCK_SKEW -> "This phone’s clock is too far off. Check Date and time in the phone’s settings."
            SyncErrorKind.CODEC -> "A change from the Worker couldn’t be decrypted. Was it paired with another secret? $message"
            SyncErrorKind.PROTOCOL, SyncErrorKind.INTERNAL -> "Sync failed: $message"
        }

        /** The same for the Syncthing folder (6.3), whose failures are the folder's. */
        fun describeFolder(kind: SyncErrorKind, message: String): String {
            val reason = message.removePrefix("the sync folder failed: ")
            return when (kind) {
                SyncErrorKind.NETWORK -> "Can’t use the sync folder. $reason"
                SyncErrorKind.CODEC -> "A change in the sync folder couldn’t be decrypted. Was another device set up with another secret? $reason"
                SyncErrorKind.PROTOCOL -> "The sync folder has a file BackLog can’t read. $reason"
                else -> "Sync failed: $reason"
            }
        }
    }
}

/** How [SyncRecord.transport] names a transport. */
internal val SyncTransportKind.recordName: String
    get() = when (this) {
        SyncTransportKind.CLOUDFLARE -> "cloudflare"
        SyncTransportKind.SYNCTHING -> "syncthing"
    }
