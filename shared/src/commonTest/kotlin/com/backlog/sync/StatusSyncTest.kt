package com.backlog.sync

import com.backlog.LocalData
import com.backlog.db.MetaKeys
import com.backlog.db.Seeds
import com.backlog.db.column
import com.backlog.db.emptyTestDriver
import com.backlog.db.exec
import com.backlog.db.BackLogDatabase
import com.backlog.model.StatusCategory
import com.backlog.model.TaskStatus
import com.backlog.repo.IndentResult
import com.backlog.repo.RepoFixture
import com.backlog.repo.TaskDraft
import com.backlog.time.TestClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Task statuses across devices (D33): two devices through the real transport
 * and [FakeWorker] converge on the same values and clocks, `status_id` and
 * `completed_at` agree, and every repair holds ([assertIntegrity] checks
 * D33's rules too).
 */
class StatusSyncTest {
    private val inbox = Seeds.INBOX_ID
    private val ongoing = StatusSeeds.ONGOING_ID
    private val cancelled = StatusSeeds.CANCELLED_ID
    private val blocked = StatusIds.seed("blocked")

    private fun converged(vararg devices: SyncDevice) {
        assertSynced(*devices)
        for (d in devices) d.assertIntegrity()
    }

    private fun SyncDevice.row(id: String) = f.task(id)

    @Test
    fun seedsMergeSilentlyAndAreNeverPushed() = runTest {
        val server = FakeWorker(token = SECRET.authToken)
        val a = SyncDevice(server, "Mac", secret = SECRET)
        val b = SyncDevice(server, "Phone", secret = SECRET)
        settle(a, b)
        converged(a, b)
        for (s in StatusSeeds.ALL) assertNull(server.value("status", s.id, "name"), "seed ${s.key} was pushed")
        assertNull(server.value("list_status", StatusIds.inList(inbox, ongoing), "list_id"))

        // A real edit to a seed beats it everywhere.
        tick(server, a, b)
        a.f.statuses.rename(TaskStatus.TODO_ID, "To do")
        settle(a, b)
        converged(a, b)
        assertEquals("To do", b.f.statuses.statuses().first().first().name)
    }

    @Test
    fun aListMadeOnOneDeviceArrivesWithItsStatuses() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val work = a.lists.create("Work").id
        val t = a.tasks.create(work, TaskDraft("Ship it")).id
        a.tasks.setStatus(t, ongoing)
        a.sync()

        // A device that bootstraps later gets the list's set before its tasks (FieldRegistry's order).
        val b = SyncDevice(server, "Phone")
        settle(a, b)
        converged(a, b)
        assertEquals(listOf("TODO", "ONGOING", "DONE", "CANCELLED"), b.f.statuses.listStatuses(work).first().map { it.name })
        assertEquals(ongoing, b.row(t).status_id)
    }

    @Test
    fun aFullPushPulledPartWayNeverFallsATaskBack() = runTest {
        val a = RepoFixture()
        val work = a.lists.create("Work").id
        val review = a.statuses.create("REVIEW", StatusCategory.ACTIVE).id
        a.statuses.addToList(work, review)
        val t = a.tasks.create(work, TaskDraft("Check slides")).id
        a.tasks.setStatus(t, review)

        // What a full push sends (D12), cut at every point: the other device
        // pulls the first part, repairs, then gets the rest.
        val full = a.engine.snapshot().filter { it.hlc != Hlc.ZERO }
        assertTrue(full.indexOfFirst { it.tbl == "task" } > full.indexOfLast { it.tbl == "list_status" })
        for (cut in 0..full.size) {
            val b = Device("Phone")
            b.engine.applyRemote(full.take(cut))
            b.engine.applyRemote(full.drop(cut))
            assertEquals(review, b.row(t).status_id, "pulled up to change $cut first")
            assertIntegrity(b)
        }
    }

    @Test
    fun concurrentStatusChangesConvergeWithStatusAndCompletionAgreeing() = runTest {
        for (laterWins in listOf("A", "B")) {
            val server = FakeWorker()
            val a = SyncDevice(server, "Mac")
            val b = SyncDevice(server, "Phone")
            a.f.statuses.addToList(inbox, blocked)
            val t = a.tasks.create(inbox, TaskDraft("Renew lease")).id
            a.tasks.setStatus(t, ongoing)
            settle(a, b)

            // Offline: A blocks it, B ticks it off. The later edit wins both fields.
            tick(server, a, b)
            if (laterWins == "B") a.tasks.setStatus(t, blocked) else b.tasks.complete(t)
            tick(server, a, b)
            if (laterWins == "B") b.tasks.complete(t) else a.tasks.setStatus(t, blocked)
            settle(a, b)
            converged(a, b)
            for (d in listOf(a, b)) {
                if (laterWins == "B") {
                    assertNull(d.row(t).status_id, "$d")
                    assertNotNull(d.row(t).completed_at, "$d")
                } else {
                    assertEquals(blocked, d.row(t).status_id, "$d")
                    assertNull(d.row(t).completed_at, "$d")
                }
            }
        }
    }

    @Test
    fun cancellingAndCompletingTheSameRecurringTaskOfflineMakeOneNextInstance() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val t = a.tasks.create(inbox, TaskDraft("Water plants", dueDate = LocalDate(2025, 11, 21), rrule = "FREQ=WEEKLY")).id
        settle(a, b)
        tick(server, a, b)
        val onA = a.tasks.setStatus(t, cancelled).nextInstanceId
        tick(server, a, b)
        val onB = b.tasks.complete(t).nextInstanceId
        assertEquals(onA, onB)
        settle(a, b)
        converged(a, b)
        val next = assertNotNull(onA)
        for (d in listOf(a, b)) {
            assertNull(d.row(t).status_id, "$d: B's later completion wins both fields, as DONE")
            assertNotNull(d.row(t).completed_at, "$d")
            assertEquals(listOf(t, next), d.f.order(inbox), "$d: one next instance")
            assertNull(d.row(next).status_id, "$d: it starts as TODO")
            assertNull(d.row(next).completed_at, "$d")
        }
    }

    @Test
    fun anOlderBuildThatWritesOnlyCompletedAtIsRepaired() {
        // An engine-level edit is what a build without 1.12 sends: completed_at alone.
        val relay = Relay()
        val a = Device("Mac")
        val b = Device("Old phone")
        a.edit(newTask("t1"))
        a.edit(taskText("t1", "status_id", ongoing), taskInt("t1", "completed_at", null))
        relay.settle(a, b)
        b.advance()
        b.edit(taskInt("t1", "completed_at", 1_763_700_100_000))
        relay.settle(a, b)
        assertConverged(a, b)
        for (d in listOf(a, b)) {
            assertNull(d.row("t1").status_id, "$d: ONGOING on a closed task becomes DONE")
            assertEquals(1_763_700_100_000, d.row("t1").completed_at)
            assertIntegrity(d)
        }
    }

    @Test
    fun aStatusDeletedOnOneDeviceWhileTheOtherSetsItFallsBack() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val review = a.f.statuses.create("REVIEW", StatusCategory.ACTIVE).id
        val wontDo = a.f.statuses.create("WON'T DO", StatusCategory.CANCELLED).id
        a.f.statuses.addToList(inbox, review)
        a.f.statuses.addToList(inbox, wontDo)
        val open = a.tasks.create(inbox, TaskDraft("Check figures")).id
        val closed = a.tasks.create(inbox, TaskDraft("Old idea")).id
        settle(a, b)

        tick(server, a, b)
        a.f.statuses.delete(review)
        a.f.statuses.delete(wontDo)
        tick(server, a, b)
        b.tasks.setStatus(open, review)
        b.tasks.setStatus(closed, wontDo)
        val closedAt = b.row(closed).completed_at
        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) {
            assertNull(d.row(open).status_id, "$d")
            assertNull(d.row(open).completed_at, "$d: open falls back to TODO")
            assertNull(d.row(closed).status_id, "$d")
            assertEquals(closedAt, d.row(closed).completed_at, "$d: closed falls back to DONE and stays closed")
        }
    }

    @Test
    fun aStatusDeletedWhileTheOtherAddsItToAListAndUsesItFallsBack() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val review = a.f.statuses.create("REVIEW", StatusCategory.ACTIVE).id
        val work = a.lists.create("Work").id
        val t = a.tasks.create(work, TaskDraft("Check slides")).id
        settle(a, b)

        // A deletes it while it's on no list; B, offline, adds it to Work and uses it.
        tick(server, a, b)
        a.f.statuses.delete(review)
        tick(server, a, b)
        b.f.statuses.addToList(work, review)
        b.tasks.setStatus(t, review)
        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) {
            assertTrue(d.f.statuses.listStatuses(work).first().none { it.id == review }, "$d: a deleted status isn't shown")
            assertNull(d.row(t).status_id, "$d: the list's row is live, but the status is deleted")
        }
    }

    @Test
    fun aStatusTakenOffAListWhileTheOtherSetsItFallsBack() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val t = a.tasks.create(inbox, TaskDraft("Call bank")).id
        settle(a, b)
        tick(server, a, b)
        a.f.statuses.removeFromList(inbox, ongoing)
        tick(server, a, b)
        b.tasks.setStatus(t, ongoing)
        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) assertNull(d.row(t).status_id, "$d")
    }

    @Test
    fun aTaskMovedToAListWithoutItsStatusWhileTheOtherSetsItFallsBack() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val bare = a.lists.create("Bare").id
        a.f.statuses.removeFromList(bare, ongoing)
        val t = a.tasks.create(inbox, TaskDraft("Plan trip")).id
        settle(a, b)
        tick(server, a, b)
        a.tasks.setStatus(t, ongoing)
        tick(server, a, b)
        b.tasks.move(t, bare)
        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) {
            assertEquals(bare, d.row(t).list_id)
            assertNull(d.row(t).status_id, "$d")
        }
    }

    @Test
    fun aTaskIndentedOnOneDeviceWhileTheOtherSetsAStatusIsReset() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val p = a.tasks.create(inbox, TaskDraft("Trip")).id
        val t = a.tasks.create(inbox, TaskDraft("Book hotel")).id
        settle(a, b)
        tick(server, a, b)
        assertIs<IndentResult.Indented>(a.tasks.indent(t))
        tick(server, a, b)
        b.tasks.setStatus(t, ongoing)
        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) {
            assertEquals(p, d.row(t).parent_id)
            assertNull(d.row(t).status_id, "$d: a sub-task has only TODO and DONE")
        }
    }

    @Test
    fun repairsWaitForAStatusThatHasNotArrived() {
        val unknown = "019aa4b6-4500-7000-8000-00000000abcd"
        val tasks = listOf(StatusTask("t1", inbox, isSubtask = false, statusId = unknown, closed = false))
        assertEquals(emptyList(), StatusRepairs.plan(tasks, emptyMap(), setOf(inbox), emptySet()))
        val partial = mapOf(unknown to StatusInfo(unknown, StatusCategory.OPEN, null, arrived = false))
        assertEquals(emptyList(), StatusRepairs.plan(tasks, partial, setOf(inbox), emptySet()))
        // A list that hasn't arrived: wait too.
        val arrived = mapOf(unknown to StatusInfo(unknown, StatusCategory.ACTIVE, null))
        val elsewhere = listOf(StatusTask("t1", "l9", isSubtask = false, statusId = unknown, closed = false))
        assertEquals(emptyList(), StatusRepairs.plan(elsewhere, arrived, setOf(inbox), emptySet()))
        assertEquals(listOf(taskText("t1", "status_id", null)), StatusRepairs.plan(elsewhere, arrived, setOf(inbox, "l9"), emptySet()))
        // TODO and DONE stored as ids stand only in their own category.
        val builtIns = listOf(
            StatusTask("t2", inbox, isSubtask = true, statusId = TaskStatus.TODO_ID, closed = false),
            StatusTask("t3", inbox, isSubtask = false, statusId = TaskStatus.TODO_ID, closed = true),
            StatusTask("t4", inbox, isSubtask = false, statusId = TaskStatus.DONE_ID, closed = true),
        )
        assertEquals(listOf(taskText("t3", "status_id", null)), StatusRepairs.plan(builtIns, emptyMap(), setOf(inbox), emptySet()))
    }

    @Test
    fun theMigrationWritesEachListsTwoStatusesAsLoggedChangesOnce() = runTest {
        // A version 4 database with a list besides the Inbox, as the Mac has it before 1.12.
        val driver = emptyTestDriver()
        BackLogDatabase.Schema.migrate(driver, 1, 4)
        driver.exec("INSERT INTO list(id, name, sort_key) VALUES ('l1', 'Work', 'a1')")
        driver.exec("INSERT INTO field_clock(tbl, row_id, field, hlc) VALUES ('list', 'l1', 'name', '1763700000000-0000-old')")
        // On to the current version, as the platform driver does before the first query.
        BackLogDatabase.Schema.migrate(driver, 4, BackLogDatabase.Schema.version)

        val clock = TestClock(1_763_800_000_000)
        val data = LocalData.open(driver, clock)
        assertEquals(emptyList(), driver.column("SELECT value FROM local_meta WHERE key = ?", MetaKeys.STATUS_BACKFILL))
        val logged = driver.column("SELECT row_id || ' ' || field || ' ' || value FROM change_log ORDER BY seq")
        val l1Ongoing = StatusIds.inList("l1", ongoing)
        val l1Cancelled = StatusIds.inList("l1", cancelled)
        assertEquals(
            listOf(
                "$l1Ongoing list_id \"l1\"", "$l1Ongoing status_id \"$ongoing\"",
                "$l1Cancelled list_id \"l1\"", "$l1Cancelled status_id \"$cancelled\"",
            ),
            logged,
            "the Inbox's are seeds, and deleted_at isn't written, so a removal elsewhere stands",
        )
        assertEquals(listOf("TODO", "ONGOING", "DONE", "CANCELLED"), data.statuses.listStatuses("l1").first().map { it.name })

        // Opening again writes nothing more.
        val again = LocalData.open(driver, clock)
        assertEquals(4, driver.column("SELECT count(*) FROM change_log").single()!!.toInt())
        assertTrue(again.statuses.listStatuses(inbox).first().size == 4)
    }

    private companion object {
        val SECRET: SyncSecret = SyncSecret.generate()
    }
}
