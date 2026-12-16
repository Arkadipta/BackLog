package com.backlog.backup

import com.backlog.db.Seeds
import com.backlog.db.column
import com.backlog.model.ClearCompleted
import com.backlog.model.ListColor
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.StatusCategory
import com.backlog.model.TaskStatus
import com.backlog.repo.ReminderSpec
import com.backlog.repo.RepoFixture
import com.backlog.repo.TaskDraft
import com.backlog.sync.Relay
import com.backlog.sync.StatusSeeds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** JSON export and import (D20). */
class BackupTest {
    private val inbox = Seeds.INBOX_ID

    /** Every kind of row and field: tombstones, completed and recurring tasks, sub-tasks, odd text. */
    private suspend fun RepoFixture.fill(): String {
        lists.rename(inbox, "In tray")
        val work = lists.create("Work \"quoted\" \\ ünïcode 🎉", ListColor.CORAL, "briefcase").id
        val gone = lists.create("Gone").id
        tasks.create(gone, TaskDraft("goes with its list"))
        lists.delete(gone)
        val full = tasks.create(
            work,
            TaskDraft(
                "Pay rent",
                priority = Priority.HIGH,
                dueDate = LocalDate(2026, 12, 31),
                dueTime = LocalTime(9, 5),
                reminder = ReminderSpec.BeforeDue(30),
                rrule = "FREQ=MONTHLY;BYMONTHDAY=-1;COUNT=5",
                repeatFrom = RepeatFrom.COMPLETION,
                notesMd = "# Bank\n\n- [ ] \"sort code\"\t\\\\\n\u0001 null 1e3 🏦",
            ),
        ).id
        val sub = tasks.createSubtask(full, "Transfer").id
        tasks.createSubtask(full, "Check")
        tasks.complete(sub)
        tick()
        tasks.complete(full)
        tasks.delete(tasks.create(inbox, TaskDraft("deleted", notesMd = "kept in the tombstone")).id)
        val absolute = tasks.create(inbox, TaskDraft("absolute", reminder = ReminderSpec.At(1_764_000_000_000))).id
        reminders.snooze(absolute, 10)
        val cleared = tasks.create(inbox, TaskDraft("cleared", dueDate = LocalDate(2026, 1, 1), notesMd = "x")).id
        tasks.setDue(cleared, null, null)
        tasks.setNotes(cleared, null)
        // Contexts and fields (D34): live, renamed, deleted and removed ones.
        val errands = contexts.attachNamed(cleared, "Errands").contextId
        contexts.attachNamed(absolute, "Calls \"quoted\" 🎉")
        contexts.attach(absolute, errands)
        contexts.detach(cleared, errands)
        contexts.delete(contexts.attachNamed(cleared, "Gone").contextId)
        contexts.rename(errands, "errands", merge = false)
        tasks.setField(absolute, "Amount", "1,200 \"£\"")
        tasks.setField(absolute, "Due", "Friday")
        tasks.removeField(absolute, "due")
        // Statuses (D34): a renamed seed, a new one on a list, one taken off, a deleted one, and tasks in them.
        statuses.rename(TaskStatus.TODO_ID, "To do")
        val review = statuses.create("REVIEW", StatusCategory.ACTIVE).id
        statuses.addToList(work, review)
        statuses.removeFromList(work, StatusSeeds.CANCELLED_ID)
        statuses.delete(statuses.create("Gone", StatusCategory.STALLED).id)
        tasks.setStatus(tasks.create(work, TaskDraft("in review")).id, review)
        tasks.setStatus(absolute, StatusSeeds.ONGOING_ID)
        tasks.setStatus(tasks.create(inbox, TaskDraft("cancelled")).id, StatusSeeds.CANCELLED_ID)
        // Deleting completed tasks after a while (D49): one list set, one set and turned off again.
        lists.setClearCompleted(work, ClearCompleted.WEEK)
        lists.setClearCompleted(inbox, ClearCompleted.DAY)
        lists.setClearCompleted(inbox, null)
        return full
    }

