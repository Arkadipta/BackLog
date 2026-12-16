package com.backlog.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Sub-tasks expanded under their task's row (5.18, D47). */
@RunWith(AndroidJUnit4::class)
class SubtaskRowsTest : AppHarness() {
    private val inbox get() = lists().first { it.isInbox }.id
    private val today: LocalDate get() = runBlocking { data.dates.currentDate.first() }

    /** "Trip" with three sub-tasks, made in this order. */
    private fun trip(due: LocalDate? = null): String = runBlocking {
        val id = data.tasks.create(inbox, TaskDraft("Trip", dueDate = due)).id
        for (title in SUBTASKS) data.tasks.createSubtask(id, title)
        id
    }

    private fun checklist(id: String) = runBlocking { data.tasks.checklist(id).first().items }

    private fun chip(done: Int, total: Int): SemanticsNodeInteraction {
        val description = "$done of $total sub-tasks done"
        eventually { compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(description))).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNodeWithContentDescription(description)
    }

    private fun SemanticsNodeInteraction.says(state: String, action: String) = assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state))
        .assert(SemanticsMatcher("double-tap to $action") { it.config.getOrNull(SemanticsActions.OnClick)?.label == action })

    private fun top(text: String) = shown(text).fetchSemanticsNode().boundsInRoot.top

    private fun left(matcher: SemanticsMatcher) = compose.onNode(matcher, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left

    private fun openInbox() {
        shown("Inbox").performClick()
        eventually { !onHome() }
    }

    private fun showsSubtasks() {
        SUBTASKS.forEach(::shown)
        val tops = listOf("Trip").plus(SUBTASKS).map(::top)
        assertEquals("the task, then its sub-tasks in their order", tops.sorted(), tops)
    }

    private fun hidesSubtasks() = SUBTASKS.forEach(::gone)

    @Test fun expandingShowsTheSubtasksInOrderAndTickingOneChangesTheChip() {
        val id = trip()
        runBlocking { data.tasks.create(inbox, TaskDraft("Call bank")) }
        launch()
        openInbox()
        chip(0, 3).says("Collapsed", "Show sub-tasks")
        assertTrue(SUBTASKS.none(::isShown))

        chip(0, 3).performClick()
        showsSubtasks()
        chip(0, 3).says("Expanded", "Hide sub-tasks")
        // Indented: the sub-task's checkbox starts where the task's title does.
        val box = compose.onNode(hasContentDescription("Complete “Book flights”"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val glyphLeft = box.center.x - with(compose.density) { 10.dp.toPx() }
        assertEquals(left(hasText("Trip")), glyphLeft, with(compose.density) { 1.dp.toPx() })
        // The row after the task comes after its sub-tasks.
        assertTrue(top("Call bank") > top("Pack"))

        // Ticking one writes at once and moves the chip; it stays in its place, struck through.
        compose.onNodeWithContentDescription("Complete “Book hotel”").performClick()
        chip(1, 3)
        assertEquals(listOf(false, true, false), checklist(id).map { it.isCompleted })
        showsSubtasks()
        // And back, with no snackbar either way, as in the task's details.
        compose.onNodeWithContentDescription("Mark “Book hotel” as not done").performClick()
        chip(0, 3)
        assertTrue(checklist(id).none { it.isCompleted })
        assertTrue(!isShown("Undo"))

        chip(0, 3).performClick()
        hidesSubtasks()
        chip(0, 3).says("Collapsed", "Show sub-tasks")
        shown("Trip")
    }

    @Test fun aSubtaskOpensItsParentAndCantBeSwiped() {
        val id = trip()
        launch()
        openInbox()
        chip(0, 3).performClick()
        showsSubtasks()

        // Swipes on a sub-task do nothing: it neither completes nor asks to reschedule.
        shown("Pack").performTouchInput { swipeRight() }
        shown("Pack").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertTrue(checklist(id).none { it.isCompleted })
        assertTrue(!isShown("Tomorrow"))

        shown("Pack").performClick()
        // The parent's details: its checklist, each sub-task with a drag handle.
        eventually { compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Drag “Pack”"))).fetchSemanticsNodes().isNotEmpty() }
        shown("Add a sub-task")
    }

    @Test fun eachScreenKeepsWhatsOpenAcrossARotationAndAVisitElsewhere() {
        trip(due = today)
        val container = launchToRecreate()
        openInbox()
        chip(0, 3).performClick()
        showsSubtasks()

        recreate(container)
        showsSubtasks()
        chip(0, 3).says("Expanded", "Hide sub-tasks")

        // Today is a screen of its own, with the task folded.
        compose.onNodeWithContentDescription("Back").performClick()
        eventually { onHome() }
        shown("Today").performClick()
        chip(0, 3).says("Collapsed", "Show sub-tasks")
        assertTrue(SUBTASKS.none(::isShown))
        chip(0, 3).performClick()
        showsSubtasks()
        recreate(container)
        showsSubtasks()
        chip(0, 3).performClick()
        hidesSubtasks()

        // The list kept its own while the app ran.
        compose.onNodeWithContentDescription("Back").performClick()
        eventually { onHome() }
        openInbox()
        showsSubtasks()
    }

    @Test fun aTaskClosedWithItsSubtasksShowsThemDoneInCompleted() {
        val id = trip()
        launch()
        openInbox()
        chip(0, 3).performClick()
        showsSubtasks()
        SUBTASKS.forEach { compose.onNodeWithContentDescription("Complete “$it”").performClick() }
        chip(3, 3)
        assertTrue(checklist(id).all { it.isCompleted })
        // The parent itself is still open, and so is its row.
        compose.onNodeWithContentDescription("Complete “Trip”").performClick()
        shown("Completed").performClick()
        showsSubtasks()
        chip(3, 3).says("Expanded", "Hide sub-tasks")
    }

    private companion object {
        val SUBTASKS = listOf("Book flights", "Book hotel", "Pack")
    }
}
