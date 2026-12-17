package com.backlog.sync

import com.backlog.db.Seeds
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import kotlin.io.path.createTempDirectory
import kotlin.io.path.readText
import kotlin.io.path.walk
import kotlin.io.path.isRegularFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Two or three devices syncing through Syncthing folders on disk (6.2, D28). */
class SyncthingSyncTest {
    private val day = 86_400_000L
    private val temp: Path = createTempDirectory("backlog-syncthing")

    @AfterTest
    fun cleanUp() {
        temp.toFile().deleteRecursively()
    }

    /** Both devices on one folder: what Syncthing would show once it's caught up. */
    private fun shared(name: String, secret: SyncSecret = FolderDevice.SECRET, pageSize: Int = SyncthingTransport.MAX_BATCH) =
        FolderDevice(name, DirectoryFileStore(temp.resolve("shared")), secret, pageSize)

    /** A device with its own copy of the folder, which [FakeSyncthing] fills. */
    private fun own(name: String, pageSize: Int = SyncthingTransport.MAX_BATCH, maxFileBytes: Long = SyncthingTransport.MAX_FILE_BYTES) =
        FolderDevice(name, DirectoryFileStore(temp.resolve(name)), pageSize = pageSize, maxFileBytes = maxFileBytes)

    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    private fun folderText(): String =
        temp.walk().filter { it.isRegularFile() }.joinToString("\n") { it.readText() }

    // Converging ---------------------------------------------------------------------

    @Test
    fun twoDevicesSharingAFolderConvergeAndTheFolderHoldsNoPlaintext() = runTest {
        val a = shared("Mac")
        val b = shared("Phone")
        val list = a.lists.create("Errands").id
        val milk = a.tasks.create(list, TaskDraft("Buy milk")).id
        a.tasks.setNotes(milk, "semi-skimmed")
        val bank = b.tasks.create(Seeds.INBOX_ID, TaskDraft("Call bank")).id
        a.syncOk()
        b.syncOk()
        a.syncOk()
        assertSynced(a, b)
        assertEquals("Call bank", a.title(bank))

        // Renaming on one while completing on the other keeps both (spec, Sync).
        tick(a, b, millis = 60_000)
        a.tasks.setTitle(milk, "Buy oat milk")
        b.tasks.complete(milk)
        a.syncOk()
        b.syncOk()
        a.syncOk()
        assertSynced(a, b)
        assertEquals("Buy oat milk", b.title(milk))
        assertNotNull(a.f.task(milk).completed_at)

        // Each device wrote only its own folder, and every value is sealed (D18).
        assertEquals(listOf("2025-11-21-1.ndjson"), a.ownFiles())
        assertEquals(listOf("2025-11-21-1.ndjson"), b.ownFiles())
        val text = folderText()
        for (secret in listOf("Errands", "Buy milk", "semi-skimmed", "Call bank", "Buy oat milk")) assertFalse(secret in text, secret)
        val values = text.lines().filter { it.isNotEmpty() }.map { SyncthingTransport.json.decodeFromString(WireChange.serializer(), it).value }
        assertTrue(values.isNotEmpty() && values.all { it.startsWith(SealedValueCodec.PREFIX) })
    }

    @Test
    fun notesEditedOnBothKeepBothTexts() = runTest {
        val a = shared("Mac")
        val b = shared("Phone")
        val task = a.tasks.create(Seeds.INBOX_ID, TaskDraft("Trip")).id
        a.syncOk()
        b.syncOk()
        tick(a, b, millis = 1_000)
        a.tasks.setNotes(task, "passport")
        tick(a, b, millis = 1_000)
        b.tasks.setNotes(task, "tickets")
        a.syncOk()
        b.syncOk()
        // a loses, so it writes the merge (D13), which b then reads.
        a.syncOk()
        b.syncOk()
        assertSynced(a, b)
        val notes = a.f.task(task).notes_md.orEmpty()
        assertTrue("passport" in notes && "tickets" in notes && "conflicting edit from Mac" in notes, notes)
    }

    @Test
    fun manyChangesArriveOverSeveralPages() = runTest {
        val a = shared("Mac")
        val b = shared("Phone", pageSize = 7)
        val list = a.lists.create("Errands").id
        repeat(30) { a.tasks.create(list, TaskDraft("Task $it")) }
        a.syncOk()
        val r = b.syncOk()
        assertTrue(r.pulled >= 30 * 4, "pulled ${r.pulled}")
        assertSynced(a, b)
    }

