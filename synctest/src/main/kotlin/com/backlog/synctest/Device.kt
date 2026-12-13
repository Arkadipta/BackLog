package com.backlog.synctest

import com.backlog.DeviceClock
import com.backlog.LocalData
import com.backlog.close
import com.backlog.deviceId
import com.backlog.diagnostics.DumpedRow
import com.backlog.openLocalData
import com.backlog.sync.SyncEngine
import com.backlog.sync.SyncReport
import com.backlog.sync.SyncSecret
import com.backlog.toolingCloudflareSync
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * One simulated device: its own SQLite file, device id and clock, syncing
 * with the Worker at [workerUrl] the way the apps do (sealed values, D18).
 */
class SimDevice private constructor(
    val name: String,
    val data: LocalData,
    /** The device's clock; move [DeviceClock.offsetMillis] to make it run fast or slow. */
    val clock: DeviceClock,
    private val workerUrl: String,
    private val secret: SyncSecret,
    private val pageSize: Int,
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

    /** A fresh engine on the same database: what an app relaunch keeps (the database) and loses (backoffs, pauses). */
    fun relaunch() {
        engine = newEngine()
    }

    fun close() = data.close()

    override fun toString() = name

    private fun newEngine() = data.toolingCloudflareSync(workerUrl, secret, MAX_BACKOFF_MS, pageSize) { method, path ->
        requests += "$method $path"
        devFail?.let { mapOf(DEV_FAIL_HEADER to it) } ?: emptyMap()
    }

    companion object {
        const val DEV_FAIL_HEADER = "X-BackLog-Dev-Fail"

        /** The Mac's sync interval, the longest backoff (D17). */
        const val MAX_BACKOFF_MS = 5 * 60_000L

        suspend fun open(
            name: String,
            file: File,
            workerUrl: String,
            secret: SyncSecret,
            clockOffsetMillis: Long = 0,
            pageSize: Int = 500,
        ): SimDevice {
            val clock = DeviceClock(clockOffsetMillis)
            val data = openLocalData(file.path, clock, deviceName = name)
            return SimDevice(name, data, clock, workerUrl, secret, pageSize)
        }
    }
}
