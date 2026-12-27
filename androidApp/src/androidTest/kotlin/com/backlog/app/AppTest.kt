package com.backlog.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.app.data.AppSettings
import com.backlog.model.ListColor
import com.backlog.model.StatusCategory
import com.backlog.model.TaskStatus
import com.backlog.parse.DateOrder
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Home, the list editor and Settings. */
@RunWith(AndroidJUnit4::class)
class AppTest : AppHarness() {
    @Test fun createsAListWithAColourAndAnIcon() {
        launch()
        newListButton().performClick()
        // The editor's field, not Home's search.
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextInput("Groceries")
        compose.onNodeWithContentDescription("Coral").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Shopping cart").performScrollTo().performClick()
        compose.onNodeWithText("Create").performClick()
        // Its own screen opens.
        shown("No open tasks").assertIsDisplayed()
        val list = lists().single { it.name == "Groceries" }
        assertEquals(ListColor.CORAL, list.color)
        assertEquals("the Mac's symbol name is stored", "cart", list.icon)
        assertEquals("Groceries", names().last())
        compose.onNodeWithContentDescription("Back").performClick()
        newListButton().assertIsDisplayed()
        compose.onNodeWithText("Groceries").assertIsDisplayed()
    }

    @Test fun renamesAListAndAsksBeforeTakingOffAStatusInUse() {
        val ongoing = statuses().single { it.name == "ONGOING" }
        val id = runBlocking {
            val id = data.lists.create("Work").id
            val task = data.tasks.create(id, TaskDraft("Write report")).id
            data.tasks.setStatus(task, ongoing.id)
            id
        }
        launch()
        shown("Work").performTouchInput { longClick() }
        shown("Edit list").performClick()
        shown("Save")
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextReplacement("Office")
        compose.onNodeWithText("ONGOING").performScrollTo().performClick()
        compose.onNodeWithText("Save").performClick()
        shown("Take ONGOING off “Office”?").assertIsDisplayed()
        assertTrue("nothing is written before the answer", "Work" in names())
        compose.onNodeWithText("Remove and save").performClick()
        eventually { "Office" in names() }
        runBlocking {
            assertFalse(data.statuses.listStatuses(id).first().any { it.id == ongoing.id })
            assertEquals(TaskStatus.TODO_ID, data.tasks.listContents(id).first()!!.open.single().status.id)
        }
    }

    @Test fun deletesAListAndUndoesIt() {
        runBlocking { data.tasks.create(data.lists.create("Trip").id, TaskDraft("Book train")) }
        launch()
        shown("Trip").performTouchInput { longClick() }
        shown("Delete list").performClick()
        shown("Its open task and any completed ones are deleted too.").assertIsDisplayed()
        compose.onNodeWithText("Delete list").performClick()
        shown("Deleted “Trip”").assertIsDisplayed()
        assertEquals(listOf("Inbox"), names())
        compose.onNodeWithText("Undo").performClick()
        eventually { "Trip" in names() }
        assertEquals(1, runBlocking { data.lists.lists().first().last().openCount })
    }

    @Test fun theInboxCannotBeDeleted() {
        launch()
        shown("Inbox").performTouchInput { longClick() }
        shown("Edit list").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Delete list").fetchSemanticsNodes().isEmpty())
    }