    private suspend fun RepoFixture.import(text: String) = assertIs<ImportResult.Imported>(backups.importJson(text))

    @Test
    fun exportWipeImportGivesTheSameDump() = runTest {
        val f = RepoFixture()
        f.fill()
        val file = f.backups.exportJson()

        val fresh = RepoFixture()
        assertNotEquals(f.dump(), fresh.dump())
        val result = fresh.import(file)
        assertTrue(result.applied > 0)
        assertEquals(0, result.skipped)
        // Values and clocks, tombstones included.
        assertEquals(f.engine.dump(withClocks = true), fresh.engine.dump(withClocks = true))
        // D34: the new tables are there, beside list and task.
        for (table in listOf("context", "task_context", "task_field")) {
            assertTrue(fresh.dump().lines().count { it.startsWith("$table ") } >= 2, "$table rows")
        }
        // D49's list setting travels with the rest of list, its turned-off value included.
        assertEquals(2, Regex("\"clear_completed\"").findAll(file).count(), file)
        assertEquals(listOf(null, "week", null), fresh.db.driver.column("SELECT clear_completed FROM list ORDER BY sort_key, id"))
        // And the copy exports the same file, apart from when.
        fresh.clock.set(f.clock.nowMillis())
        assertEquals(file, fresh.backups.exportJson())
    }

    @Test
    fun wipingTheSameDatabaseAndImportingRestoresIt() = runTest {
        val f = RepoFixture()
        f.fill()
        val before = f.engine.dump(withClocks = true)
        val file = f.backups.exportJson()
        for (table in listOf("task", "list", "context", "task_context", "task_field", "field_clock", "change_log")) f.db.driver.execute(null, "DELETE FROM $table", 0)
        Seeds.apply(f.db.queries)
        f.import(file)
        assertEquals(before, f.engine.dump(withClocks = true))
    }

    @Test
    fun importingTwiceIsTheSameAsOnce() = runTest {
        val f = RepoFixture()
        f.fill()
        val file = f.backups.exportJson()
        val fresh = RepoFixture()
        fresh.import(file)
        val once = fresh.engine.dump(withClocks = true)
        val log = fresh.logSize()
        fresh.tick()
        assertEquals(ImportResult.Imported(applied = 0, skipped = 0), fresh.backups.importJson(file))
        assertEquals(once, fresh.engine.dump(withClocks = true))
        assertEquals(log, fresh.logSize())
        // Importing into the device it came from changes nothing either.
        val own = f.engine.dump(withClocks = true)
        assertEquals(0, f.import(file).applied)
        assertEquals(own, f.engine.dump(withClocks = true))
    }

    @Test
    fun anImportNeverOverwritesANewerEditOrUndoesADelete() = runTest {
        val f = RepoFixture()
        val a = f.tasks.create(inbox, TaskDraft("a", priority = Priority.LOW)).id
        val b = f.tasks.create(inbox, TaskDraft("b")).id
        val file = f.backups.exportJson()
        f.tick()
        f.tasks.setTitle(a, "newer")
        f.tasks.delete(b)
        f.import(file)
        assertEquals("newer", f.task(a).title)
        assertNotNull(f.task(b).deleted_at)

        // Field by field: an older title loses while a newer priority wins.
        val other = RepoFixture()
        other.import(file)
        other.clock.set(f.clock.nowMillis() + 60_000)
        other.tasks.setPriority(a, Priority.HIGH)
        f.import(other.backups.exportJson())
        assertEquals("newer", f.task(a).title)
        assertEquals(Priority.HIGH.level.toLong(), f.task(a).priority)
    }

    @Test
    fun anImportRunsTheRepairs() = runTest {
        val f = RepoFixture()
        val list = f.lists.create("List").id
        val other = RepoFixture()
        other.import(f.backups.exportJson())
        other.tick()
        val task = other.tasks.create(list, TaskDraft("made while the list was deleted")).id
        f.tick()
        f.lists.delete(list)
        f.import(other.backups.exportJson())
        assertEquals(inbox, f.task(task).list_id)
        assertNull(f.task(task).deleted_at)
    }