    // Delayed and half-written files -------------------------------------------------

    @Test
    fun aFileThatArrivesLateIsStillReadInFull() = runTest {
        val a = own("Mac")
        val b = own("Phone")
        val first = a.tasks.create(Seeds.INBOX_ID, TaskDraft("Monday")).id
        a.syncOk()
        tick(a, b, millis = day)
        val second = a.tasks.create(Seeds.INBOX_ID, TaskDraft("Tuesday")).id
        a.syncOk()
        val (monday, tuesday) = a.ownFiles().also { assertEquals(listOf("2025-11-21-1.ndjson", "2025-11-22-1.ndjson"), it) }

        // Tuesday's file comes first.
        FakeSyncthing.deliver(a, b, hold = setOf(monday))
        b.syncOk()
        assertEquals("Tuesday", b.title(second))
        assertNull(b.title(first))

        // Monday's file comes later, though b has read past it.
        FakeSyncthing.deliver(a, b)
        b.syncOk()
        assertEquals("Monday", b.title(first))
        assertSynced(a, b)
        assertEquals(setOf(monday, tuesday), b.pullCursor!!.let { PullCursor.decode(it) }.peers.getValue(a.id).files.keys)
    }

    @Test
    fun aHalfWrittenFileIsReadUpToItsLastWholeLineThenTheRest() = runTest {
        val a = own("Mac")
        val b = own("Phone")
        val ids = (1..3).map { a.tasks.create(Seeds.INBOX_ID, TaskDraft("Task $it")).id }
        a.syncOk()
        val file = a.ownFiles().single()
        val bytes = Files.readAllBytes(a.ownPath(file))
        // Cut in the middle of a line, as if Syncthing sent the file while it was being written.
        val newlines = bytes.indices.filter { bytes[it] == '\n'.code.toByte() }
        val cut = (newlines[newlines.size / 2] + newlines[newlines.size / 2 + 1]) / 2
        FakeSyncthing.deliver(a, b, cut = mapOf(file to cut))

        b.syncOk()
        val offset = PullCursor.decode(b.pullCursor).peers.getValue(a.id).files.getValue(file)
        assertEquals(newlines[newlines.size / 2] + 1L, offset, "read up to the last whole line")
        // The whole lines are applied; the cut one waits.
        assertNotEquals(a.dump(), b.dump())

        FakeSyncthing.deliver(a, b)
        b.syncOk()
        for (id in ids) assertNotNull(b.title(id))
        assertSynced(a, b)
    }

    @Test
    fun anAppendCutShortIsNeverAppendedToAgain() = runTest {
        val a = shared("Mac")
        val b = shared("Phone")
        val first = a.tasks.create(Seeds.INBOX_ID, TaskDraft("Before")).id
        a.syncOk()
        // The app was killed partway through an append: the file ends mid-line.
        val file = a.ownFiles().single()
        Files.write(a.ownPath(file), "{\"tbl\":\"task\",\"row_id\":\"01".toByteArray(), APPEND)

        val second = a.tasks.create(Seeds.INBOX_ID, TaskDraft("After")).id
        a.syncOk()
        assertEquals(listOf(file, "2025-11-21-2.ndjson"), a.ownFiles())
        b.syncOk()
        assertEquals("Before", b.title(first))
        assertEquals("After", b.title(second))
        assertSynced(a, b)
    }

    @Test
    fun aFullFileStartsTheNextOne() = runTest {
        val a = own("Mac", maxFileBytes = 2_000)
        val b = own("Phone")
        repeat(6) {
            a.tasks.create(Seeds.INBOX_ID, TaskDraft("Task $it"))
            a.syncOk()
        }
        assertTrue(a.ownFiles().size > 1, "${a.ownFiles()}")
        FakeSyncthing.deliver(a, b)
        b.syncOk()
        assertSynced(a, b)
    }

    // Snapshots --------------------------------------------------------------------

