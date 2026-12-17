package com.backlog.sync

import com.backlog.db.MetaKeys
import com.backlog.repo.Store
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.random.Random

/**
 * Runs sync cycles against one [SyncTransport] (D17). When to sync is the
 * platform's call (3.5, 4.5): it calls [sync] on its triggers, and the engine
 * runs one cycle at a time.
 *
 * A cycle:
 * 1. Pulls every page after the transport's cursor. Each page is decoded
 *    ([ValueCodec]), applied without the D14 repairs, and its cursor saved, in
 *    one transaction, so an interrupted cycle resumes where it stopped and
 *    the server is only ever told a cursor this device has applied. The
 *    repairs run once, after the last page.
 * 2. Pushes the outbox: the change log after the transport's `pushed_seq`,
 *    collapsed to one change per field (D12) and sent in batches. The
 *    collapse happens once, so a field's earliest `base_hlc` survives however
 *    the batches fall, and `pushed_seq` moves only after the last batch.
 *    A `clock_skew` result re-stamps the fields and pushes once more.
 * 3. If the transport asks for one ([SyncTransport.snapshotDue]), hands it
 *    this device's whole state to replace what it pushed before (6.2).
 * 4. Once a day, puts forward tombstones older than 90 days and drops
 *    those the server purged (6.1, D27). A failure here doesn't fail the
 *    cycle; the next one tries again.
 * 5. Prunes change log rows every configured transport has pushed (D12), and
 *    records the time.
 *
 * If the pull fails, the push is still tried, unless the failure says the
 * push would fail too (refused token, server not set up, daily limit), or a
 * rebase is under way (below).
 *
 * A pull refused because the cursor fell behind a purge (D27) starts a
 * rebase: the device pulls everything again from 0, then drops the synced
 * rows the server no longer has, with their unpushed edits, and pushes only
 * what's left of its unsynced edits. So it can't bring back half a row. A
 * rebase cut short starts again from 0, and nothing is pushed until it ends.
 *
 * A failed cycle sets [SyncStatus.Failed.retryAt], and [sync] calls before
 * then return without a request: network and server errors back off
 * exponentially with jitter up to [maxBackoffMillis], which should be the
 * platform's sync interval; the daily limit pauses until 00:00 UTC; a refused
 * token stops until a forced sync.
 */
