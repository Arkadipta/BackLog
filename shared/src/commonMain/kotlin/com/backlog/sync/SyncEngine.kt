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
 * 3. Prunes change log rows every configured transport has pushed (D12), and
 *    records the time.
 *
 * If the pull fails, the push is still tried, unless the failure says the
 * push would fail too (refused token, server not set up, daily limit).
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
) {
    private val engine = store.engine
    private val clock = store.clock
    private val queries = store.db.queries
    private val sync = queries.syncQueries
    private val meta = queries.localMetaQueries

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
                if (e.kind in STOPS_PUSH) throw e
                e
            }
            push(counts)
            if (pullFailure != null) throw pullFailure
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
        var resynced = false
        while (true) {
            val page = try {
                timed { transport.pull(cursor) }
            } catch (e: SyncFailure.ResyncRequired) {
                // The server's database was replaced (API.md 409): bootstrap from
                // scratch, and push every field again so it gets them all.
                if (resynced) throw SyncFailure.Protocol("resync_required again after bootstrapping: ${e.message}")
                resynced = true
                db {
                    sync.setPullCursor(null, transport.id)
                    sync.setPushedSeq(FULL_PUSH, transport.id)
                }
                cursor = null
                continue
            }
            observe(page.serverTime)
            val decoded = page.changes.map { c -> c.copy(value = codec.decode(c.tbl, c.rowId, c.field, c.value)) }
            val result = db {
                val r = engine.applyRemote(decoded, repair = false)
                sync.setPullCursor(page.cursor, transport.id)
                if (r.applied > 0) meta.upsert(MetaKeys.REPAIR_PENDING, "1")
                r
            }
            counts.pulled += page.changes.size
            counts.applied += result.applied
            if (!page.more) break
            if (page.cursor == cursor) throw SyncFailure.Protocol("pull made no progress at cursor $cursor")
            cursor = page.cursor
        }
        db {
            if (meta.selectValue(MetaKeys.REPAIR_PENDING).executeAsOneOrNull() != null) {
                engine.repair()
                meta.deleteKey(MetaKeys.REPAIR_PENDING)
            }
        }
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
                val encoded = batch.map { c -> c.copy(value = codec.encode(c.tbl, c.rowId, c.field, c.value)) }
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

        fun report(status: SyncStatus) = SyncReport(true, pulled, applied, pushed, accepted, restamped, status)
    }

    internal companion object {
        /** `sync_state.pushed_seq` for "push every field", whatever the log holds. */
        const val FULL_PUSH = -1L

        const val BASE_BACKOFF_MS = 5_000L

        /** The Mac's 5-minute sync interval (spec). Android passes 15 minutes. */
        const val DEFAULT_MAX_BACKOFF_MS = 5 * 60_000L

        /** Failures that the push would hit as well, so the cycle stops at the pull. */
        val STOPS_PUSH = setOf(SyncErrorKind.UNAUTHORIZED, SyncErrorKind.NOT_CONFIGURED, SyncErrorKind.RATE_LIMITED)
    }
}
