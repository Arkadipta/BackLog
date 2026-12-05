package com.backlog.sync

import com.backlog.db.MetaKeys
import com.backlog.db.Seeds
import com.backlog.repo.IndentResult
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncEngineTest {
    private val inbox = Seeds.INBOX_ID

    // Basics ------------------------------------------------------------------

    @Test
    fun aFirstSyncPushesEverythingAndASecondDeviceBootstraps() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val list = a.lists.create("Errands").id
        val t = a.tasks.create(list, TaskDraft("Buy milk", notesMd = "2 litres")).id

        val first = a.sync()
        assertIs<SyncStatus.Idle>(first.status)
        assertEquals(first.pushed, first.accepted)
        assertEquals("\"Buy milk\"", server.value("task", t, "title")?.value)
        // Seeds stay home (D5): the Inbox's zero stamps aren't pushed.
        assertNull(server.value("list", inbox, "name"))
        // One transport, all pushed: the log is pruned (D12).
        assertEquals(0, a.logSize())

        val b = SyncDevice(server, "Phone")
        val second = b.sync()
        assertEquals(first.accepted, second.pulled)
        assertEquals(second.pulled, second.applied)
        // The bootstrap's full push sends back what it pulled; all of it is stale.
        assertEquals(0, second.accepted)
        assertEquals("Buy milk", b.f.task(t).title)
        assertSynced(a, b)

        // The Mac's next pull returns its own changes, as the Worker does; they're ignored.
        val echo = a.sync()
        assertEquals(first.accepted, echo.pulled)
        assertEquals(0, echo.applied)
        // Nothing new: a cycle moves nothing.
        val idle = a.sync()
        assertEquals(listOf(0, 0, 0), listOf(idle.pulled, idle.pushed, idle.accepted))
        // The device id and name go with every request (D16).
        assertTrue(server.requests.all { it.device == a.id || it.device == b.id })
        assertEquals(setOf("Mac", "Phone"), server.requests.map { it.deviceName }.toSet())
    }

    @Test
    fun theLastSuccessIsKeptAndShownAtStart() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        assertEquals(SyncStatus.Idle(null), a.engine.status.value)
        val at = a.clock.nowMillis()
        a.sync()
        assertEquals(SyncStatus.Idle(at), a.engine.status.value)
        // A new engine over the same database starts from the stored time.
        assertEquals(SyncStatus.Idle(at), SyncEngine(a.f.store, a.transport).status.value)
    }

    // Page boundaries ------------------------------------------------------------

    @Test
    fun pullsPageByPageAndSendsOnlyCursorsItHasApplied() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        repeat(3) { a.tasks.create(inbox, TaskDraft("Task $it")) }
        a.sync()
        val fields = server.state.size

        val b = SyncDevice(server, "Phone", pageSize = 3)
        val r = b.sync()
        assertEquals(fields, r.pulled)
        val sinces = server.pulls().filter { it.device == b.id }.map { it.since }
        // 0, 3, 6, … one page at a time, each from the last one applied.
        assertEquals((0 until (fields + 2) / 3).map { it * 3L }, sinces)
        assertTrue(server.pulls().filter { it.device == b.id }.all { it.limit == 3 })
        assertEquals(server.maxSeq.toString(), b.cursors().second)
        assertSynced(a, b)
    }

    @Test
    fun anExactlyFullLastPageEndsThePull() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        a.tasks.create(inbox, TaskDraft("One"))
        a.sync()
        val fields = server.state.size
        val b = SyncDevice(server, "Phone", pageSize = fields)
        b.sync()
        // One full page, `more: false`, and no empty page after it.
        assertEquals(listOf(0L), server.pulls().filter { it.device == b.id }.map { it.since })
    }

    @Test
    fun anInterruptedPullResumesFromTheLastAppliedPage() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        repeat(4) { a.tasks.create(inbox, TaskDraft("Task $it")) }
        a.sync()
        assertTrue(server.state.size > 12)

        // Pages 1 and 2 arrive, then the connection drops.
        val b = SyncDevice(server, "Phone", pageSize = 4)
        val cut = b.syncWithFaultAfter(server, pages = 2)
        assertEquals(SyncErrorKind.NETWORK, assertIs<SyncStatus.Failed>(cut.status).kind)
        assertEquals(8, cut.applied)
        assertEquals("8", b.cursors().second)

        val resumed = b.sync()
        assertIs<SyncStatus.Idle>(resumed.status)
        assertEquals(server.state.size - 8, resumed.pulled)
        assertEquals(listOf(0L, 4L, 8L, 8L), server.pulls().filter { it.device == b.id }.take(4).map { it.since })
        assertSynced(a, b)
    }

    @Test
    fun repairsRunOnceAfterTheLastPageEvenIfTheCycleIsCutShort() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone", pageSize = 1)
        val list = a.lists.create("Trip").id
        settle(a, b)

        // Offline: the Mac deletes the list while the phone adds a task to it.
        a.lists.delete(list)
        val t = b.tasks.create(list, TaskDraft("Passport")).id
        a.sync()
        b.sync()
        assertEquals(inbox, server.value("task", t, "list_id")?.let { FieldValue.fromJsonOrNull(it.value) }?.let { (it as FieldValue.Text).value })
        settle(a, b)
        a.assertIntegrity()
        b.assertIntegrity()
        assertSynced(a, b)

        // Again, but the phone's cycle is cut between the page with the deletion
        // and the end of the pull. Page order on the server: the Mac's deletion,
        // then the phone's own new task (pushed while its pull failed).
        val list2 = a.lists.create("Trip 2").id
        settle(a, b)
        a.lists.delete(list2)
        a.sync()
        val t2 = b.tasks.create(list2, TaskDraft("Tickets")).id
        server.pullFaults += FakeWorker.overloaded
        b.sync()
        assertEquals("\"$list2\"", server.value("task", t2, "list_id")?.value)

        val cut = b.syncWithFaultAfter(server, pages = 1)
        assertIs<SyncStatus.Failed>(cut.status)
        assertEquals(1, cut.applied)
        assertEquals("1", b.meta(MetaKeys.REPAIR_PENDING))
        assertEquals(list2, b.f.task(t2).list_id)

        // The rest of the pull is the phone's own echo, so nothing new applies;
        // the repair it owes still runs.
        val next = b.sync()
        assertIs<SyncStatus.Idle>(next.status)
        assertEquals(0, next.applied)
        assertNull(b.meta(MetaKeys.REPAIR_PENDING))
        assertEquals(inbox, b.f.task(t2).list_id)
        settle(a, b)
        a.assertIntegrity()
        b.assertIntegrity()
        assertSynced(a, b)
    }

    // One side fails ------------------------------------------------------------

    @Test
    fun aPushStillGoesOutWhileThePullFails() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val t = a.tasks.create(inbox, TaskDraft("Draft")).id
        settle(a, b)

        b.tasks.setTitle(t, "From the phone")
        a.tasks.setNotes(t, "From the Mac")
        a.sync()
        server.pullFaults += FakeWorker.overloaded
        val r = b.sync()
        val status = assertIs<SyncStatus.Failed>(r.status)
        assertEquals(SyncErrorKind.SERVER, status.kind)
        // The push went out anyway; the pull's cursor stayed put.
        assertEquals("\"From the phone\"", server.value("task", t, "title")?.value)
        assertEquals(1, r.accepted)
        assertEquals(0, r.applied)
        assertNull(b.f.task(t).notes_md)
        assertTrue(b.pending().isEmpty())

        settle(a, b)
        assertEquals("From the phone", a.f.task(t).title)
        assertEquals("From the Mac", b.f.task(t).notes_md)
        assertSynced(a, b)
    }

    @Test
    fun aPullIsKeptWhileThePushFails() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val t = a.tasks.create(inbox, TaskDraft("Draft")).id
        settle(a, b)

        a.tasks.setTitle(t, "From the Mac")
        a.sync()
        b.tasks.setNotes(t, "From the phone")
        val pushedBefore = b.cursors().first
        server.pushFaults += FakeWorker.internal
        val r = b.sync()
        assertEquals(SyncErrorKind.SERVER, assertIs<SyncStatus.Failed>(r.status).kind)
        // Pulled and applied, cursor saved; the outbox is still there.
        assertEquals("From the Mac", b.f.task(t).title)
        assertEquals(server.maxSeq.toString(), b.cursors().second)
        assertEquals(pushedBefore, b.cursors().first)
        assertEquals(listOf("notes_md"), b.pending().map { it.field })
        assertTrue(b.logSize() > 0, "nothing may be pruned before it's pushed")

        val again = b.sync()
        assertIs<SyncStatus.Idle>(again.status)
        assertEquals(1, again.accepted)
        settle(a, b)
        assertSynced(a, b)
    }

    @Test
    fun aFailedSecondBatchSendsTheWholeOutboxAgain() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac", pushBatch = 2)
        a.sync()
        val t = a.tasks.create(inbox, TaskDraft("Several fields", notesMd = "n")).id
        val n = a.pending().size
        assertTrue(n > 4)
        val r = a.syncFailingPush(server, afterBatches = 1)
        assertIs<SyncStatus.Failed>(r.status)
        assertEquals(2, r.accepted)
        assertEquals(n, a.pending().size, "pushed_seq must not move until every batch is in")

        val pushesBefore = server.pushes().size
        val again = a.sync()
        assertEquals(n, again.pushed)
        // The first batch is already there: stale, and harmless.
        assertEquals(n - 2, again.accepted)
        assertEquals((n + 1) / 2, server.pushes().size - pushesBefore)
        assertEquals("\"n\"", server.value("task", t, "notes_md")?.value)
        assertTrue(a.pending().isEmpty())
    }

    // Coalescing ------------------------------------------------------------

    @Test
    fun coalescingKeepsTheEarliestBaseAcrossBatchesAndRetries() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac", pushBatch = 1)
        val b = SyncDevice(server, "Phone")
        val t = a.tasks.create(inbox, TaskDraft("Note")).id
        a.tasks.setNotes(t, "v1")
        settle(a, b)
        val seen = a.f.engine.dump(withClocks = true).lineSequence().first { it.contains(t) }
        val v1Stamp = Regex("notes_md=\"v1\"@(\\S+)").find(seen)!!.groupValues[1]

        // Three edits to the notes and two to the title between syncs.
        a.tasks.setNotes(t, "v2"); tick(server, a, b)
        a.tasks.setTitle(t, "Note 2"); tick(server, a, b)
        a.tasks.setNotes(t, "v3"); tick(server, a, b)
        a.tasks.setTitle(t, "Note 3"); tick(server, a, b)
        a.tasks.setNotes(t, "v4")
        assertEquals(2, a.pending().size)

        // One change per batch; the second push fails, so everything goes again.
        val cut = a.syncFailingPush(server, afterBatches = 1)
        assertIs<SyncStatus.Failed>(cut.status)
        a.sync()
        val notes = server.value("task", t, "notes_md")!!
        assertEquals("\"v4\"", notes.value)
        assertEquals(v1Stamp, notes.baseHlc?.encode(), "the run's base is the stamp before its first edit")
        assertEquals("\"Note 3\"", server.value("task", t, "title")?.value)

        // The phone saw v1, so it takes v4 without a conflict block.
        b.sync()
        assertEquals("v4", b.f.task(t).notes_md)
        assertSynced(a, b)
    }

    // Clock skew ------------------------------------------------------------

    @Test
    fun aFastClockIsReStampedAndPushedAgain() = runTest {
        val server = FakeWorker()
        val tenMinutes = 10 * 60_000L
        val a = SyncDevice(server, "Mac", clockAhead = tenMinutes)
        val b = SyncDevice(server, "Phone")
        val t = b.tasks.create(inbox, TaskDraft("Shared", notesMd = "base")).id
        settle(b, a)
        assertEquals(tenMinutes, a.f.engine.clockOffsetMillis, "the pull's server_time sets the offset")

        // An edit stamped before the offset was known: reset the clock to stamp one ahead.
        a.f.engine.hlc.reset(Hlc(a.clock.nowMillis(), 0, a.id))
        a.tasks.setTitle(t, "From the fast Mac")
        a.tasks.setNotes(t, "edited on the fast Mac")
        val r = a.sync()
        assertIs<SyncStatus.Idle>(r.status)
        assertEquals(2, r.restamped)
        assertEquals(2, r.accepted)
        val title = server.value("task", t, "title")!!
        assertTrue(title.hlc.wallMillis - server.clock.nowMillis() <= CloudflareTransport.MAX_SKEW_MS)
        assertEquals(a.id, title.hlc.deviceId)
        assertEquals(2, server.pushes().takeLast(2).count { it.device == a.id })
        // The notes keep the base the edit was made on, so the phone sees no conflict.
        val notesBase = b.dump().lineSequence().first { it.contains(t) }.let { Regex("notes_md=\"base\"@(\\S+)").find(it)!!.groupValues[1] }
        assertEquals(notesBase, server.value("task", t, "notes_md")?.baseHlc?.encode())

        b.sync()
        assertEquals("From the fast Mac", b.f.task(t).title)
        assertEquals("edited on the fast Mac", b.f.task(t).notes_md)

        // Later edits use the corrected clock: no more re-stamping.
        tick(server, a, b, millis = 60_000)
        a.tasks.setTitle(t, "Later")
        val later = a.sync()
        assertEquals(0, later.restamped)
        assertEquals(1, later.accepted)
        // And the phone's later edit still wins over the Mac's.
        tick(server, a, b, millis = 1_000)
        b.tasks.setTitle(t, "Phone wins")
        settle(a, b)
        assertEquals("Phone wins", a.f.task(t).title)
        assertSynced(a, b)
    }

    @Test
    fun aReStampedEditStillBeatsAPeerWhoseClockIsSlightlyAhead() = runTest {
        val server = FakeWorker()
        // The phone runs 4 minutes fast, which the Worker allows; the Mac 10.
        val a = SyncDevice(server, "Mac", clockAhead = 10 * 60_000L)
        val b = SyncDevice(server, "Phone", clockAhead = 4 * 60_000L)
        val t = b.tasks.create(inbox, TaskDraft("Shared")).id
        settle(b, a)

        tick(server, a, b, millis = 5_000)
        b.tasks.setTitle(t, "Phone, earlier")
        b.sync()
        // A few seconds later the Mac edits too, with a stamp from before it knew its offset.
        tick(server, a, b, millis = 5_000)
        a.f.engine.hlc.reset(Hlc(a.clock.nowMillis(), 0, a.id))
        a.tasks.setTitle(t, "Mac, later")
        val r = a.sync()
        assertEquals(1, r.restamped)
        // The re-stamped edit is the newer one, so it must still win.
        assertEquals("\"Mac, later\"", server.value("task", t, "title")?.value)
        settle(a, b)
        assertEquals("Mac, later", b.f.task(t).title)
        assertSynced(a, b)
    }

    @Test
    fun anImportedChangeIsReStampedUnderThisDevicesId() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        a.sync()
        // A backup from another device whose clock was an hour fast (D20 logs it).
        val future = Hlc(server.clock.nowMillis() + 3_600_000, 0, "otherdevice")
        val t = "0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b"
        a.f.engine.applyRemote(
            newTask(t, "Imported").mapIndexed { i, e -> Change(e.tbl, e.rowId, e.field, e.value.toJson(), future.copy(counter = i)) },
            relay = true,
        )
        val r = a.sync()
        assertIs<SyncStatus.Idle>(r.status)
        assertEquals(4, r.restamped)
        val title = server.value("task", t, "title")!!
        assertEquals(a.id, title.hlc.deviceId)
        assertEquals("\"Imported\"", title.value)
    }

    @Test
    fun aClockSoFarOffThatReStampingFailsIsReported() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        a.sync()
        a.tasks.create(inbox, TaskDraft("x"))
        val n = a.pending().size
        // Every push is refused, whatever its stamps, so re-stamping finds nothing to fix.
        server.pushFaults += List(2) { skewAll(n, server.clock.nowMillis()) }
        val pushesBefore = server.pushes().size
        val r = a.sync()
        val status = assertIs<SyncStatus.Failed>(r.status)
        assertEquals(SyncErrorKind.CLOCK_SKEW, status.kind)
        // Pushed, refused, pushed once more, refused: then it stops, and keeps the outbox.
        assertEquals(2, server.pushes().size - pushesBefore)
        assertEquals(n, a.pending().size)
    }

    // The daily limit ------------------------------------------------------------

    @Test
    fun theDailyLimitPausesEverythingUntilMidnightUtc() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        a.sync()
        a.tasks.create(inbox, TaskDraft("Waits"))
        server.pullFaults += FakeWorker.dailyLimit(server.clock.nowMillis())
        val before = server.requests.size
        val r = a.sync()
        val status = assertIs<SyncStatus.Failed>(r.status)
        assertEquals(SyncErrorKind.RATE_LIMITED, status.kind)
        val midnight = CloudflareTransport.nextUtcMidnight(server.clock.nowMillis())
        assertEquals(midnight, status.retryAt)
        // The push isn't tried: it would only hit the same limit.
        assertEquals(before + 1, server.requests.size)

        // Neither an ordinary nor a forced sync sends anything before midnight.
        tick(server, a, millis = midnight - server.clock.nowMillis() - 1)
        assertFalse(a.sync(force = false).ran)
        assertFalse(a.sync(force = true).ran)
        assertEquals(before + 1, server.requests.size)
        assertEquals(status, a.engine.status.value)

        tick(server, a, millis = 1)
        val after = a.sync(force = false)
        assertTrue(after.ran)
        assertIs<SyncStatus.Idle>(after.status)
        assertTrue(after.accepted > 0)
    }

    @Test
    fun theDailyLimitOnPushAlsoPauses() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        a.tasks.create(inbox, TaskDraft("Waits"))
        server.pushFaults += FakeWorker.dailyLimit(server.clock.nowMillis())
        val status = assertIs<SyncStatus.Failed>(a.sync().status)
        assertEquals(SyncErrorKind.RATE_LIMITED, status.kind)
        assertTrue(a.pending().isNotEmpty())
    }

    // Backoff ------------------------------------------------------------

    @Test
    fun networkErrorsBackOffExponentiallyWithJitterUpToTheInterval() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        server.down = FakeWorker.Fault.Disconnect
        val waits = mutableListOf<Long>()
        repeat(9) {
            val r = a.sync(force = false)
            assertTrue(r.ran)
            val status = assertIs<SyncStatus.Failed>(r.status)
            assertEquals(SyncErrorKind.NETWORK, status.kind)
            val wait = status.retryAt!! - a.clock.nowMillis()
            waits += wait
            // Before the retry time, an ordinary sync sends nothing.
            val sent = server.requests.size
            tick(server, a, millis = wait - 1)
            assertFalse(a.sync(force = false).ran)
            assertEquals(sent, server.requests.size)
            tick(server, a, millis = 1)
        }
        val caps = listOf(5_000L, 10_000, 20_000, 40_000, 80_000, 160_000, 300_000, 300_000, 300_000)
        for ((wait, cap) in waits.zip(caps)) assertTrue(wait in cap / 2..cap, "wait $wait outside ${cap / 2}..$cap")

        // A forced sync goes at once; success resets the backoff.
        server.down = null
        assertIs<SyncStatus.Idle>(a.sync(force = true).status)
        server.down = FakeWorker.Fault.Disconnect
        val first = assertIs<SyncStatus.Failed>(a.sync().status)
        assertTrue(first.retryAt!! - a.clock.nowMillis() <= 5_000)
    }

    @Test
    fun aRefusedTokenStopsUntilForced() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val wrong = SyncEngine(a.f.store, CloudflareTransport("https://backlog.test", "wrong", a.id, client = server.client()))
        val r = wrong.sync()
        val status = assertIs<SyncStatus.Failed>(r.status)
        assertEquals(SyncErrorKind.UNAUTHORIZED, status.kind)
        assertNull(status.retryAt)
        // Push isn't tried with a refused token.
        assertTrue(server.pushes().isEmpty())
        val sent = server.requests.size
        tick(server, a, millis = 3_600_000)
        assertFalse(wrong.sync().ran)
        assertEquals(sent, server.requests.size)
        assertTrue(wrong.sync(force = true).ran)
    }

    // The server's database replaced ------------------------------------------------------------

    @Test
    fun aReplacedServerDatabaseIsRebuiltFromTheDevices() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val b = SyncDevice(server, "Phone")
        val fromA = a.tasks.create(inbox, TaskDraft("From the Mac")).id
        val fromB = b.tasks.create(inbox, TaskDraft("From the phone")).id
        settle(a, b)
        // A replaced value takes a new seq, so the old database's seq ends above its row count.
        a.tasks.setTitle(fromA, "From the Mac, v2")
        settle(a, b)
        val fields = server.state.size
        assertTrue(server.maxSeq > fields)

        server.recreate()
        val added = a.tasks.create(inbox, TaskDraft("New on the Mac")).id
        // Each device's cursor is above the new database's max_seq: 409, then a
        // bootstrap from 0 and a push of every field it has, the other's included.
        val rb = b.sync()
        assertIs<SyncStatus.Idle>(rb.status)
        assertEquals(fields, server.state.size)
        assertEquals("\"From the Mac, v2\"", server.value("task", fromA, "title")?.value)
        val ra = a.sync()
        assertIs<SyncStatus.Idle>(ra.status)
        for (d in listOf(a, b)) {
            val sinces = server.pulls().filter { it.device == d.id }.map { it.since }
            val restart = sinces.lastIndexOf(0L)
            // The refused pull (an old cursor), then the bootstrap from 0.
            assertTrue(restart > 0 && sinces[restart - 1]!! > 0, "$d: $sinces")
        }
        assertEquals("\"From the phone\"", server.value("task", fromB, "title")?.value)
        settle(a, b)
        assertEquals("New on the Mac", b.f.task(added).title)
        assertSynced(a, b)
    }

    // One cycle at a time ------------------------------------------------------------

    @Test
    fun callsDuringACycleShareOneMoreCycle() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac")
        val gate = CompletableDeferred<Unit>()
        val held = SyncEngine(a.f.store, Held(a.transport, gate))
        val first = async { held.sync() }
        testScheduler.runCurrent()
        val more = List(3) { async { held.sync() } }
        testScheduler.runCurrent()
        gate.complete(Unit)
        first.await()
        val reports = more.awaitAll()
        // The three waiting calls were served by one cycle between them.
        assertEquals(2, server.pulls().size)
        assertTrue(reports.all { it === reports[0] })
    }

    // Convergence ------------------------------------------------------------

    @Test
    fun twoEnginesConvergeOnAScriptedEditSequence() = runTest {
        val server = FakeWorker()
        val a = SyncDevice(server, "Mac", pageSize = 7, pushBatch = 5)
        val b = SyncDevice(server, "Phone", pageSize = 4, pushBatch = 3)
        fun step() = tick(server, a, b)

        val work = a.lists.create("Work").id; step()
        val home = b.lists.create("Home").id; step()
        val report = a.tasks.create(work, TaskDraft("Write report", dueDate = LocalDate(2026, 12, 7))).id; step()
        val plants = b.tasks.create(home, TaskDraft("Water plants", rrule = "FREQ=DAILY", dueDate = LocalDate(2026, 12, 5))).id; step()
        val shared = a.tasks.create(inbox, TaskDraft("Plan trip", notesMd = "flights\nhotel")).id; step()
        settle(a, b)

        // Offline on both sides.
        a.tasks.setTitle(report, "Write the Q4 report"); step()
        b.tasks.complete(report); step()
        a.tasks.setNotes(shared, "flights\nhotel\ncar"); step()
        b.tasks.setNotes(shared, "flights\nhotel\ntrain"); step()
        val sub = b.tasks.createSubtask(plants, "Fertilise").id; step()
        val next = assertNotNull(b.tasks.complete(plants).nextInstanceId); step()
        a.lists.delete(home); step()
        val first = a.tasks.create(work, TaskDraft("First")).id; step()
        val second = a.tasks.create(work, TaskDraft("Second")).id; step()
        assertIs<IndentResult.Indented>(a.tasks.indent(second)); step()
        a.sync(); step()
        b.sync(); step()
        b.tasks.setTitle(first, "First, renamed"); step()
        b.sync(); step()
        a.tasks.delete(second); step()
        b.tasks.setTitle(second, "Second, edited"); step()
        settle(a, b)

        assertSynced(a, b)
        a.assertIntegrity()
        b.assertIntegrity()
        val t = a.f.task(report)
        assertEquals("Write the Q4 report", t.title)
        assertNotNull(t.completed_at)
        val notes = a.f.task(shared).notes_md!!
        assertTrue("car" in notes && "train" in notes && "--- conflicting edit from" in notes, notes)
        // The list's delete took the tasks it knew; the next instance, made
        // offline on the phone, went to the Inbox with its copied sub-task.
        assertNotNull(a.f.task(plants).deleted_at)
        assertNotNull(a.f.task(sub).deleted_at)
        assertNull(a.f.task(next).deleted_at)
        assertEquals(inbox, a.f.task(next).list_id)
        val copies = a.f.subtasks(next)
        assertEquals(1, copies.size)
        assertEquals(inbox, a.f.task(copies.single()).list_id)
        assertNotNull(a.f.task(second).deleted_at)
        assertEquals("Second, edited", a.f.task(second).title)
        assertEquals(0, a.logSize())
        assertEquals(0, b.logSize())
    }

    // Helpers ------------------------------------------------------------

    /** Every change in a push of [n] refused for skew. */
    private fun skewAll(n: Int, now: Long) = FakeWorker.Fault.Status(
        200,
        """{"results":[${List(n) { "\"clock_skew\"" }.joinToString(",")}],"max_seq":0,"server_time":$now}""",
    )

    /** Holds the first pull until [gate] opens. */
    private class Held(private val inner: SyncTransport, private val gate: CompletableDeferred<Unit>) : SyncTransport by inner {
        override suspend fun pull(cursor: String?): PullPage {
            gate.await()
            return inner.pull(cursor)
        }
    }
}

/** Syncs, letting [pages] pulls through and then dropping the connection. */
internal suspend fun SyncDevice.syncWithFaultAfter(server: FakeWorker, pages: Int): SyncReport {
    val seen = server.pulls().size
    val t = object : SyncTransport by transport {
        override suspend fun pull(cursor: String?): PullPage {
            if (server.pulls().size - seen >= pages) server.pullFaults.addFirst(FakeWorker.Fault.Disconnect)
            return transport.pull(cursor)
        }
    }
    return SyncEngine(f.store, t).sync(force = true)
}

/** Syncs, letting [afterBatches] pushes through and failing the next. */
internal suspend fun SyncDevice.syncFailingPush(server: FakeWorker, afterBatches: Int): SyncReport {
    val seen = server.pushes().size
    val t = object : SyncTransport by transport {
        override suspend fun push(batch: List<Change>): PushResponse {
            if (server.pushes().size - seen >= afterBatches) server.pushFaults.addFirst(FakeWorker.internal)
            return transport.push(batch)
        }
    }
    return SyncEngine(f.store, t).sync(force = true)
}
