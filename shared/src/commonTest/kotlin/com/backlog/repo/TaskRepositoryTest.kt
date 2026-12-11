package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.db.rows
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime

class TaskRepositoryTest {
    private val inbox = Seeds.INBOX_ID

    // Create ---------------------------------------------------------------------

    @Test
    fun createAppendsAtTheEndAndWritesListAndParent() = runTest {
        val f = RepoFixture()
        val a = f.tasks.create(inbox, TaskDraft(" Buy milk ")).id
        val b = f.tasks.create(inbox, TaskDraft("Call mum")).id
        f.tasks.complete(a)
        val c = f.tasks.create(inbox, TaskDraft("Pay rent")).id
        assertEquals(listOf(a, b, c), f.order(inbox))
        assertEquals("Buy milk", f.task(a).title)
        val fields = f.db.driver.rows("SELECT field FROM change_log WHERE row_id = ? ORDER BY seq", 1, c).map { it[0] }
        assertEquals(listOf("list_id", "parent_id", "title", "sort_key"), fields, "D14's arrived test needs list_id and parent_id")
        assertFailsWith<IllegalArgumentException> { f.tasks.create(inbox, TaskDraft("  ")) }
        assertFailsWith<IllegalArgumentException> { f.tasks.create("no-such-list", TaskDraft("x")) }
    }

    @Test
    fun aDraftSetsEveryFieldItCarries() = runTest {
        val f = RepoFixture(TimeZone.of("Asia/Kolkata"))
        val id = f.tasks.create(
            inbox,
            TaskDraft(
                "Water plants",
                priority = Priority.MEDIUM,
                dueDate = LocalDate(2026, 11, 23),
                reminder = ReminderSpec.BeforeDue(15),
                rrule = "FREQ=DAILY;INTERVAL=3",
                repeatFrom = RepeatFrom.COMPLETION,
                notesMd = "Balcony first",
            ),
        ).id
        val t = f.task(id)
        assertEquals(2, t.priority)
        assertEquals("2026-11-23", t.due_date)
        assertNull(t.due_time)
        assertEquals("Asia/Kolkata", t.time_zone)
        assertEquals(at(2026, 11, 23, 8, 45, "Asia/Kolkata"), t.reminder_at, "15 min before 09:00 on an all-day task")
        assertEquals(15, t.reminder_offset_min)
        assertEquals("FREQ=DAILY;INTERVAL=3", t.rrule)
        assertEquals("completion", t.repeat_from)
        assertEquals(id, t.series_id, "the first instance names the series (D21)")
        assertEquals("Balcony first", t.notes_md)
        assertFailsWith<IllegalArgumentException> { f.tasks.create(inbox, TaskDraft("x", dueTime = LocalTime(9, 0))) }
        assertFailsWith<IllegalArgumentException> { f.tasks.create(inbox, TaskDraft("x", reminder = ReminderSpec.BeforeDue(5))) }
    }

    // Integrity rules ----------------------------------------------------------------

