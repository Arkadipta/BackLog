package com.backlog.repo

import com.backlog.backup.BackupRepository
import com.backlog.db.LocalDatabase
import com.backlog.db.column
import com.backlog.db.testDriver
import com.backlog.remind.ReminderRepository
import com.backlog.sync.ChangeEngine
import com.backlog.sync.Relay
import com.backlog.time.TestClock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import com.backlog.db.sql.List as ListRow
import com.backlog.db.sql.Task as TaskRow

/**
 * One device's repositories over a fresh in-memory database, on a test clock,
 * a settable zone and a settable first day of the week.
 */
internal class RepoFixture(var zone: TimeZone = TimeZone.of("Europe/London")) {
    var firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY
    val clock = TestClock(1_763_700_000_000)
    val db = LocalDatabase.open(testDriver(), clock)
    val engine = ChangeEngine(db, clock, TimeZone.UTC)
    val store = Store(db, engine, clock, { zone }, EmptyCoroutineContext, { firstDayOfWeek })
    val lists = ListRepository(store)
    val tasks = TaskRepository(store)
    val contexts = ContextRepository(store)
    val statuses = StatusRepository(store)
    val history = UndoRepository(store)
    val dates = DateViewRepository(store)
    val reminders = ReminderRepository(store)
    val backups = BackupRepository(store)

    /** Sets the clock to [local] wall time in the current zone. */
    @OptIn(kotlin.time.ExperimentalTime::class)
    fun setLocal(local: LocalDateTime) = clock.set(local.toInstant(zone).toEpochMilliseconds())

    fun task(id: String): TaskRow = db.queries.repoQueries.taskById(id).executeAsOne()

    fun list(id: String): ListRow = db.queries.repoQueries.listById(id).executeAsOne()

    fun dump(): String = engine.dump(withClocks = false)

    fun logSize(): Int = db.driver.column("SELECT count(*) FROM change_log").single()!!.toInt()

    fun tick(millis: Long = 1_000) = clock.advanceMillis(millis)

    /** Live top-level task ids of a list, in display order. */
    fun order(listId: String): List<String> = db.queries.repoQueries.liveTopLevel(listId).executeAsList().map { it.id }

    fun subtasks(parentId: String): List<String> = db.queries.repoQueries.liveChildren(parentId).executeAsList().map { it.id }

    fun listOrder(): List<String> = db.queries.repoQueries.liveListOrder().executeAsList().map { it.id }

    private var pushedSeq = 0L
    private var pulledSeq = 0L

    /** One D17 cycle against [relay]: pull and apply, then push. */
    fun sync(relay: Relay) {
        val (changes, next) = relay.pull(pulledSeq)
        pulledSeq = next
        if (changes.isNotEmpty()) engine.applyRemote(changes)
        val out = engine.pending(pushedSeq)
        pushedSeq = out.throughSeq
        relay.push(out.changes)
    }

    /**
     * D15's check: [write] changes something, its inverse puts every value
     * back, and the inverse of the undo (the redo) gives the written state again.
     */
    suspend fun assertUndoable(write: suspend () -> UndoSet) {
        val before = dump()
        tick()
        val undo = write()
        val after = dump()
        assertFalse(undo.isEmpty, "the write returned no inverse")
        assertNotEquals(before, after, "the write changed nothing")
        tick()
        val redo = history.undo(undo)
        assertEquals(before, dump(), "undo didn't restore the state")
        tick()
        history.undo(redo)
        assertEquals(after, dump(), "redo didn't restore the written state")
    }
}
