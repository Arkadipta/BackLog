package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.model.ClearCompleted
import com.backlog.sync.StatusSeeds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D49: a list deletes its completed tasks a while after their completion (1.14). */
class ClearCompletedTest {
    private suspend fun RepoFixture.listWith(period: ClearCompleted?, name: String = "Work"): String =
        lists.create(name).id.also { lists.setClearCompleted(it, period) }

    /** Creates and completes a task now; returns its id and `completed_at`. */
    private suspend fun RepoFixture.completed(listId: String, title: String = "done"): Pair<String, Long> {
        val id = tasks.create(listId, TaskDraft(title)).id
        tasks.complete(id)
        return id to assertNotNull(task(id).completed_at)
    }

    private fun RepoFixture.deletedAt(id: String): Long? = task(id).deleted_at

    @Test
    fun theSettingIsReadWrittenAndUndone() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        assertNull(f.list(work).clear_completed, "never is the default")
        f.assertUndoable { f.lists.setClearCompleted(work, ClearCompleted.MONTH) }
        assertEquals("month", f.list(work).clear_completed)
        val shown = f.lists.lists().first().single { it.list.id == work }.list
        assertEquals(ClearCompleted.MONTH, shown.clearCompleted)
        assertEquals(ClearCompleted.MONTH, assertNotNull(f.tasks.listContents(work).first()).list.clearCompleted)
        f.assertUndoable { f.lists.setClearCompleted(work, null) }
        assertNull(f.list(work).clear_completed)
        assertTrue(f.lists.setClearCompleted(work, null).isEmpty, "no change, nothing logged")

