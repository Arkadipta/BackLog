package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.model.CalendarDay
import com.backlog.model.RepeatFrom
import com.backlog.model.Reminder
import com.backlog.sync.FakeWorker
import com.backlog.sync.SyncDevice
import com.backlog.sync.SyncSecret
import com.backlog.sync.assertSynced
import com.backlog.sync.settle
import com.backlog.sync.tick
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/** The calendar (5.1): days, all-day and timed tasks, ghosts (D26) and rescheduling. */
class CalendarTest {
    private val inbox = Seeds.INBOX_ID

    /** Wednesday 25 Nov 2026, noon in London. */
    private val today = LocalDate(2026, 11, 25)

    private fun d(text: String) = LocalDate.parse(text)

    private fun fixture() = RepoFixture().apply { setLocal(LocalDateTime(today, LocalTime(12, 0))) }

    private suspend fun RepoFixture.add(
        title: String,
        date: LocalDate?,
        time: LocalTime? = null,
        rrule: String? = null,
        from: RepeatFrom = RepeatFrom.DUE,
        list: String = inbox,
    ): String = tasks.create(list, TaskDraft(title, dueDate = date, dueTime = time, rrule = rrule, repeatFrom = from)).id

    private suspend fun RepoFixture.range(from: LocalDate, to: LocalDate, completed: Boolean = false): List<CalendarDay> =
        dates.calendarRange(from, to, completed).first()

    /** Each day that has something, as "title" or "~title" for a ghost, all-day then timed. */
    private fun List<CalendarDay>.titles(): Map<String, List<String>> =
        filter { it.entries.isNotEmpty() }
            .associate { day -> day.date.toString() to day.entries.map { (if (it.isGhost) "~" else "") + it.task.title } }

    /** The dates a task's ghosts are on. */
    private fun List<CalendarDay>.ghostsOf(title: String): List<String> =
        flatMap { day -> day.entries.filter { it.isGhost && it.task.title == title }.map { day.date.toString() } }

    // Days ----------------------------------------------------------------------------

    @Test
    fun everyDayOfTheRangeWithAllDayTasksInTheBandAndTimedOnesByTime() = runTest {
        val f = fixture()
        val work = f.lists.create("Work").id
        f.add("afternoon", today, LocalTime(15, 0))
        f.add("morning", today, LocalTime(9, 30))
        f.add("work all day", today, list = work)
        f.add("inbox all day", today)
        f.add("tuesday", d("2026-11-24"))
        f.add("undated", null)
        f.add("next month", d("2026-12-01"))
        val parent = f.add("parent", d("2026-11-27"))
        f.tasks.createSubtask(parent, "sub-task")
        f.tasks.setDue(f.task(parent).id, d("2026-11-27"), null)

        val days = f.range(d("2026-11-23"), d("2026-11-29"))
        assertEquals((23..29).map { d("2026-11-$it") }, days.map { it.date })
        val wed = days.single { it.date == today }
        // All-day tasks in the sidebar's list order (the Inbox first), then timed ones by time.
        assertEquals(listOf("inbox all day", "work all day"), wed.allDay.map { it.task.title })
        assertEquals(listOf("morning", "afternoon"), wed.timed.map { it.task.title })
        // Sub-tasks never appear, as in Today and Planned (D10).
        assertEquals(
            mapOf(
                "2026-11-24" to listOf("tuesday"),
                "2026-11-25" to listOf("inbox all day", "work all day", "morning", "afternoon"),
                "2026-11-27" to listOf("parent"),
            ),
            days.titles(),
        )
        assertEquals(1, days.single { it.date == d("2026-11-27") }.allDay.single().summary.progress?.total)
        assertFailsWith<IllegalArgumentException> { f.dates.calendarRange(today, d("2026-11-24"), false) }
    }

    @Test
    fun completedTasksShowOnlyWhenAskedAfterTheOpenOnes() = runTest {
        val f = fixture()
        val done = f.add("done", today)
        f.add("open", today)
        f.tasks.complete(done)
        f.add("deleted", today).also { f.tasks.delete(it) }

        assertEquals(mapOf("2026-11-25" to listOf("open")), f.range(today, today).titles())
        assertEquals(mapOf("2026-11-25" to listOf("open", "done")), f.range(today, today, completed = true).titles())
    }

