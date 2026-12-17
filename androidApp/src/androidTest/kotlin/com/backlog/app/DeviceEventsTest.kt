package com.backlog.app

import android.text.format.DateFormat
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.app.data.AppSettings
import com.backlog.app.data.DataState
import com.backlog.app.events.EventText
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.model.DeviceCalendar
import com.backlog.model.DeviceEvent
import com.backlog.model.EventReply
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * The phone's calendar events (5.27, D51), from a fake source: Today's
 * Schedule (as grouped rows since 5.30, D53) and the calendar's agenda show
 * them, only Today's line counts them, they never act like tasks, and
 * Settings chooses which show.
 */
@RunWith(AndroidJUnit4::class)
class DeviceEventsTest : AppHarness() {
    private val inbox get() = lists().first { it.isInbox }.id
    private val today: LocalDate get() = runBlocking { data.dates.currentDate.first() }
    private val zone = TimeZone.currentSystemDefault()
    private val formats: DateFormats by lazy {
        val locale = Locale.getDefault()
        DateFormats.of(locale, DateFormat.is24HourFormat(context)) { DateFormat.getBestDateTimePattern(locale, it) }
    }

    private val work = DeviceCalendar("1", "Work", "me@work.example", 0xFF3F51B5.toInt())
    private val birthdays = DeviceCalendar("2", "Birthdays", "me@mail.example", 0xFF8E24AA.toInt())

    private fun at(date: LocalDate, hour: Int, minute: Int = 0) =
        LocalDateTime(date, LocalTime(hour, minute)).toInstant(zone).toEpochMilliseconds()

    private var next = 1L

    private fun timed(title: String, start: Long, end: Long, calendar: DeviceCalendar = work, reply: EventReply = EventReply.NONE) =
        DeviceEvent.timed("${next++}@$start", calendar.id, title, null, calendar.color, start, end, reply)

    private fun allDay(title: String, date: LocalDate, calendar: DeviceCalendar = birthdays) =
        DeviceEvent.allDay("${next++}@0", calendar.id, title, null, calendar.color, date, date, EventReply.NONE)

    private fun show(vararg all: DeviceEvent) {
        events.calendars.value = listOf(work, birthdays)
        events.events.value = all.toList()
        settings.setShowsEvents(true)
    }

    private fun add(title: String, date: LocalDate) = runBlocking { data.tasks.create(inbox, TaskDraft(title, dueDate = date)).id }

