package com.backlog.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.model.ListContents
import com.backlog.model.TaskItem
import com.backlog.model.TaskStatus
import com.backlog.repo.ReminderSpec
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneId
import java.time.ZonedDateTime

/** Task rows: gestures, the menu, Undo, and Today and Planned at midnight (4.2). */
@RunWith(AndroidJUnit4::class)
class TaskScreensTest : AppHarness() {
    private val inbox get() = lists().first { it.isInbox }.id
    private val today: LocalDate get() = runBlocking { data.dates.currentDate.first() }

    private fun add(title: String, date: LocalDate? = null, time: LocalTime? = null, rrule: String? = null, list: String = inbox) =
        runBlocking { data.tasks.create(list, TaskDraft(title, dueDate = date, dueTime = time, rrule = rrule)).id }

    private fun contents(list: String = inbox): ListContents = runBlocking { data.tasks.listContents(list).first()!! }
    private fun open(list: String = inbox) = contents(list).open.map { it.task.title }
    private fun completed(list: String = inbox) = contents(list).completed.map { it.task.title }
    private fun task(id: String): TaskItem? = runBlocking { data.tasks.detail(id).first()?.task }

    /** Every field of every row in the database, without the stamps, which an undo moves on (D15). */
    private fun values(rows: Set<String>? = null): Map<String, Map<String, String>> = runBlocking {
        data.dump().associate { row -> "${row.table}/${row.id}" to row.fields.associate { it.name to it.json } }
            .filterKeys { rows == null || it in rows }
    }

    private fun launchInbox() {
        launch()
        shown("Inbox").performClick()
        eventually { !onHome() }
    }

    private fun swipe(title: String, byDp: Int): SemanticsNodeInteraction = shown(title).performTouchInput {
        down(center)
        repeat(20) { moveBy(Offset(byDp.dp.toPx() / 20, 0f), delayMillis = 16) }
        up()
    }

    private fun drag(title: String, byDp: Int) = shown(title).performTouchInput {
        down(center)
        advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
        repeat(20) { moveBy(Offset(0f, byDp.dp.toPx() / 20), delayMillis = 16) }
        up()
    }

    /** A status in the status dialog, not the quick chip of the same name under the title (5.8). */
    private fun inDialog(text: String): SemanticsNodeInteraction {
        val matcher = hasText(text) and hasAnyAncestor(isDialog())
        eventually { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher)
    }

    private fun describes(label: String) = compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty()

    private fun menu(title: String, item: String) {
        shown(title).performTouchInput { longClick() }
        shown(item).performClick()
    }

    @Test fun swipingRightCompletesAndUndoRestoresEverything() {
        val id = add("Water plants", today, LocalTime(9, 0), "FREQ=DAILY;COUNT=5")
        runBlocking {
            data.tasks.setReminder(id, ReminderSpec.BeforeDue(30))
            data.contexts.attachNamed(id, "home")
            data.tasks.setField(id, "where", "balcony")
            data.tasks.complete(data.tasks.createSubtask(id, "Fill the can").id)
        }
        val before = values()
        // Without the sorts' times: an undo is an edit, so it moves Modified on (D46).
        val shownBefore = contents().copy(times = emptyMap())
        launchInbox()
        swipe("Water plants", 200)
        shown("Completed “Water plants”").assertIsDisplayed()
        assertEquals(listOf("Water plants"), completed())
        assertEquals("the next instance", listOf(today.plus(1, DateTimeUnit.DAY)), contents().open.map { it.task.dueDate })
        compose.onNodeWithText("Undo").performClick()
        eventually { contents().copy(times = emptyMap()) == shownBefore }
        // The next instance stays as a tombstone (D15); every row from before is as it was.
        assertEquals(before, values(before.keys))
        // And the row is back on screen, not still swiped away.
        compose.waitForIdle()
        shown("Water plants").assertIsDisplayed()
        swipe("Water plants", 200)
        eventually { completed() == listOf("Water plants") }
    }

    @Test fun aShortSwipeDoesNothing() {
        add("Call bank")
        val before = values()
        launchInbox()
        swipe("Call bank", 70)
        swipe("Call bank", -70)
        compose.waitForIdle()
        assertEquals(before, values())
        assertFalse(isShown("Tomorrow"))
    }

