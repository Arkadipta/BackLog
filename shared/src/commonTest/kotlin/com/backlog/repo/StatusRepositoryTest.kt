package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.db.rows
import com.backlog.model.StatusCategory
import com.backlog.model.TaskStatus
import com.backlog.sync.StatusIds
import com.backlog.sync.StatusSeeds
import com.backlog.sync.assertStatusIntegrity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Task statuses (D33): the built-ins, list sets, every transition, the fallback and undo. */
class StatusRepositoryTest {
    private val inbox = Seeds.INBOX_ID
    private val todo = TaskStatus.TODO_ID
    private val done = TaskStatus.DONE_ID
    private val ongoing = StatusSeeds.ONGOING_ID
    private val cancelled = StatusSeeds.CANCELLED_ID
    private val blocked = StatusIds.seed("blocked")
    private val planning = StatusIds.seed("planning")

    private suspend fun RepoFixture.statusOf(taskId: String) = assertNotNull(tasks.detail(taskId).first()).status

    /** The fields of [rowId] the last write logged, in order. */
    private fun RepoFixture.loggedSince(seq: Int, rowId: String): List<String> =
        db.driver.rows("SELECT field FROM change_log WHERE seq > ? AND row_id = ? ORDER BY seq", 1, seq.toLong(), rowId).map { it[0]!! }

    private fun RepoFixture.assertStatuses() = assertStatusIntegrity("this device", db)

    @Test
    fun theNineBuiltInsAreSeededInOrderAndEveryListStartsWithFour() = runTest {
        val f = RepoFixture()
        assertEquals(
            listOf("TODO", "PLANNING", "ONGOING", "ALMOST", "WAITING", "DELEGATED", "BLOCKED", "DONE", "CANCELLED"),
            f.statuses.statuses().first().map { it.name },
        )
        val categories = f.statuses.statuses().first().associate { it.name to it.category }
        assertEquals(StatusCategory.STALLED, categories["DELEGATED"])
        assertEquals(StatusCategory.CANCELLED, categories["CANCELLED"])
        // Fixed forever: every device and every version seeds these ids (D33).
        assertEquals("2ca0f954-5d97-51e5-bb1c-98d5e2df3c43", todo)
        assertEquals("d0de8447-87d3-508d-95f2-5d41fc5e6559", done)
        assertEquals("14a6bdbf-9a7d-5cbd-a9db-2095b301cea7", ongoing)
        assertEquals("65625a9f-8381-5036-8dc5-2d9192846704", cancelled)
        assertEquals("07ba8122-031e-5bc3-a097-3302071de3db", StatusIds.inList(inbox, ongoing))

        val work = f.lists.create("Work").id
        for (list in listOf(inbox, work)) {
            assertEquals(listOf("TODO", "ONGOING", "DONE", "CANCELLED"), f.statuses.listStatuses(list).first().map { it.name }, list)
        }
        assertEquals(listOf(todo, ongoing, done, cancelled), f.tasks.listContents(work).first()!!.statuses.map { it.id })
        assertEquals(emptyList(), f.statuses.listStatuses("nope").first())
    }

    @Test
    fun aNullStatusReadsAsTodoWhileOpenAndDoneOnceClosed() = runTest {
        val f = RepoFixture()
        val t = f.tasks.create(inbox, TaskDraft("Call bank", dueDate = LocalDate(2025, 11, 21))).id
        assertNull(f.task(t).status_id)
        assertEquals(todo, f.statusOf(t).id)
        assertEquals(todo, f.tasks.listContents(inbox).first()!!.open.single().status.id)
        assertEquals(todo, f.dates.today().first().flatMap { it.tasks }.single().status.id)
        f.tasks.complete(t)
        assertNull(f.task(t).status_id, "the checkbox stores DONE as NULL")
        assertEquals(done, f.statusOf(t).id)
        assertEquals(done, f.tasks.listContents(inbox).first()!!.completed.single().status.id)
    }