    /** An event's line or chip: TalkBack's words start "Event, <title>,". */
    private fun isEvent(title: String) = SemanticsMatcher("the event $title") { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("Event, $title,") }
    }

    private fun eventShown(title: String) = compose.onAllNodes(isEvent(title)).fetchSemanticsNodes().isNotEmpty()

    private fun event(title: String): SemanticsNodeInteraction {
        eventually { eventShown(title) }
        return compose.onNode(isEvent(title))
    }

    private fun description(title: String) = event(title).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()

    private fun top(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().boundsInRoot.top

    private fun openToday(count: Int) {
        eventually { compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Today, ${taskCount(count)}"))).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Today, ${taskCount(count)}").performClick()
        // The line under the title: "Thu 17 Dec · 1 task", then its events (D53).
        shown("${formats.weekdayAndDay(today)} · ${taskCount(count)}", substring = true)
    }

    private fun taskCount(n: Int) = if (n == 1) "1 task" else "$n tasks"

    /** Today's line under its title (D53): "Thu 17 Dec · 1 task", then " · 2 events" while the Schedule shows. */
    private fun todayLine(): String {
        val matcher = androidx.compose.ui.test.hasText("${formats.weekdayAndDay(today)} · ", substring = true)
        eventually { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onAllNodes(matcher).fetchSemanticsNodes().first().config[SemanticsProperties.Text].joinToString("") { it.text }
    }

    private fun spokenOf(event: DeviceEvent, calendar: DeviceCalendar?, ended: Boolean = false, inProgress: Boolean = false) =
        EventText.spoken(event, calendar, formats, ended = ended, inProgress = inProgress)

    private fun back() = compose.onNodeWithContentDescription("Back").performClick()

    private fun hasDay(date: LocalDate) = SemanticsMatcher("the cell of $date") { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith(formats.longDay(date) + ",") }
    }

    private fun cell(date: LocalDate): SemanticsNodeInteraction {
        eventually { compose.onAllNodes(hasDay(date)).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(hasDay(date))
    }

    private fun center(node: SemanticsNodeInteraction): Offset = node.fetchSemanticsNode().boundsInRoot.center

    private fun openCalendar() {
        compose.onNodeWithContentDescription("Calendar").performClick()
        shown(formats.monthAndYear(today))
    }

    @Test fun todayAndTheAgendaShowEventsAndOnlyTodaysLineCountsThem() {
        add("Pay rent", today)
        val standup = timed("Standup", at(today, 10), at(today, 10, 30))
        show(standup, allDay("Sam’s birthday", today))
        launch()
        // Home's tile and the shared count are the tasks' alone.
        openToday(1)
        assertEquals(1, runBlocking { data.dates.todayCount().first() })

        // The label row and its count, and the one place events are counted (D53).
        shown("Schedule")
        shown("2 events")
        eventually { todayLine() == "${formats.weekdayAndDay(today)} · 1 task · 2 events" }
        val said = description("Standup")
        assertEquals(spokenOf(standup, work, ended = said.endsWith("ended"), inProgress = said.endsWith("now on")), said)
        assertEquals("Event, Sam’s birthday, all day, Birthdays", description("Sam’s birthday"))
        // In the shared order, the all-day event first, and above the tasks.
        assertTrue(top(event("Sam’s birthday")) < top(event("Standup")))
        assertTrue(top(event("Standup")) < top(shown("Pay rent")))
        shown("1 open")
        assertEquals(1, runBlocking { data.dates.todayCount().first() })

        back()
        compose.onNodeWithContentDescription("Today, 1 task").assertExists()
        openCalendar()
        event("Standup")
        event("Sam’s birthday")
        assertTrue(top(event("Standup")) < top(shown("Pay rent")))
        val cell = cell(today).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertTrue(cell, cell.contains("1 task") && cell.contains("2 events"))
        // Planned has no events.
        back()
        compose.onNodeWithContentDescription("Planned, 1 task").performClick()
        shown("1 open")
        assertFalse(isShown("Schedule"))
        assertFalse(eventShown("Standup"))
    }

    @Test fun theAgendaShowsTheScheduleThenTheTasksAndADayWithoutEventsNeither() {
        add("Pay rent", today)
        val tomorrow = today.plus(1, DateTimeUnit.DAY)
        add("Call bank", tomorrow)
        val standup = timed("Standup", at(today, 10), at(today, 10, 30), reply = EventReply.TENTATIVE)
        show(standup, allDay("Sam’s birthday", today))
        launch()
        openCalendar()

        // The Schedule label row with its count, and no Hide or Show: that's Today's (D53).
        val schedule = shown("Schedule")
        shown("2 events")
        assertFalse(isShown("Hide schedule") || compose.onAllNodesWithContentDescription("Hide schedule").fetchSemanticsNodes().isNotEmpty())
        // The events by TalkBack's words, the whole day as it is: the reply, never a state.
        assertEquals(spokenOf(standup, work), description("Standup"))
        assertEquals("Event, Sam’s birthday, all day, Birthdays", description("Sam’s birthday"))
        // Then the Tasks label row and the tasks.
        val tasks = shown("Tasks")
        assertTrue(top(schedule) < top(event("Sam’s birthday")))
        assertTrue(top(event("Sam’s birthday")) < top(event("Standup")))
        assertTrue(top(event("Standup")) < top(tasks))
        assertTrue(top(tasks) < top(shown("Pay rent")))

        // A day without events has neither label row.
        cell(tomorrow).performClick()
        shown("Call bank")
        eventually { !isShown("Schedule") && !isShown("Tasks") }
        assertFalse(eventShown("Standup"))
        // And a day with events and no tasks keeps the empty text, under the Tasks label row.
        cell(today).performClick()
        shown("Schedule")
        compose.runOnIdle { events.events.value = listOf(timed("Dentist", at(tomorrow, 15), at(tomorrow, 15, 30))) }
        cell(tomorrow).performClick()
        event("Dentist")
        shown("1 event")
        assertTrue(top(shown("Tasks")) < top(shown("Call bank")))
    }

    @Test fun aPastEventOnTodaysAgendaIsntFadedAndSaysNoState() {
        val now = System.currentTimeMillis()
        val midnight = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
        assumeTrue(
            "not within 2 hours of midnight",
            midnight - now > 2 * 3_600_000 && now - today.atStartOfDayIn(zone).toEpochMilliseconds() > 2 * 3_600_000,
        )
        // Ended, on, and to come, all in one calendar.
        val ended = timed("Breakfast", now - 90 * 60_000, now - 60 * 60_000)
        val on = timed("Review", now - 5 * 60_000, now + 30 * 60_000)
        val later = timed("Dinner", now + 60 * 60_000, now + 90 * 60_000)
        show(ended, on, later)
        launch()

        // In Today, the ended one is faded and says so (D53): what the agenda must not do.
        openToday(0)
        eventually { description("Breakfast").endsWith(", ended") }
        assertTrue(description("Review").endsWith(", now on"))
        assertTrue("Today fades it", badge("Breakfast") != badge("Dinner"))
        back()

        openCalendar()
        assertEquals(spokenOf(ended, work), description("Breakfast"))
        assertEquals(spokenOf(on, work), description("Review"))
        assertEquals(spokenOf(later, work), description("Dinner"))
        assertEquals("the ended event's badge is as strong as the next one's", badge("Dinner"), badge("Breakfast"))
        assertEquals(badge("Dinner"), badge("Review"))
    }

    /** A pixel of an event row's badge, left of its icon (D53: 4 dp in, a 48 dp slot, the 30 dp badge centred, 8 dp down). */
    private fun badge(title: String): Int {
        val node = event(title)
        val image = node.captureToImage().asAndroidBitmap()
        val density = context.resources.displayMetrics.density
        return image.getPixel((16 * density).toInt(), (32 * density).toInt())
    }

    @Test fun hideLeavesTheLabelRowAndIsKeptOnThisPhone() {
        add("Pay rent", today)
        // No events: no section, and no events in the line.
        settings.setShowsEvents(true)
        events.calendars.value = listOf(work, birthdays)
        launchToRecreate()
        openToday(1)
        assertFalse(isShown("Schedule"))
        assertEquals("${formats.weekdayAndDay(today)} · 1 task", todayLine())

        compose.runOnIdle { events.events.value = listOf(timed("Standup", at(today, 10), at(today, 10, 30)), allDay("Sam’s birthday", today)) }
        event("Standup")
        shown("2 events")
        compose.onNodeWithContentDescription("Hide schedule").performClick()
        eventually { !eventShown("Standup") && !eventShown("Sam’s birthday") }
        // The label row stays, with its count, and the line still counts the events.
        shown("Schedule")
        shown("2 events")
        compose.onNodeWithContentDescription("Show schedule").assertExists()
        assertTrue(todayLine().endsWith(" · 2 events"))
        assertTrue(settings.scheduleCollapsed.value)
        shown("Pay rent")

        // A new container on the same settings, as a new process has: still hidden.
        settings = AppSettings(context, SETTINGS)
        assertTrue(settings.scheduleCollapsed.value)
        recreate(container())
        // The open screen comes back with the activity; if it didn't, open it.
        eventually { isShown("Schedule") || onHome() }
        if (onHome()) openToday(1)
        eventually { compose.onAllNodesWithContentDescription("Show schedule").fetchSemanticsNodes().isNotEmpty() }
        assertFalse(eventShown("Standup"))

        compose.onNodeWithContentDescription("Show schedule").performClick()
        event("Standup")
        event("Sam’s birthday")
        compose.onNodeWithContentDescription("Hide schedule").assertExists()
        assertFalse(settings.scheduleCollapsed.value)
    }

    @Test fun anEventReadsNowOnWhileItsOnThenEnded() {
        val now = System.currentTimeMillis()
        val midnight = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
        assumeTrue("not within 30 minutes of midnight", midnight - now > 30 * 60_000)
        // Starts in 3 s; nothing else changes in the source, so only the strip's timer can turn it on.
        val review = timed("Review", now + 3_000, now + 10 * 60_000)
        show(review)
        val container = launch()
        openToday(0)
        assertFalse(description("Review").contains("now on"))
        compose.waitUntil(15_000) { description("Review").endsWith(", now on") }
        assertEquals(spokenOf(review, work, inProgress = true), description("Review"))

        // The clock passes its end, as ACTION_TIME_CHANGED reports.
        clockOffset = 11 * 60_000
        (container.state.value as DataState.Ready).graph.events.timeChanged()
        eventually { description("Review").endsWith(", ended") }
        assertFalse(description("Review").contains("now on"))
    }

    @Test fun tentativeAndUnansweredInvitationsSaySo() {
        show(
            timed("Standup", at(today, 9), at(today, 9, 15), reply = EventReply.ACCEPTED),
            timed("Offsite", at(today, 13), at(today, 14), reply = EventReply.TENTATIVE),
            timed("Design review", at(today, 15), at(today, 16), reply = EventReply.NEEDS_ACTION),
        )
        launch()
        openToday(0)
        assertTrue(description("Offsite"), description("Offsite").contains(", Work, tentative"))
        assertTrue(description("Design review"), description("Design review").contains(", Work, not responded"))
        val standup = description("Standup")
        assertFalse(standup, standup.contains("tentative") || standup.contains("not responded"))
    }

    @Test fun anEventCantBeTickedSwipedOrDraggedButADropOnItsDayReschedules() {
        val id = add("Call bank", today)
        val inTwo = today.plus(2, DateTimeUnit.DAY)
        show(timed("Lunch", at(today, 13), at(today, 14)), timed("Standup", at(inTwo, 10), at(inTwo, 10, 30)))
        launch()
        openCalendar()
        val lunch = event("Lunch")
        val config = lunch.fetchSemanticsNode().config
        assertFalse("no checkbox", config.contains(SemanticsProperties.ToggleableState))
        assertFalse("no long-press menu", config.contains(SemanticsActions.OnLongClick))
        val before = runBlocking { data.dump() }

        lunch.performTouchInput { longClick() }
        compose.waitForIdle()
        assertFalse(isShown("Reschedule"))
        lunch.performTouchInput { swipeLeft() }
        lunch.performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertFalse(isShown("Reschedule"))

        // A long press that moves lifts nothing.
        val from = center(lunch)
        val to = center(cell(today.plus(3, DateTimeUnit.DAY)))
        compose.onRoot().performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(24) { moveBy((to - from) / 24f, delayMillis = 16) }
        }
        compose.waitForIdle()
        assertFalse(isShown("Drop on another day") || compose.onAllNodes(androidx.compose.ui.test.hasText("Move to", substring = true)).fetchSemanticsNodes().isNotEmpty())
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(before, runBlocking { data.dump() })

        // The 2nd day on has an event; a task dropped there still moves.
        assertTrue(cell(inTwo).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single().contains("1 event"))
        val task = center(shown("Call bank"))
        val target = center(cell(inTwo))
        compose.onRoot().performTouchInput {
            down(task)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(24) { moveBy((target - task) / 24f, delayMillis = 16) }
            up()
        }
        eventually { runBlocking { data.tasks.detail(id).first()!!.task.dueDate } == inTwo }
    }

    @Test fun anEndedEventFadesInTodaysStripAndGoesWithHideEnded() {
        val now = System.currentTimeMillis()
        val midnight = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
        assumeTrue("not within 10 minutes of midnight", midnight - now > 10 * 60_000 && now - today.atStartOfDayIn(zone).toEpochMilliseconds() > 10 * 60_000)
        add("Pay rent", today)
        // One the strip's timer catches, and one the test's clock passes.
        show(timed("Standup", now - 5 * 60_000, now + 3_000), timed("Review", now - 5 * 60_000, now + 2 * 60_000))
        val container = launch()
        openToday(1)
        assertFalse(description("Review").endsWith("ended"))
        // The timer set at the next end, with no polling.
        compose.waitUntil(15_000) { description("Standup").endsWith(", ended") }
        assertFalse(description("Review").endsWith("ended"))

        // The clock jumps past the review's end, as ACTION_TIME_CHANGED reports.
        clockOffset = 3 * 60_000
        (container.state.value as DataState.Ready).graph.events.timeChanged()
        eventually { description("Review").endsWith(", ended") }

        compose.runOnIdle { settings.setHidesEndedEvents(true) }
        eventually { !eventShown("Standup") && !eventShown("Review") }
        assertFalse("the section hides with nothing to show", isShown("Schedule"))
        assertEquals("${formats.weekdayAndDay(today)} · 1 task", todayLine())
        shown("1 open")
        compose.runOnIdle { settings.setHidesEndedEvents(false) }
        eventually { eventShown("Standup") && eventShown("Review") }
    }

    @Test fun settingsChooseCalendarsDeclinedInvitationsAndTheSwitch() {
        show(
            timed("Standup", at(today, 10), at(today, 10, 30)),
            timed("Budget sync", at(today, 15), at(today, 16), reply = EventReply.DECLINED),
            allDay("Sam’s birthday", today),
        )
        launch()
        openToday(0)
        event("Standup")
        event("Budget sync")
        event("Sam’s birthday")
        back()

        compose.onNodeWithContentDescription("Settings").performClick()
        shown("Calendar events")
        shown("me@mail.example").performScrollTo()
        shown("Birthdays").performScrollTo().performClick()
        eventually { settings.hiddenCalendarIds.value == setOf(birthdays.id) }
        back()
        openToday(0)
        event("Budget sync")
        eventually { !eventShown("Sam’s birthday") }
        back()

        compose.onNodeWithContentDescription("Settings").performClick()
        shown("Hide declined invitations").performScrollTo().performClick()
        back()
        openToday(0)
        event("Standup")
        eventually { !eventShown("Budget sync") }
        back()

        compose.onNodeWithContentDescription("Settings").performClick()
        shown("Show calendar events").performScrollTo().performClick()
        eventually { !settings.showsEvents.value }
        gone("Hide declined invitations")
        back()
        openToday(0)
        eventually { !eventShown("Standup") }
        assertFalse(isShown("Schedule"))
        assertEquals("${formats.weekdayAndDay(today)} · 0 tasks", todayLine())
        back()
        openCalendar()
        shown("Nothing due", substring = true)
        assertFalse(eventShown("Standup"))
    }

    @Test fun refusedAccessShowsNothingAndSettingsSaysSo() {
        show(timed("Standup", at(today, 10), at(today, 10, 30)))
        events.granted.value = false
        launch()
        openToday(0)
        assertFalse(isShown("Schedule"))
        assertFalse(eventShown("Standup"))
        assertEquals("${formats.weekdayAndDay(today)} · 0 tasks", todayLine())
        back()
        compose.onNodeWithContentDescription("Settings").performClick()
        shown("Calendar access is off").performScrollTo()
        shown("Open settings")
        assertFalse(isShown("Birthdays"))
        // Granted in the phone's settings, then back to the front.
        events.granted.value = true
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        shown("Birthdays")
        gone("Calendar access is off")
    }

    private fun shown(text: String, substring: Boolean): SemanticsNodeInteraction {
        val matcher = androidx.compose.ui.test.hasText(text, substring = substring)
        eventually { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher)
    }
}
