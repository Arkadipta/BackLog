package com.backlog.repo

import com.backlog.db.LocalDatabase
import com.backlog.id.UuidV7Generator
import com.backlog.sync.ChangeEngine
import com.backlog.sync.FieldEdit
import com.backlog.sync.FieldRegistry
import com.backlog.sync.FieldValue
import com.backlog.time.Clock
import com.backlog.time.DayTicker
import com.backlog.time.SystemClock
import com.backlog.time.systemFirstDayOfWeek
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import kotlin.coroutines.CoroutineContext

/**
 * What the repositories share: one database, its one [ChangeEngine], and a
 * lock that makes each write's read-check-write atomic. The sync engine (3.2)
 * applies remote batches through [transact], under the same lock, so one
 * never lands between a repository's checks and its write.
 */
internal class Store(
    val db: LocalDatabase,
    val engine: ChangeEngine,
    val clock: Clock = SystemClock,
    /** The device's current zone, read on every write (D6). */
    val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    /** Where writes and the read Flows' queries run. Tests pass an empty context to stay on the test thread. */
    val context: CoroutineContext = Dispatchers.IO,
    /** Where Planned's "This week" ends (D10). */
    firstDayOfWeek: () -> DayOfWeek = ::systemFirstDayOfWeek,
) {
    val writeLock = Mutex()

    /** The one date source every date-based view shares (D10). */
    val days = DayTicker(clock, timeZone, firstDayOfWeek)
    val queries get() = db.queries.repoQueries
    private val ids = UuidV7Generator(clock)

    fun newId(): String = ids.next()

    /**
     * Runs [block] in one transaction under [writeLock]. The block reads, checks
     * the rules, and stages edits with [WriteScope.commit]. Any exception rolls
     * the whole write back.
     */
    suspend fun <T> write(block: WriteScope.() -> T): T = withContext(context) {
        writeLock.withLock {
            db.queries.transactionWithResult { WriteScope(this@Store).block() }
        }
    }

    /** Runs [block] in one transaction under [writeLock], on [context]; for work that isn't a repository write. */
    suspend fun <T> transact(block: () -> T): T = withContext(context) {
        writeLock.withLock {
            db.queries.transactionWithResult { block() }
        }
    }
}

/** A write in progress; only valid inside [Store.write]. */
internal class WriteScope(val store: Store) {
    val q get() = store.queries
    val now: Long = store.clock.nowMillis()
    val zone: TimeZone = store.timeZone()

    /**
     * Writes [edits] through the change engine and returns their inverse (D15).
     *
     * - Several edits to one field collapse to the last.
     * - On a row that already exists, an edit that wouldn't change the stored
     *   value is dropped, so it neither syncs nor appears in the inverse. Its
     *   inverse is the previous value of every field that does change.
     * - A row that doesn't exist yet is a create, and all its edits are
     *   written. Its inverse tombstones it (`deleted_at` = now), since a synced
     *   row is never removed.
     */
    fun commit(edits: List<FieldEdit>): UndoSet {
        if (edits.isEmpty()) return UndoSet.EMPTY
        val last = LinkedHashMap<Triple<String, String, String>, FieldEdit>()
        for (e in edits) {
            val key = Triple(e.tbl, e.rowId, e.field)
            last.remove(key)
            last[key] = e
        }
        val engine = store.engine
        val existing = HashMap<Pair<String, String>, Boolean>()
        val toWrite = mutableListOf<FieldEdit>()
        val inverse = mutableListOf<FieldEdit>()
        for (e in last.values) {
            val table = requireNotNull(FieldRegistry.table(e.tbl)) { "not a synced table: ${e.tbl}" }
            val spec = requireNotNull(table.field(e.field)) { "not a synced field: ${e.tbl}.${e.field}" }
            val exists = existing.getOrPut(e.tbl to e.rowId) {
                val found = engine.rowExists(table, e.rowId)
                if (!found) inverse += FieldEdit.integer(e.tbl, e.rowId, DELETED_AT, now)
                found
            }
            if (!exists) {
                toWrite += e
                continue
            }
            val previous = engine.readField(spec, e.rowId) ?: FieldValue.Null
            if (previous == e.value) continue
            toWrite += e
            inverse += FieldEdit(e.tbl, e.rowId, e.field, previous)
        }
        if (toWrite.isEmpty()) return UndoSet.EMPTY
        engine.write(toWrite)
        return UndoSet(inverse)
    }

    companion object {
        const val DELETED_AT = "deleted_at"
    }
}
