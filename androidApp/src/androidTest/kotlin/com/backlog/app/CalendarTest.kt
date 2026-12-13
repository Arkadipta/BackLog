package com.backlog.app

import android.text.format.DateFormat
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.app.ui.calendar.CalendarMonths
import com.backlog.app.ui.calendar.GHOST_REFUSAL
import com.backlog.app.ui.calendar.dayDescription
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.model.CalendarDay
import com.backlog.model.TaskItem
import com.backlog.repo.ReminderSpec
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/** The calendar (5.2): the grid and its dots, the agenda, ghosts, and dragging a task to another day. */
@RunWith(AndroidJUnit4::class)
class CalendarTest : AppHarness() {
    private val inbox get() = lists().first { it.isInbox }.id
    private val today: LocalDate get() = runBlocking { data.dates.currentDate.first() }
    private val formats: DateFormats by lazy {
        val locale = Locale.getDefault()
        DateFormats.of(locale, DateFormat.is24HourFormat(context)) { DateFormat.getBestDateTimePattern(locale, it) }
    }

    private fun add(title: String, date: LocalDate? = null, time: LocalTime? = null, rrule: String? = null) =
        runBlocking { data.tasks.create(inbox, TaskDraft(title, dueDate = date, dueTime = time, rrule = rrule)).id }

    private fun task(id: String): TaskItem = runBlocking { data.tasks.detail(id).first()!!.task }

    private fun values(): Map<String, Map<String, String>> = runBlocking {
        data.dump().associate { row -> "${row.table}/${row.id}" to row.fields.associate { it.name to it.json } }
    }

    /** What the shared core gives for these days: what the Mac's calendar reads too. */
    private fun shared(from: LocalDate, to: LocalDate, completed: Boolean = false): List<CalendarDay> =
        runBlocking { data.dates.calendarRange(from, to, completed).first() }

    private fun launchCalendar() {
        launch()
        compose.onNodeWithContentDescription("Calendar").performClick()
        shown(formats.monthAndYear(today))
    }

