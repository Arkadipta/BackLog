package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.model.DueGroup
import com.backlog.model.DueGroup.LATER
import com.backlog.model.DueGroup.OVERDUE
import com.backlog.model.DueGroup.THIS_WEEK
import com.backlog.model.DueGroup.TODAY
import com.backlog.model.DueGroup.TOMORROW
import com.backlog.model.DueSection
import com.backlog.model.SubtaskProgress
import com.backlog.sync.taskText
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Today and Planned (D10): groups, their boundaries, order and rollover. */
class DateViewsTest {
    private val inbox = Seeds.INBOX_ID

    /** Wednesday. With Monday-first weeks the week ends on Sunday 29 Nov. */
    private val wed = LocalDate(2026, 11, 25)

    private suspend fun RepoFixture.due(title: String, date: LocalDate?, time: LocalTime? = null, list: String = inbox): String =
        tasks.create(list, TaskDraft(title, dueDate = date, dueTime = time)).id

    private fun List<DueSection>.titles(): List<Pair<DueGroup, List<String>>> = map { s -> s.group to s.tasks.map { it.task.title } }

    private fun day(d: Int) = LocalDate(2026, 11, d)

    @Test
    fun plannedGroupsByDueDate() = runTest {
        val f = RepoFixture()
        f.setLocal(LocalDateTime(wed, LocalTime(12, 0)))
        f.due("later", LocalDate(2026, 12, 1))
        f.due("sunday", day(29))
        f.due("monday", day(30))
        f.due("thursday", day(26))
        f.due("friday", day(27))
        f.due("today", wed)
        f.due("yesterday", day(24))
        f.due("last month", LocalDate(2026, 10, 2))
        f.due("undated", null)

        assertEquals(
            listOf(
                OVERDUE to listOf("last month", "yesterday"),
                TODAY to listOf("today"),
                TOMORROW to listOf("thursday"),
                THIS_WEEK to listOf("friday", "sunday"),
                LATER to listOf("monday", "later"),
            ),
            record(f.dates.planned()).last.titles(),
        )
        assertEquals(
            listOf(OVERDUE to listOf("last month", "yesterday"), TODAY to listOf("today")),
            record(f.dates.today()).last.titles(),
        )
        assertEquals(3, record(f.dates.todayCount()).last)
    }

    @Test
    fun midnightMovesTasksBetweenGroupsWithoutAReload() = runTest {
        val f = RepoFixture()
        f.setLocal(LocalDateTime(wed, LocalTime(23, 59, 59)))
        f.due("wed", wed)
        f.due("thu", day(26))
        f.due("fri", day(27))
        f.due("mon", day(30))

        val planned = record(f.dates.planned())
        val today = record(f.dates.today())
        val count = record(f.dates.todayCount())
        val date = record(f.dates.currentDate)
        assertEquals(
            listOf(TODAY to listOf("wed"), TOMORROW to listOf("thu"), THIS_WEEK to listOf("fri"), LATER to listOf("mon")),
            planned.last.titles(),
        )
        assertEquals(1, count.last)

        // The platform's day-changed signal; DayTickerTest covers the timer.
        f.tick(1_000)
        f.dates.timeChanged()
        assertEquals(day(26), date.last)
        assertEquals(
            listOf(OVERDUE to listOf("wed"), TODAY to listOf("thu"), TOMORROW to listOf("fri"), LATER to listOf("mon")),
            planned.last.titles(),
        )
        assertEquals(listOf(OVERDUE to listOf("wed"), TODAY to listOf("thu")), today.last.titles())
        assertEquals(2, count.last)
    }

    @Test
    fun theWeekEndsOnTheDayBeforeTheLocalesFirstWeekday() = runTest {
        val f = RepoFixture()
        f.setLocal(LocalDateTime(wed, LocalTime(9, 0)))
        f.due("saturday", day(28))
        f.due("sunday", day(29))
        val planned = record(f.dates.planned())
        assertEquals(listOf(THIS_WEEK to listOf("saturday", "sunday")), planned.last.titles())

        val first = record(f.dates.firstDayOfWeek)
        assertEquals(DayOfWeek.MONDAY, first.last)

        f.firstDayOfWeek = DayOfWeek.SUNDAY
        f.dates.timeChanged()
        assertEquals(listOf(THIS_WEEK to listOf("saturday"), LATER to listOf("sunday")), planned.last.titles())
        assertEquals(DayOfWeek.SUNDAY, first.last, "the calendar's weeks follow the same first day (5.2)")

        f.firstDayOfWeek = DayOfWeek.SATURDAY
        f.dates.timeChanged()
        // Saturday-first: the week of Wed 25 runs Sat 21 to Fri 27.
        assertEquals(listOf(LATER to listOf("saturday", "sunday")), planned.last.titles())
    }

    @Test
    fun weekBoundariesFromEveryWeekday() {
        // Monday-first: the week of Mon 23 Nov 2026 runs to Sun 29 Nov.
        val monday = DayOfWeek.MONDAY
        for (d in 23..29) assertEquals(day(29), endOfWeek(day(d), monday), "from $d Nov")
        // On the last day of the week, tomorrow starts the next one and This week is empty.
        assertEquals(TOMORROW, dueGroupOf(day(30), day(29), monday))
        assertEquals(LATER, dueGroupOf(LocalDate(2026, 12, 1), day(29), monday))
        // On the second-to-last day, tomorrow is the week's last day.
        assertEquals(TOMORROW, dueGroupOf(day(29), day(28), monday))
        assertEquals(LATER, dueGroupOf(day(30), day(28), monday))
        // Sunday-first weeks end on Saturday.
        assertEquals(day(28), endOfWeek(day(22), DayOfWeek.SUNDAY))
        assertEquals(day(28), endOfWeek(day(28), DayOfWeek.SUNDAY))
        assertEquals(LocalDate(2026, 12, 5), endOfWeek(day(29), DayOfWeek.SUNDAY))
        // Across a month and a year end.
        assertEquals(LocalDate(2027, 1, 3), endOfWeek(LocalDate(2026, 12, 30), monday))
        assertEquals(THIS_WEEK, dueGroupOf(LocalDate(2027, 1, 3), LocalDate(2026, 12, 31), monday))
    }