    @Test
    fun editsAfterAnImportBeatItEvenWithAClockThatIsBehind() = runTest {
        val f = RepoFixture()
        val id = f.tasks.create(inbox, TaskDraft("a")).id
        val late = RepoFixture()
        late.clock.set(f.clock.nowMillis() - 3_600_000)
        late.import(f.backups.exportJson())
        late.tasks.setTitle(id, "edited")
        f.import(late.backups.exportJson())
        assertEquals("edited", f.task(id).title)
    }

    @Test
    fun whatAnImportAddsIsPushedAtTheNextSync() = runTest {
        val old = RepoFixture()
        old.fill()
        val mac = RepoFixture()
        mac.import(old.backups.exportJson())
        val relay = Relay()
        val phone = RepoFixture()
        repeat(2) {
            mac.sync(relay)
            phone.sync(relay)
        }
        assertEquals(mac.engine.dump(withClocks = true), phone.engine.dump(withClocks = true))
        assertEquals(old.dump(), phone.dump())
    }

    // Notes (D13) --------------------------------------------------------------------------------

    private fun RepoFixture.notes(id: String) = task(id).notes_md.orEmpty()

    private fun conflicts(notes: String) = notes.lines().count { it.startsWith("--- conflicting edit from ") }

    @Test
    fun concurrentNotesKeepBothTextsAndASecondImportAddsNothing() = runTest {
        val f = RepoFixture()
        val id = f.tasks.create(inbox, TaskDraft("a", notesMd = "shared")).id
        val other = RepoFixture()
        other.import(f.backups.exportJson())
        f.tick()
        f.tasks.setNotes(id, "shared\nfrom f")
        other.tick(5_000)
        other.tasks.setNotes(id, "shared\nfrom other")
        val file = other.backups.exportJson()
        f.import(file)
        val merged = f.notes(id)
        assertEquals(1, conflicts(merged))
        assertTrue("from f" in merged && "from other" in merged)
        f.import(file)
        assertEquals(merged, f.notes(id))
    }

    @Test
    fun notesEditedAfterAnImportAreNotAConflictOnTheDeviceTheyCameFrom() = runTest {
        val f = RepoFixture()
        val id = f.tasks.create(inbox, TaskDraft("a", notesMd = "one\ntwo")).id
        val other = RepoFixture()
        other.import(f.backups.exportJson())
        other.tick()
        // Deletes a line, twice edited: a false conflict would bring "two" back.
        other.tasks.setNotes(id, "one")
        other.tick()
        other.tasks.setNotes(id, "one\nthree")
        f.import(other.backups.exportJson())
        assertEquals("one\nthree", f.notes(id))

        // The same through a sync: the outbox holds the imported edit and then this device's own.
        val relay = Relay()
        val g = RepoFixture()
        val gid = g.tasks.create(inbox, TaskDraft("b", notesMd = "one\ntwo")).id
        val h = RepoFixture()
        h.import(g.backups.exportJson())
        h.tick()
        h.tasks.setNotes(gid, "one")
        h.sync(relay)
        g.sync(relay)
        assertEquals("one", g.notes(gid))
    }

    // The file ---------------------------------------------------------------------------------------

    private val v1 = """
        {
          "app": "backlog", "format": 1, "exported_at": 1763700000000,
          "tables": {
            "list": [
              {"id": "l1", "fields": {
                "name": {"value": "Home", "hlc": "1763700000000-0000-dev"},
                "sort_key": {"value": "a1", "hlc": "1763700000000-0001-dev"},
                "deleted_at": {"value": null, "hlc": "1763700000000-0002-dev"}}}
            ],
            "task": [
              {"id": "t1", "fields": {
                "list_id": {"value": "l1", "hlc": "1763700000000-0003-dev"},
                "parent_id": {"value": null, "hlc": "1763700000000-0004-dev"},
                "title": {"value": "Milk", "hlc": "1763700000000-0005-dev"},
                "priority": {"value": 2, "hlc": "1763700000000-0006-dev"},
                "notes_md": {"value": "oat", "hlc": "1763700000000-0007-dev", "base_hlc": "0000000000000-0000-0"}}}
            ]
          }
        }
    """.trimIndent()