    @Test fun swipingLeftReschedulesAndUndoRestoresTheDate() {
        val id = add("Pay rent", today, LocalTime(17, 0))
        runBlocking { data.tasks.setReminder(id, ReminderSpec.BeforeDue(30)) }
        val before = values()
        launchInbox()
        swipe("Pay rent", -200)
        shown("Tomorrow").performClick()
        shown("“Pay rent” is due tomorrow").assertIsDisplayed()
        assertEquals(today.plus(1, DateTimeUnit.DAY), task(id)!!.dueDate)
        assertEquals("the time stays", LocalTime(17, 0), task(id)!!.dueTime)
        compose.onNodeWithText("Undo").performClick()
        eventually { values() == before }

        swipe("Pay rent", -200)
        shown("Next week").performClick()
        eventually { task(id)!!.dueDate != today }
        val nextWeek = task(id)!!.dueDate!!
        assertEquals(DayOfWeek.MONDAY, nextWeek.dayOfWeek)
        assertTrue(nextWeek > today && nextWeek <= today.plus(7, DateTimeUnit.DAY))

        swipe("Pay rent", -200)
        shown("Pick a date").performClick()
        // It opens on the due date, so OK alone changes nothing.
        shown("OK").performClick()
        gone("OK")
        assertEquals(nextWeek, task(id)!!.dueDate)
    }

    @Test fun picksADate() {
        val id = add("Renew passport", LocalDate(2031, 3, 10))
        launchInbox()
        menu("Renew passport", "Reschedule")
        shown("Pick a date").performClick()
        shown("OK")
        compose.onNode(hasText("March 20, 2031", substring = true) and hasAnyAncestor(isDialog())).performClick()
        compose.onNodeWithText("OK").performClick()
        eventually { task(id)!!.dueDate == LocalDate(2031, 3, 20) }
    }

    @Test fun completingAsksAboutOpenSubtasks() {
        val id = add("Plan trip")
        runBlocking {
            data.tasks.createSubtask(id, "Book flights")
            data.tasks.createSubtask(id, "Book hotel")
        }
        val before = values()
        launchInbox()
        shown("0/2").assertExists()
        compose.onNodeWithContentDescription("Complete “Plan trip”").performClick()
        shown("Complete its 2 open sub-tasks too?").assertIsDisplayed()
        assertEquals("nothing is written before the answer", before, values())
        compose.onNodeWithText("Leave open").performClick()
        eventually { completed() == listOf("Plan trip") }
        assertEquals(0, contents().completed.single().progress!!.done)
        shown("Undo").performClick()
        eventually { values() == before }

        gone("Undo")
        swipe("Plan trip", 200)
        shown("Complete all").performClick()
        eventually { completed() == listOf("Plan trip") }
        assertEquals(2, contents().completed.single().progress!!.done)
        // One step takes back both.
        shown("Undo").performClick()
        eventually { values() == before }
    }

    @Test fun deletesAndMovesWithUndo() {
        val work = runBlocking { data.lists.create("Work").id }
        val id = add("Write report")
        add("Other")
        runBlocking {
            data.tasks.createSubtask(id, "Outline")
            data.tasks.setStatus(id, statuses().single { it.name == "ONGOING" }.id)
        }
        val before = values()
        launchInbox()
        menu("Write report", "Delete")
        shown("Deleted “Write report”").assertIsDisplayed()
        assertEquals(listOf("Other"), open())
        compose.onNodeWithText("Undo").performClick()
        eventually { values() == before }

        gone("Undo")
        menu("Write report", "Move to list")
        compose.onNode(hasText("Work") and hasAnyAncestor(isDialog())).performClick()
        shown("Moved “Write report” to Work").assertIsDisplayed()
        assertEquals(listOf("Write report"), open(work))
        compose.onNodeWithText("Undo").performClick()
        eventually { values() == before }
        assertEquals(listOf("Write report", "Other"), open())
    }

