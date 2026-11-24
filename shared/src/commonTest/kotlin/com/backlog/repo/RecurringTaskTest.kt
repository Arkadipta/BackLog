package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.db.rows
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.recur.RepeatRuleException
import com.backlog.sync.FieldEdit
import com.backlog.sync.Relay
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class RecurringTaskTest {
    private val inbox = Seeds.INBOX_ID

    // The next instance --------------------------------------------------------------------

    @Test
    fun completingCreatesTheNextInstanceWithItsFieldsAndUncheckedSubTasks() = runTest {
        val f = RepoFixture()
        val before = f.tasks.create(inbox, TaskDraft("Before")).id
        val id = f.tasks.create(
            inbox,
            TaskDraft(
                "Pay rent",
                priority = Priority.HIGH,
                dueDate = LocalDate(2026, 11, 25),
                dueTime = LocalTime(9, 0),
                rrule = "FREQ=MONTHLY;BYMONTHDAY=25;COUNT=12",
                notesMd = "Standing order",
            ),
        ).id
        val after = f.tasks.create(inbox, TaskDraft("After")).id
        val s1 = f.tasks.createSubtask(id, "Check balance").id
        val s2 = f.tasks.createSubtask(id, "Transfer").id
        f.tasks.setPriority(s2, Priority.LOW)
        f.tasks.complete(s1)
        f.tick()

        val done = f.tasks.complete(id)
        val nextId = SeriesIds.next(id)
        assertEquals(nextId, done.nextInstanceId)
        assertEquals(listOf(s2), done.openSubtaskIds)
        assertNotNull(f.task(id).completed_at)

        val n = f.task(nextId)
        assertEquals(inbox, n.list_id)
        assertNull(n.parent_id)
        assertEquals("Pay rent", n.title)
        assertEquals(3, n.priority)
        assertEquals("Standing order", n.notes_md)
        assertEquals("2026-12-25", n.due_date)
        assertEquals(9 * 60L, n.due_time)
        assertEquals("Europe/London", n.time_zone)
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=25;COUNT=11", n.rrule, "COUNT lowered by one (D22)")
        assertEquals("due", n.repeat_from)
        assertEquals(id, n.series_id, "the first instance's id (D21)")
        assertNull(n.completed_at)
        assertNull(n.deleted_at)
        assertEquals(listOf(before, id, nextId, after), f.order(inbox), "just after the completed instance")

        val copies = f.subtasks(nextId)
        assertEquals(listOf(SeriesIds.subtask(nextId, s1), SeriesIds.subtask(nextId, s2)), copies)
        assertEquals(listOf("Check balance", "Transfer"), copies.map { f.task(it).title })
        assertEquals(listOf(0L, 1L), copies.map { f.task(it).priority })
        assertTrue(copies.all { f.task(it).completed_at == null && f.task(it).list_id == inbox })
        // The completed instance keeps its own checklist as it was.
        assertNotNull(f.task(s1).completed_at)
        assertNull(f.task(s2).completed_at)

        // The series goes on from the new instance.
        val third = f.tasks.complete(nextId).nextInstanceId!!
        assertEquals(id, f.task(third).series_id)
        assertEquals("2027-01-25", f.task(third).due_date)
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=25;COUNT=10", f.task(third).rrule)
    }

    @Test
    fun nextInstanceIdsAreFixed() {
        // D21, pinned against Python's uuid.uuid5 so the format can't drift.
        val next = SeriesIds.next("019ab000-0000-7000-8000-000000000001")
        assertEquals("277d7bd1-1ee4-5724-904a-b2fa9f37048d", next)
        assertEquals("4b333006-38ff-5141-a8e5-8c6f5ffe29fd", SeriesIds.subtask(next, "019ab000-0000-7000-8000-000000000002"))
    }

    @Test
    fun aNewInstanceWritesOnlyItsNonDefaultFields() = runTest {
        val f = RepoFixture()
        val id = f.tasks.create(inbox, TaskDraft("Stretch", dueDate = LocalDate(2026, 11, 25), rrule = "FREQ=DAILY")).id
        val sub = f.tasks.createSubtask(id, "Neck").id
        f.tasks.complete(id)
        val next = SeriesIds.next(id)
        fun fields(row: String) = f.db.driver.rows("SELECT field FROM change_log WHERE row_id = ? ORDER BY seq", 1, row).map { it[0] }
        assertEquals(listOf("list_id", "parent_id", "title", "sort_key", "due_date", "rrule", "series_id"), fields(next))
        assertEquals(listOf("list_id", "parent_id", "title", "sort_key"), fields(SeriesIds.subtask(next, sub)))
    }

    @Test
    fun aTaskThatsAlreadyDoneOrReopenedDoesntMakeASecondInstance() = runTest {
        val f = RepoFixture()
        val id = f.tasks.create(inbox, TaskDraft("Bins", dueDate = LocalDate(2026, 11, 24), rrule = "FREQ=WEEKLY")).id
        val next = f.tasks.complete(id).nextInstanceId!!
        f.tasks.setTitle(next, "Bins and recycling")

        // Completing it again keeps the first completion and creates nothing.
        val again = f.tasks.complete(id)
        assertNull(again.nextInstanceId)
        assertTrue(again.undo.isEmpty)

        // Reopened and completed again: the instance that's there stays as it is.
        f.tasks.uncomplete(id)
        val redone = f.tasks.complete(id)
        assertEquals(next, redone.nextInstanceId)
        assertEquals("Bins and recycling", f.task(next).title)
        assertEquals(listOf(id, next), f.order(inbox))
    }

    @Test
    fun undoingTheCompletionRemovesTheNextInstanceAndRedoBringsItBack() = runTest {
        val f = RepoFixture()
        val other = f.tasks.create(inbox, TaskDraft("Other")).id
        val id = f.tasks.create(inbox, TaskDraft("Review budget", dueDate = LocalDate(2026, 11, 30), rrule = "FREQ=MONTHLY;BYMONTHDAY=-1")).id
        f.tasks.createSubtask(id, "Bank")
        f.tasks.createSubtask(id, "Cards")
        val before = f.dump()
        f.tick()
        val done = f.tasks.complete(id)
        val after = f.dump()
        val next = done.nextInstanceId!!
        val copies = f.subtasks(next)
        assertEquals(2, copies.size)
        assertEquals("2026-12-31", f.task(next).due_date)

        f.tick()
        val redo = f.history.undo(done.undo)
        assertNull(f.task(id).completed_at)
        for (row in listOf(next) + copies) assertNotNull(f.task(row).deleted_at, "$row should be a tombstone")
        val newRows = (listOf(next) + copies).toSet()
        assertEquals(before.lines(), f.dump().lines().filterNot { line -> newRows.any { line.contains(" $it ") } })
        assertEquals(listOf(other, id), f.order(inbox))

        f.tick()
        f.history.undo(redo)
        assertEquals(after, f.dump(), "redo restores the instance and its sub-tasks")

        // Undo, then complete again: the same rows come back live and unchecked.
        f.tick()
        f.history.undo(done.undo)
        f.tick()
        val again = f.tasks.complete(id)
        assertEquals(next, again.nextInstanceId)
        assertNull(f.task(next).deleted_at)
        assertEquals(copies, f.subtasks(next))
        assertEquals("2026-12-31", f.task(next).due_date)
    }

    // Ends of a series (D22) -----------------------------------------------------------------

    @Test
    fun countRunsOutAndUntilIsInclusive() = runTest {
        val f = RepoFixture()
        val counted = f.tasks.create(inbox, TaskDraft("Course", dueDate = LocalDate(2026, 11, 24), rrule = "FREQ=WEEKLY;COUNT=2")).id
        val last = f.tasks.complete(counted).nextInstanceId!!
        assertEquals("FREQ=WEEKLY;COUNT=1", f.task(last).rrule)
        val end = f.tasks.complete(last)
        assertNull(end.nextInstanceId, "COUNT=1 has no successor")
        assertEquals(listOf(counted, last), f.order(inbox))

        val until = f.tasks.create(inbox, TaskDraft("Pills", dueDate = LocalDate(2026, 11, 29), rrule = "FREQ=DAILY;UNTIL=20261130")).id
        val onUntil = f.tasks.complete(until).nextInstanceId!!
        assertEquals("2026-11-30", f.task(onUntil).due_date)
        assertNull(f.tasks.complete(onUntil).nextInstanceId)
    }

    // Repeat modes -----------------------------------------------------------------------------

    @Test
    fun fromCompletionCountsFromTheDayItWasDone() = runTest {
        val f = RepoFixture()
        val id = f.tasks.create(
            inbox,
            TaskDraft("Water plants", dueDate = LocalDate(2026, 11, 20), rrule = "FREQ=DAILY;INTERVAL=3", repeatFrom = RepeatFrom.COMPLETION),
        ).id
        f.setLocal(LocalDateTime(2026, 11, 25, 21, 0))
        val next = f.tasks.complete(id).nextInstanceId!!
        assertEquals("2026-11-28", f.task(next).due_date)
        assertEquals("completion", f.task(next).repeat_from)

        // Late in the evening counts as that day in the device's zone, not UTC's.
        f.zone = TimeZone.of("Asia/Kolkata")
        f.setLocal(LocalDateTime(2026, 11, 29, 0, 30))
        assertEquals("2026-12-02", f.task(f.tasks.complete(next).nextInstanceId!!).due_date)
    }

    @Test
    fun aRepeatWithNoDueDateCountsFromToday() = runTest {
        val f = RepoFixture()
        val id = f.tasks.create(inbox, TaskDraft("Back up laptop", rrule = "FREQ=WEEKLY")).id
        f.setLocal(LocalDateTime(2026, 11, 25, 12, 0))
        assertEquals("2026-12-02", f.task(f.tasks.complete(id).nextInstanceId!!).due_date)
    }

    // Rules --------------------------------------------------------------------------------------

    @Test
    fun rulesAreValidatedAndStoredCanonically() = runTest {
        val f = RepoFixture()
        val id = f.tasks.create(inbox, TaskDraft("Gym", rrule = "byday=we,mo;freq=weekly")).id
        assertEquals("FREQ=WEEKLY;BYDAY=MO,WE", f.task(id).rrule)
        f.tasks.setRepeat(id, "RRULE:FREQ=MONTHLY;BYDAY=-1FR", RepeatFrom.DUE)
        assertEquals("FREQ=MONTHLY;BYDAY=-1FR", f.task(id).rrule)

        val logged = f.logSize()
        assertFailsWith<RepeatRuleException> { f.tasks.setRepeat(id, "FREQ=HOURLY", RepeatFrom.DUE) }
        assertFailsWith<IllegalArgumentException> { f.tasks.create(inbox, TaskDraft("Bad", rrule = "FREQ=WEEKLY;BYMONTH=2")) }
        assertEquals(logged, f.logSize(), "nothing written")
    }

    @Test
    fun aRuleThisVersionCantReadCompletesWithoutASuccessor() = runTest {
        val f = RepoFixture()
        val id = f.tasks.create(inbox, TaskDraft("From a newer app", dueDate = LocalDate(2026, 11, 24))).id
        // As if synced from a version that supports more of RFC 5545.
        f.engine.write(listOf(FieldEdit.text("task", id, "rrule", "FREQ=MONTHLY;BYSETPOS=-1;BYDAY=MO,TU,WE,TH,FR")))
        val done = f.tasks.complete(id)
        assertNull(done.nextInstanceId)
        assertNotNull(f.task(id).completed_at)
    }

    // Reminders (D7) ----------------------------------------------------------------------------

    @OptIn(ExperimentalTime::class)
    private fun at(date: LocalDate, hour: Int, minute: Int, zone: String): Long =
        LocalDateTime(date, LocalTime(hour, minute)).toInstant(TimeZone.of(zone)).toEpochMilliseconds()

    /** Completes a daily task due on [due] at 08:30 with [reminder], and returns the next instance's reminder. */
    private suspend fun RepoFixture.nextReminder(due: LocalDate, reminder: ReminderSpec): Long {
        val id = tasks.create(inbox, TaskDraft("Meds", dueDate = due, dueTime = LocalTime(8, 30), reminder = reminder, rrule = "FREQ=DAILY")).id
        val next = tasks.complete(id).nextInstanceId!!
        assertEquals(due.plusDays(1).toString(), task(next).due_date)
        return task(next).reminder_at!!
    }

    private fun LocalDate.plusDays(n: Int) = LocalDate.fromEpochDays(toEpochDays() + n)

    @Test
    fun remindersKeepTheirWallTimeAcrossDstChanges() = runTest {
        val hour = 3_600_000L
        // (zone, the day before a change, how long that next day's 08:00 is after this day's)
        val cases = listOf(
            Triple("Europe/London", LocalDate(2026, 3, 28), 23 * hour),
            Triple("Europe/London", LocalDate(2026, 10, 24), 25 * hour),
            Triple("America/New_York", LocalDate(2026, 3, 7), 23 * hour),
            Triple("America/New_York", LocalDate(2026, 10, 31), 25 * hour),
            Triple("Asia/Kolkata", LocalDate(2026, 3, 28), 24 * hour),
            Triple("Asia/Kolkata", LocalDate(2026, 10, 24), 24 * hour),
        )
        for ((zone, day, gap) in cases) {
            val f = RepoFixture(TimeZone.of(zone))
            val absolute = at(day, 8, 0, zone)
            val fromAbsolute = f.nextReminder(day, ReminderSpec.At(absolute))
            val fromOffset = f.nextReminder(day, ReminderSpec.BeforeDue(30))
            val expected = at(day.plusDays(1), 8, 0, zone)
            assertEquals(expected, fromAbsolute, "$zone $day: absolute reminder")
            assertEquals(expected, fromOffset, "$zone $day: offset reminder")
            assertEquals(gap, expected - absolute, "$zone $day")
        }
    }

    @Test
    fun aReminderMovesInTheTasksZoneNotTheDevicesAndByTheDueDatesShift() = runTest {
        val f = RepoFixture(TimeZone.of("Europe/London"))
        val id = f.tasks.create(
            inbox,
            TaskDraft(
                "Call home",
                dueDate = LocalDate(2026, 3, 27),
                rrule = "FREQ=WEEKLY",
                // An absolute reminder the day before the due date.
                reminder = ReminderSpec.At(at(LocalDate(2026, 3, 26), 19, 0, "Europe/London")),
            ),
        ).id
        // The device has travelled; the task's zone still says London (D6).
        f.zone = TimeZone.of("Asia/Kolkata")
        val next = f.task(f.tasks.complete(id).nextInstanceId!!)
        assertEquals("2026-04-03", next.due_date)
        assertEquals("Europe/London", next.time_zone)
        assertEquals(at(LocalDate(2026, 4, 2), 19, 0, "Europe/London"), next.reminder_at, "a week later, at 19:00 BST")
        assertNull(next.reminder_offset_min)
    }

    @Test
    fun aReminderThatLandsInADstGapMovesForward() = runTest {
        val f = RepoFixture(TimeZone.of("Europe/London"))
        val reminder = f.nextReminder(LocalDate(2026, 3, 28), ReminderSpec.At(at(LocalDate(2026, 3, 28), 1, 30, "Europe/London")))
        // 29 March has no 01:30 in London; it resolves to 02:30 BST, which is 01:30 UTC (D6).
        assertEquals(at(LocalDate(2026, 3, 29), 1, 30, "UTC"), reminder)
    }

    // Two devices (D21) -------------------------------------------------------------------------

    @Test
    fun twoDevicesCompletingTheSameInstanceOfflineMakeOneNextInstance() = runTest {
        for (mode in RepeatFrom.entries) {
            val relay = Relay()
            val a = RepoFixture()
            val b = RepoFixture()
            val id = a.tasks.create(
                inbox,
                TaskDraft(
                    "Water plants",
                    dueDate = LocalDate(2026, 11, 24),
                    dueTime = LocalTime(8, 0),
                    reminder = ReminderSpec.BeforeDue(15),
                    rrule = "FREQ=DAILY;INTERVAL=3",
                    repeatFrom = mode,
                    notesMd = "Balcony first",
                ),
            ).id
            a.tasks.createSubtask(id, "Balcony")
            a.tasks.createSubtask(id, "Kitchen")
            a.sync(relay)
            b.sync(relay)
            assertEquals(a.dump(), b.dump())

            // Offline, on different days.
            a.setLocal(LocalDateTime(2026, 11, 25, 10, 0))
            b.setLocal(LocalDateTime(2026, 11, 26, 19, 0))
            val fromA = a.tasks.complete(id).nextInstanceId
            val fromB = b.tasks.complete(id).nextInstanceId
            assertEquals(fromA, fromB, mode.name)
            val next = fromA!!

            repeat(3) {
                a.sync(relay)
                b.sync(relay)
            }
            assertEquals(a.engine.dump(withClocks = true), b.engine.dump(withClocks = true), "$mode: converged")
            for (d in listOf(a, b)) {
                assertEquals(listOf(id, next), d.order(inbox), "$mode: one next instance")
                assertEquals(2, d.subtasks(next).size, "$mode: one checklist")
                assertEquals(2, d.subtasks(id).size)
                val rows = d.db.queries.repoQueries.liveTasksOfList(inbox).executeAsList()
                assertEquals(6, rows.size, "$mode: two instances with two sub-tasks each, nothing else")
            }
            val n = a.task(next)
            val due = LocalDate.parse(n.due_date!!)
            when (mode) {
                RepeatFrom.DUE -> assertEquals(LocalDate(2026, 11, 27), due)
                // Each device counted from its own day; the later edit wins, field by field.
                RepeatFrom.COMPLETION -> assertEquals(LocalDate(2026, 11, 29), due)
            }
            assertEquals(at(due, 7, 45, "Europe/London"), n.reminder_at, "$mode: the reminder matches the winning due date")
        }
    }
}
