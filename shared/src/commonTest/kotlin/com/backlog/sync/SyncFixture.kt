package com.backlog.sync

import com.backlog.db.MetaKeys
import com.backlog.db.column
import com.backlog.repo.RepoFixture
import kotlinx.datetime.TimeZone
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * One device for the sync engine's tests: [RepoFixture]'s repositories on
 * their own in-memory database and clock, plus a [SyncEngine] talking to
 * [server] through the real [CloudflareTransport].
 *
 * @param pageSize the pull `limit`.
 * @param pushBatch how many changes one push may carry; small values make
 *   the outbox span several pushes.
 * @param clockAhead how far this device's clock runs ahead of the server's.
 * @param secret when set, the device is paired the way the apps are (D18):
 *   it sends [SyncSecret.authToken] and seals values with its data key.
 *   Otherwise it sends [FakeWorker.token] and values travel as plain JSON, so
 *   tests can read them on [server].
 */
internal class SyncDevice(
    val server: FakeWorker,
    val name: String,
    pageSize: Int = CloudflareTransport.MAX_BATCH,
    pushBatch: Int = CloudflareTransport.MAX_BATCH,
    clockAhead: Long = 0,
    secret: SyncSecret? = null,
) {
    val f = RepoFixture(TimeZone.UTC)
    val clock get() = f.clock
    val id: String get() = f.db.deviceId
    val transport: SyncTransport
    val engine: SyncEngine

    init {
        f.db.queries.localMetaQueries.insertIfAbsent(MetaKeys.DEVICE_NAME, name)
        f.clock.set(server.clock.nowMillis() + clockAhead)
        val cloudflare = server.transport(id, { name }, pageSize, secret?.authToken ?: server.token)
        transport = if (pushBatch == cloudflare.maxPushBatch) cloudflare else Batched(cloudflare, pushBatch)
        val codec = secret?.codec() ?: ValueCodec.Identity
        engine = SyncEngine(f.store, transport, codec, maxBackoffMillis = MAX_BACKOFF, random = Random(7))
    }

    val tasks get() = f.tasks
    val lists get() = f.lists

    /** One cycle; forced by default, so a test isn't held up by a backoff it isn't about. */
    suspend fun sync(force: Boolean = true): SyncReport = engine.sync(force)

    /** `sync_state` for the Cloudflare transport: (pushed_seq, pull_cursor). */
    fun cursors(): Pair<Long, String?> {
        val s = f.db.queries.syncQueries.syncState(CloudflareTransport.ID).executeAsOneOrNull() ?: fail("$name has no sync_state")
        return s.pushed_seq to s.pull_cursor
    }

    fun logSize(): Int = f.logSize()

    fun pending(): List<Change> = f.engine.pending(cursors().first.coerceAtLeast(0)).changes

    fun meta(key: String): String? = f.db.driver.column("SELECT value FROM local_meta WHERE key = ?", key).singleOrNull()

    fun dump() = f.engine.dump(withClocks = true)

    fun assertIntegrity() = assertIntegrity(name, f.db)

    override fun toString() = name

    /** Narrows [maxPushBatch]; everything else is [inner]'s. */
    private class Batched(private val inner: SyncTransport, override val maxPushBatch: Int) : SyncTransport by inner

    companion object {
        const val MAX_BACKOFF = 5 * 60_000L
    }
}

/** Moves the server's and every device's clock on together. */
internal fun tick(server: FakeWorker, vararg devices: SyncDevice, millis: Long = 1_000) {
    server.clock.advanceMillis(millis)
    for (d in devices) d.clock.advanceMillis(millis)
}

/** Syncs every device in turn until a whole round moves nothing. */
internal suspend fun settle(vararg devices: SyncDevice) {
    repeat(10) {
        var moved = 0
        for (d in devices) {
            val r = d.sync()
            if (r.status !is SyncStatus.Idle) fail("$d failed to sync: ${r.status}")
            moved += r.applied + r.pushed
        }
        if (moved == 0) return
    }
    fail("devices didn't settle after 10 rounds")
}

internal fun assertSynced(vararg devices: SyncDevice) {
    val first = devices.first()
    for (d in devices.drop(1)) assertEquals(first.dump(), d.dump(), "$first and $d diverged")
}
