package com.backlog.app

import android.view.KeyEvent
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.app.ui.lists.FILTER_SHEET_TAG
import com.backlog.model.TaskStatus
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The list's filter sheet and quick status chips (5.8, D41). */
@RunWith(AndroidJUnit4::class)
class ListFilterTest : AppHarness() {
    private val inbox get() = lists().first { it.isInbox }.id
    private val today: LocalDate get() = runBlocking { data.dates.currentDate.first() }
    private val ongoing get() = statuses().single { it.name == "ONGOING" }

    private fun add(title: String, due: LocalDate? = null, status: TaskStatus? = null, context: String? = null, done: Boolean = false) =
        runBlocking {
            val id = data.tasks.create(inbox, TaskDraft(title, dueDate = due)).id
            if (status != null) data.tasks.setStatus(id, status.id)
            if (context != null) data.contexts.attachNamed(id, context)
            if (done) data.tasks.complete(id)
            id
        }

    private fun openInbox() {
        shown("Inbox").performClick()
        eventually { !isShown("New list") }
        shown("Write report")
    }

    /** Something in the sheet, not the row or chip of the same name behind it. */
    private fun inSheet(text: String): SemanticsNodeInteraction {
        val matcher = hasText(text) and hasAnyAncestor(hasTestTag(FILTER_SHEET_TAG))
        eventually { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher).performScrollTo()
    }

    private fun sheetIsOpen() = compose.onAllNodes(hasTestTag(FILTER_SHEET_TAG)).fetchSemanticsNodes().isNotEmpty()

    /** The task rows on screen, by their checkboxes. */
    private fun rowsShown(): Int = compose.onAllNodes(
        SemanticsMatcher("a task's checkbox") { node ->
            node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }.orEmpty().any { it.startsWith("Complete “") }
        },
    ).fetchSemanticsNodes().size

    private fun filterButton() = compose.onNodeWithContentDescription("Filter")
    private fun filterState() = filterButton().fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    @Test fun setsAFilterKeepsItForTheListAndResetsIt() {
        add("Write report", status = ongoing, context = "phone")
        add("Buy milk", due = today, status = ongoing)
        add("Call the bank", context = "phone")
        add("Old invoice", context = "phone", done = true)
        launch()
        openInbox()
        assertEquals("Off", filterState())
        shown("3 open · 1 done")

        filterButton().performClick()
        shown("Filter Inbox")
        inSheet("Show 3 tasks")
        inSheet("ONGOING").performClick()
        inSheet("Show 2 tasks")
        // The list's own contexts are offered before any search.
        inSheet("@phone").performClick()
        inSheet("Show 1 task").performClick()
        eventually { !sheetIsOpen() }

        // The count was the rows the list now shows.
        eventually { rowsShown() == 1 }
        shown("Write report").assertIsDisplayed()
        assertFalse(isShown("Buy milk") || isShown("Call the bank"))
        shown("1 of 3 open · 0 of 1 done")
        assertEquals("2 groups on", filterState())
        assertNotNull("kept on this phone", settings.listFilters.value[inbox])

        // Away and back: the same filter.
        compose.onNodeWithContentDescription("Back").performClick()
        shown("New list")
        openInbox()
        shown("1 of 3 open · 0 of 1 done")
        eventually { rowsShown() == 1 }
        assertEquals("2 groups on", filterState())

        // The quick chips set the status part: All leaves @phone.
        compose.onNode(hasText("All") and !hasAnyAncestor(hasTestTag(FILTER_SHEET_TAG))).performClick()
        shown("2 of 3 open · 1 of 1 done")
        eventually { rowsShown() == 2 }
        shown("Call the bank")
        assertEquals("1 group on", filterState())

        // Reset, in the sheet.
        filterButton().performClick()
        inSheet("Show 2 tasks")
        inSheet("Reset").performClick()
        inSheet("Show 3 tasks").performClick()
        eventually { !sheetIsOpen() }
        shown("3 open · 1 done")
        eventually { rowsShown() == 3 }
        assertEquals("Off", filterState())
        assertNull(settings.listFilters.value[inbox])
    }

    @Test fun aFilterThatMatchesNothingOffersToClearIt() {
        add("Write report", due = today.minus(1, DateTimeUnit.DAY))
        add("Buy milk")
        launch()
        openInbox()

        filterButton().performClick()
        inSheet("Overdue").performClick()
        inSheet("Show 1 task")
        inSheet("No date").performClick()
        inSheet("Show 1 task")
        inSheet("Today").performClick()
        inSheet("Show 0 tasks").performClick()
        eventually { !sheetIsOpen() }

        shown("No tasks match the filter").assertIsDisplayed()
        assertEquals(0, rowsShown())
        shown("Clear filter").performClick()
        shown("Buy milk")
        eventually { rowsShown() == 2 }
        assertNull(settings.listFilters.value[inbox])
    }

    @Test fun aClosedStatusOpensTheCompletedGroup() {
        add("Write report")
        add("Old invoice", done = true)
        launch()
        openInbox()
        assertFalse("folded", isShown("Old invoice"))

        filterButton().performClick()
        inSheet("DONE").performClick()
        inSheet("Show 1 task").performClick()
        eventually { !sheetIsOpen() }

        shown("Old invoice").assertIsDisplayed()
        assertFalse(isShown("Write report"))
        assertFalse("its open part isn't an empty state", isShown("No open tasks match the filter"))
        assertTrue(compose.onAllNodes(hasContentDescription("Filter")).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun dismissingTheSheetChangesNothing() {
        add("Write report", status = ongoing)
        add("Buy milk")
        launch()
        openInbox()
        filterButton().performClick()
        inSheet("ONGOING").performClick()
        inSheet("Show 1 task")
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        eventually { !sheetIsOpen() }
        eventually { rowsShown() == 2 }
        assertEquals("Off", filterState())
        assertNull(settings.listFilters.value[inbox])
    }
}