        // The Inbox can have it too; a deleted or missing list can't.
        f.lists.setClearCompleted(Seeds.INBOX_ID, ClearCompleted.DAY)
        assertEquals("day", f.list(Seeds.INBOX_ID).clear_completed)
        f.lists.delete(work)
        assertFailsWith<IllegalArgumentException> { f.lists.setClearCompleted(work, ClearCompleted.DAY) }
        assertFailsWith<IllegalArgumentException> { f.lists.setClearCompleted("missing", ClearCompleted.DAY) }
    }

    @Test
    fun eachPeriodSweepsJustAfterItsTimeAndNotJustBefore() = runTest {
        val lengths = mapOf(
            ClearCompleted.DAY to 86_400_000L,
            ClearCompleted.WEEK to 7 * 86_400_000L,
            ClearCompleted.MONTH to 30 * 86_400_000L,
            ClearCompleted.YEAR to 365 * 86_400_000L,
        )
        for ((period, length) in lengths) {
            assertEquals(length, period.periodMillis, "$period")
            val f = RepoFixture()
            val list = f.listWith(period)
            val (id, completedAt) = f.completed(list)
            f.clock.set(completedAt + length - 1)
            assertEquals(0, f.lists.completedToClear(list, period), "$period, just before")
            assertEquals(0, f.tasks.sweepCompleted(), "$period, just before")
            assertNull(f.deletedAt(id), "$period, just before")

            f.clock.set(completedAt + length)
            assertEquals(1, f.lists.completedToClear(list, period), "$period, just after")
            assertEquals(1, f.tasks.sweepCompleted(), "$period, just after")
            assertEquals(completedAt + length, f.deletedAt(id), "$period: completion plus the period, not now")
            assertEquals(listOf<String>(), f.order(list))
        }
    }

    @Test
    fun deletedAtIsTheCompletionPlusThePeriodHoweverLateTheSweepRuns() = runTest {
        val f = RepoFixture()
        val list = f.listWith(ClearCompleted.DAY)
        val (id, completedAt) = f.completed(list)
        f.tick(40 * 86_400_000L)
        f.tasks.sweepCompleted()
        assertEquals(completedAt + 86_400_000L, f.deletedAt(id))
    }

    @Test
    fun closedStatusesCountAndOpenOnesDont() = runTest {
        val f = RepoFixture()
        val list = f.listWith(ClearCompleted.DAY)
        val cancelled = f.tasks.create(list, TaskDraft("cancelled")).id
        f.tasks.setStatus(cancelled, StatusSeeds.CANCELLED_ID)
        val ongoing = f.tasks.create(list, TaskDraft("ongoing")).id
        f.tasks.setStatus(ongoing, StatusSeeds.ONGOING_ID)
        val open = f.tasks.create(list, TaskDraft("open")).id
        f.tick(2 * 86_400_000L)
        assertEquals(1, f.lists.completedToClear(list, ClearCompleted.DAY))
        assertEquals(1, f.tasks.sweepCompleted())
        assertNotNull(f.deletedAt(cancelled))
        assertEquals(listOf(ongoing, open), f.order(list))
    }

    @Test
    fun aSweptTaskTakesAllItsSubtasksWithItAndRestoreBringsThemBack() = runTest {
        val f = RepoFixture()
        val list = f.listWith(ClearCompleted.WEEK)
        val parent = f.tasks.create(list, TaskDraft("parent")).id
        val doneSub = f.tasks.createSubtask(parent, "done sub").id
        val openSub = f.tasks.createSubtask(parent, "left open").id
        f.tasks.complete(doneSub)
        f.tasks.complete(parent)
        val completedAt = assertNotNull(f.task(parent).completed_at)
        assertNull(f.task(openSub).completed_at, "completing the parent alone leaves this one open")
        f.tick(8 * 86_400_000L)

        assertEquals(1, f.lists.completedToClear(list, ClearCompleted.WEEK), "counts top-level tasks")
        assertEquals(1, f.tasks.sweepCompleted())
        val deletedAt = completedAt + 7 * 86_400_000L
        assertEquals(listOf(deletedAt, deletedAt, deletedAt), listOf(parent, doneSub, openSub).map { f.deletedAt(it) })

        f.tasks.restore(parent)
        assertEquals(listOf(doneSub, openSub), f.subtasks(parent))
    }

    @Test
    fun completedSubtasksOfAnOpenTaskStay() = runTest {
        val f = RepoFixture()
        val list = f.listWith(ClearCompleted.DAY)
        val parent = f.tasks.create(list, TaskDraft("parent")).id
        val sub = f.tasks.createSubtask(parent, "ticked").id
        f.tasks.complete(sub)
        f.tick(2 * 86_400_000L)
        assertEquals(0, f.lists.completedToClear(list, ClearCompleted.DAY))
        assertEquals(0, f.tasks.sweepCompleted())
        assertEquals(listOf(sub), f.subtasks(parent))
        assertNull(f.deletedAt(sub))
    }

    @Test
    fun aRecurringTasksNextInstanceStays() = runTest {
        val f = RepoFixture()
        val list = f.listWith(ClearCompleted.DAY)
        val first = f.tasks.create(list, TaskDraft("Water plants", rrule = "FREQ=DAILY")).id
        val next = assertNotNull(f.tasks.complete(first).nextInstanceId)
        f.tick(2 * 86_400_000L)
        assertEquals(1, f.tasks.sweepCompleted())
        assertNotNull(f.deletedAt(first))
        assertEquals(listOf(next), f.order(list))
        assertNull(f.task(next).completed_at)
    }

    @Test
    fun onlyLiveListsWithASettingAreSwept() = runTest {
        val f = RepoFixture()
        val day = f.listWith(ClearCompleted.DAY, "Day")
        val year = f.listWith(ClearCompleted.YEAR, "Year")
        val never = f.listWith(null, "Never")
        val gone = f.listWith(ClearCompleted.DAY, "Gone")
        val (inDay, _) = f.completed(day)
        val (inYear, _) = f.completed(year)
        val (inNever, _) = f.completed(never)
        val (inInbox, _) = f.completed(Seeds.INBOX_ID)
        val (inGone, _) = f.completed(gone)
        f.lists.delete(gone)
        val goneDeletedAt = f.deletedAt(inGone)
        f.tick(2 * 86_400_000L)

        assertEquals(1, f.tasks.sweepCompleted())
        assertNotNull(f.deletedAt(inDay))
        for (id in listOf(inYear, inNever, inInbox)) assertNull(f.deletedAt(id), id)
        assertEquals(goneDeletedAt, f.deletedAt(inGone), "a deleted list's tasks keep the list's deletion")
    }

    @Test
    fun aSecondSweepChangesNothingAndLogsNothing() = runTest {
        val f = RepoFixture()
        val list = f.listWith(ClearCompleted.DAY)
        f.completed(list)
        f.tick(2 * 86_400_000L)
        assertEquals(1, f.tasks.sweepCompleted())
        val log = f.logSize()
        val dump = f.dump()
        f.tick()
        assertEquals(0, f.tasks.sweepCompleted())
        assertEquals(log, f.logSize())
        assertEquals(dump, f.dump())
    }

    @Test
    fun aSettingThisVersionDoesntKnowReadsAsNever() = runTest {
        val f = RepoFixture()
        val list = f.listWith(ClearCompleted.DAY)
        val (id, _) = f.completed(list)
        f.db.driver.execute(null, "UPDATE list SET clear_completed = 'fortnight' WHERE id = '$list'", 0)
        f.tick(400 * 86_400_000L)
        assertNull(f.lists.lists().first().single { it.list.id == list }.list.clearCompleted)
        assertEquals(0, f.tasks.sweepCompleted())
        assertNull(f.deletedAt(id))
    }
}
