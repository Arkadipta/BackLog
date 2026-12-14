package com.backlog.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Home's Lists | Contexts pager, its searches and reordering (5.9). */
@RunWith(AndroidJUnit4::class)
class HomeTest : AppHarness() {
    private fun seed() = runBlocking {
        for (name in listOf("Work", "Workout", "Errands")) data.lists.create(name)
        val inbox = lists().first { it.isInbox }.id
        data.contexts.attachNamed(data.tasks.create(inbox, TaskDraft("Call bank")).id, "phone")
        data.contexts.attachNamed(data.tasks.create(inbox, TaskDraft("Water plants")).id, "home")
    }

    private fun tab(name: String) = compose.onNodeWithText(name)

    /** On screen, not just composed: the pager keeps the page next to the one shown ready. */
    private fun displayed(node: SemanticsNodeInteraction) = try {
        node.assertIsDisplayed()
        true
    } catch (e: AssertionError) {
        false
    }

    private fun displayedText(text: String) = isShown(text) && displayed(compose.onNodeWithText(text))
    private fun displayedButton(label: String) =
        compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty() && displayed(compose.onNodeWithContentDescription(label))

    private fun assertLists() {
        eventually { displayedButton("New list") && !displayedButton("New context") }
        assertTrue(displayedText("Workout"))
        assertTrue("the other page is off screen", !displayedText("phone"))
        tab("Lists").assertIsSelected()
        tab("Contexts").assertIsNotSelected()
    }

    private fun assertContexts() {
        eventually { displayedButton("New context") && !displayedButton("New list") }
        assertTrue(displayedText("phone"))
        assertTrue(!displayedText("Workout"))
        tab("Contexts").assertIsSelected()
        tab("Lists").assertIsNotSelected()
    }

    @Test fun swipesAndTapsBetweenThePagesAndKeepsThePage() {
        seed()
        launch()
        assertLists()
        // The toggle counts lists and contexts, not tasks.
        assertTrue(isShown("4"))
        compose.onNodeWithText("Errands").performTouchInput { swipeLeft() }
        assertContexts()
        compose.onNodeWithText("phone").performTouchInput { swipeRight() }
        assertLists()
        tab("Contexts").performClick()
        assertContexts()
        tab("Lists").performClick()
        assertLists()

        // Away and back: the page stays.
        tab("Contexts").performClick()
        assertContexts()
        compose.onNodeWithText("phone").performClick()
        shown("Call bank")
        compose.onNodeWithContentDescription("Back").performClick()
        assertContexts()
    }

    @Test fun searchesEachPage() {
        seed()
        launch()
        assertLists()
        compose.onNodeWithContentDescription("Search lists").performTextInput("work")
        eventually { !isShown("Errands") }
        compose.onNodeWithText("Work").assertIsDisplayed()
        compose.onNodeWithText("Workout").assertIsDisplayed()
        assertTrue(!isShown("Inbox"))
        compose.onNodeWithContentDescription("Search lists").performTextReplacement("zzz")
        shown("No lists match “zzz”.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear search").performClick()
        shown("Errands").assertIsDisplayed()
        compose.onNodeWithText("Inbox").assertIsDisplayed()

        tab("Contexts").performClick()
        assertContexts()
        shown("Type @ in quick add to tag a task with a context.")
        // An @ is ignored, as in the filter sheet.
        compose.onNodeWithContentDescription("Search contexts").performTextInput("@hom")
        eventually { !isShown("phone") }
        compose.onNodeWithText("home").assertIsDisplayed()
        assertTrue("no hint while searching", !isShown("Type @ in quick add to tag a task with a context."))
        compose.onNodeWithContentDescription("Search contexts").performTextReplacement("zzz")
        shown("No contexts match “zzz”.").assertIsDisplayed()

        // Each page keeps its own search.
        tab("Lists").performClick()
        assertLists()
        compose.onNodeWithText("Errands").assertIsDisplayed()
    }

    @Test fun reordersAListButNotWhileSearching() {
        runBlocking { for (name in listOf("One", "Two", "Three")) data.lists.create(name) }
        launch()
        val rowStep = (60 + 3).dp
        shown("One").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(20) { moveBy(Offset(0f, rowStep.toPx() * 2 / 20), delayMillis = 16) }
            up()
        }
        eventually { names() == listOf("Inbox", "Two", "Three", "One") }
        compose.waitForIdle()
        val top = { name: String -> compose.onNodeWithText(name).fetchSemanticsNode().boundsInRoot.top }
        assertTrue(top("Two") < top("Three") && top("Three") < top("One"))
        assertTrue("a drag isn't a long press", !isShown("Edit list"))

        // Searching: a long press opens the menu, and a drag moves nothing.
        compose.onNodeWithContentDescription("Search lists").performTextInput("t")
        eventually { !isShown("One") }
        compose.onNodeWithText("Two").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(10) { moveBy(Offset(0f, rowStep.toPx() / 10), delayMillis = 16) }
            up()
        }
        shown("Edit list").assertIsDisplayed()
        assertEquals(listOf("Inbox", "Two", "Three", "One"), names())
    }

    @Test fun makesAContextAndOpensIt() {
        seed()
        launch()
        tab("Contexts").performClick()
        assertContexts()
        compose.onNodeWithContentDescription("New context").performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("@Garage")
        compose.onNodeWithText("Create").performClick()
        // Its screen opens, empty.
        shown("No open tasks").assertIsDisplayed()
        assertTrue("Garage" in contextNames())
        compose.onNodeWithContentDescription("Back").performClick()
        assertContexts()
        compose.onNodeWithText("Garage").assertIsDisplayed()

        // A name that's taken, in another case, opens that context instead.
        compose.onNodeWithContentDescription("New context").performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("PHONE")
        compose.onNodeWithText("Create").performClick()
        shown("Call bank").assertIsDisplayed()
        assertEquals(listOf("Garage", "home", "phone"), contextNames())
    }

    private fun contextNames() = runBlocking { data.contexts.contexts().first().map { it.context.name } }
}