    @Test
    fun betweenOpenCategoriesOnlyTheStatusChangesButBothFieldsAreWritten() = runTest {
        val f = RepoFixture()
        val t = f.tasks.create(inbox, TaskDraft("Draft report")).id
        f.statuses.addToList(inbox, blocked)

        val seq = f.logSize()
        val result = f.tasks.setStatus(t, ongoing)
        assertEquals(ongoing, f.task(t).status_id)
        assertNull(f.task(t).completed_at)
        assertEquals(listOf("status_id", "completed_at"), f.loggedSince(seq, t), "D33: a status write stamps completed_at too")
        assertNull(result.nextInstanceId)
        assertEquals(emptyList(), result.openSubtaskIds)
        assertEquals(StatusCategory.ACTIVE, f.statusOf(t).category)

        f.tasks.setStatus(t, blocked)
        assertEquals(blocked, f.task(t).status_id)
        f.tasks.setStatus(t, todo)
        assertNull(f.task(t).status_id, "TODO is stored as NULL")
        f.assertStatuses()
    }

    @Test
    fun enteringAClosedCategoryCompletesTheTask() = runTest {
        val f = RepoFixture()
        val t = f.tasks.create(inbox, TaskDraft("Book flights")).id
        val sub = f.tasks.createSubtask(t, "Pick seats").id
        f.tasks.setStatus(t, ongoing)
        f.tick()

        val seq = f.logSize()
        val result = f.tasks.setStatus(t, cancelled)
        assertEquals(f.clock.nowMillis(), f.task(t).completed_at)
        assertEquals(cancelled, f.task(t).status_id)
        assertEquals(listOf("completed_at", "status_id"), f.loggedSince(seq, t))
        assertEquals(listOf(sub), result.openSubtaskIds, "like complete, it reports the open sub-tasks")
        assertNull(f.task(sub).completed_at)
        assertEquals(cancelled, f.tasks.listContents(inbox).first()!!.completed.single().status.id)
        f.assertStatuses()
    }

    @Test
    fun cancellingARecurringTaskCreatesItsNextInstanceAsTodo() = runTest {
        val f = RepoFixture()
        val t = f.tasks.create(inbox, TaskDraft("Water plants", dueDate = LocalDate(2025, 11, 21), rrule = "FREQ=WEEKLY")).id
        f.tasks.setStatus(t, ongoing)
        val result = f.tasks.setStatus(t, cancelled)
        val next = assertNotNull(result.nextInstanceId)
        assertEquals(SeriesIds.next(t), next)
        assertEquals("2025-11-28", f.task(next).due_date)
        assertNull(f.task(next).status_id)
        assertNull(f.task(next).completed_at)
        assertEquals(todo, f.statusOf(next).id)

        // Undo takes the instance back with the cancellation, as for complete (D15).
        f.history.undo(result.undo)
        assertNotNull(f.task(next).deleted_at)
        assertEquals(ongoing, f.task(t).status_id)
        assertNull(f.task(t).completed_at)
        f.assertStatuses()
    }

    @Test
    fun aNextInstanceStartsAsTodoEvenWhenItsTombstoneHadAStatus() = runTest {
        val f = RepoFixture()
        val t = f.tasks.create(inbox, TaskDraft("Pay rent", dueDate = LocalDate(2025, 11, 21), rrule = "FREQ=MONTHLY")).id
        f.tasks.setStatus(t, ongoing)
        val first = f.tasks.complete(t)
        val next = assertNotNull(first.nextInstanceId)
        assertNull(f.task(next).status_id)
        f.tasks.setStatus(next, ongoing)
        // Undoing the completion tombstones the instance, which still says ONGOING.
        f.history.undo(first.undo)
        assertEquals(ongoing, f.task(next).status_id)
        f.tick()
        f.tasks.complete(t)
        assertNull(f.task(next).deleted_at)
        assertNull(f.task(next).status_id, "written again in full, it starts as TODO")
        f.assertStatuses()
    }

