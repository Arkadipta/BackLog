package com.backlog

import com.backlog.db.MetaKeys
import com.backlog.db.createJvmDriver
import com.backlog.sync.CloudflareTransport
import com.backlog.sync.SyncEngine
import com.backlog.sync.SyncSecret
import com.backlog.time.Clock
import com.backlog.time.SystemClock
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.encodedPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

// The jvm target's own API, for tooling: the two-device sync client (3.4,
// the `:synctest` module), which simulates devices on one machine. No app
// uses it.

/**
 * A device's clock: the system clock plus [offsetMillis], which may change
 * at any time. A positive offset is a clock that runs fast.
 */
@OptIn(ExperimentalAtomicApi::class)
class DeviceClock(offsetMillis: Long = 0) {
    private val offset = AtomicLong(offsetMillis)

    var offsetMillis: Long
        get() = offset.load()
        set(value) = offset.store(value)

    /** What this device reads as the time now, UTC epoch ms. */
    fun nowMillis(): Long = SystemClock.nowMillis() + offset.load()

    internal val clock = object : Clock {
        override fun nowMillis() = this@DeviceClock.nowMillis()
    }
}

/**
 * Opens (creating, migrating and seeding as needed) the database file at
 * [path], whose directory must exist.
 *
 * @param clock the device's clock, for every stamp and time it writes.
 * @param deviceName the name D13's conflict lines and the Worker's `devices`
 *   table show; kept as it is when null.
 * @param timeZone the device's zone, for dates such as "completed today".
 */
suspend fun openLocalData(
    path: String,
    clock: DeviceClock = DeviceClock(),
    deviceName: String? = null,
    timeZone: TimeZone = TimeZone.UTC,
): LocalData = withContext(Dispatchers.IO) {
    val data = LocalData.open(createJvmDriver(path), clock.clock) { timeZone }
    if (deviceName != null) data.store.db.queries.localMetaQueries.upsert(MetaKeys.DEVICE_NAME, deviceName)
    data
}

/** Closes the database. Nothing may use this [LocalData] afterwards. */
fun LocalData.close() = store.db.driver.close()

/** This device's id, the one in its HLCs. */
val LocalData.deviceId: String get() = store.db.deviceId

/**
 * [LocalData.cloudflareSync] for tooling: the same engine and sealed values,
 * plus a hook on every request.
 *
 * @param pageSize the pull `limit`, 1–500.
 * @param tombstoneMaxAgeMillis how old a tombstone's stamp must be before
 *   it's put forward for purging (6.1); the Worker must agree
 *   (`PURGE_AFTER_MS` on a DEV_MODE Worker).
 * @param purgeIntervalMillis how often a cycle purges on its own; by
 *   default never, so a scenario purges only through [purgeTombstones].
 * @param onRequest called before each request with its method and path
 *   (`GET /v1/pull`); the headers it returns are added to the request. 3.4
 *   counts requests with it, and forces a 429 with `X-BackLog-Dev-Fail`.
 */
fun LocalData.toolingCloudflareSync(
    workerUrl: String,
    secret: SyncSecret,
    maxBackoffMillis: Long,
    pageSize: Int = CloudflareTransport.MAX_BATCH,
    tombstoneMaxAgeMillis: Long = SyncEngine.TOMBSTONE_MAX_AGE_MS,
    purgeIntervalMillis: Long = Long.MAX_VALUE,
    onRequest: (method: String, path: String) -> Map<String, String> = { _, _ -> emptyMap() },
): SyncEngine {
    val hook = createClientPlugin("BackLogRequestHook") {
        onRequest { request, _ ->
            for ((name, value) in onRequest(request.method.value, request.url.encodedPath)) request.headers.append(name, value)
        }
    }
    val client = HttpClient(OkHttp) {
        CloudflareTransport.configureClient(this)
        install(hook)
    }
    val transport = CloudflareTransport(
        baseUrl = workerUrl,
        authToken = secret.authToken,
        deviceId = store.db.deviceId,
        deviceName = { store.db.queries.localMetaQueries.selectValue(MetaKeys.DEVICE_NAME).executeAsOneOrNull() },
        client = client,
        pageSize = pageSize,
    )
    return SyncEngine(
        store,
        transport,
        codec = secret.codec(),
        maxBackoffMillis = maxBackoffMillis,
        tombstoneMaxAgeMillis = tombstoneMaxAgeMillis,
        purgeIntervalMillis = purgeIntervalMillis,
    )
}

/**
 * Puts forward this device's old tombstones and drops those the Worker
 * purged (6.1), as a cycle does once a day. Returns the rows dropped.
 * Throws when the Worker can't be asked.
 */
suspend fun SyncEngine.purgeTombstonesNow(): Int = purgeTombstones()