    @Test
    fun overdueMeansBeforeTodayNotPastTheTime() = runTest {
        val f = RepoFixture()
        f.setLocal(LocalDateTime(wed, LocalTime(18, 0)))
        f.due("this morning", wed, LocalTime(8, 0))
        f.due("last night", day(24), LocalTime(23, 59))
        assertEquals(
            listOf(OVERDUE to listOf("last night"), TODAY to listOf("this morning")),
            record(f.dates.today()).last.titles(),
        )
    }

    @Test
    fun aDayListsAllDayTasksFirstThenByTimeThenListOrder() = runTest {
        val f = RepoFixture()
        f.setLocal(LocalDateTime(wed, LocalTime(7, 0)))
        val work = f.lists.create("Work").id
        val home = f.lists.create("Home").id
        f.due("home 9:00", wed, LocalTime(9, 0), home)
        f.due("work 9:00", wed, LocalTime(9, 0), work)
        f.due("inbox 9:00", wed, LocalTime(9, 0))
        f.due("work 8:00", wed, LocalTime(8, 0), work)
        f.due("home all-day", wed, list = home)
        f.due("work all-day b", wed, list = work)
        val first = f.due("work all-day a", wed, list = work)
        f.tasks.reorder(first, null)

        val expected = listOf(
            "work all-day a", "work all-day b", "home all-day",
            "work 8:00",
            "inbox 9:00", "work 9:00", "home 9:00",
        )
        val today = record(f.dates.today())
        assertEquals(listOf(TODAY to expected), today.last.titles())

        // The sidebar order decides between lists.
        f.lists.reorder(home, null)
        assertEquals(
            listOf(
                "home all-day", "work all-day a", "work all-day b",
                "work 8:00",
                "home 9:00", "inbox 9:00", "work 9:00",
            ),
            today.last.single().tasks.map { it.task.title },
        )
    }

    @Test
    fun onlyOpenDatedLiveTopLevelTasksAppear() = runTest {
        val f = RepoFixture()
        f.setLocal(LocalDateTime(wed, LocalTime(9, 0)))
        val parent = f.due("parent", wed)
        val sub = f.tasks.createSubtask(parent, "dated sub-task").id
        f.tasks.setDue(sub, wed, null)
        f.tasks.complete(f.tasks.createSubtask(parent, "done sub-task").id)
        f.tasks.complete(f.due("completed", wed))
        f.tasks.delete(f.due("deleted", wed))
        f.engine.write(listOf(taskText(f.due("bad date", wed), "due_date", "2026-02-30")))
        val work = f.lists.create("Work").id
        f.due("in a deleted list", wed, list = work)
        f.lists.delete(work)

        val today = record(f.dates.today()).last
        assertEquals(listOf(TODAY to listOf("parent")), today.titles())
        assertEquals(SubtaskProgress(1, 2), today.single().tasks.single().progress)
        assertEquals(listOf(TODAY to listOf("parent")), record(f.dates.planned()).last.titles())
        assertEquals(1, record(f.dates.todayCount()).last)
    }

    @Test
    fun viewsReEmitAfterWrites() = runTest {
        val f = RepoFixture()
        f.setLocal(LocalDateTime(wed, LocalTime(9, 0)))
        val planned = record(f.dates.planned())
        val count = record(f.dates.todayCount())
        assertTrue(planned.last.isEmpty())
        assertEquals(0, count.last)

        val id = f.due("pay rent", day(26))
        assertEquals(listOf(TOMORROW to listOf("pay rent")), planned.last.titles())
        assertEquals(0, count.last)
        f.tasks.setDue(id, wed, null)
        assertEquals(listOf(TODAY to listOf("pay rent")), planned.last.titles())
        assertEquals(1, count.last)
        f.tasks.complete(id)
        assertTrue(planned.last.isEmpty())
        assertEquals(0, count.last)
        f.tasks.createSubtask(f.due("pack", wed), "socks")
        assertEquals(SubtaskProgress(0, 1), planned.last.single().tasks.single().progress, "a sub-task write re-emits its parent's row")
    }

    @Test
    fun aTimeZoneChangeMovesTheDate() = runTest {
        val f = RepoFixture(TimeZone.of("Europe/London"))
        f.setLocal(LocalDateTime(wed, LocalTime(23, 0)))
        f.due("wed", wed)
        f.due("thu", day(26))
        val today = record(f.dates.today())
        assertEquals(listOf(TODAY to listOf("wed")), today.last.titles())

        // Landing in Tokyo: the same instant is 08:00 on Thursday there.
        f.zone = TimeZone.of("Asia/Tokyo")
        f.dates.timeChanged()
        assertEquals(day(26), record(f.dates.currentDate).last)
        assertEquals(listOf(OVERDUE to listOf("wed"), TODAY to listOf("thu")), today.last.titles())
    }
}
