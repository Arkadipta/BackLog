package com.backlog.app.sync

import android.util.Log
import com.backlog.LocalData
import com.backlog.sync.ConnectionTest
import com.backlog.sync.ForgetDeviceResult
import com.backlog.sync.SyncEngine
import com.backlog.sync.SyncedDevices
import com.backlog.sync.SyncErrorKind
import com.backlog.sync.SyncReport
import com.backlog.sync.SyncSecret
import com.backlog.sync.SyncStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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

    data class Failed(val message: String) : PairingState
}

/**
 * Cloudflare sync on Android (4.5): pairing (D19), the engine, and when it
 * runs. One per process, made with the graph. Main thread only.
 *
 * It syncs (D38):
 * - when the app opens, and every [Timing.whileOpen] while it's on screen;
 * - [Timing.debounce] after the last of a burst of local changes there;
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
    class Timing(val debounce: Duration = 2.seconds, val whileOpen: Duration = 30.seconds)

    /** [scope] ends with the pairing, and takes a running cycle with it. */
    private class Connection(val workerUrl: String, val engine: SyncEngine, val scope: CoroutineScope)

    private val connection = MutableStateFlow<Connection?>(null)

    /** The Worker this phone syncs with; null when it isn't paired. */
    val workerUrl: StateFlow<String?> =
        connection.map { it?.workerUrl }.stateIn(appScope, SharingStarted.Eagerly, null)

    /** What the engine is doing; null when not paired. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val status: StateFlow<SyncStatus?> =
        connection.flatMapLatest { it?.engine?.status ?: flowOf(null) }.stateIn(appScope, SharingStarted.Eagerly, null)

    private val _pairing = MutableStateFlow<PairingState>(PairingState.Idle)

    /** It lives here, not in a screen, so leaving Settings halfway doesn't stop it. */
    val pairing: StateFlow<PairingState> = _pairing.asStateFlow()

    /** The newest local change, and the newest known to have been sent (`LocalData.localChanges`). */
    private var latestChange = 0L
    private var sentThrough = 0L
    private var debounced: Job? = null

    /** Picks up the pairing saved earlier, if there is one. Never throws, except to cancel. */
    suspend fun start() {
        val url = record.workerUrl ?: return
        try {
            val secret = withContext(Dispatchers.IO) { SyncSecret.load(system.secrets) }
            if (secret != null) return connect(url, secret)
            record.clear()
            system.cancelWork()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Couldn’t pick up the pairing", e)
            _pairing.value = PairingState.Failed("Couldn’t read the sync secret, so this phone isn’t syncing. Pair it again. (${e.message ?: e})")
        }
    }

    // Pairing -------------------------------------------------------------------

    /** Pairs with what a QR code or a pasted link says: tests the connection, then keeps the secret and starts. */
    fun pair(text: String) {
        val busy = _pairing.value == PairingState.Checking || _pairing.value == PairingState.Unpairing
        if (busy || connection.value != null) return
        val link = PairingLink.parse(text)
            ?: return cannotPair("That isn’t a pairing code. On the Mac, it’s in BackLog’s Settings › Sync.")
        _pairing.value = PairingState.Checking
        appScope.launch {
            _pairing.value = try {
                when (val test = data.testCloudflare(link.workerUrl, link.secret)) {
                    is ConnectionTest.Connected -> {
                        withContext(Dispatchers.IO) { link.secret.save(system.secrets) }
                        // This phone starts with this Worker as a new device.
                        data.resetCloudflareSync()
                        record.clear()
                        record.workerUrl = link.workerUrl
                        connect(link.workerUrl, link.secret)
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

    /** The scanner didn't open, or read something else. */
    fun cannotPair(message: String) {
        _pairing.value = PairingState.Failed(message)
    }

    /**
     * Stops syncing and forgets the secret. Tasks stay on this phone and on
     * the Worker; pairing again sends everything again, which changes nothing.
     */
    fun unpair() {
        val ending = connection.value ?: return
        connection.value = null
        _pairing.value = PairingState.Unpairing
        appScope.launch {
            _pairing.value = try {
                // First, since a running cycle would still write to the record and the sync state.
                ending.scope.coroutineContext.job.cancelAndJoin()
                system.cancelWork()
                system.clearProblem()
                record.clear()
                withContext(Dispatchers.IO) { SyncSecret.forget(system.secrets) }
                data.resetCloudflareSync()
                PairingState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unpairing failed", e)
                PairingState.Failed("Couldn’t finish unpairing. ${e.message ?: e}")
            }
        }
    }

    private suspend fun connect(url: String, secret: SyncSecret) {
        data.setDeviceName(system.deviceName)
        // Before this returns, and so before anyone can write: a receiver's
        // change in a process it started must count as new.
        latestChange = data.localChanges.first()
        sentThrough = latestChange
        val scope = appScope + SupervisorJob(appScope.coroutineContext.job)
        connection.value = Connection(url, data.cloudflareSync(url, secret, MAX_BACKOFF_MILLIS), scope)
        system.syncPeriodically()
        scope.launch {
            data.localChanges.collect { change ->
                if (change > latestChange) {
                    latestChange = change
                    changed(scope)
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
                    system.syncSoon()
                }
            }
        }
    }

    // Syncing -------------------------------------------------------------------

    private fun changed(scope: CoroutineScope) {
        // Off screen, the process may stop at any moment, so WorkManager sees to it.
        if (!system.inForeground.value) return system.syncSoon()
        debounced?.cancel()
        debounced = scope.launch {
            delay(timing.debounce)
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
            record.toldOfProblem = system.showProblem(describe(failed.kind, failed.message))
        }
        return passing
    }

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
    }
}
