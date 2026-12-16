package com.backlog.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.app.remind.ReminderEvent
import com.backlog.model.ClearCompleted
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val DAY = 24 * 60 * 60_000L

/** A list's "Delete completed tasks" setting in its More menu (5.22, D49), on a clock the test moves. */
@RunWith(AndroidJUnit4::class)
class ClearCompletedTest : AppHarness() {
    private val listId by lazy { runBlocking { data.lists.create("Groceries").id } }

    /** A task in Groceries, completed now. */
    private fun completed(title: String): String = runBlocking {
        data.tasks.create(listId, TaskDraft(title)).id.also { data.tasks.complete(it) }
    }

    private fun completedTitles(): List<String> =
        runBlocking { data.tasks.listContents(listId).first()?.completed.orEmpty().map { it.task.title } }

    private fun setting(): ClearCompleted? = lists().first { it.id == listId }.clearCompleted

    private fun openGroceries() {
        shown("Groceries").performClick()
        eventually { !onHome() }
    }

    /** Opens More, then the setting's choices. */
    private fun openChoices() {
        compose.onNodeWithContentDescription("More").performClick()
        shown("Delete completed tasks").performClick()
        shown("After a week")
    }

    private fun isChecked(choice: String) =
        compose.onNode(hasText(choice)).fetchSemanticsNode().config.getOrElse(SemanticsProperties.Selected) { false }

    /** Moves the clock and tells the app, as the date-changed broadcast would. */
    private fun later(millis: Long) {
        clockOffset += millis
        data.dates.timeChanged()
    }

    @Test fun turningItOnAsksWithTheCountThenOnlyTheOldTasksGo() {
        completed("Old")
        clockOffset += 3 * DAY
        completed("New")
        launch()
        openGroceries()

        openChoices()
        assertTrue(isChecked("Never"))
        compose.onNodeWithText("After a day").performClick()
        shown("Delete completed tasks after a day?").assertIsDisplayed()
        shown("1 completed task in “Groceries” was completed more than a day ago, and will be deleted now. " +
            "From then on, completed tasks are deleted a day after they’re completed.").assertIsDisplayed()
        assertNull("nothing is saved before the confirmation", setting())
        compose.onNodeWithText("Delete 1 task").performClick()

        eventually { setting() == ClearCompleted.DAY && completedTitles() == listOf("New") }
        // The menu shows it, under the item and as the checked choice.
        compose.onNodeWithContentDescription("More").performClick()
        shown("After a day").assertIsDisplayed()
        shown("Delete completed tasks").performClick()
        shown("After a week")
        assertTrue(isChecked("After a day"))
        // The choices' first row goes back to the menu (the top bar has a Back too).
        compose.onNode(hasText("Delete completed tasks") and hasContentDescription("Back")).performClick()
        shown("Edit list")

        // A day after "New" was completed, the next midnight's sweep takes it.
        later(DAY + 1)
        eventually { completedTitles().isEmpty() }
    }

    @Test fun cancellingTheConfirmationChangesNothing() {
        completed("Old")
        clockOffset += 8 * DAY
        launch()
        openGroceries()
        openChoices()
        compose.onNodeWithText("After a week").performClick()
        shown("Delete 1 task")
        compose.onNodeWithText("Cancel").performClick()
        gone("Delete 1 task")
        Thread.sleep(300)
        assertNull(setting())
        assertEquals(listOf("Old"), completedTitles())
    }

    @Test fun aChoiceThatDeletesNothingNowIsSavedWithoutAskingAndNeverToo() {
        completed("Recent")
        clockOffset += 2 * DAY
        launch()
        openGroceries()
        openChoices()
        compose.onNodeWithText("After a week").performClick()
        eventually { setting() == ClearCompleted.WEEK }
        assertTrue(compose.onAllNodesWithText("Delete 1 task").fetchSemanticsNodes().isEmpty())

        // Shortening it to a day would delete "Recent", so that asks.
        openChoices()
        compose.onNodeWithText("After a day").performClick()
        shown("Delete 1 task")
        compose.onNodeWithText("Cancel").performClick()

        openChoices()
        compose.onNodeWithText("Never").performClick()
        eventually { setting() == null }
        assertEquals(listOf("Recent"), completedTitles())
    }

    @Test fun aNewProcessSweepsWhenItOpens() {
        completed("Old")
        clockOffset += 31 * DAY
        runBlocking { data.lists.setClearCompleted(listId, ClearCompleted.MONTH) }
        assertEquals(listOf("Old"), completedTitles())
        val process = container()
        runBlocking(Dispatchers.Main) { process.graph() }
        eventually { completedTitles().isEmpty() }
        process.scope.cancel()
    }

    /** The daily alarm sweeps before it returns, and so before its re-plan and widget refresh. */
    @Test fun theDailyAlarmSweepsBeforeItReturns() {
        val process = container(reminderSystem = FakeReminderSystem(), widgetSystem = FakeWidgetSystem())
        runBlocking(Dispatchers.Main) { process.graph() }
        // The sweep at opening is over before there's anything to sweep.
        Thread.sleep(500)
        completed("Old")
        clockOffset += 8 * DAY
        runBlocking { data.lists.setClearCompleted(listId, ClearCompleted.WEEK) }
        runBlocking(Dispatchers.Main) { process.handle(ReminderEvent.Daily) }
        assertEquals(emptyList<String>(), completedTitles())
        process.scope.cancel()
    }
}
