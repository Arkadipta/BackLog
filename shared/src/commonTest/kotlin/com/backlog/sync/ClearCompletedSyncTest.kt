package com.backlog.sync

import com.backlog.model.ClearCompleted
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** D49 across devices: the setting syncs, and every device's sweep agrees (1.14). */
class ClearCompletedSyncTest {
    private val day = 86_400_000L

    private suspend fun SyncDevice.setting(listId: String): ClearCompleted? =
        lists.lists().first().single { it.list.id == listId }.list.clearCompleted

    private fun SyncDevice.deletedAt(id: String): Long? = f.task(id).deleted_at

    @Test
    fun theSettingSyncsAndTurnsOffAgain() = runTest {
        // Paired with a secret, so the setting travels sealed, as the apps send it.
        val secret = SyncSecret.generate()
        val server = FakeWorker(token = secret.authToken)
        val a = SyncDevice(server, "Mac", secret = secret)
        val b = SyncDevice(server, "Phone", secret = secret)
        val work = a.lists.create("Work").id
        a.lists.setClearCompleted(work, ClearCompleted.WEEK)
        settle(a, b)
        assertEquals(ClearCompleted.WEEK, b.setting(work))

        tick(server, a, b)
        b.lists.setClearCompleted(work, null)
        settle(a, b)
        assertNull(a.setting(work))
        assertSynced(a, b)
    }

    @Test
    fun twoDevicesThatBothSweepTheSameTaskWriteTheSameDeletedAt() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        // B's clock runs 20 s fast, so its sweep's HLC and its now both differ from A's.
        val b = SyncDevice(server, "Phone", clockAhead = 20_000)
        val work = a.lists.create("Work").id
        a.lists.setClearCompleted(work, ClearCompleted.DAY)
        val parent = a.tasks.create(work, TaskDraft("parent")).id
        val sub = a.tasks.createSubtask(parent, "sub").id
        a.tasks.complete(parent, includeSubtasks = true)
        val completedAt = assertNotNull(a.f.task(parent).completed_at)
        settle(a, b)

        // Both sweep offline, B a day later than A.
        tick(server, a, b, millis = 2 * day)
        assertEquals(1, a.tasks.sweepCompleted())
        tick(server, a, b, millis = day)
        assertEquals(1, b.tasks.sweepCompleted())
        settle(a, b)

        assertSynced(a, b)
        a.assertIntegrity()
        for (d in listOf(a, b)) {
            assertEquals(completedAt + day, d.deletedAt(parent), "$d")
            assertEquals(completedAt + day, d.deletedAt(sub), "$d")
        }
    }

    /**
     * D49's open question: a task reopened on one device while another sweeps
     * it ends up deleted and open. No repair brings it back, because nothing
     * tells it from an open task the user deleted. Both devices agree, and
     * a sub-task added meanwhile goes with it (D14).
     */
    @Test
    fun aTaskReopenedOnOneDeviceWhileTheOtherSweepsItStaysDeleted() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val work = a.lists.create("Work").id
        a.lists.setClearCompleted(work, ClearCompleted.DAY)
        val task = a.tasks.create(work, TaskDraft("report")).id
        a.tasks.complete(task)
        val completedAt = assertNotNull(a.f.task(task).completed_at)
        settle(a, b)

        tick(server, a, b, millis = 2 * day)
        assertEquals(1, a.tasks.sweepCompleted())
        tick(server, a, b)
        b.tasks.uncomplete(task)
        val added = b.tasks.createSubtask(task, "one more thing").id
        settle(a, b)

        assertSynced(a, b)
        a.assertIntegrity()
        for (d in listOf(a, b)) {
            assertNull(d.f.task(task).completed_at, "$d: the reopening stands")
            assertEquals(completedAt + day, d.deletedAt(task), "$d: so does the sweep")
            assertEquals(completedAt + day, d.deletedAt(added), "$d: the new sub-task goes with its parent")
            assertEquals(listOf<String>(), d.f.order(work))
            // Open now, so no further sweep touches it.
            assertEquals(0, d.tasks.sweepCompleted())
        }
    }
}