    /** Files people keep must stay readable: this one is frozen. */
    @Test
    fun aVersion1FileImports() = runTest {
        for (text in listOf(v1, "﻿$v1")) {
            val f = RepoFixture()
            assertEquals(ImportResult.Imported(applied = 8, skipped = 0), f.backups.importJson(text))
            assertEquals("Home", f.list("l1").name)
            assertEquals("Milk", f.task("t1").title)
            assertEquals(2, f.task("t1").priority)
            assertEquals("oat", f.task("t1").notes_md)
        }
    }

    @Test
    fun fieldsAndTablesThisVersionDoesntHaveAreSkipped() = runTest {
        val f = RepoFixture()
        val text = v1
            .replace("\"title\":", "\"colour_of_magic\": {\"value\": [1, {\"x\": true}], \"hlc\": \"1763700000000-0008-dev\"}, \"title\":")
            .replace("\"list\": [", "\"tag\": [{\"id\": \"g1\", \"fields\": {\"name\": {\"value\": \"x\", \"hlc\": \"1763700000000-0009-dev\"}}}], \"list\": [")
        assertEquals(ImportResult.Imported(applied = 8, skipped = 2), f.backups.importJson(text))
        assertEquals("Milk", f.task("t1").title)
    }

    @Test
    fun aFileThatCantBeReadIsRefusedWholeAndWritesNothing() = runTest {
        val f = RepoFixture()
        f.fill()
        val before = f.engine.dump(withClocks = true)
        val log = f.logSize()
        val hlc = "1763700000000-0005-dev"
        val cases = listOf(
            "" to ImportRefusal.NOT_A_BACKUP,
            "not json" to ImportRefusal.NOT_A_BACKUP,
            "[]" to ImportRefusal.NOT_A_BACKUP,
            "{}" to ImportRefusal.NOT_A_BACKUP,
            v1.replace("\"backlog\"", "\"lifelog\"") to ImportRefusal.NOT_A_BACKUP,
            v1.dropLast(1) to ImportRefusal.NOT_A_BACKUP,
            v1.replace("\"format\": 1", "\"format\": 2") to ImportRefusal.NEWER_VERSION,
            v1.replace("\"format\": 1", "\"format\": 0") to ImportRefusal.DAMAGED,
            v1.replace("\"format\": 1", "\"format\": \"1\"") to ImportRefusal.DAMAGED,
            v1.replace("\"format\": 1,", "") to ImportRefusal.DAMAGED,
            v1.replace("\"tables\"", "\"tabels\"") to ImportRefusal.DAMAGED,
            v1.replace("\"task\": [", "\"task\": {}, \"more\": [") to ImportRefusal.DAMAGED,
            v1.replace("\"id\": \"t1\",", "") to ImportRefusal.DAMAGED,
            v1.replace("\"id\": \"t1\"", "\"id\": \" \"") to ImportRefusal.DAMAGED,
            v1.replace("\"value\": \"Milk\", ", "") to ImportRefusal.DAMAGED,
            v1.replace(hlc, "yesterday") to ImportRefusal.DAMAGED,
            v1.replace("\"hlc\": \"$hlc\"", "\"hlc\": null") to ImportRefusal.DAMAGED,
            v1.replace("0000000000000-0000-0", "x") to ImportRefusal.DAMAGED,
        )
        for ((text, reason) in cases) {
            assertNotEquals(v1, text)
            assertEquals(ImportResult.Refused(reason), f.backups.importJson(text), text)
        }
        assertEquals(before, f.engine.dump(withClocks = true))
        assertEquals(log, f.logSize())
    }

    @Test
    fun theFileNamesNoLocalState() = runTest {
        val f = RepoFixture()
        f.fill()
        val file = f.backups.exportJson()
        assertTrue("\"app\": \"backlog\"" in file && "\"format\": 1" in file)
        for (local in listOf("local_id", "updated_at", "change_log", "pull_cursor")) assertFalse(local in file, local)
    }
}