    @Test
    fun theRangeFollowsWritesAndMidnight() = runTest {
        val f = fixture()
        f.add("daily", d("2026-11-24"), rrule = "FREQ=DAILY")
        val days = record(f.dates.calendarRange(d("2026-11-23"), d("2026-11-27"), false))
        // Overdue: the real one on its date, ghosts from today on.
        assertEquals(
            mapOf(
                "2026-11-24" to listOf("daily"),
                "2026-11-25" to listOf("~daily"),
                "2026-11-26" to listOf("~daily"),
                "2026-11-27" to listOf("~daily"),
            ),
            days.last.titles(),
        )
        f.add("new", d("2026-11-23"))
        assertEquals(listOf("new"), days.last.titles()["2026-11-23"])

        f.setLocal(LocalDateTime(d("2026-11-26"), LocalTime(0, 0, 1)))
        f.dates.timeChanged()
        assertEquals(listOf("2026-11-26", "2026-11-27"), days.last.ghostsOf("daily"))
    }

    @Test
    fun upcomingDaysStartTodayAndMoveOnAtMidnight() = runTest {
        val f = fixture()
        f.add("today", today)
        f.add("in a week", d("2026-12-02"))
        val days = record(f.dates.upcoming(7, false))
        assertEquals((25..30).map { d("2026-11-$it") } + d("2026-12-01"), days.last.map { it.date })
        assertEquals(mapOf("2026-11-25" to listOf("today")), days.last.titles())

        f.setLocal(LocalDateTime(d("2026-11-26"), LocalTime(0, 0, 1)))
        f.dates.timeChanged()
        assertEquals(d("2026-11-26"), days.last.first().date)
        assertEquals(mapOf("2026-12-02" to listOf("in a week")), days.last.titles())
        assertFailsWith<IllegalArgumentException> { f.dates.upcoming(0, false) }
    }

    // Ghosts (D26) --------------------------------------------------------------------