    @Test
    fun aWeeklySnapshotReplacesTheOlderFilesAndDevicesStayConverged() = runTest {
        val a = own("Mac")
        val b = own("Phone")
        val list = a.lists.create("Errands").id
        val tasks = mutableListOf<String>()
        for (d in 0 until 7) {
            tasks += a.tasks.create(list, TaskDraft("Mac day $d")).id
            tasks += b.tasks.create(Seeds.INBOX_ID, TaskDraft("Phone day $d")).id
            a.syncOk()
            b.syncOk()
            FakeSyncthing.deliverAll(a, b)
            a.syncOk()
            b.syncOk()
            tick(a, b, millis = day)
        }
        assertEquals(7, a.ownFiles().size)
        b.tasks.delete(tasks[1])

        // A week after its first file, the next cycle writes a snapshot and deletes the rest.
        a.syncOk()
        b.syncOk()
        assertEquals(listOf("2025-11-28-1.snapshot.ndjson"), a.ownFiles())
        // b pushed its delete first, into a new file, which the snapshot then covers.
        assertEquals(listOf("2025-11-28-2.snapshot.ndjson"), b.ownFiles())
        val snapshot = Files.readAllLines(a.ownPath(a.ownFiles().single()))
        assertEquals("{\"snapshot_end\":${snapshot.size - 1}}", snapshot.last())

        // Later changes go after the snapshot.
        val late = a.tasks.create(list, TaskDraft("After the snapshot")).id
        a.syncOk()
        assertEquals(listOf("2025-11-28-1.snapshot.ndjson", "2025-11-28-2.ndjson"), a.ownFiles())

        FakeSyncthing.deliverAll(a, b)
        b.syncOk()
        a.syncOk()
        assertSynced(a, b)
        assertEquals("After the snapshot", b.title(late))
        assertEquals("2025-11-28-1.snapshot.ndjson", PullCursor.decode(b.pullCursor).peers.getValue(a.id).base)

        // A new device starts from the snapshots, a page at a time.
        val c = own("Tablet", pageSize = 5)
        FakeSyncthing.deliverAll(a, b, c)
        c.syncOk()
        assertSynced(a, b, c)
        for (t in tasks) assertNotNull(c.title(t))

        // A week on, the file after the snapshot goes into the next one.
        tick(a, b, c, millis = 8 * day)
        a.syncOk()
        assertEquals(listOf("2025-12-06-1.snapshot.ndjson"), a.ownFiles())
        // With nothing written since, no snapshot is due.
        tick(a, b, c, millis = 8 * day)
        a.syncOk()
        assertEquals(listOf("2025-12-06-1.snapshot.ndjson"), a.ownFiles())
        FakeSyncthing.deliverAll(a, b, c)
        b.syncOk()
        c.syncOk()
        assertSynced(a, b, c)
    }

    @Test
    fun aSnapshotIsReadOnlyWhenWholeEvenIfItsDeletionsArriveFirst() = runTest {
        val a = own("Mac")
        val b = own("Phone")
        val monday = a.tasks.create(Seeds.INBOX_ID, TaskDraft("Monday")).id
        a.syncOk()
        FakeSyncthing.deliver(a, b)
        b.syncOk()
        tick(a, b, millis = day)
        val tuesday = a.tasks.create(Seeds.INBOX_ID, TaskDraft("Tuesday")).id
        a.syncOk()
        // b never gets Tuesday's file before a compacts it away.
        tick(a, b, millis = 7 * day)
        a.tasks.setTitle(monday, "Monday, renamed")
        a.syncOk()
        val snapshot = a.ownFiles().single()
        assertTrue(snapshot.endsWith(".snapshot.ndjson"))
        val after = a.tasks.create(Seeds.INBOX_ID, TaskDraft("After")).id
        a.syncOk()

        // The deletions and the next file arrive; the snapshot hasn't yet.
        FakeSyncthing.deliver(a, b, hold = setOf(snapshot))
        assertEquals(listOf(a.ownFiles().last()), b.filesOf(a))
        b.syncOk()
        assertEquals("After", b.title(after))
        assertNull(b.title(tuesday))
        assertEquals("Monday", b.title(monday))

        // Half the snapshot arrives: not read until it's whole.
        val size = Files.size(a.ownPath(snapshot)).toInt()
        FakeSyncthing.deliver(a, b, cut = mapOf(snapshot to size - 3))
        b.syncOk()
        assertNull(b.title(tuesday))
        assertNull(PullCursor.decode(b.pullCursor).peers.getValue(a.id).base)

        FakeSyncthing.deliver(a, b)
        b.syncOk()
        assertEquals("Tuesday", b.title(tuesday))
        assertEquals("Monday, renamed", b.title(monday))
        assertSynced(a, b)
    }

