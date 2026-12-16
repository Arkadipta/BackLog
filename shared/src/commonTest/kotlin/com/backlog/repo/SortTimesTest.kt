package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.db.column
import com.backlog.model.SortBy
import com.backlog.model.TaskSort
import com.backlog.model.TaskTimes
import com.backlog.model.sorted
import com.backlog.model.timesOf
import com.backlog.sync.StatusSeeds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * D46's times as the list view reads them (1.13): Created, Modified and
 * Status changed come from synced stamps, and `series_id` is stamped once per
 * next instance, whatever undo, redo, completing again or an import does.
 */
class SortTimesTest {
    private val f = RepoFixture()
    private val inbox = Seeds.INBOX_ID

    private suspend fun times(id: String, list: String = inbox): TaskTimes =
        assertNotNull(f.tasks.listContents(list).first()).timesOf(id)

    private suspend fun order(sort: TaskSort, list: String = inbox): List<String> =
        assertNotNull(f.tasks.listContents(list).first()).sorted(sort).open.map { it.task.id }

    private fun seriesStamp(id: String): String? =
        f.db.driver.column("SELECT hlc FROM field_clock WHERE tbl = 'task' AND row_id = ? AND field = 'series_id'", id).singleOrNull()

    private fun seriesWrites(id: String): Int =
        f.db.driver.column("SELECT count(*) FROM change_log WHERE tbl = 'task' AND row_id = ? AND field = 'series_id'", id).single()!!.toInt()

    @Test
    fun aNewTaskWasCreatedModifiedAndStatusChangedWhenItWasMade() = runTest {
        val made = f.clock.nowMillis()
        val id = f.tasks.create(inbox, TaskDraft("Buy milk")).id
        assertEquals(TaskTimes(made, made, made), times(id), "a status never changed reads as Created")
    }

    @Test
    fun modifiedCountsTheTasksFieldsContextsAndKeyValueFieldsButNotItsOrderOrSubtasks() = runTest {
        val made = f.clock.nowMillis()
        val id = f.tasks.create(inbox, TaskDraft("Plan trip")).id
        val other = f.tasks.create(inbox, TaskDraft("Other")).id
        val sub = f.tasks.createSubtask(id, "Book flights").id

        f.tick()
        f.tasks.reorder(id, afterTaskId = other)
        f.tasks.create(inbox, TaskDraft("A sibling"))
        f.tasks.setTitle(sub, "Book trains")
        f.tasks.complete(sub)
        assertEquals(made, times(id).modifiedAt, "dragging it, a new sibling and its sub-task's edits aren't edits to it")

        suspend fun movesModified(what: String, write: suspend () -> Unit) {
            f.tick()
            val at = f.clock.nowMillis()
            write()
            assertEquals(at, times(id).modifiedAt, what)
            assertEquals(made, times(id).createdAt, "$what leaves Created")
        }
        movesModified("a title edit") { f.tasks.setTitle(id, "Plan the trip") }
        movesModified("a due date") { f.tasks.setDue(id, LocalDate(2026, 12, 20), null) }
        movesModified("a key:value field") { f.tasks.setField(id, "cost", "300") }
        movesModified("removing it") { f.tasks.removeField(id, "cost") }
        val travel = f.contexts.create("travel").id
        movesModified("a context link") { f.contexts.attach(id, travel) }
        movesModified("unlinking it") { f.contexts.detach(id, travel) }

        f.tick()
        val before = times(id).modifiedAt
        f.contexts.rename(travel, "trips", merge = false)
        assertEquals(before, times(id).modifiedAt, "renaming a context edits the context, not the task")
    }

    @Test
    fun statusChangedFollowsTheStatusAndCompletionOnly() = runTest {
        val made = f.clock.nowMillis()
        val id = f.tasks.create(inbox, TaskDraft("Write report")).id
        f.tick()
        f.tasks.setTitle(id, "Write the report")
        assertEquals(made, times(id).statusChangedAt, "other edits leave it")

        f.tick()
        val started = f.clock.nowMillis()
        f.tasks.setStatus(id, StatusSeeds.ONGOING_ID)
        assertEquals(started, times(id).statusChangedAt)

        f.tick()
        val finished = f.clock.nowMillis()
        f.tasks.complete(id)
        assertEquals(finished, times(id).statusChangedAt)
        assertEquals(finished, times(id).modifiedAt, "a status change is an edit too")
    }

    @Test
    fun aNextInstanceWasCreatedWhenItWasMadeAndItsSeriesIdIsStampedOnce() = runTest {
        val first = f.tasks.create(inbox, TaskDraft("Water plants", dueDate = LocalDate(2026, 11, 21), rrule = "FREQ=WEEKLY")).id
        f.tick(60_000)
        val completedAt = f.clock.nowMillis()
        val done = f.tasks.complete(first)
        val next = assertNotNull(done.nextInstanceId)
        assertEquals(TaskTimes(completedAt, completedAt, completedAt), times(next), "Created is the series_id stamp; its status never changed")
        val stamp = seriesStamp(next)

        // Undo (the instance goes), redo (it comes back), undo, then complete again (it's written again in full).
        f.tick()
        val redo = f.history.undo(done.undo)
        f.tick()
        val undoAgain = f.history.undo(redo)
        f.tick()
        f.history.undo(undoAgain)
        f.tick()
        assertEquals(next, f.tasks.complete(first).nextInstanceId)
        assertEquals(stamp, seriesStamp(next), "nothing restamped series_id")
        assertEquals(completedAt, times(next).createdAt)
        assertEquals(1, seriesWrites(next))

        // An export imported back is a no-op, and a fresh device that imports it reads the same times.
        f.tick()
        val export = f.backups.exportJson()
        f.backups.importJson(export)
        assertEquals(stamp, seriesStamp(next))
        val other = RepoFixture()
        other.clock.set(f.clock.nowMillis() + 3_600_000)
        other.backups.importJson(export)
        val here = assertNotNull(f.tasks.listContents(inbox).first())
        val there = assertNotNull(other.tasks.listContents(inbox).first())
        assertEquals(here.times, there.times)
    }

    @Test
    fun theListViewSortsWithTheseTimes() = runTest {
        val a = f.tasks.create(inbox, TaskDraft("Banana")).id
        f.tick()
        val b = f.tasks.create(inbox, TaskDraft("apple")).id
        f.tick()
        val c = f.tasks.create(inbox, TaskDraft("Cherry")).id
        f.tick()
        f.tasks.setTitle(a, "banana")
        f.tick()
        f.tasks.setStatus(b, StatusSeeds.ONGOING_ID)

        assertEquals(listOf(a, b, c), order(TaskSort.MANUAL))
        assertEquals(listOf(c, b, a), order(TaskSort.of(SortBy.CREATED)))
        assertEquals(listOf(b, a, c), order(TaskSort.of(SortBy.MODIFIED)))
        assertEquals(listOf(b, c, a), order(TaskSort.of(SortBy.STATUS_CHANGED)))
        assertEquals(listOf(b, a, c), order(TaskSort.of(SortBy.TITLE)))
    }
}
