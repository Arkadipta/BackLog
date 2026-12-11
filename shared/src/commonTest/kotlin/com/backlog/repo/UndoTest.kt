package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.model.ListColor
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.sync.Change
import com.backlog.sync.Hlc
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** D15: every write returns its inverse, and write + inverse leaves dump() unchanged. */
class UndoTest {
    /** Work: P (sub-tasks C1, C2), Q (notes, offset reminder), R (completed); Home: H. */
    private class Seeded(val f: RepoFixture, val work: String, val home: String, val p: String, val c1: String, val c2: String, val q: String, val r: String, val h: String)

    private suspend fun seeded(): Seeded {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val home = f.lists.create("Home", ListColor.MINT).id
        val p = f.tasks.create(work, TaskDraft("Plan trip")).id
        val c1 = f.tasks.createSubtask(p, "Book flights").id
        val c2 = f.tasks.createSubtask(p, "Book hotel").id
        val q = f.tasks.create(
            work,
            TaskDraft(
                "Quarterly report",
                priority = Priority.HIGH,
                dueDate = LocalDate(2026, 11, 24),
                dueTime = LocalTime(14, 0),
                reminder = ReminderSpec.BeforeDue(30),
                notesMd = "# Outline",
            ),
        ).id
        val r = f.tasks.create(work, TaskDraft("Renew passport")).id
        f.tasks.complete(r)
        val h = f.tasks.create(home, TaskDraft("Water plants")).id
        return Seeded(f, work, home, p, c1, c2, q, r, h)
    }

    /** A write to check, after an optional [setup] that isn't part of it. */
    private class Case(val name: String, val setup: suspend Seeded.() -> Unit = {}, val write: suspend Seeded.() -> UndoSet)

    private val cases: List<Case> = listOf(
        Case("list rename") { f.lists.rename(work, "Office") },
        Case("list colour") { f.lists.setColor(work, ListColor.CORAL) },
        Case("list icon") { f.lists.setIcon(work, "briefcase") },
        Case("list reorder") { f.lists.reorder(home, null) },
        Case("list delete") { f.lists.delete(work) },
        Case("task title") { f.tasks.setTitle(p, "Plan the trip") },
        Case("task priority") { f.tasks.setPriority(p, Priority.LOW) },
        Case("task due date") { f.tasks.setDue(p, LocalDate(2026, 12, 1), null) },
        Case("task due time") { f.tasks.setDue(q, LocalDate(2026, 11, 25), LocalTime(9, 30)) },
        Case("task due cleared") { f.tasks.setDue(q, null, null) },
        Case("absolute reminder") { f.tasks.setReminder(p, ReminderSpec.At(1_764_000_000_000)) },
        Case("offset reminder") { f.tasks.setReminder(q, ReminderSpec.BeforeDue(10)) },
        Case("reminder cleared") { f.tasks.setReminder(q, null) },
        Case("repeat") { f.tasks.setRepeat(h, "FREQ=DAILY;INTERVAL=3", RepeatFrom.COMPLETION) },
        Case("notes") { f.tasks.setNotes(p, "Pack light") },
        Case("notes cleared") { f.tasks.setNotes(q, null) },
        Case("complete") { f.tasks.complete(p).undo },
        Case("complete with sub-tasks") { f.tasks.complete(p, includeSubtasks = true).undo },
        Case("complete a sub-task") { f.tasks.complete(c1).undo },
        Case("uncomplete") { f.tasks.uncomplete(r) },
        Case("delete with sub-tasks") { f.tasks.delete(p) },
        Case("delete a sub-task") { f.tasks.delete(c2) },
        Case("restore with sub-tasks", setup = { f.tasks.delete(p) }) { f.tasks.restore(p) },
        Case("restore into the Inbox", setup = { f.lists.delete(work) }) { f.tasks.restore(p) },
        Case("move with sub-tasks") { f.tasks.move(p, home) },
        Case("reorder") { f.tasks.reorder(r, null) },
        Case("reorder a sub-task") { f.tasks.reorder(c2, null) },
        Case("indent", setup = { f.tasks.uncomplete(r) }) { (f.tasks.indent(r) as IndentResult.Indented).undo },
        Case("outdent") { f.tasks.outdent(c1) },
    )

    @Test
    fun everyWriteIsUndoneByItsInverseAndRedoneByTheUndosInverse() = runTest {
        for (case in cases) {
            val s = seeded()
            case.setup(s)
            try {
                s.f.assertUndoable { case.write(s) }
            } catch (e: AssertionError) {
                fail("${case.name}: ${e.message}")
            }
        }
    }

