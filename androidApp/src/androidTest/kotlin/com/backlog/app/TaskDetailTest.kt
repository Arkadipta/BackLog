package com.backlog.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.model.Priority
import com.backlog.model.Reminder
import com.backlog.model.RepeatFrom
import com.backlog.model.TaskDetail
import com.backlog.model.TaskField
import com.backlog.repo.ReminderSpec
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The task detail screen (4.3, redesigned in 5.6), on Tue 8 Dec 2026 at 10:20. Every edit is read back from the database. */
@RunWith(AndroidJUnit4::class)
class TaskDetailTest : AppHarness() {
    private val today = LocalDate(2026, 12, 8)

    private fun millis(local: String) = LocalDateTime.parse(local).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

    @Before fun setTheClock() {
        clockOffset = millis("2026-12-08T10:20") - System.currentTimeMillis()
        runBlocking { data.dates.timeChanged() }
    }

    private fun create(title: String, date: LocalDate? = null, time: LocalTime? = null) =
        runBlocking { data.tasks.create(lists().first { it.isInbox }.id, TaskDraft(title, dueDate = date, dueTime = time)).id }

    private fun detail(id: String): TaskDetail? = runBlocking { data.tasks.detail(id).first() }
    private fun task(id: String) = detail(id)!!.task

    private fun open(title: String) {
        launch()
        shown("Inbox").performClick()
        eventually { !isShown("New list") }
        shown(title).performClick()
        eventually { describes("More") }
    }

    private fun describes(label: String) = compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty()

    private fun scrollTo(matcher: androidx.compose.ui.test.SemanticsMatcher) =
        compose.onNode(hasScrollToNodeAction() and !hasAnyAncestor(isDialog())).performScrollToNode(matcher)

    /** A field's row, by its name. */
    private fun row(label: String) = compose.onNode(hasText(label) and !hasAnyAncestor(isDialog())).also { scrollTo(hasText(label)) }

