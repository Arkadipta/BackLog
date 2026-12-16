package com.backlog.sync

import com.backlog.db.rows
import com.backlog.model.ListContents
import com.backlog.model.SortBy
import com.backlog.model.TaskSort
import com.backlog.model.sorted
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

/**
 * D46: every device sorts a list the same way, because the times come from
 * synced stamps and never from `updated_at`, which is local (1.13).
 */
class SortSyncTest {
    private suspend fun SyncDevice.contents(listId: String): ListContents = assertNotNull(tasks.listContents(listId).first())

    private fun SyncDevice.updatedAts(): List<List<String?>> =
        f.db.driver.rows("SELECT id, updated_at FROM task ORDER BY id", 2)

    @Test
    fun twoDevicesThatEditAListShowTheSameOrderUnderEverySort() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        // B's clock runs 20 s fast, within the skew the server takes, so its updated_at differs from A's for every row.
        val b = SyncDevice(server, "Phone", clockAhead = 20_000)

        val work = a.lists.create("Work").id
        val water = a.tasks.create(work, TaskDraft("Water plants", dueDate = LocalDate(2026, 12, 14), rrule = "FREQ=WEEKLY")).id
        val report = a.tasks.create(work, TaskDraft("Écrire le rapport", dueDate = LocalDate(2026, 12, 18))).id
        tick(server, a, b)
        val slides = a.tasks.create(work, TaskDraft("slides")).id
        val travel = a.f.contexts.create("travel").id
        settle(a, b)

        // Offline on both: B adds and edits, A edits; both complete the recurring task, so both make its next instance.
        tick(server, a, b)
        val budget = b.tasks.create(work, TaskDraft("Budget")).id
        b.tasks.setStatus(report, StatusSeeds.ONGOING_ID)
        b.tasks.complete(water)
        tick(server, a, b)
        a.tasks.setField(slides, "deck", "v2")
        a.f.contexts.attach(report, travel)
        a.tasks.complete(water)
        tick(server, a, b)
        a.tasks.reorder(slides, afterTaskId = null)
        b.tasks.setTitle(budget, "budget for Q1")
        settle(a, b)

        assertSynced(a, b)
        a.assertIntegrity()
        assertNotEquals(a.updatedAts(), b.updatedAts(), "updated_at is local, so it differs")

        val onA = a.contents(work)
        val onB = b.contents(work)
        assertEquals(onA.times, onB.times)
        assertEquals(5, onA.times.size, "every top-level task has times, the next instance included")
        for (by in SortBy.entries) {
            for (ascending in listOf(true, false)) {
                val sort = TaskSort(by, ascending)
                val shownA = onA.sorted(sort)
                val shownB = onB.sorted(sort)
                assertEquals(shownA.open.map { it.task.id }, shownB.open.map { it.task.id }, "open, ${sort.encode()}")
                assertEquals(shownA.completed.map { it.task.id }, shownB.completed.map { it.task.id }, "completed, ${sort.encode()}")
            }
        }
        // The sorts do differ from each other here, so the check above means something.
        val orders = SortBy.entries.map { onA.sorted(TaskSort.of(it)).open.map { s -> s.task.id } }.toSet()
        assertEquals(SortBy.entries.size, orders.size, "each sort gives its own order: $orders")
    }
}