    @Test
    fun undoingACreateTombstonesTheNewRowsAndChangesNothingElse() = runTest {
        val s = seeded()
        val before = s.f.dump()
        val created = listOf(
            s.f.lists.create("Errands"),
            s.f.tasks.create(s.work, TaskDraft("Call bank", dueDate = LocalDate(2026, 11, 22), reminder = ReminderSpec.BeforeDue(0), rrule = "FREQ=WEEKLY")),
            s.f.tasks.createSubtask(s.p, "Renew insurance"),
        )
        for (c in created.reversed()) s.f.history.undo(c.undo)

        assertNotNull(s.f.list(created[0].id).deleted_at)
        assertNotNull(s.f.task(created[1].id).deleted_at)
        assertNotNull(s.f.task(created[2].id).deleted_at)
        val newIds = created.map { it.id }.toSet()
        // The new rows, and the new list's list_status rows, which name it.
        val untouched = s.f.dump().lines().filterNot { line -> newIds.any { line.contains(it) } }
        assertEquals(before.lines(), untouched)

        // Undoing the same create again finds nothing to change.
        assertTrue(s.f.history.undo(created[1].undo).isEmpty)
    }

    @Test
    fun redoOfAnUndoneCreateRestoresTheRow() = runTest {
        val f = RepoFixture()
        val created = f.tasks.create(Seeds.INBOX_ID, TaskDraft("Milk"))
        val redo = f.history.undo(created.undo)
        assertNotNull(f.task(created.id).deleted_at)
        f.history.undo(redo)
        assertNull(f.task(created.id).deleted_at)
        assertEquals("Milk", f.task(created.id).title)
    }

    @Test
    fun aWriteThatChangesNothingReturnsAnEmptySetAndLogsNothing() = runTest {
        val s = seeded()
        val log = s.f.logSize()
        assertTrue(s.f.tasks.setTitle(s.p, "Plan trip").isEmpty)
        assertTrue(s.f.tasks.uncomplete(s.p).isEmpty)
        assertTrue(s.f.tasks.complete(s.r).undo.isEmpty, "completing a completed task keeps its time")
        assertTrue(s.f.tasks.reorder(s.c2, s.c1).isEmpty, "already there")
        assertTrue(s.f.tasks.move(s.p, s.work).isEmpty)
        assertTrue(s.f.tasks.outdent(s.p).isEmpty)
        assertTrue(s.f.tasks.restore(s.p).isEmpty, "it's live")
        assertTrue(s.f.lists.reorder(s.home, s.work).isEmpty)
        assertTrue(s.f.history.undo(UndoSet.EMPTY).isEmpty)
        assertEquals(log, s.f.logSize())
    }

    @Test
    fun undoWritesNewClockedChangesSoItSyncs() = runTest {
        val s = seeded()
        val undo = s.f.tasks.setTitle(s.p, "Plan the trip")
        val logBefore = s.f.logSize()
        s.f.tick()
        s.f.history.undo(undo)
        assertEquals(logBefore + 1, s.f.logSize())
        val last = s.f.engine.pending(0).changes.last()
        assertEquals(Triple("task", s.p, "title"), Triple(last.tbl, last.rowId, last.field))
        assertEquals("\"Plan trip\"", last.value)
    }

    @Test
    fun combinedSetsUndoSeveralWritesAtOnce() = runTest {
        val s = seeded()
        val before = s.f.dump()
        val first = s.f.tasks.complete(s.p)
        assertEquals(listOf(s.c1, s.c2), first.openSubtaskIds)
        s.f.tick()
        val second = s.f.tasks.complete(s.p, includeSubtasks = true)
        s.f.tick()
        val third = s.f.tasks.setTitle(s.p, "Trip planned")
        s.f.history.undo(third.then(second.undo).then(first.undo))
        assertEquals(before, s.f.dump())
    }

    @Test
    fun undoRepairsARuleThatARemoteEditBrokeInTheMeantime() = runTest {
        val s = seeded()
        val outdent = s.f.tasks.outdent(s.c1)
        // Another device gives the now top-level task notes.
        val remote = Hlc(s.f.clock.nowMillis() + 60_000, 0, "other-device")
        s.f.engine.applyRemote(listOf(Change("task", s.c1, "notes_md", "\"from the phone\"", remote, s.f.engine.hlc.current())))
        s.f.tick(120_000)

        s.f.history.undo(outdent)

        // The old parent_id came back, then D14 promoted the task again so its notes aren't hidden.
        assertNull(s.f.task(s.c1).parent_id)
        assertEquals("from the phone", s.f.task(s.c1).notes_md)
    }
}