    @Test
    fun aSubTaskTakesItsParentsListAndGoesLast() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val p = f.tasks.create(work, TaskDraft("P")).id
        val c1 = f.tasks.createSubtask(p, "C1").id
        val c2 = f.tasks.createSubtask(p, "C2").id
        assertEquals(listOf(c1, c2), f.subtasks(p))
        assertEquals(work, f.task(c1).list_id)
        assertEquals(p, f.task(c1).parent_id)
        assertEquals(listOf(p), f.order(work), "sub-tasks aren't top-level siblings")
    }

    @Test
    fun tasksNestTwoLevelsDeepAtMost() = runTest {
        val f = RepoFixture()
        val p = f.tasks.create(inbox, TaskDraft("P")).id
        val c = f.tasks.createSubtask(p, "C").id
        val log = f.logSize()
        assertFailsWith<IllegalArgumentException> { f.tasks.createSubtask(c, "Grandchild") }
        assertEquals(IndentResult.Refused(IndentRefusal.IS_SUBTASK), f.tasks.indent(c))
        assertEquals(log, f.logSize())
    }

    @Test
    fun subTasksCantHaveNotesOrRepeatRules() = runTest {
        val f = RepoFixture()
        val p = f.tasks.create(inbox, TaskDraft("P")).id
        val c = f.tasks.createSubtask(p, "C").id
        val before = f.dump()
        assertFailsWith<IllegalStateException> { f.tasks.setNotes(c, "hidden") }
        assertFailsWith<IllegalStateException> { f.tasks.setRepeat(c, "FREQ=DAILY") }
        assertEquals(before, f.dump())
        // Clearing them, or blank notes, is fine.
        f.tasks.setNotes(c, "")
        f.tasks.setRepeat(c, null)
        assertNull(f.task(c).notes_md)
    }

    @Test
    fun completingAParentLeavesItsSubTasksAndReportsTheOpenOnes() = runTest {
        val f = RepoFixture()
        val p = f.tasks.create(inbox, TaskDraft("P")).id
        val (c1, c2, c3) = listOf("C1", "C2", "C3").map { f.tasks.createSubtask(p, it).id }
        f.tasks.complete(c2)
        f.tick()

        val done = f.tasks.complete(p)
        assertEquals(listOf(c1, c3), done.openSubtaskIds)
        assertEquals(f.clock.nowMillis(), f.task(p).completed_at)
        assertNull(f.task(c1).completed_at)
        assertNull(f.task(c3).completed_at)

        // The UI's "complete them too": the parent keeps its time, the open ones are stamped.
        val parentTime = f.task(p).completed_at
        f.tick()
        val all = f.tasks.complete(p, includeSubtasks = true)
        assertEquals(emptyList(), all.openSubtaskIds)
        assertEquals(parentTime, f.task(p).completed_at)
        assertEquals(f.clock.nowMillis(), f.task(c1).completed_at)
        // Each sub-task's completed_at, and its status_id with it (D33).
        assertEquals(4, all.undo.edits.size)

        f.tasks.uncomplete(p)
        assertNull(f.task(p).completed_at)
        assertEquals(f.clock.nowMillis(), f.task(c3).completed_at, "uncompleting leaves sub-tasks alone")
    }

    // Delete and restore -------------------------------------------------------------

    @Test
    fun deleteCascadesAndUndoRestoresExactlyTheRowsItTouched() = runTest {
        val f = RepoFixture()
        val p = f.tasks.create(inbox, TaskDraft("P")).id
        val (c1, c2, c3) = listOf("C1", "C2", "C3").map { f.tasks.createSubtask(p, it).id }
        val other = f.tasks.create(inbox, TaskDraft("Other")).id
        f.tasks.delete(c2)
        val earlier = f.task(c2).deleted_at
        f.tick()

        val undo = f.tasks.delete(p)
        val stamp = f.clock.nowMillis()
        for (id in listOf(p, c1, c3)) assertEquals(stamp, f.task(id).deleted_at)
        assertEquals(earlier, f.task(c2).deleted_at)
        assertNull(f.task(other).deleted_at)
        assertEquals(listOf(p, c1, c3).sorted(), undo.edits.map { it.rowId }.sorted())

        f.tick()
        f.history.undo(undo)
        for (id in listOf(p, c1, c3)) assertNull(f.task(id).deleted_at)
        assertEquals(earlier, f.task(c2).deleted_at, "C2 was deleted before; undo leaves it deleted")
        assertFailsWith<IllegalArgumentException> { f.tasks.setTitle(c2, "edit a tombstone") }
    }

    @Test
    fun restoreBringsBackTheSubTasksDeletedWithTheTask() = runTest {
        val f = RepoFixture()
        val p = f.tasks.create(inbox, TaskDraft("P")).id
        val (c1, c2) = listOf("C1", "C2").map { f.tasks.createSubtask(p, it).id }
        f.tasks.delete(c2)
        f.tick()
        f.tasks.delete(p)
        f.tick()

        f.tasks.restore(p)
        assertNull(f.task(p).deleted_at)
        assertNull(f.task(c1).deleted_at)
        assertEquals(listOf(c1), f.subtasks(p), "C2 was deleted on its own and stays deleted")
    }

    @Test
    fun aTaskWhoseListIsGoneIsRestoredToTheInbox() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val p = f.tasks.create(work, TaskDraft("P")).id
        val c = f.tasks.createSubtask(p, "C").id
        f.lists.delete(work)
        f.tick()

        f.tasks.restore(p)
        assertEquals(inbox, f.task(p).list_id)
        assertEquals(inbox, f.task(c).list_id, "its sub-task comes along")
        assertNull(f.task(c).deleted_at)
    }

    @Test
    fun aSubTaskOfADeletedParentCantBeRestoredOnItsOwn() = runTest {
        val f = RepoFixture()
        val p = f.tasks.create(inbox, TaskDraft("P")).id
        val c = f.tasks.createSubtask(p, "C").id
        f.tasks.delete(p)
        assertFailsWith<IllegalStateException> { f.tasks.restore(c) }
    }

    // Move and reorder --------------------------------------------------------------

    @Test
    fun movingATaskTakesItsSubTasksInOneBatch() = runTest {
        val f = RepoFixture()
        val home = f.lists.create("Home").id
        val existing = f.tasks.create(home, TaskDraft("Existing")).id
        val p = f.tasks.create(inbox, TaskDraft("P")).id
        val (c1, c2) = listOf("C1", "C2").map { f.tasks.createSubtask(p, it).id }
        f.tasks.delete(c2)
        val log = f.logSize()

        val undo = f.tasks.move(p, home)
        assertEquals(listOf(existing, p), f.order(home), "it goes to the end")
        assertEquals(home, f.task(c1).list_id)
        assertEquals(listOf(c1), f.subtasks(p))
        assertEquals(log + 3, f.logSize(), "list_id and sort_key of P, list_id of C1")
        assertEquals(3, undo.edits.size)

        assertFailsWith<IllegalArgumentException> { f.tasks.move(c1, inbox) }
        val gone = f.lists.create("Gone").id
        f.lists.delete(gone)
        assertFailsWith<IllegalArgumentException> { f.tasks.move(p, gone) }
    }

    @Test
    fun reorderPlacesATaskAfterAnotherOrFirst() = runTest {
        val f = RepoFixture()
        val (a, b, c, d) = listOf("A", "B", "C", "D").map { f.tasks.create(inbox, TaskDraft(it)).id }
        f.tasks.reorder(d, null)
        assertEquals(listOf(d, a, b, c), f.order(inbox))
        f.tasks.reorder(d, b)
        assertEquals(listOf(a, b, d, c), f.order(inbox))
        f.tasks.reorder(a, c)
        assertEquals(listOf(b, d, c, a), f.order(inbox))
        assertFailsWith<IllegalArgumentException> { f.tasks.reorder(a, "elsewhere") }

        val p = f.tasks.create(inbox, TaskDraft("P")).id
        val (s1, s2) = listOf("S1", "S2").map { f.tasks.createSubtask(p, it).id }
        f.tasks.reorder(s2, null)
        assertEquals(listOf(s2, s1), f.subtasks(p))
        assertFailsWith<IllegalArgumentException> { f.tasks.reorder(s1, a) }
    }

    // Indent and outdent ------------------------------------------------------------

    @Test
    fun indentPutsATaskLastUnderTheTaskAboveInItsGroup() = runTest {
        val f = RepoFixture()
        val (a, b, c, d) = listOf("A", "B", "C", "D").map { f.tasks.create(inbox, TaskDraft(it)).id }
        val existing = f.tasks.createSubtask(a, "A1").id
        f.tasks.complete(b)

        // C's task above in the open group is A: B is in the Completed group.
        val result = f.tasks.indent(c)
        assertEquals(a, assertIs<IndentResult.Indented>(result).parentId)
        assertEquals(listOf(existing, c), f.subtasks(a))
        assertEquals(listOf(a, b, d), f.order(inbox))

        f.tasks.complete(d)
        assertEquals(b, assertIs<IndentResult.Indented>(f.tasks.indent(d)).parentId, "completed under completed")
    }

    @Test
    fun indentRefusesWithATypedReasonAndWritesNothing() = runTest {
        val f = RepoFixture()
        val first = f.tasks.create(inbox, TaskDraft("First")).id
        val notes = f.tasks.create(inbox, TaskDraft("Notes", notesMd = "details")).id
        val blankNotes = f.tasks.create(inbox, TaskDraft("Blank notes", notesMd = "  \n")).id
        val repeat = f.tasks.create(inbox, TaskDraft("Repeats", rrule = "FREQ=WEEKLY")).id
        val parent = f.tasks.create(inbox, TaskDraft("Parent")).id
        val child = f.tasks.createSubtask(parent, "Child").id
        val doneFirst = f.tasks.create(inbox, TaskDraft("Done first")).id
        f.tasks.complete(doneFirst)
        val before = f.dump()
        val log = f.logSize()

        assertEquals(IndentResult.Refused(IndentRefusal.NOTHING_ABOVE), f.tasks.indent(first))
        assertEquals(IndentResult.Refused(IndentRefusal.HAS_NOTES), f.tasks.indent(notes))
        assertEquals(IndentResult.Refused(IndentRefusal.HAS_REPEAT), f.tasks.indent(repeat))
        assertEquals(IndentResult.Refused(IndentRefusal.HAS_SUBTASKS), f.tasks.indent(parent))
        assertEquals(IndentResult.Refused(IndentRefusal.IS_SUBTASK), f.tasks.indent(child))
        assertEquals(IndentResult.Refused(IndentRefusal.NOTHING_ABOVE), f.tasks.indent(doneFirst), "first in the Completed group")
        assertEquals(before, f.dump())
        assertEquals(log, f.logSize())

        // Whitespace isn't notes (the same test as D14's).
        assertIs<IndentResult.Indented>(f.tasks.indent(blankNotes))
        // A deleted sub-task doesn't block indenting.
        f.tasks.delete(child)
        assertIs<IndentResult.Indented>(f.tasks.indent(parent))
    }

    @Test
    fun outdentPutsASubTaskJustBelowItsFormerParent() = runTest {
        val f = RepoFixture()
        val (a, b) = listOf("A", "B").map { f.tasks.create(inbox, TaskDraft(it)).id }
        val (a1, a2) = listOf("A1", "A2").map { f.tasks.createSubtask(a, it).id }
        f.tasks.outdent(a2)
        assertEquals(listOf(a, a2, b), f.order(inbox))
        assertNull(f.task(a2).parent_id)
        assertEquals(listOf(a1), f.subtasks(a))
    }

    // Due dates, reminders and zones (D6, D7) ------------------------------------------

    @Test
    fun anOffsetReminderFollowsTheDueTimeAndAnAbsoluteOneStaysPut() = runTest {
        val f = RepoFixture()
        val zone = "Europe/London"
        val offset = f.tasks.create(inbox, TaskDraft("Offset", dueDate = LocalDate(2026, 11, 24), dueTime = LocalTime(14, 0), reminder = ReminderSpec.BeforeDue(30))).id
        assertEquals(at(2026, 11, 24, 13, 30, zone), f.task(offset).reminder_at)

        f.tasks.setDue(offset, LocalDate(2026, 11, 26), LocalTime(10, 0))
        assertEquals(at(2026, 11, 26, 9, 30, zone), f.task(offset).reminder_at)
        f.tasks.setDue(offset, LocalDate(2026, 11, 27), null)
        assertEquals(at(2026, 11, 27, 8, 30, zone), f.task(offset).reminder_at, "all-day: before 09:00")
        assertEquals(zone, f.task(offset).time_zone, "a reminder keeps the zone set")

        val fixed = at(2026, 11, 23, 18, 0, zone)
        val absolute = f.tasks.create(inbox, TaskDraft("Absolute", dueDate = LocalDate(2026, 11, 24), reminder = ReminderSpec.At(fixed))).id
        f.tasks.setDue(absolute, LocalDate(2026, 12, 1), LocalTime(8, 0))
        assertEquals(fixed, f.task(absolute).reminder_at)
        assertNull(f.task(absolute).reminder_offset_min)
    }

    @Test
    fun clearingTheDueDateClearsAnOffsetReminderButNotAnAbsoluteOne() = runTest {
        val f = RepoFixture()
        val offset = f.tasks.create(inbox, TaskDraft("Offset", dueDate = LocalDate(2026, 11, 24), reminder = ReminderSpec.BeforeDue(0))).id
        f.tasks.setDue(offset, null, null)
        val t = f.task(offset)
        assertEquals(listOf(null, null, null, null), listOf(t.due_date, t.reminder_at, t.reminder_offset_min, t.time_zone))

        val absolute = f.tasks.create(inbox, TaskDraft("Absolute", dueDate = LocalDate(2026, 11, 24), reminder = ReminderSpec.At(1_764_000_000_000))).id
        f.tasks.setDue(absolute, null, null)
        assertEquals(1_764_000_000_000, f.task(absolute).reminder_at)
        assertEquals("Europe/London", f.task(absolute).time_zone, "set whenever reminder_at is (D6)")
    }

    @Test
    fun theZoneIsSetWithADueTimeOrReminderAndClearedWithNeither() = runTest {
        val f = RepoFixture(TimeZone.of("America/New_York"))
        val id = f.tasks.create(inbox, TaskDraft("T", dueDate = LocalDate(2026, 11, 24))).id
        assertNull(f.task(id).time_zone, "an all-day task with no reminder has no zone")
        f.tasks.setDue(id, LocalDate(2026, 11, 24), LocalTime(9, 0))
        assertEquals("America/New_York", f.task(id).time_zone)

        // Travelling doesn't relabel the zone of an existing time.
        f.zone = TimeZone.of("Asia/Kolkata")
        f.tasks.setDue(id, LocalDate(2026, 11, 25), LocalTime(9, 0))
        assertEquals("America/New_York", f.task(id).time_zone)
        // Setting a reminder takes the device's current zone.
        f.tasks.setReminder(id, ReminderSpec.BeforeDue(60))
        assertEquals("Asia/Kolkata", f.task(id).time_zone)
        assertEquals(at(2026, 11, 25, 8, 0, "Asia/Kolkata"), f.task(id).reminder_at)

        f.tasks.setReminder(id, null)
        assertEquals("Asia/Kolkata", f.task(id).time_zone, "still has a due time")
        f.tasks.setDue(id, LocalDate(2026, 11, 25), null)
        assertNull(f.task(id).time_zone)
    }

    @Test
    fun anOffsetInsideADstGapResolvesForward() = runTest {
        // London springs forward at 01:00 on 29 Mar 2026; 01:30 doesn't exist.
        val f = RepoFixture()
        val id = f.tasks.create(inbox, TaskDraft("T", dueDate = LocalDate(2026, 3, 29), dueTime = LocalTime(1, 30), reminder = ReminderSpec.BeforeDue(0))).id
        assertEquals(at(2026, 3, 29, 2, 30, "Europe/London"), f.task(id).reminder_at)
    }

    @Test
    fun badReminderInputIsRefused() = runTest {
        val f = RepoFixture()
        val id = f.tasks.create(inbox, TaskDraft("T")).id
        assertFailsWith<IllegalArgumentException> { f.tasks.setReminder(id, ReminderSpec.BeforeDue(10)) }
        f.tasks.setDue(id, LocalDate(2026, 11, 24), null)
        assertFailsWith<IllegalArgumentException> { f.tasks.setReminder(id, ReminderSpec.BeforeDue(-5)) }
        assertFailsWith<IllegalArgumentException> { f.tasks.setDue(id, null, LocalTime(9, 0)) }
    }

    @Test
    fun repeatStartsASeriesOnce() = runTest {
        val f = RepoFixture()
        val id = f.tasks.create(inbox, TaskDraft("T")).id
        f.tasks.setRepeat(id, " FREQ=WEEKLY ")
        assertEquals("FREQ=WEEKLY", f.task(id).rrule)
        assertEquals(id, f.task(id).series_id)
        f.tasks.setRepeat(id, "")
        assertNull(f.task(id).rrule)
        assertEquals(id, f.task(id).series_id, "kept, so the history stays one series")
    }

    @OptIn(ExperimentalTime::class)
    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, zone: String): Long =
        LocalDateTime(year, month, day, hour, minute).toInstant(TimeZone.of(zone)).toEpochMilliseconds()
}
