package com.backlog.sync

import com.backlog.LocalData
import com.backlog.db.Seeds
import com.backlog.model.Priority
import com.backlog.repo.ReminderSpec
import com.backlog.repo.RepoFixture
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Sync with D18's encryption on: devices paired with a [SyncSecret], against the fake Worker. */
class EncryptedSyncTest {
    private val inbox = Seeds.INBOX_ID
    private val secret = SyncSecret.generate()

    /** The Worker knows only the derived token, as `wrangler secret put` gives it. */
    private val server = FakeWorker(token = secret.authToken)

    /** What the apps call (3.5, 4.5): the derived token on the wire, and values sealed with the data key. */
    @Test
    fun theAppsFactoryUsesTheDerivedTokenAndSealsValues() {
        val engine = LocalData(RepoFixture().store).cloudflareSync("https://backlog.test", secret, maxBackoffMillis = 60_000)
        assertEquals(secret.authToken, assertIs<CloudflareTransport>(engine.transport).authToken)
        val plain = Change("task", "r1", "title", "\"Buy milk\"", Hlc(1_796_457_052_000, 0, "devA"))
        val sealed = engine.codec.encode(plain)
        assertTrue(sealed.startsWith("e1."), sealed)
        assertEquals("\"Buy milk\"", secret.codec().decode(plain.copy(value = sealed)))
    }

