package com.backlog.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.app.events.EventColorsPreview
import com.backlog.app.remind.ReminderFullScreenBlack
import com.backlog.app.remind.ReminderFullScreenDark
import com.backlog.app.remind.ReminderFullScreenLandscape
import com.backlog.app.remind.ReminderFullScreenLargeText
import com.backlog.app.remind.ReminderFullScreenLight
import com.backlog.app.ui.calendar.CalendarAgendaBlack
import com.backlog.app.ui.calendar.CalendarAgendaDark
import com.backlog.app.ui.calendar.CalendarAgendaLargeText
import com.backlog.app.ui.calendar.CalendarAgendaLight
import com.backlog.app.ui.calendar.CalendarEventsBlack
import com.backlog.app.ui.lists.TodayNoEvents
import com.backlog.app.ui.lists.TodayScheduleHidden
import com.backlog.app.ui.lists.TodaySixEvents
import com.backlog.app.ui.lists.TodaySixEventsLargeText
import com.backlog.app.ui.lists.TodaySixEventsLight
import com.backlog.app.ui.lists.TodayTwoEvents
import com.backlog.app.ui.calendar.CalendarEventsDark
import com.backlog.app.ui.calendar.CalendarEventsLargeText
import com.backlog.app.ui.calendar.CalendarEventsLight
import com.backlog.app.ui.common.BadgesPreview
import com.backlog.app.ui.common.LazySegmentedPreview
import com.backlog.app.ui.common.SegmentedGroupPreview
import com.backlog.app.ui.detail.TaskDetailsEverything
import com.backlog.app.ui.detail.TaskDetailsEverythingBlack
import com.backlog.app.ui.detail.TaskDetailsLargeText
import com.backlog.app.ui.detail.TaskDetailsNothing
import com.backlog.app.ui.detail.TaskDetailsNothingLight
import com.backlog.app.ui.detail.TaskDetailsSubtask
import com.backlog.app.ui.home.HomeContextsBlack
import com.backlog.app.ui.home.HomeContextsDark
import com.backlog.app.ui.home.HomeLandscape
import com.backlog.app.ui.home.HomeLargeText
import com.backlog.app.ui.home.HomeListsDark
import com.backlog.app.ui.home.HomeListsLight
import com.backlog.app.ui.home.HomeManyContexts
import com.backlog.app.ui.home.HomeNoContexts
import com.backlog.app.ui.home.HomeNoLists
import com.backlog.app.ui.home.HomeSearchNothing
import com.backlog.app.ui.home.HomeThreeHundred
import com.backlog.app.ui.lists.FilterSheetBlack
import com.backlog.app.ui.lists.FilterSheetDark
import com.backlog.app.ui.lists.FilterSheetLargeText
import com.backlog.app.ui.lists.FilterSheetLight
import com.backlog.app.ui.lists.ListBlack
import com.backlog.app.ui.lists.ListDark
import com.backlog.app.ui.lists.AllClearPreview
import com.backlog.app.ui.lists.ListEmpty
import com.backlog.app.ui.lists.ListFiltered
import com.backlog.app.ui.lists.ListFilteredToNothing
import com.backlog.app.ui.lists.ListFilteredAndSorted
import com.backlog.app.ui.lists.ListSorted
import com.backlog.app.ui.lists.SortMenuBlack
import com.backlog.app.ui.lists.SortMenuDark
import com.backlog.app.ui.lists.SortMenuLight
import com.backlog.app.ui.lists.ListLargeText
import com.backlog.app.ui.lists.ListExpanded
import com.backlog.app.ui.lists.ListExpandedLight
import com.backlog.app.ui.lists.ListLight
import com.backlog.app.ui.lists.ListThreeHundred
import com.backlog.app.ui.lists.TitleBlocksPreview
import com.backlog.app.ui.settings.LicenceDark
import com.backlog.app.ui.settings.LicencesDark
import com.backlog.app.ui.settings.LicencesLight
import com.backlog.app.ui.tasks.MetaChipPreview
import com.backlog.app.ui.tasks.StatusCheckboxPreview
import com.backlog.app.ui.tasks.TaskRowsBlack
import com.backlog.app.ui.tasks.TaskRowsDark
import com.backlog.app.ui.tasks.TaskRowsLargeText
import com.backlog.app.ui.tasks.TaskRowsLight
import com.backlog.app.ui.theme.title
import com.backlog.model.StatusCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * The redesign's `@Preview`s (5.5), drawn on a device: each one composes, at
 * the handoff's 390 dp, and shows what it's for. Each is also saved as a PNG
 * in the app's external files (`previews/`). `connectedAndroidTest`
 * uninstalls the app, and them with it; to look at them, run this class with
 * `adb shell am instrument` and `adb pull` the folder (5.5's Notes).
 */
class PreviewsTest {
    @get:Rule val compose = createComposeRule()

    private class Shown(val name: String, val height: Dp?, val width: Dp = 390.dp, val content: @Composable () -> Unit)

    private val previews = listOf(
        Shown("status-checkbox", null) { StatusCheckboxPreview() },
        Shown("meta-chips", null) { MetaChipPreview() },
        Shown("badges", null) { BadgesPreview() },
        Shown("segmented-group", null) { SegmentedGroupPreview() },
        Shown("segmented-group-300", 400.dp) { LazySegmentedPreview() },
        Shown("task-rows-dark", 700.dp) { TaskRowsDark() },
        Shown("task-rows-light", 780.dp) { TaskRowsLight() },
        Shown("task-rows-black", 700.dp) { TaskRowsBlack() },
        Shown("task-rows-large-text", 900.dp) { TaskRowsLargeText() },
        Shown("task-details-everything", 1200.dp) { TaskDetailsEverything() },
        Shown("task-details-everything-black", 1200.dp) { TaskDetailsEverythingBlack() },
        Shown("task-details-large-text", 1500.dp) { TaskDetailsLargeText() },
        Shown("task-details-nothing", 1000.dp) { TaskDetailsNothing() },
        Shown("task-details-nothing-light", 1000.dp) { TaskDetailsNothingLight() },
        Shown("task-details-subtask", 400.dp) { TaskDetailsSubtask() },
        Shown("title-blocks", null) { TitleBlocksPreview() },
        Shown("list-dark", 1000.dp) { ListDark() },
        Shown("list-light", 1100.dp) { ListLight() },
        Shown("list-black", 1000.dp) { ListBlack() },
        Shown("list-large-text", 1300.dp) { ListLargeText() },
        Shown("list-empty", 600.dp) { ListEmpty() },
        Shown("all-clear", null) { AllClearPreview() },
        Shown("list-300", 800.dp) { ListThreeHundred() },
        Shown("list-filtered", 700.dp) { ListFiltered() },
        Shown("list-filtered-to-nothing", 700.dp) { ListFilteredToNothing() },
        Shown("list-sorted", 1100.dp) { ListSorted() },
        Shown("list-filtered-and-sorted", 700.dp) { ListFilteredAndSorted() },
        Shown("list-expanded", 1100.dp) { ListExpanded() },
        Shown("list-expanded-light", 1100.dp) { ListExpandedLight() },
        Shown("sort-menu-dark", null) { SortMenuDark() },
        Shown("sort-menu-light", null) { SortMenuLight() },
        Shown("sort-menu-black", null) { SortMenuBlack() },
        Shown("filter-sheet-dark", null) { FilterSheetDark() },
        Shown("filter-sheet-light", null) { FilterSheetLight() },
        Shown("filter-sheet-black", null) { FilterSheetBlack() },
        Shown("filter-sheet-large-text", null) { FilterSheetLargeText() },
        Shown("home-lists-dark", 880.dp) { HomeListsDark() },
        Shown("home-contexts-dark", 880.dp) { HomeContextsDark() },
        Shown("home-lists-light", 880.dp) { HomeListsLight() },
        Shown("home-contexts-black", 880.dp) { HomeContextsBlack() },
        Shown("home-large-text", 880.dp) { HomeLargeText() },
        Shown("home-no-lists", 880.dp) { HomeNoLists() },
        Shown("home-no-contexts", 880.dp) { HomeNoContexts() },
        Shown("home-300", 880.dp) { HomeThreeHundred() },
        Shown("home-many-contexts", 880.dp) { HomeManyContexts() },
        Shown("home-search-nothing", 880.dp) { HomeSearchNothing() },
        Shown("home-landscape", 390.dp, 844.dp) { HomeLandscape() },
        Shown("today-no-events", 900.dp) { TodayNoEvents() },
        Shown("today-two-events", 1000.dp) { TodayTwoEvents() },
        Shown("today-six-events", 1500.dp) { TodaySixEvents() },
        Shown("today-six-events-light", 1500.dp) { TodaySixEventsLight() },
        Shown("today-six-events-large-text", 1800.dp) { TodaySixEventsLargeText() },
        Shown("today-schedule-hidden", 900.dp) { TodayScheduleHidden() },
        Shown("licences-dark", 880.dp) { LicencesDark() },
        Shown("licences-light", 880.dp) { LicencesLight() },
        Shown("licence-dark", 880.dp) { LicenceDark() },
        Shown("event-colours", null) { EventColorsPreview() },
        Shown("calendar-events-dark", 1400.dp) { CalendarEventsDark() },
        Shown("calendar-events-light", 1400.dp) { CalendarEventsLight() },
        Shown("calendar-events-black", 1400.dp) { CalendarEventsBlack() },
        Shown("calendar-events-large-text", 1700.dp) { CalendarEventsLargeText() },
        Shown("calendar-agenda-dark", 1000.dp) { CalendarAgendaDark() },
        Shown("calendar-agenda-light", 1000.dp) { CalendarAgendaLight() },
        Shown("calendar-agenda-black", 1000.dp) { CalendarAgendaBlack() },
        Shown("calendar-agenda-large-text", 1200.dp) { CalendarAgendaLargeText() },
        Shown("reminder-dark", 844.dp) { ReminderFullScreenDark() },
        Shown("reminder-light", 844.dp) { ReminderFullScreenLight() },
        Shown("reminder-black", 844.dp) { ReminderFullScreenBlack() },
        Shown("reminder-large-text", 844.dp) { ReminderFullScreenLargeText() },
        Shown("reminder-landscape", 390.dp, 844.dp) { ReminderFullScreenLandscape() },
    )

    @Test fun theStatusCheckboxPreviewShowsAllFiveCategories() {
        compose.setContent { StatusCheckboxPreview() }
        // Two sizes, in light, dark and black.
        for (category in StatusCategory.entries) {
            assertEquals(category.title, 6, compose.onAllNodesWithContentDescription(category.title).fetchSemanticsNodes().size)
        }
    }

    @Test fun everyPreviewDraws() {
        var shown by mutableIntStateOf(0)
        compose.setContent {
            val preview = previews[shown]
            val size = Modifier.width(preview.width).let { if (preview.height != null) it.height(preview.height) else it }
            // A preview wider than the screen (landscape) is drawn smaller, so it gets its whole width.
            val density = LocalDensity.current
            val scale = minOf(1f, LocalWindowInfo.current.containerSize.width / density.density / preview.width.value)
            CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale)) {
                Box(size) { preview.content() }
            }
        }
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "previews").apply { mkdirs() }
        for ((index, preview) in previews.withIndex()) {
            shown = index
            compose.waitForIdle()
            // Saved first, so a preview that fails its check can be looked at.
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            File(folder, "${preview.name}.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            when (preview.name) {
                "segmented-group" -> assertTrue(isShown("Wishlist"))
                "segmented-group-300" -> assertTrue(isShown("Row 1"))
                "meta-chips" -> assertTrue(isShown("@home"))
                "task-rows-dark", "task-rows-light", "task-rows-black", "task-rows-large-text" -> {
                    assertTrue(isShown("Hello Test Task."))
                    assertTrue(isShown("ONGOING"))
                    // D47: notes on two rows ("Sync from android"'s are white space alone), fields on two.
                    assertEquals(2, described("Has notes"))
                    assertEquals(1, described("Fields: ticket, BL-42"))
                    assertEquals(1, described("Fields: flat, 4B; landlord, Mr Rao"))
                }
                "task-details-everything", "task-details-everything-black", "task-details-large-text" -> {
                    for (text in listOf("Plan the Goa trip", "ONGOING", "Tomorrow", "1 hour before", "High", "Weekly", "@home", "1 of 3", "Book flights")) {
                        assertTrue(text, isShown(text))
                    }
                    assertTrue(compose.onAllNodesWithContentDescription("Mark done").fetchSemanticsNodes().isNotEmpty())
                }
                "task-details-nothing", "task-details-nothing-light" -> {
                    for (text in listOf("Hello Test Task.", "TODO", "None", "Never", "none yet", "Notes in markdown")) assertTrue(text, isShown(text))
                }
                "title-blocks" -> for (text in listOf("Inbox", "5 open · 1 done", "Today", "Planned", "2 open · across all lists")) {
                    assertTrue(text, isShown(text))
                }
                "list-dark", "list-light", "list-black", "list-large-text" -> {
                    for (text in listOf("Inbox", "6 open · 1 done", "Hello Test Task.", "ONGOING", "Completed")) assertTrue(text, isShown(text))
                    assertTrue(compose.onAllNodesWithContentDescription("New task").fetchSemanticsNodes().isNotEmpty())
                    // Folded, except in the light one.
                    assertEquals(preview.name == "list-light", isShown("Sync from Mac"))
                }
                "list-empty" -> for (text in listOf("Inbox", "0 open · 0 done", "No open tasks")) assertTrue(text, isShown(text))
                "all-clear" -> assertEquals("one in each tone", 3, compose.onAllNodesWithText("All clear").fetchSemanticsNodes().size)
                "list-300" -> {
                    assertTrue(isShown("300 open · 1 done"))
                    assertTrue(isShown("Task 1: Hello Test Task."))
                    assertTrue("lazy: only what fits is composed", !isShown("Task 300: Help"))
                }
                "list-filtered" -> {
                    for (text in listOf("1 of 6 open · 0 of 1 done", "All", "ONGOING", "WAITING", "Hello Test Task.")) assertTrue(text, isShown(text))
                    assertTrue("filtered out", !isShown("Do laundry"))
                }
                "list-sorted" -> {
                    for (text in listOf("Sort: Title, A–Z", "6 open · 1 done", "Hello Test Task.")) assertTrue(text, isShown(text))
                    val titles = titlesFromTop()
                    assertTrue("rows: $titles", titles.size > 2)
                    assertEquals("A–Z", titles.sortedBy { it.lowercase() }, titles)
                }
                "list-filtered-and-sorted" -> assertTrue(isShown("Sort: Due date, Soonest first"))
                "sort-menu-dark", "sort-menu-light", "sort-menu-black" -> {
                    for (text in listOf("Sort by", "Manual", "Created", "Modified", "Status changed", "Title", "Due date")) assertTrue(text, isShown(text))
                    // Only a sort has a direction.
                    assertEquals(preview.name != "sort-menu-black", isShown("Direction"))
                }
                "list-filtered-to-nothing" -> for (text in listOf("No tasks match the filter", "Clear filter")) assertTrue(text, isShown(text))
                "filter-sheet-dark", "filter-sheet-large-text" -> {
                    for (text in listOf("Filter Inbox", "Reset", "TODO", "ONGOING", "WAITING", "DONE", "Overdue", "This week", "No date", "@home", "Show 1 task")) {
                        assertTrue(text, isShown(text))
                    }
                    assertTrue("only the list's own contexts before a search", !isShown("@work"))
                }
                "filter-sheet-light" -> assertTrue(isShown("Show 0 tasks"))
                "filter-sheet-black" -> {
                    // "e" matches 10 of the 15: the chosen garden, then 8 of the other 9.
                    assertTrue(isShown("@garden"))
                    assertTrue(isShown("1 more. Keep typing to narrow them down."))
                }
                "home-lists-dark", "home-lists-light", "home-large-text" -> {
                    for (text in listOf("BackLog", "Today", "Planned", "Lists", "Contexts", "Search lists", "Inbox", "Wishlist")) {
                        assertTrue(text, isShown(text))
                    }
                    assertTrue(compose.onAllNodesWithContentDescription("Today, 2 tasks").fetchSemanticsNodes().isNotEmpty())
                    for (label in listOf("Sync: Up to date", "15 tasks")) {
                        assertTrue(label, compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty())
                    }
                }
                "home-contexts-dark", "home-contexts-black" -> {
                    for (text in listOf("Search contexts", "home", "Across all lists", "Type @ in quick add to tag a task with a context.")) {
                        assertTrue(text, isShown(text))
                    }
                }
                "home-no-lists" -> {
                    assertTrue(isShown("Inbox"))
                    assertTrue("no sync line before pairing", compose.onAllNodesWithContentDescription("Sync: Up to date").fetchSemanticsNodes().isEmpty())
                }
                "home-no-contexts" -> assertTrue(isShown("Type @ in quick add to tag a task with a context."))
                "home-300", "home-landscape" -> {
                    assertTrue(isShown("List 1"))
                    assertTrue("lazy: only what fits is composed", !isShown("List 300"))
                    assertTrue("the tiles stay", isShown("Planned"))
                }
                "home-many-contexts" -> {
                    assertTrue(isShown("calls"))
                    assertTrue("no hint with many", !isShown("Type @ in quick add to tag a task with a context."))
                }
                "licences-dark", "licences-light" -> {
                    assertTrue(isShown("Libraries"))
                    assertTrue(compose.onAllNodesWithText("Apache License 2.0", substring = true).fetchSemanticsNodes().isNotEmpty())
                }
                "licence-dark" -> for (text in listOf("SLF4J API Module", "MIT License")) assertTrue(text, isShown(text))
                "home-search-nothing" -> assertTrue(isShown("No lists match “zzz”."))
                "list-expanded", "list-expanded-light" -> {
                    // "Do laundry", then its sub-tasks, then the next task.
                    val tasks = titlesFromTop()
                    val laundry = tasks.indexOf("Do laundry")
                    assertEquals(listOf("Do laundry", "Towels", "Fold the whites"), tasks.subList(laundry, laundry + 3))
                    assertTrue(isShown("Darks"))
                    assertTrue(compose.onAllNodesWithContentDescription("1 of 3 sub-tasks done").fetchSemanticsNodes().isNotEmpty())
                }
                "schedule-strip", "schedule-strip-large-text" -> {
                    for (title in listOf("Sam’s birthday", "Design conference", "Standup", "Design review", "Flight to Lisbon")) assertTrue(title, isEvent(title))
                    // 11:00: the standup has ended, the review hasn't.
                    assertTrue(compose.onAllNodesWithContentDescription("ended", substring = true).fetchSemanticsNodes().isNotEmpty())
                    assertTrue(compose.onAllNodes(SemanticsMatcher("the review, not ended") { node ->
                        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("Event, Design review,") && !it.endsWith("ended") }
                    }).fetchSemanticsNodes().isNotEmpty())
                }
                "today-no-events" -> {
                    for (text in listOf("Overdue", "Today", "Do laundry")) assertTrue(text, isShown(text))
                    assertFalse(isShown("Schedule"))
                    assertTrue(compose.onAllNodesWithText(" · 3 tasks", substring = true).fetchSemanticsNodes().isNotEmpty())
                    assertFalse(compose.onAllNodesWithText("events", substring = true).fetchSemanticsNodes().isNotEmpty())
                }
                "today-two-events" -> {
                    for (text in listOf("Schedule", "2 events", "1 open", "2 open")) assertTrue(text, isShown(text))
                    assertTrue(compose.onAllNodesWithText(" · 3 tasks · 2 events", substring = true).fetchSemanticsNodes().isNotEmpty())
                    assertEquals(2, compose.onAllNodes(eventMatcher("Tentative")).fetchSemanticsNodes().size)
                }
                "today-six-events", "today-six-events-light", "today-six-events-large-text" -> {
                    assertTrue(isShown("6 events"))
                    for (title in listOf("Sam’s birthday", "Standup", "Design review", "Lunch with Alex", "Budget sync", "Flight to Lisbon")) assertTrue(title, isEvent(title))
                    // 11:00: the standup has ended, the review is on and unanswered, lunch is tentative.
                    assertTrue(spokenAs("Standup").endsWith(", ended"))
                    assertTrue(spokenAs("Design review").endsWith(", not responded, now on"))
                    assertTrue(spokenAs("Lunch with Alex").endsWith(", tentative"))
                }
                "today-schedule-hidden" -> {
                    for (text in listOf("Schedule", "2 events", "Overdue")) assertTrue(text, isShown(text))
                    assertEquals(1, described("Show schedule"))
                    assertFalse(isEvent("Tentative"))
                }
                "event-colours" -> for (title in listOf("Lemon", "Navy", "Test")) assertTrue(title, isEvent(title))
                "calendar-events-dark", "calendar-events-light", "calendar-events-black", "calendar-events-large-text" -> {
                    for (text in listOf("Today", "Schedule", "7 events")) assertTrue(text, isShown(text))
                    for (title in listOf("Standup", "Sam’s birthday", "Design review")) assertTrue(title, isEvent(title))
                    // The agenda shows the whole day: nothing ended or on (D53), whatever the clock says.
                    assertFalse(compose.onAllNodesWithContentDescription(", ended", substring = true).fetchSemanticsNodes().isNotEmpty())
                    assertFalse(compose.onAllNodesWithContentDescription(", now on", substring = true).fetchSemanticsNodes().isNotEmpty())
                    // Today's cell counts its tasks and its events apart.
                    assertTrue(compose.onAllNodes(SemanticsMatcher("today's cell") { node ->
                        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.contains("today, 2 tasks") && it.endsWith("7 events") }
                    }).fetchSemanticsNodes().isNotEmpty())
                    // Seven events reach below the screen: the Tasks label row and the tasks come after them.
                    agenda().performScrollToNode(hasText("Water the plants"))
                    for (text in listOf("Tasks", "Do laundry", "Water the plants")) assertTrue(text, isShown(text))
                    assertTrue(top(eventMatcher("Flight to Lisbon")) < top(hasText("Tasks")))
                }
                "calendar-agenda-dark", "calendar-agenda-light", "calendar-agenda-black", "calendar-agenda-large-text" -> {
                    for (text in listOf("Schedule", "3 events")) assertTrue(text, isShown(text))
                    // The light yellow and the dark blue calendar, and the reply but no state.
                    assertTrue(spokenAs("Standup").endsWith(", Navy"))
                    assertTrue(spokenAs("Lunch with Alex").endsWith(", Lemon, tentative"))
                    val events = listOf("Sam’s birthday", "Standup", "Lunch with Alex")
                    assertEquals(events, events.sortedBy { top(eventMatcher(it)) })
                    agenda().performScrollToNode(hasText("Water the plants"))
                    for (text in listOf("Tasks", "Do laundry", "Water the plants")) assertTrue(text, isShown(text))
                    assertTrue(top(eventMatcher("Lunch with Alex")) < top(hasText("Tasks")))
                    assertTrue(top(hasText("Tasks")) < top(hasText("Do laundry")))
                }
                "reminder-dark", "reminder-light", "reminder-black", "reminder-large-text", "reminder-landscape" -> {
                    for (text in listOf("Pack for the Goa trip", "Due today 17:00", "Complete", "Snooze 10 min", "Snooze 1 h", "Dismiss")) {
                        assertTrue(text, isShown(text))
                    }
                    val subtasks = preview.name != "reminder-black"
                    for (text in listOf("3/8", "Chargers", "Passport", "+2 more")) assertEquals(text, subtasks, isShown(text))
                    // Open ones come first, so a done one is what's left out.
                    assertFalse(isShown("Water the plants"))
                }
                "task-details-subtask" -> {
                    assertTrue(isShown("Sub-task of"))
                    assertTrue(isShown("Plan the Goa trip"))
                }
            }
        }
    }

    /** An event: TalkBack's words, which stand for its text, start "Event, <title>,". */
    private fun eventMatcher(title: String) = SemanticsMatcher("the event $title") { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("Event, $title,") }
    }

    private fun isEvent(title: String) = compose.onAllNodes(eventMatcher(title)).fetchSemanticsNodes().isNotEmpty()

    private fun spokenAs(title: String): String =
        compose.onAllNodes(eventMatcher(title)).fetchSemanticsNodes().first().config[SemanticsProperties.ContentDescription].single()

    private fun isShown(text: String, substring: Boolean = false) = compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun top(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().first().boundsInRoot.top

    /** The calendar previews' agenda: the one list that scrolls down (the month's pager scrolls across). */
    private fun agenda() = compose.onNode(hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))

    private fun described(label: String) = compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().size

    /** The open tasks' titles, top to bottom, from their checkboxes' “Complete …” descriptions. */
    private fun titlesFromTop(): List<String> = compose.onAllNodes(
        SemanticsMatcher("a task's checkbox") { node ->
            node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }.orEmpty().any { it.startsWith("Complete “") }
        },
    ).fetchSemanticsNodes()
        .sortedBy { it.boundsInRoot.top }
        .map { node -> node.config[SemanticsProperties.ContentDescription].first().removePrefix("Complete “").removeSuffix("”") }
}