    @Test
    fun betweenClosedCategoriesTheCompletionTimeStays() = runTest {
        val f = RepoFixture()
        val t = f.tasks.create(inbox, TaskDraft("Renew passport", rrule = "FREQ=YEARLY")).id
        val firstDone = f.tasks.complete(t)
        val at = f.task(t).completed_at
        f.tick()
        val toCancelled = f.tasks.setStatus(t, cancelled)
        assertEquals(at, f.task(t).completed_at)
        assertEquals(cancelled, f.task(t).status_id)
        assertNull(toCancelled.nextInstanceId, "no second instance from a task that was already closed")
        f.tasks.setStatus(t, done)
        assertNull(f.task(t).status_id)
        assertEquals(at, f.task(t).completed_at)
        assertNotNull(firstDone.nextInstanceId)
    }

    @Test
    fun leavingAClosedCategoryReopensTheTask() = runTest {
        val f = RepoFixture()
        val t = f.tasks.create(inbox, TaskDraft("Water plants", dueDate = LocalDate(2025, 11, 21), rrule = "FREQ=WEEKLY")).id
        val next = f.tasks.setStatus(t, cancelled).nextInstanceId!!
        f.tick()
        val seq = f.logSize()
        f.tasks.setStatus(t, ongoing)
        assertNull(f.task(t).completed_at)
        assertEquals(ongoing, f.task(t).status_id)
        assertEquals(listOf("completed_at", "status_id"), f.loggedSince(seq, t))
        assertNull(f.task(next).deleted_at, "like uncomplete, reopening leaves the next instance")
        f.assertStatuses()
    }

    @Test
    fun theCheckboxSetsDoneAndUncheckingSetsTodo() = runTest {
        val f = RepoFixture()
        val t = f.tasks.create(inbox, TaskDraft("Call mum")).id
        f.tasks.setStatus(t, ongoing)
        val seq = f.logSize()
        f.tasks.complete(t)
        assertNotNull(f.task(t).completed_at)
        assertNull(f.task(t).status_id)
        assertEquals(listOf("completed_at", "status_id"), f.loggedSince(seq, t))
        assertEquals(done, f.statusOf(t).id)

        f.tasks.setStatus(t, cancelled)
        f.tasks.uncomplete(t)
        assertNull(f.task(t).completed_at)
        assertNull(f.task(t).status_id, "unchecking a cancelled task makes it TODO")

        // Unchecking an open task does nothing, whatever its status.
        f.tasks.setStatus(t, ongoing)
        assertTrue(f.tasks.uncomplete(t).isEmpty)
        assertEquals(ongoing, f.task(t).status_id)
    }

    @Test
    fun aSubTaskHasOnlyTheCheckbox() = runTest {
        val f = RepoFixture()
        val p = f.tasks.create(inbox, TaskDraft("Move house")).id
        val sub = f.tasks.createSubtask(p, "Pack books").id
        assertFailsWith<IllegalStateException> { f.tasks.setStatus(sub, ongoing) }
        f.tasks.setStatus(sub, done)
        assertNotNull(f.task(sub).completed_at)
        assertNull(f.task(sub).status_id)
        f.tasks.setStatus(sub, todo)
        assertNull(f.task(sub).completed_at)
        assertEquals(emptyList(), f.tasks.detail(sub).first()!!.statuses)
        assertEquals(listOf(todo, ongoing, done, cancelled), f.tasks.detail(p).first()!!.statuses.map { it.id })
    }

    @Test
    fun setStatusRefusesWhatTheListDoesNotUseAndDeletedStatuses() = runTest {
        val f = RepoFixture()
        val t = f.tasks.create(inbox, TaskDraft("Read book")).id
        assertFailsWith<IllegalStateException> { f.tasks.setStatus(t, planning) }
        assertFailsWith<IllegalArgumentException> { f.tasks.setStatus(t, "no-such-status") }
        val review = f.statuses.create("REVIEW", StatusCategory.ACTIVE).id
        f.statuses.addToList(inbox, review)
        f.statuses.delete(review)
        assertFailsWith<IllegalArgumentException> { f.tasks.setStatus(t, review) }
        assertNull(f.task(t).status_id)
    }