    private fun pick(option: String) {
        val matcher = hasText(option) and hasAnyAncestor(isDialog())
        eventually { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(matcher).performClick()
    }

    /** A property tile, by what it changes: "due date", "reminder", "priority" or "repeat". */
    private fun tile(name: String): SemanticsNodeInteraction {
        val matcher = SemanticsMatcher("changes $name") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Change $name" }
        scrollTo(matcher)
        return compose.onNode(matcher)
    }

    /** An item of the open dropdown menu. */
    private fun menuItem(text: String) {
        val matcher = hasText(text) and hasAnyAncestor(isPopup())
        eventually { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(matcher).performClick()
    }

    private fun button(label: String) = compose.onNodeWithContentDescription(label).also { scrollTo(hasContentDescription(label)) }

    private fun inField(label: String) = compose.onNode(hasSetTextAction() and hasContentDescription(label)).also {
        scrollTo(hasSetTextAction() and hasContentDescription(label))
    }

    private fun inDialog(label: String) = compose.onNode(hasSetTextAction() and hasText(label) and hasAnyAncestor(isDialog()))

    @Test fun titleListStatusAndPriority() {
        val work = runBlocking { data.lists.create("Work").id }
        val id = create("Call bank")
        open("Call bank")
        inField("Title").performTextReplacement("Call the bank")
        inField("Title").performImeAction()
        eventually { task(id).title == "Call the bank" }
        // A blank title goes back.
        inField("Title").performTextReplacement("  ")
        inField("Title").performImeAction()
        shown("Call the bank")
        assertEquals("Call the bank", task(id).title)

        tile("priority").performClick()
        pick("Medium")
        eventually { task(id).priority == Priority.MEDIUM }
        button("Clear priority").performClick()
        eventually { task(id).priority == Priority.NONE }
        assertFalse(describes("Clear priority"))

        // The chip under the title.
        compose.onNode(hasText("Inbox") and hasClickAction()).performClick()
        pick("Work")
        eventually { task(id).listId == work }
        shown("Work")
        // And More's Move to list.
        compose.onNodeWithContentDescription("More").performClick()
        menuItem("Move to list")
        pick("Inbox")
        eventually { task(id).listId != work }
        compose.onNode(hasText("Inbox") and hasClickAction()).performClick()
        pick("Work")
        eventually { task(id).listId == work }

        // The split button's menu.
        compose.onNodeWithContentDescription("Choose status").performClick()
        menuItem("ONGOING")
        eventually { detail(id)!!.status.name == "ONGOING" }
        assertFalse(task(id).isCompleted)
        compose.onNodeWithContentDescription("Choose status").performClick()
        menuItem("DONE")
        eventually { task(id).isCompleted }
        compose.onNodeWithContentDescription("Mark “Call the bank” as not done").assertIsOn().performClick()
        eventually { !task(id).isCompleted }
        compose.onNodeWithContentDescription("Complete “Call the bank”").assertIsOff()
    }

    @Test fun aListWithOnlyTodoAndDoneShowsNoStatus() {
        runBlocking {
            val inbox = lists().first { it.isInbox }.id
            for (status in data.statuses.listStatuses(inbox).first()) {
                if (!status.isBuiltIn) data.statuses.removeFromList(inbox, status.id)
            }
        }
        create("Call bank")
        open("Call bank")
        tile("priority").assertIsDisplayed()
        assertFalse(describes("Choose status"))
        shown("Inbox")
        assertFalse(isShown("TODO"))
    }

    @Test fun dueDateTimeAndReminder() {
        val id = create("Call bank")
        open("Call bank")
        assertFalse("nothing to clear", describes("Clear due date"))
        tile("due date").performClick()
        // It opens on today.
        pick("OK")
        eventually { task(id).dueDate == today }
        shown("Due · All day")
        // The date picker goes on to the time, which opens on 09:00.
        tile("due date").performClick()
        pick("Time")
        shown("Due time")
        pick("OK")
        eventually { task(id).dueTime == LocalTime(9, 0) }
        assertEquals(today, task(id).dueDate)
        assertFalse(isShown("Due · All day"))

        tile("reminder").performClick()
        pick("30 minutes before")
        eventually { task(id).reminder?.atMillis == millis("2026-12-08T08:30") }
        assertEquals(30, (task(id).reminder as Reminder.BeforeDue).minutes)
        shown("30 minutes before")

        // Without the time it counts back from 09:00, and without the date it goes (D7).
        tile("due date").performClick()
        pick("Time")
        pick("All day")
        eventually { task(id).dueTime == null }
        assertEquals(today, task(id).dueDate)
        compose.onNode(hasText("counts back from", substring = true)).assertIsDisplayed()
        button("Clear due date").performClick()
        eventually { task(id).dueDate == null && task(id).reminder == null }

        tile("reminder").performClick()
        assertFalse("an offset needs a due date", isShown("30 minutes before"))
        pick("Pick a date and time")
        pick("OK")
        shown("Reminder time")
        pick("OK")
        // The next whole hour.
        eventually { (task(id).reminder as? Reminder.Absolute)?.atMillis == millis("2026-12-08T11:00") }
        compose.onNode(hasText("Rings ", substring = true)).assertIsDisplayed()
        button("Clear reminder").performClick()
        eventually { task(id).reminder == null }
    }

    @Test fun repeatPresetsAndTheBuilder() {
        val id = create("Water plants", today)
        open("Water plants")
        tile("repeat").performClick()
        pick("Monthly on the 2nd Tue")
        eventually { task(id).rrule == "FREQ=MONTHLY;BYDAY=2TU" }
        assertEquals(RepeatFrom.DUE, task(id).repeatFrom)

        tile("repeat").performClick()
        pick("Custom…")
        shown("Every")
        // It opens on the rule as it is.
        shown("On a weekday of the month")
        shown("month")
        compose.onNodeWithText("week").performClick()
        compose.onNode(hasContentDescription("Interval")).performTextReplacement("2")
        compose.onNodeWithContentDescription("Thursday").performClick()
        compose.onNodeWithText("After a number of times").performClick()
        compose.onNode(hasContentDescription("Times")).performTextReplacement("6")
        compose.onNodeWithText("From the day it’s done").performClick()
        shown("Every 2 weeks on Tue, Thu, 6 times")
        compose.onNodeWithText("Done").performClick()
        eventually { task(id).rrule == "FREQ=WEEKLY;INTERVAL=2;BYDAY=TU,TH;COUNT=6" }
        assertEquals(RepeatFrom.COMPLETION, task(id).repeatFrom)
        shown("Repeat · from when done")

        button("Clear repeat").performClick()
        eventually { task(id).rrule == null }
    }

    @Test fun repeatingATaskWithNoDateDatesIt() {
        val id = create("Water plants")
        open("Water plants")
        tile("repeat").performClick()
        pick("Daily")
        eventually { task(id).rrule == "FREQ=DAILY" }
        assertEquals(today, task(id).dueDate)
    }

    @Test fun contextsAndFields() {
        runBlocking { data.contexts.create("errands") }
        val id = create("Buy stamps")
        open("Buy stamps")
        button("Add a context").performClick()
        inDialog("Name").performTextInput("err")
        pick("@errands")
        eventually { detail(id)!!.contexts.map { it.name } == listOf("errands") }
        button("Add a context").performClick()
        inDialog("Name").performTextInput("post office")
        shown("Creates the context @post office.")
        pick("Add")
        eventually { detail(id)!!.contexts.map { it.name } == listOf("errands", "post office") }
        row("@errands").performClick()
        eventually { detail(id)!!.contexts.map { it.name } == listOf("post office") }

        button("Add a field").performClick()
        inDialog("Key").performTextInput("ref")
        inDialog("Value").performTextInput("42")
        pick("Add")
        eventually { detail(id)!!.fields == listOf(TaskField("ref", "42")) }
        // A new key replaces the old one.
        row("ref:42").performClick()
        inDialog("Key").performTextReplacement("order")
        inDialog("Value").performTextReplacement("43")
        pick("Save")
        eventually { detail(id)!!.fields == listOf(TaskField("order", "43")) }
        row("order:43").performClick()
        inDialog("Value").performTextReplacement("")
        pick("Save")
        eventually { detail(id)!!.fields.isEmpty() }
    }

    private fun checklist(id: String) = detail(id)!!.checklist.items.map { it.title }

    @Test fun theChecklist() {
        val id = create("Plan trip")
        open("Plan trip")
        for (title in listOf("Flights", "Hotel", "Visa")) {
            inField("Add a sub-task").performTextInput(title)
            inField("Add a sub-task").performImeAction()
            eventually { title in checklist(id) }
        }
        assertEquals(listOf("Flights", "Hotel", "Visa"), checklist(id))

        button("Complete “Hotel”").performClick()
        eventually { detail(id)!!.checklist.done == 1 }
        shown("1 of 3")

        // Visa to the top, by its handle.
        scrollTo(hasContentDescription("Notes"))
        compose.onNodeWithContentDescription("Drag “Visa”").performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, -(130.dp.toPx()) / 20), delayMillis = 16) }
            up()
        }
        eventually { checklist(id) == listOf("Visa", "Flights", "Hotel") }

        // Renamed in place: leaving the field saves.
        val line = hasSetTextAction() and hasText("Flights")
        compose.onNode(line).performTextReplacement("Book flights")
        compose.onNode(hasText("Book flights")).performImeAction()
        eventually { checklist(id) == listOf("Visa", "Book flights", "Hotel") }

        compose.onNode(hasSetTextAction() and hasText("Hotel")).performClick()
        button("Delete “Hotel”").performClick()
        eventually { checklist(id) == listOf("Visa", "Book flights") }
        shown("Deleted “Hotel”")
        compose.onNodeWithText("Undo").performClick()
        eventually { checklist(id) == listOf("Visa", "Book flights", "Hotel") }
        assertTrue(detail(id)!!.checklist.items.last().isCompleted)
    }

    @Test fun textLeftBehindIsSaved() {
        val id = create("Plan trip")
        open("Plan trip")
        inField("Title").performTextReplacement("Plan Goa trip")
        inField("Add a sub-task").performTextInput("Flights")
        inField("Notes").performTextInput("Two weeks")
        compose.onNodeWithContentDescription("Back").performClick()
        eventually { task(id).title == "Plan Goa trip" && checklist(id) == listOf("Flights") && task(id).notesMd == "Two weeks" }
    }

    @Test fun notesAreSavedAndPreviewed() {
        val id = create("Plan trip")
        open("Plan trip")
        val notes = "# Goa\n\n**Pack** light, see [the list](https://example.com)\n\n- [x] passport\n- [ ] charger"
        inField("Notes").performTextInput(notes)
        // Saved when typing pauses, with nothing else done.
        eventually { task(id).notesMd == notes }
        row("Preview").performClick()
        shown("Goa").assertIsDisplayed()
        scrollTo(hasText("charger"))
        compose.onNodeWithText("passport").assertIsDisplayed()
        eventually { isShown("Pack light, see the list") }
        assertFalse("the source is gone", isShown(notes))
        row("Edit").performClick()
        shown(notes)
        // The other devices' edits show too.
        runBlocking { data.tasks.setNotes(id, "From the Mac") }
        shown("From the Mac")
    }

    @Test fun aTaskWithNotesOpensOnThePreview() {
        val id = create("Plan trip")
        runBlocking { data.tasks.setNotes(id, "Some *emphasis*") }
        open("Plan trip")
        scrollTo(hasText("Some emphasis"))
        compose.onNodeWithText("Some emphasis").assertIsDisplayed()
    }

    @Test fun deletingClosesTheScreenAndUndoBringsTheTaskBack() {
        val id = create("Plan trip")
        runBlocking { data.tasks.createSubtask(id, "Flights") }
        open("Plan trip")
        compose.onNodeWithContentDescription("More").performClick()
        menuItem("Delete")
        shown("Deleted “Plan trip”").assertIsDisplayed()
        shown("No open tasks")
        assertNull(detail(id))
        compose.onNodeWithText("Undo").performClick()
        shown("Plan trip").assertIsDisplayed()
        assertEquals(listOf("Flights"), checklist(id))
    }

    @Test fun completingWithOpenSubtasksAsksFirst() {
        val id = create("Plan trip")
        runBlocking { data.tasks.createSubtask(id, "Flights") }
        open("Plan trip")
        compose.onNodeWithContentDescription("Complete “Plan trip”").performClick()
        pick("Complete both")
        eventually { task(id).isCompleted && detail(id)!!.checklist.done == 1 }
    }

    @Test fun anUnusualReminderOffsetIsShown() {
        val id = create("Call bank", today, LocalTime(17, 0))
        runBlocking { data.tasks.setReminder(id, ReminderSpec.BeforeDue(45)) }
        open("Call bank")
        shown("45 minutes before")
        tile("reminder").performClick()
        pick("45 minutes before")
        compose.waitForIdle()
        assertEquals(45, (task(id).reminder as Reminder.BeforeDue).minutes)
    }

    /** The split button's leading part: the status it shows, which a tap steps on. */
    private fun statusButton(name: String) = compose.onNode(hasText(name) and hasClickAction() and !hasAnyAncestor(isPopup()))

    @Test fun theSplitButtonStepsThroughTheListsStatusesBackToTheFirst() {
        val id = create("Call bank")
        runBlocking { data.tasks.createSubtask(id, "Find the number") }
        val inbox = lists().first { it.isInbox }.id
        val order = runBlocking { data.statuses.listStatuses(inbox).first() }
        assertTrue("the Inbox uses statuses besides TODO and DONE", order.size > 2)
        open("Call bank")
        // The list's order, wrapping at the end, as the Mac's S does. Each closed one asks about the open sub-task once.
        var asked = false
        for (next in order.drop(1) + order.first()) {
            val now = detail(id)!!.status
            statusButton(now.name).performClick()
            if (next.category.isClosed && !task(id).isCompleted) {
                pick("Leave open")
                asked = true
            }
            eventually { detail(id)!!.status.id == next.id }
            assertEquals(next.category.isClosed, task(id).isCompleted)
            shown(next.name)
        }
        assertTrue(asked)
        assertEquals(order.first().id, detail(id)!!.status.id)
        assertFalse(task(id).isCompleted)
        assertEquals("the sub-task was left open", 0, detail(id)!!.checklist.done)
    }

    @Test fun markDoneClosesTheTaskAndReopensIt() {
        val id = create("Call bank")
        open("Call bank")
        compose.onNodeWithContentDescription("Mark done").performClick()
        eventually { task(id).isCompleted }
        shown("Completed “Call bank”")
        compose.onNodeWithContentDescription("Reopen").performClick()
        eventually { !task(id).isCompleted }
        eventually { describes("Mark done") }
        assertEquals("TODO", detail(id)!!.status.name)
    }

    @Test fun aSubtaskShowsItsParentAndNoStatus() {
        val id = create("Plan trip")
        val sub = runBlocking { data.tasks.createSubtask(id, "Book flights").id }
        runBlocking { data.tasks.setStatus(id, statuses().first { it.name == "ONGOING" }.id) }
        launch()
        // Search is the way to a sub-task's own screen.
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("flights")
        shown("Book flights").performClick()
        eventually { describes("More") }
        shown("Sub-task of").assertIsDisplayed()
        assertFalse("a sub-task has only its checkbox (D33)", describes("Choose status"))
        assertFalse("nor tiles, contexts or notes", isShown("Priority") || describes("Add a context") || isShown("Notes"))
        compose.onNodeWithContentDescription("Mark done").performClick()
        eventually { task(sub).isCompleted }
        shown("Plan trip").performClick()
        shown("ONGOING").assertIsDisplayed()
        shown("Priority").assertIsDisplayed()
    }
}