    @Test fun dragsAListToANewPlace() {
        runBlocking { for (name in listOf("One", "Two", "Three")) data.lists.create(name) }
        launch()
        shown("One").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(20) { moveBy(Offset(0f, 56.dp.toPx() * 2 / 20), delayMillis = 16) }
            up()
        }
        eventually { names() == listOf("Inbox", "Two", "Three", "One") }
        compose.waitForIdle()
        val top = { name: String -> compose.onNodeWithText(name).fetchSemanticsNode().boundsInRoot.top }
        assertTrue(top("Two") < top("Three") && top("Three") < top("One"))
        // A drag isn't a tap or a long press.
        compose.onNodeWithContentDescription("New list").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Edit list").fetchSemanticsNodes().isEmpty())
    }

    @Test fun showsCounts() {
        runBlocking {
            val today = data.dates.currentDate.first()
            val task = data.tasks.create(lists().single().id, TaskDraft("Call bank", dueDate = today)).id
            data.contexts.attachNamed(task, "phone")
        }
        launch()
        compose.onNodeWithContentDescription("Today, 1 task").assertIsDisplayed()
        compose.onNodeWithContentDescription("Planned, 1 task").assertIsDisplayed()
        // Contexts have their own page (5.9).
        compose.onNodeWithText("Contexts").performClick()
        shown("Across all lists").assertIsDisplayed()
        compose.onNodeWithText("phone").performClick()
        shown("Call bank").assertIsDisplayed()
    }

    @Test fun mergesAndDeletesContexts() {
        runBlocking {
            val inbox = lists().single().id
            data.contexts.attachNamed(data.tasks.create(inbox, TaskDraft("A")).id, "home")
            data.contexts.attachNamed(data.tasks.create(inbox, TaskDraft("B")).id, "house")
        }
        launch()
        compose.onNodeWithContentDescription("Settings").performClick()
        shown("Contexts").performScrollTo().performClick()
        shown("house").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Home")
        compose.onNodeWithText("Rename").performClick()
        shown("Merge “house” into “home”?").assertIsDisplayed()
        compose.onNodeWithText("Merge").performClick()
        shown("2 tasks").assertIsDisplayed()
        compose.onNodeWithContentDescription("Delete Home").performClick()
        shown("2 tasks lose it. The tasks stay.").assertIsDisplayed()
        compose.onNodeWithText("Delete context").performClick()
        shown("No contexts yet. Type @ and a name in quick-add to make one.").assertIsDisplayed()
        assertEquals(2, runBlocking { data.lists.lists().first().single().openCount })
    }

    @Test fun addsRenamesMovesAndDeletesStatuses() {
        launch()
        compose.onNodeWithContentDescription("Settings").performClick()
        shown("Statuses").performScrollTo().performClick()
        shown("TODO")
        compose.onNodeWithContentDescription("New status").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("REVIEW")
        compose.onNode(hasText("Active") and hasAnyAncestor(isDialog())).performScrollTo().performClick()
        compose.onNodeWithText("Add").performClick()
        shown("REVIEW").assertIsDisplayed()
        assertEquals(StatusCategory.ACTIVE, statuses().single { it.name == "REVIEW" }.category)
        assertEquals(listOf("ONGOING", "ALMOST", "REVIEW"), active())

        compose.onNodeWithText("REVIEW").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("CHECK")
        compose.onNodeWithText("Rename").performClick()
        shown("CHECK").assertIsDisplayed()

        // By its handle, far past the top of its group: it stops there.
        compose.onNodeWithText("CHECK").performTouchInput {
            down(Offset(right - 24.dp.toPx(), centerY))
            repeat(30) { moveBy(Offset(0f, -12.dp.toPx()), delayMillis = 16) }
            up()
        }
        eventually { active() == listOf("CHECK", "ONGOING", "ALMOST") }
        assertEquals("groups stay together", statuses().map { it.category }.sorted(), statuses().map { it.category })

        compose.onNodeWithContentDescription("Delete CHECK").performClick()
        shown("No task has it. Lists that use it stop using it.").assertIsDisplayed()
        compose.onNodeWithText("Delete status").performClick()
        gone("CHECK")
        assertEquals(listOf("ONGOING", "ALMOST"), active())
    }

    private fun active() = statuses().filter { it.category == StatusCategory.ACTIVE }.map { it.name }

    @Test fun settingsAreKept() {
        runBlocking { data.lists.create("Work") }
        launch()
        compose.onNodeWithContentDescription("Settings").performClick()
        shown("5 December (day/month)").performClick()
        shown("May 12 (month/day)").performClick()
        shown("Default list").performClick()
        shown("Work").performClick()
        compose.onNodeWithText("Wallpaper colours").performScrollTo().performClick()
        compose.waitForIdle()
        val reopened = AppSettings(context, SETTINGS)
        assertEquals(DateOrder.MONTH_DAY, reopened.dateOrder.value)
        val work = lists().single { it.name == "Work" }
        assertEquals(work.id, reopened.defaultListId.value)
        assertFalse(reopened.wallpaperColors.value)
        // Deleting the default list falls back to the Inbox.
        runBlocking { data.lists.delete(work.id) }
        shown("Inbox").assertIsDisplayed()
        // The Inbox is stored as null.
        compose.runOnIdle { settings.setDefaultList(lists().single()) }
        assertNull(AppSettings(context, SETTINGS).defaultListId.value)
    }
}
