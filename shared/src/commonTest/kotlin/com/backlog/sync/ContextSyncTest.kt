package com.backlog.sync

import com.backlog.db.Seeds
import com.backlog.repo.ContextRenameResult
import com.backlog.repo.IndentResult
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Contexts and fields across devices (D31, D32): two devices through the real
 * transport and [FakeWorker], converging on the same values and clocks with
 * the integrity rules holding ([assertIntegrity] checks D31's too).
 */
class ContextSyncTest {
    private val inbox = Seeds.INBOX_ID

    private fun SyncDevice.contextsOf(task: String) = f.db.queries.repoQueries.liveContextIdsOfTask(task).executeAsList().toSet()

    private fun SyncDevice.liveContexts() = f.db.queries.repoQueries.liveContexts().executeAsList().map { it.id to it.name }

    private fun SyncDevice.fieldsOf(task: String) = f.db.queries.repoQueries.liveFieldsOfTask(task).executeAsList().associate { it.key to it.value_ }

    private fun converged(vararg devices: SyncDevice) {
        assertSynced(*devices)
        for (d in devices) d.assertIntegrity()
    }

    @Test
    fun theSameContextCreatedOnTwoDevicesMergesIntoOne() = runTest {
        val server = FakeWorker(token = SECRET.authToken)
        val a = SyncDevice(server, "Mac", secret = SECRET)
        val b = SyncDevice(server, "Phone", secret = SECRET)
        val shared = a.tasks.create(inbox, TaskDraft("Post letter")).id
        settle(a, b)

        // Offline, each makes "errands" and tags a task with it; both tag the shared one.
        val onA = a.f.contexts.attachNamed(a.tasks.create(inbox, TaskDraft("Buy stamps")).id, "Errands")
        a.f.contexts.attach(shared, onA.contextId)
        tick(server, a, b)
        val bTask = b.tasks.create(inbox, TaskDraft("Return parcel")).id
        val onB = b.f.contexts.attachNamed(bTask, "errands")
        b.f.contexts.attach(shared, onB.contextId)
        assertTrue(onA.contextId < onB.contextId, "A's was made first")

        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) {
            assertEquals(listOf(onA.contextId to "Errands"), d.liveContexts(), "$d: one context, the lowest id, keeping its casing")
            assertEquals(setOf(onA.contextId), d.contextsOf(bTask), "$d: B's task moved to it")
            assertEquals(setOf(onA.contextId), d.contextsOf(shared), "$d: one link for the task both tagged")
        }
    }

    @Test
    fun aRenameOntoAnExistingNameMergesOnEveryDevice() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val t1 = a.tasks.create(inbox, TaskDraft("Call bank")).id
        val t2 = a.tasks.create(inbox, TaskDraft("Call mum")).id
        val calls = a.f.contexts.attachNamed(t1, "Calls").contextId
        tick(server, a, b)
        val phone = a.f.contexts.attachNamed(t2, "Phone").contextId
        settle(a, b)

        tick(server, a, b)
        val result = assertIs<ContextRenameResult.Renamed>(b.f.contexts.rename(phone, "calls", merge = true))
        assertEquals(calls, result.contextId)
        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) {
            assertEquals(listOf(calls to "calls"), d.liveContexts())
            assertEquals(setOf(calls), d.contextsOf(t2))
        }
    }

    @Test
    fun aLinkMadeOfflineToAContextMergedAwayMovesToTheSurvivor() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val t = a.tasks.create(inbox, TaskDraft("Buy stamps")).id
        settle(a, b)
        val survivor = a.f.contexts.create("Errands").id
        tick(server, a, b)
        val merged = b.f.contexts.create("errands").id
        b.sync()
        a.sync() // A merges B's into its own.
        assertNotNull(a.f.db.queries.repoQueries.contextById(merged).executeAsOne().deleted_at)

        // B hasn't heard, and tags a task with its own.
        tick(server, a, b)
        b.f.contexts.attach(t, merged)
        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) assertEquals(setOf(survivor), d.contextsOf(t), "$d")
    }

    @Test
    fun deletingAContextWhileAnotherDeviceAttachesItLeavesNoLiveLink() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val t1 = a.tasks.create(inbox, TaskDraft("Buy stamps")).id
        val t2 = a.tasks.create(inbox, TaskDraft("Post letter")).id
        val errands = a.f.contexts.attachNamed(t1, "Errands").contextId
        settle(a, b)

        tick(server, a, b)
        a.f.contexts.delete(errands)
        tick(server, a, b)
        b.f.contexts.attach(t2, errands)
        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) {
            assertEquals(emptyList(), d.liveContexts())
            assertEquals(emptySet(), d.contextsOf(t2), "$d: the late link goes with its context")
        }
    }

    @Test
    fun aSubTaskThatGainsAContextOrAFieldElsewhereIsPromoted() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val p = a.tasks.create(inbox, TaskDraft("Trip")).id
        val q = a.tasks.create(inbox, TaskDraft("Book flights")).id
        val r = a.tasks.create(inbox, TaskDraft("Book hotel")).id
        settle(a, b)

        // A indents both under p; B, offline, gives one a context and the other a field.
        tick(server, a, b)
        assertIs<IndentResult.Indented>(a.tasks.indent(q))
        assertIs<IndentResult.Indented>(a.tasks.indent(r))
        tick(server, a, b)
        b.f.contexts.attachNamed(q, "Online")
        b.tasks.setField(r, "Budget", "200")
        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) {
            assertNull(d.f.task(q).parent_id, "$d: q has a context")
            assertNull(d.f.task(r).parent_id, "$d: r has a field")
            assertEquals(mapOf("Budget" to "200"), d.fieldsOf(r))
        }
        assertTrue(p.isNotEmpty())
    }

    @Test
    fun aFieldSetOnTwoDevicesIsOneRowAndTheLaterValueWins() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val t = a.tasks.create(inbox, TaskDraft("Pay rent")).id
        settle(a, b)

        a.tasks.setField(t, "Amount", "1200")
        tick(server, a, b)
        b.tasks.setField(t, "amount", "1250")
        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) assertEquals(mapOf("amount" to "1250"), d.fieldsOf(t), "$d: one key, the later edit")

        // A removal beats an earlier set, and a later set beats the removal.
        tick(server, a, b)
        a.tasks.removeField(t, "AMOUNT")
        settle(a, b)
        for (d in listOf(a, b)) assertEquals(emptyMap(), d.fieldsOf(t))
        tick(server, a, b)
        b.tasks.setField(t, "Amount", "1300")
        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) assertEquals(mapOf("Amount" to "1300"), d.fieldsOf(t))
    }

    @Test
    fun anAddOnADeviceThatNeverSawAnEarlierRemovalWins() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val t = a.tasks.create(inbox, TaskDraft("Pay rent")).id
        val errands = a.f.contexts.create("Errands").id
        settle(a, b)

        // A adds and removes a link and a field before syncing; B, later, adds the same ones as new rows.
        tick(server, a, b)
        a.f.contexts.attach(t, errands)
        a.f.contexts.detach(t, errands)
        a.tasks.setField(t, "Amount", "1200")
        a.tasks.removeField(t, "Amount")
        tick(server, a, b)
        b.f.contexts.attach(t, errands)
        b.tasks.setField(t, "amount", "1250")
        settle(a, b)
        converged(a, b)
        for (d in listOf(a, b)) {
            assertEquals(setOf(errands), d.contextsOf(t), "$d: the later attach")
            assertEquals(mapOf("amount" to "1250"), d.fieldsOf(t), "$d: the later set")
        }
    }

    @Test
    fun aLaterDeviceBootstrapsContextsAndFields() = runTest {
        val server = FakeWorker(token = SECRET.authToken)
        val a = SyncDevice(server, "Mac", secret = SECRET)
        val t = a.tasks.create(inbox, TaskDraft("Pay rent")).id
        val errands = a.f.contexts.attachNamed(t, "Errands").contextId
        a.tasks.setField(t, "Amount", "1200")
        a.sync()
        val b = SyncDevice(server, "Phone", secret = SECRET)
        settle(a, b)
        converged(a, b)
        assertEquals(setOf(errands), b.contextsOf(t))
        assertEquals(mapOf("Amount" to "1200"), b.fieldsOf(t))
        // Sealed like every other value (D18).
        assertTrue(server.value("context", errands, "name")!!.value.startsWith("e1."))
    }

    private companion object {
        val SECRET: SyncSecret = SyncSecret.generate()
    }
}