    /** A day's cell: its description starts with the day's name. */
    private fun hasDay(date: LocalDate) = SemanticsMatcher("the cell of $date") { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith(formats.longDay(date) + ",") }
    }

    private fun cell(date: LocalDate): SemanticsNodeInteraction {
        eventually { compose.onAllNodes(hasDay(date)).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(hasDay(date))
    }

    private fun center(node: SemanticsNodeInteraction): Offset = node.fetchSemanticsNode().boundsInRoot.center

    /** A long press on [from], then a drag to [to], in the root's coordinates. [release] false keeps the finger down. */
    private fun drag(from: Offset, to: Offset, release: Boolean = true, holdMillis: Long = 0) = compose.onRoot().performTouchInput {
        down(from)
        advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
        val steps = 24
        repeat(steps) { moveBy((to - from) / steps.toFloat(), delayMillis = 16) }
        var held = 0L
        while (held < holdMillis) {
            moveBy(Offset(0.5f, 0f), delayMillis = 100)
            held += 100
        }
        if (release) up()
    }

    @Test fun everyDayShowsWhatTheSharedCalendarGives() {
        add("Water plants", today, rrule = "FREQ=DAILY")
        add("Team sync", today.plus(1, DateTimeUnit.DAY), LocalTime(9, 30), rrule = "FREQ=WEEKLY")
        add("Dentist", today.plus(3, DateTimeUnit.DAY), LocalTime(15, 0))
        add("File taxes", today.minus(2, DateTimeUnit.DAY))
        runBlocking { data.tasks.complete(add("Old chore", today)) }
        launchCalendar()

        val grid = CalendarMonths.grid(today, runBlocking { data.dates.firstDayOfWeek.first() })
        val days = shared(grid.first(), grid.last())
        assertEquals(grid, days.map { it.date })
        for (day in days) {
            val expected = dayDescription(day.date, day.date == today, day.entries, formats)
            assertEquals(expected, cell(day.date).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        }
        // Ghosts are there: the daily task's from tomorrow on.
        val tomorrow = today.plus(1, DateTimeUnit.DAY)
        assertTrue(days.first { it.date == tomorrow }.entries.any { it.isGhost && it.task.title == "Water plants" })

        // Today's agenda: the task due today, not the completed one.
        shown("Water plants")
        assertTrue(!isShown("Old chore"))
        // Tomorrow's: the weekly task, with its time, and the daily task's ghost.
        cell(tomorrow).performClick()
        shown(formats.longDay(tomorrow))
        shown("Team sync")
        shown(formats.time(LocalTime(9, 30)))
        compose.onNode(hasContentDescription("Future repeat, Water plants", substring = true)).assertIsDisplayed()
    }

    @Test fun showCompletedShowsTheDaysCompletedTasksAndIsKept() {
        runBlocking { data.tasks.complete(add("Old chore", today)) }
        launchCalendar()
        shown("Nothing due", substring = true)
        compose.onNodeWithContentDescription("More options").performClick()
        shown("Show completed tasks").performClick()
        shown("Old chore")
        assertTrue(settings.calendarShowsCompleted.value)
        compose.onNodeWithContentDescription("More options").performClick()
        shown("Hide completed tasks").performClick()
        gone("Old chore")
    }

    @Test fun aDragMovesATaskToAnotherDayKeepingItsTimeAndUndoRestoresIt() {
        val id = add("Pay rent", today, LocalTime(17, 0))
        runBlocking { data.tasks.setReminder(id, ReminderSpec.BeforeDue(30)) }
        val before = values()
        launchCalendar()
        val target = today.plus(2, DateTimeUnit.DAY)
        drag(center(shown("Pay rent")), center(cell(target)))

        eventually { task(id).dueDate == target }
        with(task(id)) {
            assertEquals("the time stays", LocalTime(17, 0), dueTime)
            val expected = LocalDateTime(target, LocalTime(16, 30)).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()
            assertEquals("the offset reminder follows (D7)", expected, reminder!!.atMillis)
        }
        // The other device would see what the Mac's drop writes: the shared reschedule.
        assertEquals(target, shared(target, target).single().entries.single().date)
        // The agenda stays on today, and the target's dot says so.
        shown("Nothing due", substring = true)
        assertTrue(cell(target).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single().contains("1 task"))

        shown("“Pay rent” is due ${formats.weekdayAndDay(target)}")
        compose.onNodeWithText("Undo").performClick()
        eventually { task(id).dueDate == today }
        val after = values()
        assertEquals(before.keys, after.keys)
        // Values, not stamps: an undo is a new edit (D15).
        for ((row, fields) in before) {
            for ((field, value) in fields) {
                if (!field.endsWith("hlc")) assertEquals("$row.$field", value, after.getValue(row)[field])
            }
        }
    }

    @Test fun aLongPressThatDoesntMoveOpensTheMenu() {
        add("Call bank", today)
        launchCalendar()
        shown("Call bank").performTouchInput { longClick() }
        shown("Reschedule")
        shown("Move to list")
    }

    @Test fun aGhostCantBeMoved() {
        add("Water plants", today, rrule = "FREQ=DAILY")
        val before = values()
        launchCalendar()
        val tomorrow = today.plus(1, DateTimeUnit.DAY)
        cell(tomorrow).performClick()
        val ghost = compose.onNode(hasContentDescription("Future repeat, Water plants", substring = true))
        eventually { isShown(formats.longDay(tomorrow)) }
        ghost.performTouchInput { longClick() }
        shown(GHOST_REFUSAL)
        drag(center(ghost), center(cell(today.plus(3, DateTimeUnit.DAY))))
        compose.waitForIdle()
        assertEquals(before, values())
    }

    @Test fun theArrowsAndTodayTurnTheMonth() {
        launchCalendar()
        val next = CalendarMonths.addingMonths(1, today)
        compose.onNodeWithContentDescription("Next month").performClick()
        shown(formats.monthAndYear(next))
        // The selection goes along, to the same day or the month's last.
        shown(formats.longDay(next))
        compose.onNodeWithContentDescription("Previous month").performClick()
        compose.onNodeWithContentDescription("Previous month").performClick()
        val previous = CalendarMonths.addingMonths(-1, today)
        shown(formats.monthAndYear(previous))
        shown("Today").performClick()
        shown(formats.monthAndYear(today))
        shown(formats.longDay(today))
    }

    @Test fun aTaskHeldOverTheNextArrowTurnsThePageAndDropsInThatMonth() {
        val id = add("Renew passport", today)
        launchCalendar()
        val arrow = center(compose.onNodeWithContentDescription("Next month"))
        val firstWeek = center(cell(CalendarMonths.grid(today, runBlocking { data.dates.firstDayOfWeek.first() })[10]))
        // Over the arrow for 1 s turns one page (after 0.6 s; the next would be at 1.5 s), then off it.
        drag(center(shown("Renew passport")), arrow, release = false, holdMillis = 1_000)
        compose.onRoot().performTouchInput { moveTo(firstWeek) }
        val next = CalendarMonths.firstOfPage(CalendarMonths.page(today) + 1)
        shown(formats.monthAndYear(next))
        // The agenda kept today while the finger was down: its row is the one being dragged.
        shown(formats.longDay(today))
        val target = LocalDate(next.year, next.month, 15)
        val drop = center(cell(target))
        compose.onRoot().performTouchInput {
            moveTo(drop, delayMillis = 100)
            up()
        }
        eventually { task(id).dueDate == target }
        // Then the agenda goes to where the task went.
        shown(formats.longDay(target))
        shown("Renew passport")
    }

    @Test fun quickAddOnTheCalendarIsDueOnTheSelectedDay() {
        launchCalendar()
        val day = today.plus(3, DateTimeUnit.DAY)
        cell(day).performClick()
        shown(formats.longDay(day))
        compose.onNodeWithContentDescription("New task").performClick()
        eventually { isShown("Add") }
        compose.onNode(hasSetTextAction()).performTextInput("Buy stamps")
        shown("Add").performClick()
        eventually { runBlocking { data.tasks.listContents(inbox).first()!!.open.any { it.task.title == "Buy stamps" } } }
        val created = runBlocking { data.tasks.listContents(inbox).first()!!.open.single { it.task.title == "Buy stamps" }.task }
        assertEquals(day, created.dueDate)
        // A typed date still wins.
        compose.onNodeWithContentDescription("New task").performClick()
        eventually { isShown("Add") }
        compose.onNode(hasSetTextAction()).performTextInput("Post letter tomorrow")
        shown("Add").performClick()
        eventually { runBlocking { data.tasks.listContents(inbox).first()!!.open.any { it.task.title == "Post letter" } } }
        val typed = runBlocking { data.tasks.listContents(inbox).first()!!.open.single { it.task.title == "Post letter" }.task }
        assertEquals(today.plus(1, DateTimeUnit.DAY), typed.dueDate)
    }

    private fun shown(text: String, substring: Boolean): SemanticsNodeInteraction {
        val matcher = androidx.compose.ui.test.hasText(text, substring = substring)
        eventually { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher)
    }
}
