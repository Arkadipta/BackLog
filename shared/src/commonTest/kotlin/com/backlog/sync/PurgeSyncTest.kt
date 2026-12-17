package com.backlog.sync

import com.backlog.db.MetaKeys
import com.backlog.db.Seeds
import com.backlog.db.column
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Purging old tombstones and the rebase after one (6.1, D27). */
class PurgeSyncTest {
    private val day = 86_400_000L

    /** Syncs each device twice, so every one has pulled past everything (the Worker records a pull's `since`). */
    private suspend fun settle(vararg devices: SyncDevice) {
        repeat(2) { for (d in devices) assertIs<SyncStatus.Idle>(d.sync().status, "$d failed to sync") }
    }

    private fun SyncDevice.has(tbl: String, id: String) =
        f.db.driver.column("SELECT id FROM $tbl WHERE id = ?", id).isNotEmpty()

    private fun SyncDevice.clocks(id: String) =
        f.db.driver.column("SELECT field FROM field_clock WHERE row_id = ?", id).size

    @Test
    fun anOldTombstoneGoesFromTheWorkerAndEveryDeviceWithItsLinksAndFields() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val list = a.lists.create("Errands").id
        val gone = a.tasks.create(list, TaskDraft("Old")).id
        val context = a.f.contexts.create("home").id
        a.f.contexts.attach(gone, context)
        a.tasks.setField(gone, "room", "4.12")
        val kept = a.tasks.create(list, TaskDraft("Still here")).id
        settle(a, b)
        a.tasks.delete(gone)
        settle(a, b)

        // Not yet 90 days: nothing is put forward.
        tick(server, a, b, millis = 89 * day)
        settle(a, b)
        assertTrue(server.purges().isEmpty())
        assertTrue("task/$gone" in server.rowKeys())

        tick(server, a, b, millis = 2 * day)
        val r = a.sync()
        assertIs<SyncStatus.Idle>(r.status)
        assertEquals(3, r.purged) // the task, its link and its field
        val link = TagIds.link(gone, context)
        assertTrue(server.rowKeys().none { it.endsWith("/$gone") || it.endsWith("/$link") })
        assertFalse(a.has("task", gone))
        assertFalse(a.has("task_context", link))
        assertEquals(0, a.clocks(gone))
        assertTrue(a.has("task", kept))
        assertTrue(a.has("context", context))

        // The phone puts the same group forward; it's gone, so the phone drops it too.
        assertEquals(3, b.sync().purged)
        assertFalse(b.has("task", gone))
        assertSynced(a, b)