    @Test
    fun theServerHoldsNoPlaintextAfterAScriptedSync() = runTest {
        val a = SyncDevice(server, "Mac", secret = secret)
        val b = SyncDevice(server, "Phone", pageSize = 4, pushBatch = 3, secret = secret)
        fun step() = tick(server, a, b)

        val errands = a.lists.create("Errands for Saturday").id; step()
        val milk = a.tasks.create(errands, TaskDraft("Buy oat milk", Priority.HIGH, LocalDate(2026, 12, 12), LocalTime(9, 30), ReminderSpec.BeforeDue(30))).id; step()
        val trip = b.tasks.create(inbox, TaskDraft("Plan the Lisbon trip", notesMd = "flights\nhotel near Alfama")).id; step()
        val plants = b.tasks.create(inbox, TaskDraft("Water the ficus", dueDate = LocalDate(2026, 12, 8), rrule = "FREQ=WEEKLY;BYDAY=TU")).id; step()
        settle(a, b)

        a.tasks.createSubtask(milk, "Check the expiry date"); step()
        a.lists.rename(errands, "Weekend errands"); step()
        a.tasks.setNotes(trip, "flights\nhotel near Alfama\ntram 28"); step()
        b.tasks.setNotes(trip, "flights\nhotel near Alfama\nPastéis de Belém"); step()
        b.tasks.complete(plants); step()
        b.tasks.setTitle(milk, "Buy oat milk 🥛"); step()
        settle(a, b)

        assertSynced(a, b)
        a.assertIntegrity()
        val notes = a.f.task(trip).notes_md!!
        assertTrue("tram 28" in notes && "Pastéis de Belém" in notes, notes)

        // Every stored value is an envelope that opens, for its own field, to
        // exactly the value the devices hold.
        val plain = a.f.engine.snapshot().associate { Triple(it.tbl, it.rowId, it.field) to it.value }
        val codec = secret.codec()
        assertTrue(server.state.size > 30, "only ${server.state.size} fields on the server")
        for ((key, row) in server.state) {
            val stored = row.change.value
            assertTrue(stored.startsWith("e1."), "$key is stored as ${stored.take(12)}…")
            assertEquals(plain[key], codec.decode(row.change), "$key")
        }
        // And no text the user typed shows anywhere on the server.
        val typed = plain.values.mapNotNull { (Json.parseToJsonElement(it) as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            .flatMap { it.split('\n') }
            .filter { it.length >= 6 }
            .toSet()
        assertTrue("Plan the Lisbon trip" in typed && "Pastéis de Belém" in typed, "$typed")
        val stored = server.state.values.joinToString("\n") { it.change.value }
        for (t in typed) assertFalse(t in stored, "\"$t\" is on the server")
        // What stays in plaintext is D18's list: the keys and the clocks.
        assertTrue(server.state.keys.any { it == Triple("task", milk, "title") })
    }

    @Test
    fun aDamagedValueIsASyncErrorAndNothingOnItsPageIsApplied() = runTest {
        val a = SyncDevice(server, "Mac", secret = secret)
        val b = SyncDevice(server, "Phone", secret = secret)
        val one = a.tasks.create(inbox, TaskDraft("One")).id
        val two = a.tasks.create(inbox, TaskDraft("Two")).id
        settle(a, b)
        tick(server, a, b)

        a.tasks.setTitle(one, "One, renamed")
        a.tasks.setTitle(two, "Two, renamed")
        a.sync()
        val key = Triple("task", one, "title")
        val good = server.state.getValue(key)
        val chars = good.change.value.toCharArray()
        chars[20] = if (chars[20] == 'A') 'B' else 'A'
        server.state[key] = good.copy(change = good.change.copy(value = chars.concatToString()))

        // Phone has an edit of its own to push.
        val mine = b.tasks.create(inbox, TaskDraft("From the phone")).id
        val before = b.dump()
        val cursor = b.cursors().second
        val report = b.sync()
        val failed = assertIs<SyncStatus.Failed>(report.status)
        assertEquals(SyncErrorKind.CODEC, failed.kind)
        assertTrue("task/$one/title" in failed.message, failed.message)
        // Nothing from the page went in: not the damaged value, nor the good one beside it.
        assertEquals("One", b.f.task(one).title)
        assertEquals("Two", b.f.task(two).title)
        assertEquals(cursor, b.cursors().second)
        assertEquals(before, b.dump())
        // The push still went out, sealed.
        assertEquals("\"From the phone\"", secret.codec().decode(server.value("task", mine, "title")!!))

        // A value moved from another field fails the same way.
        val moved = server.state.getValue(Triple("task", two, "title")).change.value
        server.state[key] = good.copy(change = good.change.copy(value = moved))
        assertEquals(SyncErrorKind.CODEC, assertIs<SyncStatus.Failed>(b.sync().status).kind)
        assertEquals("One", b.f.task(one).title)

        // The Mac's next pull returns its own changes, the damaged one too, so
        // it fails the same way; its push still goes out and replaces the
        // damaged value. Then every device catches up.
        tick(server, a, b)
        a.tasks.setTitle(one, "One, fixed")
        assertEquals(SyncErrorKind.CODEC, assertIs<SyncStatus.Failed>(a.sync().status).kind)
        assertEquals("\"One, fixed\"", secret.codec().decode(server.state.getValue(key).change))
        settle(a, b)
        assertSynced(a, b)
        assertEquals("One, fixed", b.f.task(one).title)
        assertEquals("Two, renamed", b.f.task(two).title)
    }

    /**
     * D18 refined in 3.3: the server keeps an old sealed title and sends it
     * again under a stamp newer than the rename, to undo it. It doesn't open,
     * so neither device takes it, the one that renamed included.
     */
    @Test
    fun theServerCantPutBackAnOldValueUnderANewerStamp() = runTest {
        val a = SyncDevice(server, "Mac", secret = secret)
        val b = SyncDevice(server, "Phone", secret = secret)
        val t = a.tasks.create(inbox, TaskDraft("Buy milk")).id
        settle(a, b)
        val key = Triple("task", t, "title")
        val old = server.state.getValue(key).change

        tick(server, a, b)
        a.tasks.setTitle(t, "Buy oat milk")
        a.sync()
        val renamed = server.state.getValue(key)
        val forged = old.copy(hlc = Hlc(renamed.change.hlc.wallMillis + 60_000, 0, renamed.change.hlc.deviceId))
        assertTrue(forged.hlc > renamed.change.hlc)
        server.state[key] = renamed.copy(change = forged)

        val phoneBefore = b.dump()
        assertEquals(SyncErrorKind.CODEC, assertIs<SyncStatus.Failed>(b.sync().status).kind)
        assertEquals(phoneBefore, b.dump())
        // The Mac's next pull returns the row too: its rename stands.
        assertEquals(SyncErrorKind.CODEC, assertIs<SyncStatus.Failed>(a.sync().status).kind)
        assertEquals("Buy oat milk", a.f.task(t).title)
    }

    /** A clock-skew re-stamp (D17) gives a change new stamps, so it's sealed again under them. */
    @Test
    fun aReStampedChangeIsSealedUnderItsNewStamp() = runTest {
        val fast = SyncDevice(server, "Mac", clockAhead = 10 * 60_000L, secret = secret)
        val b = SyncDevice(server, "Phone", secret = secret)
        val t = fast.tasks.create(inbox, TaskDraft("Stamped ahead")).id
        val first = fast.sync()
        assertIs<SyncStatus.Idle>(first.status)
        assertTrue(first.restamped > 0, "nothing was re-stamped")
        settle(fast, b)
        assertSynced(fast, b)
        assertEquals("Stamped ahead", b.f.task(t).title)
    }

    @Test
    fun aDeviceWithAnotherSecretIsRefusedAndWritesNothing() = runTest {
        val a = SyncDevice(server, "Mac", secret = secret)
        a.tasks.create(inbox, TaskDraft("Mine"))
        settle(a)
        val stored = server.state.toMap()

        val stranger = SyncDevice(server, "Stranger", secret = SyncSecret.generate())
        stranger.tasks.create(inbox, TaskDraft("Not yours"))
        val failed = assertIs<SyncStatus.Failed>(stranger.sync().status)
        assertEquals(SyncErrorKind.UNAUTHORIZED, failed.kind)
        assertEquals(stored, server.state.toMap())
        assertNotEquals(0, stranger.logSize())
    }

    @Test
    fun aPlaintextValueOnTheServerIsRefused() = runTest {
        // Say a device without encryption had pushed: its values are never applied.
        val legacy = SyncDevice(server, "Old build")
        val t = legacy.tasks.create(inbox, TaskDraft("Pushed in the clear")).id
        settle(legacy)
        assertEquals("\"Pushed in the clear\"", server.value("task", t, "title")!!.value)

        val b = SyncDevice(server, "Phone", secret = secret)
        val failed = assertIs<SyncStatus.Failed>(b.sync().status)
        assertEquals(SyncErrorKind.CODEC, failed.kind)
        assertTrue("isn't sealed" in failed.message, failed.message)
        assertTrue(b.f.engine.snapshot().none { it.rowId == t })
        assertEquals(null, b.cursors().second)
    }
}