    @Test
    fun writesThatChangeNothingReturnAnEmptySetAndLogNothing() = runTest {
        val f = RepoFixture()
        val t = f.tasks.create(inbox, TaskDraft("Read book")).id
        val size = f.logSize()
        assertTrue(f.tasks.setStatus(t, todo).undo.isEmpty)
        f.tasks.complete(t)
        val closed = f.logSize()
        assertTrue(f.tasks.setStatus(t, done).undo.isEmpty)
        assertTrue(f.statuses.addToList(inbox, ongoing).isEmpty)
        assertTrue(f.statuses.addToList(inbox, todo).isEmpty)
        assertTrue(f.statuses.removeFromList(inbox, planning).isEmpty)
        assertTrue(f.statuses.rename(ongoing, " ONGOING ").isEmpty)
        assertEquals(closed, f.logSize())
        assertTrue(size < closed)
    }

    @Test
    fun todoAndDoneCanBeRenamedAndReorderedButNeverDeletedOrTakenOff() = runTest {
        val f = RepoFixture()
        f.statuses.rename(todo, "To do")
        f.statuses.reorder(done, null)
        assertEquals(listOf("DONE", "To do"), f.statuses.statuses().first().take(2).map { it.name })
        assertFailsWith<IllegalArgumentException> { f.statuses.delete(todo) }
        assertFailsWith<IllegalArgumentException> { f.statuses.delete(done) }
        assertFailsWith<IllegalArgumentException> { f.statuses.removeFromList(inbox, done) }
        assertFailsWith<IllegalArgumentException> { f.statuses.create(" ", StatusCategory.OPEN) }
        assertTrue(f.statuses.statuses().first().first().isBuiltIn)
    }

    @Test
    fun deletingAStatusFallsItsTasksBackAndClosedOnesStayClosed() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val review = f.statuses.create("REVIEW", StatusCategory.ACTIVE).id
        val wontDo = f.statuses.create("WON'T DO", StatusCategory.CANCELLED).id
        for (s in listOf(review, wontDo)) {
            f.statuses.addToList(inbox, s)
            f.statuses.addToList(work, s)
        }
        val a = f.tasks.create(inbox, TaskDraft("Check figures")).id
        val b = f.tasks.create(work, TaskDraft("Check slides")).id
        val c = f.tasks.create(work, TaskDraft("Old idea")).id
        f.tasks.setStatus(a, review)
        f.tasks.setStatus(b, review)
        f.tasks.setStatus(c, wontDo)
        val closedAt = f.task(c).completed_at
        assertEquals(2, f.statuses.tasksUsing(review))
        assertEquals(1, f.statuses.tasksUsingInList(work, review))

        // assertUndoable leaves the write done, after its redo.
        f.assertUndoable { f.statuses.delete(review) }
        for (t in listOf(a, b)) {
            assertNull(f.task(t).status_id)
            assertNull(f.task(t).completed_at)
        }
        assertEquals(listOf("TODO", "ONGOING", "WON'T DO", "DONE", "CANCELLED").sorted(), f.statuses.listStatuses(work).first().map { it.name }.sorted())
        assertEquals(0, f.statuses.tasksUsing(review))