    @Test fun dragsWithinTheOpenAndTheCompletedGroup() {
        for (title in listOf("One", "Two", "Three")) add(title)
        for (title in listOf("Four", "Five")) add(title).let { runBlocking { data.tasks.complete(it) } }
        launchInbox()
        shown("Completed").assertIsDisplayed()
        assertFalse("folded at first", isShown("Four"))
        drag("One", 56 * 2)
        eventually { open() == listOf("Two", "Three", "One") }
        assertFalse("a drag isn't a long press", isShown("Delete"))

        compose.onNodeWithText("Completed").performClick()
        shown("Five").assertIsDisplayed()
        compose.waitForIdle()
        // Far past the top of its group: it stops there.
        drag("Five", -56 * 4)
        eventually { completed() == listOf("Five", "Four") }
        assertEquals(listOf("Two", "Three", "One"), open())

        compose.onNodeWithText("Completed").performClick()
        gone("Five")
    }

    @Test fun theTitleCountsTasksAndTheBarTakesItOverOnceScrolled() {
        for (n in 1..30) add("Task $n")
        launchInbox()
        shown("30 open · 0 done")
        swipe("Task 1", 200)
        shown("29 open · 1 done")
        // Below 29 rows, so it's composed only once scrolled to.
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Completed"))
        gone("29 open · 1 done")
        // The title block has scrolled away; the bar shows the list's name instead.
        shown("Inbox").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        shown("29 open · 1 done")
    }

    @Test fun aCompletedTaskSwipesLeftToDeleteWithItsSubtasksAndRightToOpen() {
        val id = add("Call bank")
        val pay = add("Pay rent")
        val subtasks = runBlocking {
            val open = data.tasks.createSubtask(id, "Find the number").id
            val done = data.tasks.createSubtask(id, "Ask about fees").id
            data.tasks.complete(done)
            data.tasks.complete(id)
            listOf(open, done)
        }
        val before = values()
        launchInbox()
        shown("Completed").performClick()
        shown("Call bank")
        compose.waitForIdle()

        // Left deletes it, sub-tasks and all, and Undo brings them back (D48).
        swipe("Call bank", -200)
        shown("Deleted “Call bank”").assertIsDisplayed()
        eventually { completed().isEmpty() }
        assertTrue((subtasks + id).all { task(it) == null })
        gone("Call bank")
        compose.onNodeWithText("Undo").performClick()
        eventually { values() == before }
        assertTrue((subtasks + id).all { task(it) != null })
        compose.waitForIdle()
        shown("Call bank").assertIsDisplayed()

        // Right reopens it.
        swipe("Call bank", 200)
        eventually { open().toSet() == setOf("Pay rent", "Call bank") }

        // An open task's left swipe still reschedules.
        compose.waitForIdle()
        swipe("Pay rent", -200)
        shown("Tomorrow").performClick()
        eventually { task(pay)!!.dueDate == today.plus(1, DateTimeUnit.DAY) }
        assertTrue("both still there", task(id) != null && task(pay) != null)
    }

    @Test fun picksAStatusFromTheMenuAndTheChip() {
        val id = add("Write report")
        launchInbox()
        assertFalse("TODO has no chip", isShown("TODO"))
        menu("Write report", "Set status")
        inDialog("ONGOING").performClick()
        eventually { contents().open.single().status.name == "ONGOING" }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Status: ONGOING").performClick()
        inDialog("CANCELLED").performClick()
        shown("Cancelled “Write report”").assertIsDisplayed()
        assertTrue(task(id)!!.isCompleted)
        compose.onNodeWithText("Undo").performClick()
        eventually { contents().open.singleOrNull()?.status?.name == "ONGOING" }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Status: ONGOING").performClick()
        inDialog("TODO").performClick()
        eventually { contents().open.single().status.id == TaskStatus.TODO_ID }
        // The row's pill goes; the quick chip "ONGOING" under the title stays.
        eventually { !describes("Status: ONGOING") }
    }

