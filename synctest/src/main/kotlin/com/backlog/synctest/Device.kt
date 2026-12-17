package com.backlog.synctest

import com.backlog.DeviceClock
import com.backlog.LocalData
import com.backlog.close
import com.backlog.diagnostics.DumpedRow
import com.backlog.openLocalData
import com.backlog.purgeTombstonesNow
import com.backlog.sync.DirectoryFileStore
import com.backlog.sync.ForgetDeviceResult
import com.backlog.sync.SyncEngine
import com.backlog.sync.SyncedDevice
import com.backlog.sync.SyncedDevices
import com.backlog.sync.SyncReport
import com.backlog.sync.SyncSecret
import com.backlog.sync.SyncTransportKind
import com.backlog.toolingCloudflareSync
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * One simulated device: its own SQLite file, device id and clock, syncing
 * with the Worker at [workerUrl] the way the apps do (sealed values, D18).
 * Given a [folder], it syncs through that folder instead, as a device on
 * Syncthing does (6.3).
 */
class SimDevice private constructor(
    val name: String,
    val data: LocalData,
    /** The device's clock; move [DeviceClock.offsetMillis] to make it run fast or slow. */
    val clock: DeviceClock,
    private val workerUrl: String,
    private val secret: SyncSecret,
    private val pageSize: Int,
    private val purgeAfterMillis: Long,
    private val folder: File?,
) {
    /** Every request this device has sent, as `GET /v1/pull`. */
    val requests: MutableList<String> = CopyOnWriteArrayList()

    /** When set, every request carries `X-BackLog-Dev-Fail` with this value (DEV_MODE Workers only). */
    @Volatile var devFail: String? = null

    /** The sync engine; [relaunch] replaces it, as quitting and reopening the app would. */
    var engine: SyncEngine = newEngine()
        private set

    val id: String get() = data.deviceId
    val lists get() = data.lists
    val tasks get() = data.tasks
    val dates get() = data.dates

    /** One sync cycle, forced by default so a backoff left by an earlier step can't skip it. */
    suspend fun sync(force: Boolean = true): SyncReport = engine.sync(force)

    suspend fun dump(): List<DumpedRow> = data.dump()

    /** Puts this device's old tombstones forward and drops those the Worker purged (6.1); the rows dropped. */
    suspend fun purge(): Int = engine.purgeTombstonesNow()

    /** The devices the Worker waits for before purging (D27). */
    suspend fun syncedDevices(): List<SyncedDevice> = when (val r = engine.devices()) {
        is SyncedDevices.Loaded -> r.devices
        is SyncedDevices.Failed -> throw IllegalStateException("devices: ${r.message}")
    }

    /** "Forget device" for [id]: true if the Worker had it. */
    suspend fun forget(id: String): Boolean = when (val r = engine.forgetDevice(id)) {
        is ForgetDeviceResult.Forgotten -> r.existed
        is ForgetDeviceResult.Failed -> throw IllegalStateException("forget: ${r.message}")
    }

    /** A fresh engine on the same database: what an app relaunch keeps (the database) and loses (backoffs, pauses). */
    fun relaunch() {
        engine = newEngine()
    }

    fun close() = data.close()

    override fun toString() = name

    private fun newEngine() = if (folder != null) {
        data.syncthingSync(DirectoryFileStore(folder.toPath()), secret, MAX_BACKOFF_MS)
    } else data.toolingCloudflareSync(
        workerUrl,
        secret,
        MAX_BACKOFF_MS,
        pageSize,
        tombstoneMaxAgeMillis = purgeAfterMillis,
    ) { method, path ->
        requests += "$method $path"
        devFail?.let { mapOf(DEV_FAIL_HEADER to it) } ?: emptyMap()
    }

    companion object {
        const val DEV_FAIL_HEADER = "X-BackLog-Dev-Fail"

        /** The spec's 90 days, as a deployed Worker has it. */
        const val DEFAULT_PURGE_AFTER_MS = 90 * 86_400_000L

        /** The Mac's sync interval, the longest backoff (D17). */
        const val MAX_BACKOFF_MS = 5 * 60_000L

        suspend fun open(
            name: String,
            file: File,
            workerUrl: String,
            secret: SyncSecret,
            clockOffsetMillis: Long = 0,
            pageSize: Int = 500,
            purgeAfterMillis: Long = DEFAULT_PURGE_AFTER_MS,
            folder: File? = null,
        ): SimDevice {
            val clock = DeviceClock(clockOffsetMillis)
            val data = openLocalData(file.path, clock, deviceName = name)
            data.selectSyncTransport(if (folder != null) SyncTransportKind.SYNCTHING else SyncTransportKind.CLOUDFLARE)
            return SimDevice(name, data, clock, workerUrl, secret, pageSize, purgeAfterMillis, folder)
        }
    }
}