        f.statuses.delete(wontDo)
        assertNull(f.task(c).status_id)
        assertEquals(closedAt, f.task(c).completed_at, "a closed task falls back to DONE and never reopens")
        assertEquals(done, f.statusOf(c).id)
        f.assertStatuses()
    }

    @Test
    fun takingAStatusOffAListFallsBackOnlyThatListsTasks() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val a = f.tasks.create(inbox, TaskDraft("Call bank")).id
        val b = f.tasks.create(work, TaskDraft("Call client")).id
        f.tasks.setStatus(a, ongoing)
        f.tasks.setStatus(b, ongoing)
        assertEquals(1, f.statuses.tasksUsingInList(work, ongoing))

        f.assertUndoable { f.statuses.removeFromList(work, ongoing) }
        assertNull(f.task(b).status_id)
        assertEquals(ongoing, f.task(a).status_id, "the Inbox still uses it")
        assertEquals(listOf("TODO", "DONE", "CANCELLED"), f.statuses.listStatuses(work).first().map { it.name })
        assertFailsWith<IllegalStateException> { f.tasks.setStatus(b, ongoing) }

        // Adding it again, after a removal, writes the row in full.
        f.statuses.addToList(work, ongoing)
        f.tasks.setStatus(b, ongoing)
        f.assertStatuses()
    }

    @Test
    fun aListWithOnlyTodoAndDoneHidesStatuses() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        f.statuses.removeFromList(work, ongoing)
        f.statuses.removeFromList(work, cancelled)
        assertEquals(listOf(todo, done), f.tasks.listContents(work).first()!!.statuses.map { it.id })
    }

    @Test
    fun movingATaskFallsItBackOnlyWhenTheNewListLacksItsStatus() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val bare = f.lists.create("Bare").id
        f.statuses.removeFromList(bare, ongoing)
        f.statuses.removeFromList(bare, cancelled)
        val a = f.tasks.create(inbox, TaskDraft("Plan trip")).id
        val b = f.tasks.create(inbox, TaskDraft("Old plan")).id
        f.tasks.setStatus(a, ongoing)
        f.tasks.setStatus(b, cancelled)
        val closedAt = f.task(b).completed_at

        f.tasks.move(a, work)
        assertEquals(ongoing, f.task(a).status_id, "Work uses ONGOING too")
        f.assertUndoable { f.tasks.move(a, bare) }
        assertNull(f.task(a).status_id)
        f.tasks.move(b, bare)
        assertNull(f.task(b).status_id)
        assertEquals(closedAt, f.task(b).completed_at)
        f.assertStatuses()
    }

    @Test
    fun restoringATaskWhoseStatusWentAwayFallsItBack() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val review = f.statuses.create("REVIEW", StatusCategory.ACTIVE).id
        f.statuses.addToList(work, review)
        val a = f.tasks.create(work, TaskDraft("Check slides")).id
        val b = f.tasks.create(work, TaskDraft("Check notes")).id
        f.tasks.setStatus(a, review)
        f.tasks.setStatus(b, ongoing)
        f.tasks.delete(a)
        f.tasks.delete(b)
        f.statuses.delete(review)
        assertEquals(review, f.task(a).status_id, "a deleted task is left as it was")
        f.lists.delete(work)

        f.tasks.restore(a)
        assertNull(f.task(a).status_id)
        // b comes back to the Inbox, which uses ONGOING.
        f.tasks.restore(b)
        assertEquals(inbox, f.task(b).list_id)
        assertEquals(ongoing, f.task(b).status_id)
        f.assertStatuses()
    }

    @Test
    fun indentClearsTheStatusAndUndoPutsItBack() = runTest {
        val f = RepoFixture()
        f.tasks.create(inbox, TaskDraft("Trip")).id
        val t = f.tasks.create(inbox, TaskDraft("Book hotel")).id
        f.tasks.setStatus(t, ongoing)
        val indented = assertIs<IndentResult.Indented>(f.tasks.indent(t))
        assertNull(f.task(t).status_id)
        f.assertStatuses()
        f.history.undo(indented.undo)
        assertNull(f.task(t).parent_id)
        assertEquals(ongoing, f.task(t).status_id)
    }

    @Test
    fun everyStatusWriteIsUndoneByItsInverseAndRedoneByTheUndosInverse() = runTest {
        val f = RepoFixture()
        // Not recurring: a next instance is a new row, which undo tombstones rather than removes.
        val t = f.tasks.create(inbox, TaskDraft("Draft report")).id
        val review = f.statuses.create("REVIEW", StatusCategory.ACTIVE).id
        // Each one stays done after its check, so they follow on.
        f.assertUndoable { f.statuses.rename(review, "IN REVIEW") }
        f.assertUndoable { f.statuses.reorder(review, null) }
        // The first add makes the pair's row; adding it again after a removal is an ordinary edit.
        f.statuses.addToList(inbox, review)
        f.assertUndoable { f.tasks.setStatus(t, review).undo }
        f.assertUndoable { f.statuses.removeFromList(inbox, review) }
        f.assertUndoable { f.statuses.addToList(inbox, review) }
        f.assertUndoable { f.statuses.delete(review) }
        f.assertUndoable { f.tasks.setStatus(t, cancelled).undo }
        f.assertUndoable { f.tasks.setStatus(t, ongoing).undo }
        f.assertUndoable { f.tasks.setStatus(t, done).undo }
        f.assertUndoable { f.tasks.uncomplete(t) }
        f.assertStatuses()

        // Undoing a create tombstones the new status; redoing brings it back.
        val later = f.statuses.create("LATER", StatusCategory.OPEN)
        val redo = f.history.undo(later.undo)
        assertNotNull(f.db.queries.statusQueries.statusById(later.id).executeAsOne().deleted_at)
        assertTrue(f.statuses.statuses().first().none { it.id == later.id })
        f.history.undo(redo)
        assertNull(f.db.queries.statusQueries.statusById(later.id).executeAsOne().deleted_at)
    }

    @Test
    fun aNewStatusGoesAtTheEndOfItsCategoryAndKeepsIt() = runTest {
        val f = RepoFixture()
        val id = f.statuses.create("  On hold ", StatusCategory.STALLED).id
        val all = f.statuses.statuses().first()
        assertEquals(
            listOf("TODO", "PLANNING", "ONGOING", "ALMOST", "WAITING", "DELEGATED", "BLOCKED", "On hold", "DONE", "CANCELLED"),
            all.map { it.name },
        )
        val made = all.single { it.id == id }
        assertEquals(StatusCategory.STALLED, made.category)
        assertTrue(!made.isBuiltIn)
        assertEquals(listOf("TODO", "ONGOING", "DONE", "CANCELLED"), f.statuses.listStatuses(inbox).first().map { it.name }, "not on any list yet")

        // The last category goes last, and the first one's goes after TODO and PLANNING.
        f.statuses.create("Abandoned", StatusCategory.CANCELLED)
        f.statuses.create("Someday", StatusCategory.OPEN)
        assertEquals(
            listOf("TODO", "PLANNING", "Someday", "ONGOING", "ALMOST", "WAITING", "DELEGATED", "BLOCKED", "On hold", "DONE", "CANCELLED", "Abandoned"),
            f.statuses.statuses().first().map { it.name },
        )

        // An order that isn't grouped (another client's drag) still gives a place: after the last of its category.
        f.statuses.reorder(todo, done)
        f.statuses.delete(planning)
        f.statuses.delete(f.statuses.statuses().first().single { it.name == "Someday" }.id)
        f.statuses.create("Idea", StatusCategory.OPEN)
        val order = f.statuses.statuses().first().map { it.name }
        assertEquals(order.indexOf("TODO") + 1, order.indexOf("Idea"), order.toString())
    }

    @Test
    fun everyLiveListsSetIsOneFlow() = runTest {
        val f = RepoFixture()
        assertEquals(listOf(StatusSeeds.ONGOING_ID, StatusSeeds.CANCELLED_ID), TaskStatus.NEW_LIST_IDS)
        val work = f.lists.create("Work").id
        val home = f.lists.create("Home").id
        f.statuses.addToList(work, blocked)
        f.statuses.removeFromList(home, ongoing)
        f.statuses.removeFromList(home, cancelled)
        val sets = f.statuses.listStatusSets().first()
        assertEquals(setOf(inbox, work, home), sets.keys)
        assertEquals(listOf(todo, ongoing, done, cancelled), sets.getValue(inbox).map { it.id })
        assertEquals(listOf(todo, ongoing, blocked, done, cancelled), sets.getValue(work).map { it.id })
        assertEquals(listOf(todo, done), sets.getValue(home).map { it.id })
        f.lists.delete(home)
        assertEquals(setOf(inbox, work), f.statuses.listStatusSets().first().keys, "deleted lists leave")
    }

    @Test
    fun todayShowsAStatusSetAfterTheTaskWasShown() = runTest {
        val f = RepoFixture()
        val t = f.tasks.create(inbox, TaskDraft("Call bank", dueDate = LocalDate(2025, 11, 21))).id
        assertEquals(todo, f.dates.today().first().flatMap { it.tasks }.single().status.id)
        f.tasks.setStatus(t, ongoing)
        assertEquals(ongoing, f.dates.today().first().flatMap { it.tasks }.single().status.id)
    }
}