        // Once a day: the next cycle asks nothing.
        val purges = server.purges().size
        settle(a, b)
        assertEquals(purges, server.purges().size)
    }

    @Test
    fun aDeviceThatHasntPulledPastATombstoneHoldsItBackUntilForgotten() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val list = a.lists.create("Errands").id
        val gone = a.tasks.create(list, TaskDraft("Old")).id
        settle(a, b)
        a.tasks.delete(gone)
        settle(a) // the phone is away and never pulls the delete

        tick(server, a, b, millis = 91 * day)
        settle(a)
        assertTrue(server.purges().isNotEmpty(), "the Mac should have asked")
        assertTrue("task/$gone" in server.rowKeys())
        assertTrue(a.has("task", gone))

        val devices = assertIs<SyncedDevices.Loaded>(a.engine.devices()).devices
        assertEquals(setOf(a.id, b.id), devices.map { it.id }.toSet())
        assertEquals(a.id, devices.single { it.isThisDevice }.id)
        assertEquals(ForgetDeviceResult.Forgotten(true), a.engine.forgetDevice(b.id))
        assertEquals(1, a.engine.purgeTombstones())
        assertFalse("task/$gone" in server.rowKeys())
        assertFalse(a.has("task", gone))
    }

    @Test
    fun aDeviceBehindAPurgeRebasesWithoutBringingBackHalfARow() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val c = SyncDevice(server, "Old tablet")
        val list = a.lists.create("Errands").id
        val doomed = a.lists.create("Doomed").id
        val gone = a.tasks.create(list, TaskDraft("Deleted on the Mac")).id
        val stays = a.tasks.create(list, TaskDraft("Stays")).id
        settle(a, b, c)

        // The tablet goes away. Meanwhile the Mac deletes a task and a list.
        a.tasks.delete(gone)
        a.lists.delete(doomed)
        settle(a, b)
        // Offline, the tablet edits the deleted task, makes a task in the deleted
        // list and one in a list that stays, and edits a live one.
        c.tasks.setTitle(gone, "Edited offline")
        val inDoomed = c.tasks.create(doomed, TaskDraft("Made offline in Doomed")).id
        val fresh = c.tasks.create(list, TaskDraft("Made offline")).id
        c.tasks.setTitle(stays, "Stays, edited offline")

        // The tablet is forgotten, and 91 days on, the tombstones are purged.
        assertEquals(ForgetDeviceResult.Forgotten(true), a.engine.forgetDevice(c.id))
        tick(server, a, b, c, millis = 91 * day)
        settle(a, b)
        assertFalse("task/$gone" in server.rowKeys())
        assertFalse("list/$doomed" in server.rowKeys())
        assertTrue(server.purgeSeq > 0)

        // The tablet comes back: its cursor is behind the purge, so it rebases.
        val r = c.sync()
        assertIs<SyncStatus.Idle>(r.status)
        assertTrue(r.purged >= 2, "the tablet should drop the purged rows: $r")
        assertNull(c.meta(MetaKeys.REBASE_PENDING))
        assertFalse(c.has("task", gone), "a purged task came back on the tablet")
        assertFalse(c.has("list", doomed))
        // Nothing of the purged task reached the Worker again.
        assertFalse("task/$gone" in server.rowKeys())
        // What it made offline survives; the task in the purged list moved to the Inbox.
        assertEquals(Seeds.INBOX_ID, c.f.task(inDoomed).list_id)
        assertEquals(list, c.f.task(fresh).list_id)
        assertEquals("Stays, edited offline", c.f.task(stays).title)

        settle(a, b, c)
        assertSynced(a, b, c)
        for (d in listOf(a, b, c)) {
            assertFalse(d.has("task", gone))
            assertEquals("Made offline in Doomed", d.f.task(inDoomed).title)
            d.assertIntegrity()
        }
    }

    @Test
    fun aSwitchBackFromSyncthingRebasedForAPurgeKeepsWhatItMadeThere() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Phone")
        val c = SyncDevice(server, "Mac", pageSize = 2)
        val list = a.lists.create("Errands").id
        val gone = a.tasks.create(list, TaskDraft("Deleted long ago")).id
        repeat(3) { a.tasks.create(list, TaskDraft("Filler $it")) }
        settle(a, c)
        a.tasks.delete(gone)
        settle(a, c)

        // The Mac switches to Syncthing (6.3), where it adds and edits; its log is
        // pruned as that transport pushes.
        val mac = com.backlog.LocalData(c.f.store)
        mac.selectSyncTransport(SyncTransportKind.SYNCTHING)
        val made = c.tasks.create(list, TaskDraft("Made over Syncthing")).id
        c.lists.rename(list, "Errands and more")
        val sync = c.f.db.queries.syncQueries
        sync.setPushedSeq(sync.maxChangeSeq().executeAsOne(), SyncthingTransport.ID)
        sync.pruneChangeLog()
        assertEquals(0, c.logSize())

        // Back to Cloudflare. A pull from 0 is always allowed, but this bootstrap
        // is cut short after its first page, before anything is pushed.
        mac.selectSyncTransport(SyncTransportKind.CLOUDFLARE)
        server.pullFaults.addAll(listOf(FakeWorker.Fault.Pass, FakeWorker.Fault.Disconnect))
        server.pushFaults.add(FakeWorker.Fault.Disconnect)
        assertIs<SyncStatus.Failed>(c.sync().status)
        val (pushed, cursor) = c.cursors()
        assertEquals(SyncEngine.FULL_PUSH, pushed)
        assertNotNull(cursor)

        // Meanwhile the Mac is forgotten and the old tombstone purged, so the
        // Mac's next pull is refused and it rebases while its full push is owed.
        a.engine.forgetDevice(c.id)
        tick(server, a, c, millis = 91 * day)
        settle(a)
        assertFalse("task/$gone" in server.rowKeys())
        val r = c.sync()
        assertIs<SyncStatus.Idle>(r.status, "$r")
        assertTrue(r.purged >= 1, "the purged tombstone should go: $r")
        assertTrue(c.has("task", made), "a task made over Syncthing was dropped")
        assertEquals("Errands and more", c.f.list(list).name)
        assertFalse(c.has("task", gone))
        assertTrue("task/$made" in server.rowKeys())
        assertFalse("task/$gone" in server.rowKeys())

        settle(a, c)
        assertSynced(a, c)
        assertEquals("Made over Syncthing", a.f.task(made).title)
        assertEquals("Errands and more", a.f.list(list).name)
    }

    @Test
    fun aRebaseCutShortStartsAgainFromZeroAndPushesNothingMeanwhile() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val c = SyncDevice(server, "Tablet", pageSize = 2)
        val list = a.lists.create("Errands").id
        val gone = a.tasks.create(list, TaskDraft("Old")).id
        repeat(3) { a.tasks.create(list, TaskDraft("Filler $it")) }
        settle(a, c)
        a.tasks.delete(gone)
        settle(a)
        c.tasks.setTitle(gone, "Edited offline")
        a.engine.forgetDevice(c.id)
        tick(server, a, c, millis = 91 * day)
        settle(a)
        assertFalse("task/$gone" in server.rowKeys())

        // The 409 and the bootstrap's first page get through, then the connection drops.
        val pushes = server.pushes().size
        server.pullFaults.addAll(listOf(FakeWorker.Fault.Pass, FakeWorker.Fault.Pass, FakeWorker.Fault.Disconnect))
        val cut = c.sync()
        assertEquals(SyncErrorKind.NETWORK, assertIs<SyncStatus.Failed>(cut.status).kind)
        assertEquals(pushes, server.pushes().size, "nothing may be pushed during a rebase")
        assertEquals("1", c.meta(MetaKeys.REBASE_PENDING))
        assertNull(c.cursors().second, "the cursor stays unsaved while rebasing")
        assertTrue(c.has("task", gone))

        // The next cycle starts again from 0 and finishes.
        val since = server.pulls().size
        val done = c.sync()
        assertIs<SyncStatus.Idle>(done.status, "$done")
        assertEquals(0L, server.pulls()[since].since)
        assertNull(c.meta(MetaKeys.REBASE_PENDING))
        assertFalse(c.has("task", gone))
        assertFalse("task/$gone" in server.rowKeys())
        settle(a, c)
        assertSynced(a, c)
    }

    @Test
    fun seedsAreNeverPutForward() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val waiting = StatusSeeds.ALL.single { it.key == "waiting" }.id
        a.f.statuses.delete(waiting)
        settle(a)
        tick(server, a, millis = 91 * day)
        assertEquals(0, a.engine.purgeTombstones())
        assertTrue("status/$waiting" in server.rowKeys())
        assertTrue(a.has("status", waiting))
    }

    @Test
    fun aTombstoneRestoredElsewhereIsKept() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val list = a.lists.create("Errands").id
        val t = a.tasks.create(list, TaskDraft("Back again")).id
        settle(a, b)
        a.tasks.delete(t)
        settle(a, b)
        tick(server, a, b, millis = 91 * day)
        // The phone restores it, and the Mac puts its stale tombstone forward
        // before pulling the restore.
        b.tasks.restore(t)
        settle(b)
        a.engine.forgetDevice(b.id)
        assertEquals(0, a.engine.purgeTombstones())
        assertTrue(a.has("task", t))
        assertNotNull(server.value("task", t, "deleted_at"))
        settle(a, b)
        assertSynced(a, b)
        assertNull(a.f.task(t).deleted_at)
    }

    @Test
    fun unpairingForgetsARebaseUnderWay() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        a.f.db.queries.localMetaQueries.upsert(MetaKeys.REBASE_PENDING, "1")
        val data = com.backlog.LocalData(a.f.store)
        data.resetCloudflareSync()
        assertNull(a.meta(MetaKeys.REBASE_PENDING))
    }
}