    @Test
    fun aDeviceWhoseFilesStartAgainIsReadFromTheStart() = runTest {
        val a = own("Mac")
        val b = own("Phone")
        a.tasks.create(Seeds.INBOX_ID, TaskDraft("Old"))
        a.syncOk()
        tick(a, b, millis = 8 * day)
        a.tasks.create(Seeds.INBOX_ID, TaskDraft("Newer"))
        a.syncOk()
        FakeSyncthing.deliver(a, b)
        b.syncOk()
        assertNotNull(PullCursor.decode(b.pullCursor).peers.getValue(a.id).base)

        // a's folder is lost and it starts again, from a date before b's base.
        Files.walk(a.folder.root).sorted(Comparator.reverseOrder()).forEach(Files::delete)
        a.clock.advanceMillis(-3 * day)
        a.f.db.queries.syncQueries.setPushedSeq(SyncEngine.FULL_PUSH, SyncthingTransport.ID)
        val again = a.tasks.create(Seeds.INBOX_ID, TaskDraft("Again")).id
        a.syncOk()
        assertEquals(listOf("2025-11-26-1.ndjson"), a.ownFiles())
        FakeSyncthing.deliver(a, b)
        b.syncOk()
        assertEquals("Again", b.title(again))
        assertSynced(a, b)
    }

    // Replays ------------------------------------------------------------------------

    @Test
    fun replayingEveryFileAndSnapshotChangesNothing() = runTest {
        val a = own("Mac")
        val b = own("Phone")
        val task = a.tasks.create(Seeds.INBOX_ID, TaskDraft("Trip")).id
        a.syncOk()
        FakeSyncthing.deliverAll(a, b)
        b.syncOk()
        tick(a, b, millis = 1_000)
        a.tasks.setNotes(task, "passport")
        b.tasks.setNotes(task, "tickets")
        tick(a, b, millis = 8 * day)
        a.syncOk() // a's snapshot
        b.tasks.complete(task)
        b.syncOk()
        FakeSyncthing.deliverAll(a, b)
        a.syncOk()
        b.syncOk()
        FakeSyncthing.deliverAll(a, b)
        a.syncOk()
        b.syncOk()
        assertSynced(a, b)
        val midway = b.pullCursor

        for (d in listOf(a, b)) {
            val dump = d.dump()
            val log = d.logSize()
            // From nothing: every snapshot and file again.
            d.pullCursor = null
            val r = d.syncOk()
            assertTrue(r.pulled > 0)
            assertEquals(0, r.applied, "$d applied a replayed change")
            assertEquals(dump, d.dump())
            assertEquals(log, d.logSize(), "$d logged something while replaying")
        }
        // From an earlier cursor.
        b.pullCursor = midway
        assertEquals(0, b.syncOk().applied)
        assertSynced(a, b)
    }

    // Failing closed ---------------------------------------------------------------

    @Test
    fun aValueSealedWithAnotherKeyIsNeverApplied() = runTest {
        val a = shared("Mac")
        val b = shared("Phone", secret = SyncSecret.generate())
        a.tasks.create(Seeds.INBOX_ID, TaskDraft("Secret"))
        a.syncOk()
        val r = b.sync()
        val failed = assertIs<SyncStatus.Failed>(r.status)
        assertEquals(SyncErrorKind.CODEC, failed.kind)
        assertNull(b.pullCursor)
    }

    @Test
    fun aLineThatIsntAChangeFailsTheCycle() = runTest {
        val a = shared("Mac")
        val b = shared("Phone")
        a.tasks.create(Seeds.INBOX_ID, TaskDraft("Fine"))
        a.syncOk()
        Files.write(a.ownPath(a.ownFiles().single()), "not json\n".toByteArray(), APPEND)
        val failed = assertIs<SyncStatus.Failed>(b.sync().status)
        assertEquals(SyncErrorKind.PROTOCOL, failed.kind)
        assertNull(b.pullCursor)
    }

    @Test
    fun aFolderThatFailsIsRetriedLikeANetworkError() = runTest {
        val a = shared("Mac")
        a.tasks.create(Seeds.INBOX_ID, TaskDraft("Fine"))
        // A file where the device's folder should be.
        Files.createDirectories(a.folder.root.resolve(SyncthingTransport.ROOT))
        Files.write(a.folder.root.resolve("${SyncthingTransport.ROOT}/${a.id}"), byteArrayOf(1))
        val failed = assertIs<SyncStatus.Failed>(a.sync().status)
        assertEquals(SyncErrorKind.NETWORK, failed.kind)
        assertNotNull(failed.retryAt)
    }
}
