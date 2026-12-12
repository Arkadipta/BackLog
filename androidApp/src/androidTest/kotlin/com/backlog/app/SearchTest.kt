package com.backlog.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** The search screen over the full-text index (4.3). */
@RunWith(AndroidJUnit4::class)
class SearchTest : AppHarness() {
    private val field get() = compose.onNode(hasSetTextAction())

    private fun describes(label: String) = compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty()

    private fun openSearch() {
        launch()
        compose.onNodeWithContentDescription("Search").performClick()
        shown("Search all lists").assertIsDisplayed()
    }

    @Test fun findsTitlesNotesAndSubtasksByTheStartOfWords() {
        runBlocking {
            val work = data.lists.create("Work").id
            data.tasks.create(work, TaskDraft("Read momentum paper"))
            val trip = data.tasks.create(lists().first { it.isInbox }.id, TaskDraft("Plan trip", notesMd = "Keep the momentum going")).id
            data.tasks.createSubtask(trip, "Moment of rest")
            data.tasks.create(work, TaskDraft("Email Sam"))
        }
        openSearch()
        field.performTextInput("mom")
        shown("Read momentum paper").assertIsDisplayed()
        shown("Plan trip").assertIsDisplayed()
        shown("Keep the momentum going").assertIsDisplayed()
        shown("Moment of rest").assertIsDisplayed()
        shown("Sub-task").assertIsDisplayed()
        assertFalse(isShown("Email Sam"))

        field.performTextReplacement("zebra")
        shown("No results for “zebra”").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear search").performClick()
        shown("Search all lists").assertIsDisplayed()
    }

    @Test fun aResultOpensAndBackReturnsToTheResults() {
        runBlocking {
            val trip = data.tasks.create(lists().first { it.isInbox }.id, TaskDraft("Plan trip")).id
            data.tasks.createSubtask(trip, "Book flights")
        }
        openSearch()
        field.performTextInput("flights")
        shown("Book flights").performClick()
        eventually { describes("Delete task") }
        // A sub-task's parent is one tap away, and Back retraces the way.
        shown("Plan trip").performClick()
        shown("Priority").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        gone("Priority")
        shown("Sub-task of").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        gone("Sub-task of")
        compose.onNode(hasText("Book flights")).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("flights")).assertIsDisplayed()
    }
}