@OptIn(ExperimentalAtomicApi::class)
class SyncEngine internal constructor(
    private val store: Store,
    internal val transport: SyncTransport,
    internal val codec: ValueCodec = ValueCodec.Identity,
    /** The longest wait after a failure: the platform's sync interval. */
    private val maxBackoffMillis: Long = DEFAULT_MAX_BACKOFF_MS,
    private val random: Random = Random.Default,
    /** How old a tombstone's stamp must be before it's put forward for purging (D27). */
    private val tombstoneMaxAgeMillis: Long = TOMBSTONE_MAX_AGE_MS,
    /** How often a cycle looks for tombstones to purge. */
    private val purgeIntervalMillis: Long = PURGE_INTERVAL_MS,
) {
    private val engine = store.engine
    private val clock = store.clock
    private val queries = store.db.queries
    private val sync = queries.syncQueries
    private val meta = queries.localMetaQueries
    private val purger = Purger(store.db, engine)

    private val _status = MutableStateFlow<SyncStatus>(
        SyncStatus.Idle(sync.syncState(transport.id).executeAsOneOrNull()?.last_synced_at),
    )

    /** What the engine is doing; starts as idle with the last success on record. */
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val cycleLock = Mutex()

    /** Calls to [sync] so far. A call is served by a cycle that started after it. */
    private val requests = AtomicLong(0)

    // Guarded by cycleLock.
    private var servedThrough = 0L
    private var lastReport: SyncReport? = null
    private var failures = 0

    /**
     * Runs one cycle, unless the engine is backing off ([SyncStatus.Failed.retryAt]).
     * Calls made while a cycle runs wait, and one more cycle then serves them
     * all, so a burst of triggers costs at most two cycles. It never throws,
     * except to cancel: every failure ends up in [status].
     *
     * @param force ignore the backoff and a refused token, as for a "Sync now"
     *   the user asked for. The daily limit's pause still holds, because every
     *   request would fail until 00:00 UTC.
     */
    suspend fun sync(force: Boolean = false): SyncReport {
        val ticket = requests.incrementAndFetch()
        return cycleLock.withLock {
            val previous = lastReport
            if (previous != null && servedThrough >= ticket) return@withLock previous
            servedThrough = requests.load()
            val current = _status.value
            if (current is SyncStatus.Failed && !mayRun(current, force)) return@withLock SyncReport.skipped(current)
            cycle().also { lastReport = it }
        }
    }

    private fun mayRun(failed: SyncStatus.Failed, force: Boolean): Boolean {
        val now = clock.nowMillis()
        if (failed.kind == SyncErrorKind.RATE_LIMITED) return failed.retryAt == null || now >= failed.retryAt
        if (force) return true
        val at = failed.retryAt ?: return false
        return now >= at
    }

    private suspend fun cycle(): SyncReport {
        val before = _status.value
        val lastSuccess = before.lastSuccessAt
        _status.value = SyncStatus.Syncing(lastSuccess)
        val counts = Counts()
        try {
            db { sync.syncStateInit(transport.id) }
            val pullFailure = try {
                pull(counts)
                null
            } catch (e: SyncFailure) {
                if (e.kind in STOPS_PUSH || db { rebasePending() }) throw e
                e
            }
            push(counts)
            if (pullFailure != null) throw pullFailure
            snapshotIfDue()
            purgeIfDue(counts)
            val now = clock.nowMillis()
            db {
                sync.pruneChangeLog()
                sync.setLastSyncedAt(now, transport.id)
            }
            failures = 0
            return counts.report(SyncStatus.Idle(now).also { _status.value = it })
        } catch (e: CancellationException) {
            // Put back what was there, so a cancelled cycle doesn't clear a backoff.
            _status.value = before
            throw e
        } catch (e: SyncFailure) {
            return counts.report(fail(e.kind, e.message ?: e.kind.name, (e as? SyncFailure.RateLimited)?.retryAt, lastSuccess))
        } catch (e: Exception) {
            return counts.report(fail(SyncErrorKind.INTERNAL, e.message ?: e::class.simpleName ?: "error", null, lastSuccess))
        }
    }

    private fun fail(kind: SyncErrorKind, message: String, rateLimitedUntil: Long?, lastSuccess: Long?): SyncStatus.Failed {
        failures++
        val now = clock.nowMillis()
        val retryAt = when (kind) {
            SyncErrorKind.RATE_LIMITED -> rateLimitedUntil ?: (now + maxBackoffMillis)
            SyncErrorKind.UNAUTHORIZED, SyncErrorKind.NOT_CONFIGURED -> null
            SyncErrorKind.NETWORK, SyncErrorKind.SERVER, SyncErrorKind.CLOCK_SKEW -> now + backoff(failures)
            SyncErrorKind.PROTOCOL, SyncErrorKind.CODEC, SyncErrorKind.INTERNAL -> now + maxBackoffMillis
        }
        return SyncStatus.Failed(kind, message, retryAt, lastSuccess).also { _status.value = it }
    }

    /**
     * The wait after the [n]th failure in a row: the base doubling each time,
     * capped at [maxBackoffMillis], of which a random half is jitter, so
     * devices that failed together don't retry together.
     */
    internal fun backoff(n: Int): Long {
        val exp = (n - 1).coerceIn(0, 30)
        val full = (BASE_BACKOFF_MS shl exp).coerceAtMost(maxBackoffMillis).coerceAtLeast(1)
        val half = full / 2
        return half + random.nextLong(full - half + 1)
    }

    // Pull --------------------------------------------------------------------

    private suspend fun pull(counts: Counts) {
        var cursor = db { sync.syncState(transport.id).executeAsOne().pull_cursor }
        // A rebase (D27) pulls from 0 and notes every row the server sends.
        var rebasing = db { rebasePending() }
        if (rebasing) cursor = null
        val seen = HashSet<RowRef>()
        var resynced = false
        while (true) {
            val page = try {
                timed { transport.pull(cursor) }
            } catch (e: SyncFailure.ResyncRequired) {
                if (resynced) throw SyncFailure.Protocol("resync_required again after bootstrapping: ${e.message}")
                resynced = true
                if (e.purged) {
                    // Behind a purge: rebase. The pushed cursor stays, so only
                    // unsynced edits are pushed once it's done.
                    db {
                        meta.upsert(MetaKeys.REBASE_PENDING, "1")
                        sync.setPullCursor(null, transport.id)
                    }
                    rebasing = true
                    seen.clear()
                } else {
                    // The server's database was replaced (API.md 409): bootstrap from
                    // scratch, and push every field again so it gets them all.
                    db {
                        meta.deleteKey(MetaKeys.REBASE_PENDING)
                        sync.setPullCursor(null, transport.id)
                        sync.setPushedSeq(FULL_PUSH, transport.id)
                    }
                    rebasing = false
                }
                cursor = null
                continue
            }
            observe(page.serverTime)
            val decoded = page.changes.map { c -> c.copy(value = codec.decode(c)) }
            if (rebasing) page.changes.mapTo(seen) { RowRef(it.tbl, it.rowId) }
            val result = db {
                val r = engine.applyRemote(decoded, repair = false)
                // While rebasing the cursor stays unsaved, so a rebase cut short starts again from 0.
                if (!rebasing) sync.setPullCursor(page.cursor, transport.id)
                if (r.applied > 0) meta.upsert(MetaKeys.REPAIR_PENDING, "1")
                r
            }
            counts.pulled += page.changes.size
            counts.applied += result.applied
            if (!page.more) {
                cursor = page.cursor
                break
            }
            if (page.cursor == cursor) throw SyncFailure.Protocol("pull made no progress at cursor $cursor")
            cursor = page.cursor
        }
        db {
            if (rebasing) {
                val pushedSeq = sync.syncState(transport.id).executeAsOne().pushed_seq
                val rebase = purger.rebase(seen, pushedSeq)
                counts.purged += rebase.dropped
                sync.setPullCursor(cursor, transport.id)
                meta.deleteKey(MetaKeys.REBASE_PENDING)
                meta.upsert(MetaKeys.REPAIR_PENDING, "1")
            }
            if (meta.selectValue(MetaKeys.REPAIR_PENDING).executeAsOneOrNull() != null) {
                engine.repair()
                meta.deleteKey(MetaKeys.REPAIR_PENDING)
            }
        }
    }

    private fun rebasePending() = meta.selectValue(MetaKeys.REBASE_PENDING).executeAsOneOrNull() != null

    // Snapshot (6.2) ------------------------------------------------------------

    /**
     * Gives the transport every field this device has, encoded, when it asks
     * for a snapshot. It runs after a push, so the snapshot holds everything
     * pushed so far. Seeds stay home (D5), as in a full push.
     */
    private suspend fun snapshotIfDue() {
        if (!transport.snapshotDue()) return
        val all = db { engine.snapshot() }.filter { it.hlc != Hlc.ZERO }
        transport.writeSnapshot(all.map { c -> c.copy(value = codec.encode(c)) })
    }

    // Purge (6.1) ---------------------------------------------------------------

    /**
     * Puts forward every tombstone older than [tombstoneMaxAgeMillis], once
     * per [purgeIntervalMillis], and drops the ones the server says are gone.
     * Errors are swallowed: purging can wait for the next cycle.
     */
    private suspend fun purgeIfDue(counts: Counts) {
        val now = clock.nowMillis()
        val last = db { meta.selectValue(MetaKeys.PURGE_CHECKED_AT).executeAsOneOrNull()?.toLongOrNull() }
        if (last != null && now - last in 0 until purgeIntervalMillis) return
        try {
            counts.purged += purgeTombstones()
            db { meta.upsert(MetaKeys.PURGE_CHECKED_AT, now.toString()) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Tried again next cycle.
        }
    }

    /**
     * Puts forward every tombstone older than [tombstoneMaxAgeMillis] now,
     * and drops the ones the server says are gone. Returns the rows dropped.
     * The cycle calls it once a day; tooling (3.4) calls it directly.
     *
     * @throws SyncFailure when the server can't be asked.
     */
    internal suspend fun purgeTombstones(): Int {
        val cutoff = clock.nowMillis() - engine.clockOffsetMillis - tombstoneMaxAgeMillis
        val groups = db { purger.candidates(cutoff) }.filter { it.rows.size <= transport.maxPurgeRows }
        if (groups.isEmpty()) return 0
        var purged = 0
        for (chunk in chunks(groups)) {
            val gone = transport.purge(chunk) ?: return purged
            val rows = chunk.filterIndexed { i, _ -> gone[i] }.flatMap { it.rows }
            if (rows.isNotEmpty()) purged += db { purger.purge(rows) }
        }
        return purged
    }

    /** [groups] in requests of at most [SyncTransport.maxPurgeGroups] groups and [SyncTransport.maxPurgeRows] rows. */
    private fun chunks(groups: List<PurgeGroup>): List<List<PurgeGroup>> {
        val out = mutableListOf<List<PurgeGroup>>()
        var current = mutableListOf<PurgeGroup>()
        var rows = 0
        for (g in groups) {
            if (current.size == transport.maxPurgeGroups || rows + g.rows.size > transport.maxPurgeRows) {
                out += current
                current = mutableListOf()
                rows = 0
            }
            current += g
            rows += g.rows.size
        }
        if (current.isNotEmpty()) out += current
        return out
    }

    // Devices (6.1) -------------------------------------------------------------

    /**
     * The devices the server waits for before purging (D27), for Settings'
     * "Forget device". Never throws, except to cancel.
     */
    suspend fun devices(): SyncedDevices = try {
        val list = transport.devices()
        if (list == null) SyncedDevices.Failed(SyncErrorKind.PROTOCOL, "${transport.id} keeps no devices") else SyncedDevices.Loaded(list)
    } catch (e: CancellationException) {
        throw e
    } catch (e: SyncFailure) {
        SyncedDevices.Failed(e.kind, e.message ?: e.kind.name)
    } catch (e: Exception) {
        SyncedDevices.Failed(SyncErrorKind.INTERNAL, e.message ?: e::class.simpleName ?: "error")
    }

    /**
     * Stops the server waiting for [deviceId] before it purges (D27), such
     * as a lost phone. If that device syncs again, it's counted again, and
     * if it fell behind a purge meanwhile it rebases first. Never throws,
     * except to cancel.
     */
    suspend fun forgetDevice(deviceId: String): ForgetDeviceResult = try {
        ForgetDeviceResult.Forgotten(transport.forgetDevice(deviceId))
    } catch (e: CancellationException) {
        throw e
    } catch (e: SyncFailure) {
        ForgetDeviceResult.Failed(e.kind, e.message ?: e.kind.name)
    } catch (e: Exception) {
        ForgetDeviceResult.Failed(SyncErrorKind.INTERNAL, e.message ?: e::class.simpleName ?: "error")
    }

    // Push --------------------------------------------------------------------

    private class Outbox(val changes: List<Change>, val throughSeq: Long, val pushedSeq: Long)

    private suspend fun push(counts: Counts) {
        var restamped = false
        while (true) {
            val out = db { outbox() }
            if (out.changes.isEmpty()) {
                if (out.throughSeq != out.pushedSeq) db { sync.setPushedSeq(out.throughSeq, transport.id) }
                return
            }
            val skewed = mutableSetOf<Triple<String, String, String>>()
            // The earliest server time among answers with a skew: every refused stamp is past its limit.
            var skewServerTime: Long? = null
            var skewWithoutTime = false
            for (batch in out.changes.chunked(transport.maxPushBatch)) {
                val encoded = batch.map { c -> c.copy(value = codec.encode(c)) }
                val response = timed { transport.push(encoded) }
                observe(response.serverTime)
                counts.pushed += batch.size
                counts.accepted += response.results.count { it == PushResult.ACCEPTED }
                val refused = batch.filterIndexed { i, _ -> response.results[i] == PushResult.CLOCK_SKEW }
                if (refused.isNotEmpty()) {
                    skewed += refused.map { it.key() }
                    val t = response.serverTime
                    if (t == null) skewWithoutTime = true else skewServerTime = minOf(t, skewServerTime ?: t)
                }
            }
            if (skewed.isEmpty()) {
                db { sync.setPushedSeq(out.throughSeq, transport.id) }
                return
            }
            if (restamped) throw SyncFailure.ClockSkew("${skewed.size} changes refused for clock skew after re-stamping")
            // D17: the offset is set by now (observe), so re-stamp and push once more.
            val serverNow = skewServerTime
            if (serverNow == null || skewWithoutTime) throw SyncFailure.ClockSkew("clock_skew without the server's time")
            val bases = out.changes.associate { it.key() to it.baseHlc }
            val fixed = db {
                val stamped = engine.restamp(serverNow, transport.maxClockAheadMillis, bases)
                // Each refused field now has a newer entry in the log, so this
                // outbox is done. If any hasn't (the server's clock disagrees
                // with itself), keep the cursor: the retry sends it all again.
                if (stamped.map { it.key() }.containsAll(skewed)) sync.setPushedSeq(out.throughSeq, transport.id)
                stamped
            }
            counts.restamped += fixed.size
            restamped = true
        }
    }

    /**
     * What to push now. Normally the change log after `pushed_seq`, collapsed
     * (D12). For a new transport, or after the server's database was replaced
     * (`pushed_seq` = [FULL_PUSH]), every field this device has, including
     * those it pulled, so the server gets everything; seeds stay home (D5).
     */
    private fun outbox(): Outbox {
        val pushedSeq = sync.syncState(transport.id).executeAsOne().pushed_seq
        if (pushedSeq != FULL_PUSH) {
            val pending = engine.pending(pushedSeq)
            return Outbox(pending.changes, pending.throughSeq, pushedSeq)
        }
        val through = sync.maxChangeSeq().executeAsOne()
        return Outbox(engine.snapshot().filter { it.hlc != Hlc.ZERO }, through, pushedSeq)
    }

    // Helpers -----------------------------------------------------------------

    /** The device clock halfway through the last transport call, for [observe]. */
    private var requestMidpoint = 0L

    /** Runs a transport call and notes [requestMidpoint]. */
    private suspend fun <T> timed(call: suspend () -> T): T {
        val start = clock.nowMillis()
        val result = call()
        requestMidpoint = start + (clock.nowMillis() - start) / 2
        return result
    }

    /** Feeds the server's clock to the HLC's offset (D17). */
    private suspend fun observe(serverTime: Long?) {
        if (serverTime == null) return
        val midpoint = requestMidpoint
        db { engine.observeServerTime(midpoint, serverTime) }
    }

    private fun Change.key() = Triple(tbl, rowId, field)

    /** A database step: one transaction under the store's write lock. */
    private suspend fun <T> db(block: () -> T): T = store.transact(block)

    private class Counts {
        var pulled = 0
        var applied = 0
        var pushed = 0
        var accepted = 0
        var restamped = 0
        var purged = 0

        fun report(status: SyncStatus) = SyncReport(true, pulled, applied, pushed, accepted, restamped, status, purged)
    }

    internal companion object {
        /** `sync_state.pushed_seq` for "push every field", whatever the log holds. */
        const val FULL_PUSH = -1L

        const val BASE_BACKOFF_MS = 5_000L

        /** The Mac's 5-minute sync interval (spec). Android passes 15 minutes. */
        const val DEFAULT_MAX_BACKOFF_MS = 5 * 60_000L

        /** The spec's 90 days (Data model), which the Worker checks too. */
        const val TOMBSTONE_MAX_AGE_MS = 90 * 86_400_000L

        const val PURGE_INTERVAL_MS = 86_400_000L

        /** Failures that the push would hit as well, so the cycle stops at the pull. */
        val STOPS_PUSH = setOf(SyncErrorKind.UNAUTHORIZED, SyncErrorKind.NOT_CONFIGURED, SyncErrorKind.RATE_LIMITED)
    }
}