    /**
     * Ghosts match the rule for the next three months: each is the date that
     * completing every instance on its due date gives, done here for real.
     */
    @Test
    fun ghostsMatchTheRepeatRuleForTheNextThreeMonths() = runTest {
        val rules = listOf(
            "FREQ=DAILY" to today,
            "FREQ=WEEKLY;BYDAY=TU,TH" to d("2026-11-26"),
            "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO" to d("2026-11-30"),
            "FREQ=DAILY;BYDAY=MO,TU,WE,TH,FR" to today,
            "FREQ=MONTHLY;BYMONTHDAY=-1" to d("2026-11-30"),
            "FREQ=MONTHLY;BYMONTHDAY=31" to d("2026-12-31"),
            "FREQ=MONTHLY;BYDAY=2MO" to d("2026-12-14"),
            "FREQ=MONTHLY;BYDAY=-1FR" to d("2026-11-27"),
            "FREQ=MONTHLY" to d("2026-11-29"),
            "FREQ=YEARLY" to d("2026-12-25"),
            "FREQ=DAILY;COUNT=4" to today,
            "FREQ=WEEKLY;UNTIL=20261231" to d("2026-11-26"),
            "FREQ=DAILY;INTERVAL=3" to d("2026-11-26"),
        )
        val end = today.plus(3, DateTimeUnit.MONTH)
        for (from in RepeatFrom.entries) {
            for ((rule, due) in rules) {
                val f = fixture()
                f.add("t", due, rrule = rule, from = from)
                val ghosts = f.range(today, end).ghostsOf("t")
                assertEquals(completedOnTime(f, end), ghosts, "$rule from $from")
                assertTrue(ghosts.all { d(it) > due }, "$rule: a ghost on or before the real one")
            }
        }

        // Hand-checked against the rule, so the walk above isn't checking itself.
        val f = fixture()
        f.add("last day", d("2026-11-30"), rrule = "FREQ=MONTHLY;BYMONTHDAY=-1")
        f.add("2nd monday", d("2026-12-14"), rrule = "FREQ=MONTHLY;BYDAY=2MO")
        f.add("4 times", today, rrule = "FREQ=DAILY;COUNT=4")
        f.add("tue thu", d("2026-11-26"), rrule = "FREQ=WEEKLY;BYDAY=TU,TH")
        val days = f.range(today, end)
        assertEquals(listOf("2026-12-31", "2027-01-31"), days.ghostsOf("last day"))
        assertEquals(listOf("2027-01-11", "2027-02-08"), days.ghostsOf("2nd monday"))
        assertEquals(listOf("2026-11-26", "2026-11-27", "2026-11-28"), days.ghostsOf("4 times"))
        val tueThu = generateSequence(d("2026-11-27")) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= end }
            .filter { it.dayOfWeek == DayOfWeek.TUESDAY || it.dayOfWeek == DayOfWeek.THURSDAY }
            .map { it.toString() }.toList()
        assertEquals(tueThu, days.ghostsOf("tue thu"))
    }

    /** Completes the series' open instance on its due date until one is due after [end]; the due dates of the instances created. */
    @OptIn(ExperimentalTime::class)
    private suspend fun completedOnTime(f: RepoFixture, end: LocalDate): List<String> {
        val out = mutableListOf<String>()
        var id = f.db.queries.repoQueries.liveTopLevel(inbox).executeAsList().single().id
        while (true) {
            val due = d(f.task(id).due_date!!)
            f.clock.set(LocalDateTime(due, LocalTime(12, 0)).toInstant(f.zone).toEpochMilliseconds())
            val next = f.tasks.complete(id).nextInstanceId ?: break
            val date = d(f.task(next).due_date!!)
            if (date > end) break
            out += date.toString()
            id = next
        }
        return out
    }

    @Test
    fun ghostsAreFutureOccurrencesOfTheCurrentInstanceOnly() = runTest {
        val f = fixture()
        // Overdue from completion: completing it today makes the next one, so ghosts count from today.
        f.add("water plants", d("2026-11-20"), rrule = "FREQ=DAILY;INTERVAL=3", from = RepeatFrom.COMPLETION)
        // Overdue from the due date: the series keeps its dates, drawn from today on.
        f.add("standup", d("2026-11-23"), rrule = "FREQ=WEEKLY;BYDAY=MO,WE")
        val done = f.add("done weekly", d("2026-11-18"), rrule = "FREQ=WEEKLY")
        f.tasks.complete(done)
        val days = f.range(d("2026-11-16"), d("2026-12-06"), completed = true)
        assertEquals(listOf("2026-11-28", "2026-12-01", "2026-12-04"), days.ghostsOf("water plants"))
        assertEquals(listOf("2026-11-25", "2026-11-30", "2026-12-02"), days.ghostsOf("standup"))
        // The completed instance stays on its day; the ghosts come from the new open one.
        assertEquals(listOf("done weekly"), days.titles()["2026-11-18"])
        // The next instance it made, open on the 25th, before the standup's ghost.
        assertEquals(listOf("done weekly", "~standup"), days.titles()["2026-11-25"])
        assertEquals(listOf("2026-12-02"), days.ghostsOf("done weekly"))

        // Reopening the old instance leaves two open ones; only the later one has ghosts.
        f.tasks.uncomplete(done)
        val again = f.range(d("2026-11-16"), d("2026-12-06"))
        assertEquals(listOf("2026-12-02"), again.ghostsOf("done weekly"))

        // A ghost's id says which day it's on; it sits at its instance's time.
        f.add("timed", d("2026-11-26"), LocalTime(8, 0), rrule = "FREQ=DAILY")
        val ghost = f.range(d("2026-11-27"), d("2026-11-27")).single().timed.single()
        assertTrue(ghost.isGhost)
        assertEquals("${ghost.task.id}@2026-11-27", ghost.id)
        assertEquals(LocalTime(8, 0), ghost.task.dueTime)
    }

    @Test
    fun aDayListsOpenTasksThenGhostsThenCompletedOnes() = runTest {
        val f = fixture()
        f.add("ghost", today, rrule = "FREQ=DAILY")
        val done = f.add("done", d("2026-11-26"))
        f.tasks.complete(done)
        f.add("open", d("2026-11-26"))
        assertEquals(listOf("open", "~ghost", "done"), f.range(d("2026-11-26"), d("2026-11-26"), true).titles()["2026-11-26"])
    }

    // Rescheduling --------------------------------------------------------------------

    @Test
    fun rescheduleMovesTheDayAndKeepsTheTimeUnlessGivenOne() = runTest {
        val f = fixture()
        val allDay = f.add("all day", today)
        val timed = f.add("timed", today, LocalTime(9, 0))

        f.tasks.reschedule(allDay, d("2026-11-27"), null)
        assertEquals("2026-11-27", f.task(allDay).due_date)
        assertNull(f.task(allDay).due_time)

        f.tasks.reschedule(timed, d("2026-11-27"), null)
        assertEquals("2026-11-27", f.task(timed).due_date)
        assertEquals(9 * 60L, f.task(timed).due_time)

        f.tasks.reschedule(allDay, d("2026-11-28"), LocalTime(14, 30))
        assertEquals(14 * 60L + 30, f.task(allDay).due_time)
        assertEquals("Europe/London", f.task(allDay).time_zone)

        assertEquals(
            mapOf("2026-11-27" to listOf("timed"), "2026-11-28" to listOf("all day")),
            f.range(today, d("2026-11-29")).titles(),
        )
        f.assertUndoable { f.tasks.reschedule(timed, d("2026-12-01"), LocalTime(18, 0)) }
        // Moving it where it is (the redo left it on 1 Dec) writes nothing.
        assertTrue(f.tasks.reschedule(timed, d("2026-12-01"), null).isEmpty)
    }

    @Test
    @OptIn(ExperimentalTime::class)
    fun anOffsetReminderFollowsAndAnAbsoluteOneStays() = runTest {
        val f = fixture()
        val zone = TimeZone.of("Europe/London")
        val offset = f.tasks.create(inbox, TaskDraft("offset", dueDate = today, dueTime = LocalTime(10, 0), reminder = ReminderSpec.BeforeDue(30))).id
        val at = LocalDateTime(today, LocalTime(8, 0)).toInstant(zone).toEpochMilliseconds()
        val absolute = f.tasks.create(inbox, TaskDraft("absolute", dueDate = today, reminder = ReminderSpec.At(at))).id

        f.tasks.reschedule(offset, d("2026-11-27"), null)
        f.tasks.reschedule(absolute, d("2026-11-27"), null)
        val moved = f.range(d("2026-11-27"), d("2026-11-27")).single()
        val followed = assertIs<Reminder.BeforeDue>(moved.timed.single().task.reminder)
        assertEquals(LocalDateTime(d("2026-11-27"), LocalTime(9, 30)).toInstant(zone).toEpochMilliseconds(), followed.atMillis)
        assertEquals(at, moved.allDay.single().task.reminder?.atMillis)
    }

    @Test
    fun aRescheduleSyncsToTheOtherDevice() = runTest {
        val secret = SyncSecret.generate()
        val server = FakeWorker(token = secret.authToken)
        val mac = SyncDevice(server, "Mac", secret = secret)
        val phone = SyncDevice(server, "Phone", secret = secret)
        val date = LocalDate(2026, 11, 25)
        val id = mac.tasks.create(inbox, TaskDraft("dentist", dueDate = date, dueTime = LocalTime(9, 0))).id
        settle(mac, phone)

        tick(server, mac, phone)
        mac.tasks.reschedule(id, d("2026-11-27"), null)
        settle(mac, phone)
        assertSynced(mac, phone)
        val days = phone.f.dates.calendarRange(date, d("2026-11-27"), false).first()
        assertEquals(mapOf("2026-11-27" to listOf("dentist")), days.titles())
        assertEquals(LocalTime(9, 0), days.last().timed.single().task.dueTime)
    }
}