    @Test fun aLongPressOnTheCheckboxPicksAStatus() {
        add("Write report")
        launchInbox()
        compose.onNodeWithContentDescription("Complete “Write report”").performTouchInput { longClick() }
        inDialog("ONGOING")
        assertFalse("the row's menu stays shut", isShown("Move to list"))
        inDialog("ONGOING").performClick()
        eventually { contents().open.single().status.name == "ONGOING" }
        // Anywhere else on the row, a long press still opens its menu.
        menu("Write report", "Move to list")
        shown("Inbox")
    }

    @Test fun withoutStatusesALongPressOnTheCheckboxOpensTheMenu() {
        runBlocking { for (status in TaskStatus.NEW_LIST_IDS) data.statuses.removeFromList(inbox, status) }
        add("Write report")
        launchInbox()
        compose.onNodeWithContentDescription("Complete “Write report”").performTouchInput { longClick() }
        shown("Move to list").assertIsDisplayed()
        assertFalse(isShown("Set status"))
    }

    @Test fun aListWithOnlyTodoAndDoneHasNoStatusUi() {
        runBlocking { for (status in TaskStatus.NEW_LIST_IDS) data.statuses.removeFromList(inbox, status) }
        add("Write report")
        launchInbox()
        shown("Write report").performTouchInput { longClick() }
        shown("Move to list").assertIsDisplayed()
        assertFalse(isShown("Set status"))
    }

    @Test fun aContextShowsItsTasksFromEveryList() {
        val work = runBlocking { data.lists.create("Work").id }
        runBlocking {
            data.contexts.attachNamed(add("Call bank"), "phone")
            data.contexts.attachNamed(add("Call client", list = work), "phone")
        }
        launch()
        compose.onNodeWithText("Contexts").performClick()
        shown("phone").performClick()
        shown("Call client").assertIsDisplayed()
        swipe("Call bank", 200)
        gone("Call bank")
        assertEquals(listOf("Call bank"), completed())
        val top = { text: String -> shown(text).fetchSemanticsNode().boundsInRoot.top }
        shown("Undo").performClick()
        shown("Call bank")
        compose.waitForIdle()
        assertTrue("in the lists' order", top("Call bank") < top("Call client"))
    }

    /** The clock runs into midnight by itself, with no signal from the system (D10). */
    @Test fun plannedAndTodayRollOverAtMidnight() {
        setClock(12, 0, 0)
        val day = today
        add("Yesterday's", day.plus(-1, DateTimeUnit.DAY))
        add("Today's", day)
        add("Tomorrow's", day.plus(1, DateTimeUnit.DAY))
        launch()
        compose.onNodeWithContentDescription("Today, 2 tasks").performClick()
        shown("Today's")
        assertFalse(isShown("Tomorrow's"))
        compose.onNodeWithContentDescription("Overdue, Yesterday").assertExists()
        compose.onNodeWithContentDescription("Due Today").assertExists()

        setClock(23, 59, 57)
        // Restarts the wait for midnight, which began at noon. The date is the same.
        data.dates.timeChanged()
        compose.waitForIdle()
        assertEquals(day, today)
        assertFalse(isShown("Tomorrow's"))

        compose.waitUntil(10_000) { isShown("Tomorrow's") }
        assertEquals(day.plus(1, DateTimeUnit.DAY), today)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Due Today").assertExists()
        compose.onNodeWithContentDescription("Overdue, Yesterday").assertExists()
        val top = { text: String -> shown(text).fetchSemanticsNode().boundsInRoot.top }
        assertTrue(top("Overdue") < top("Today's") && top("Today's") < top("Tomorrow's"))

        compose.onNodeWithContentDescription("Back").performClick()
        newListButton()
        compose.onNodeWithContentDescription("Today, 3 tasks").assertExists()
        compose.onNodeWithContentDescription("Planned, 3 tasks").performClick()
        shown("Tomorrow's")
        assertNull("nothing is due the day after", runBlocking { data.dates.planned().first() }.getOrNull(2))
    }

    /** Moves the app's clock to this time today; it runs on from there. */
    private fun setClock(hour: Int, minute: Int, second: Int) {
        val now = ZonedDateTime.now(ZoneId.systemDefault())
        clockOffset = now.withHour(hour).withMinute(minute).withSecond(second).withNano(0).toInstant().toEpochMilli() -
            now.toInstant().toEpochMilli()
    }
}
