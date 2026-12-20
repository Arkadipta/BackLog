package com.backlog.app

import android.view.KeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.model.Priority
import com.backlog.model.Reminder
import com.backlog.model.RepeatFrom
import com.backlog.model.TaskDetail
import com.backlog.parse.DateOrder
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

/** The add sheet (4.3), on Wed 25 Nov 2026 at 10:30, the day the shared parser's tests use. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class QuickAddTest : AppHarness() {
    private fun millis(local: String) = LocalDateTime.parse(local).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

    @Before fun setTheClock() {
        clockOffset = millis("2026-11-25T10:30") - System.currentTimeMillis()
        runBlocking { data.dates.timeChanged() }
    }

    private fun tasks(): List<TaskDetail> = runBlocking {
        data.tasks.allTasks().first().filter { !it.isSubtask }.map { data.tasks.detail(it.id).first()!! }
    }

    private fun task(title: String): TaskDetail {
        eventually { tasks().any { it.task.title == title } }
        return tasks().single { it.task.title == title }
    }

    // The sheet's field, not Home's search (5.9).
    private val field: SemanticsNodeInteraction get() = compose.onNode(hasSetTextAction() and hasContentDescription("New task"))
    private fun text() = field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)!!.text

    private fun openSheet() {
        compose.onNodeWithContentDescription("New task").performClick()
        eventually { isShown("Add") }
    }

    private fun pressBack() = InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

    private fun sheetCloses() = eventually { !isShown("Add") }

    private fun add(text: String) {
        openSheet()
        field.performTextInput(text)
        shown("Add").performClick()
        sheetCloses()
    }

    /** Saving said where the task went, with no Undo (D44). */
    private fun says(message: String, substring: Boolean = false) {
        eventually { compose.onAllNodesWithText(message, substring = substring).fetchSemanticsNodes().isNotEmpty() }
        assertFalse("no Undo after adding", isShown("Undo"))
    }

    /** The new row is in front of us, so saving said nothing (D44). */
    private fun saysNothing(title: String) {
        task(title)
        compose.waitForIdle()
        assertTrue("no message", compose.onAllNodesWithText("Added", substring = true).fetchSemanticsNodes().isEmpty())
        assertFalse(isShown("Undo"))
    }

    private fun backspace(times: Int = 1) = repeat(times) {
        field.performKeyInput { pressKey(Key.Backspace) }
        compose.waitForIdle()
    }

    /** The same five lines, and the same values, as the shared `QuickAddCreateTest` and the Mac's `QuickAddTests`. */
    @Test fun theSpecsFiveExamplesMakeTheTasksTheyMakeOnTheMac() {
        val (finance, personal) = runBlocking { data.lists.create("Finance").id to data.lists.create("Personal").id }
        val inbox = lists().first { it.isInbox }.id
        launch()

        add("Call bank tomorrow 5pm !high +finance")
        with(task("Call bank").task) {
            assertEquals(finance, listId)
            assertEquals(LocalDate(2026, 11, 26), dueDate)
            assertEquals(LocalTime(17, 0), dueTime)
            assertEquals(Priority.HIGH, priority)
            assertNull(reminder)
        }

        add("Pay credit card every month on 5 ^9am")
        with(task("Pay credit card").task) {
            assertEquals(inbox, listId)
            assertEquals("FREQ=MONTHLY;BYMONTHDAY=5", rrule)
            assertEquals(RepeatFrom.DUE, repeatFrom)
            assertEquals(LocalDate(2026, 12, 5), dueDate)
            assertNull(dueTime)
            assertTrue(reminder is Reminder.Absolute)
            assertEquals(millis("2026-12-05T09:00"), reminder!!.atMillis)
        }

        add("Water plants every 3 days after done")
        with(task("Water plants").task) {
            assertEquals("FREQ=DAILY;INTERVAL=3", rrule)
            assertEquals(RepeatFrom.COMPLETION, repeatFrom)
            assertEquals(LocalDate(2026, 11, 25), dueDate)
        }

        add("Read Network Momentum paper fri // focus on the graph construction")
        with(task("Read Network Momentum paper").task) {
            assertEquals(LocalDate(2026, 11, 27), dueDate)
            assertEquals("focus on the graph construction", notesMd)
        }

        add("Plan Goa trip +personal\n- book flights\n- book hotel")
        with(task("Plan Goa trip")) {
            assertEquals(personal, task.listId)
            assertEquals(listOf("book flights", "book hotel"), checklist.items.map { it.title })
        }
        assertEquals(5, tasks().size)
    }

    @Test fun chipsShowWhatEachTokenMeans() {
        runBlocking {
            data.lists.create("Finance")
            data.contexts.create("errands")
        }
        launch()
        openSheet()
        field.performTextInput("Call bank tomorrow !high +fin @errands @new ref:42 every mon ^30m // ask")
        for (chip in listOf(
            "Tomorrow", "High priority", "Finance", "errands", "New context “new”", "ref: 42", "Weekly on Mon",
            "Remind 30 minutes before", "Notes",
        )) {
            // The list is also named beside Add.
            eventually { isShown(chip) }
        }
        field.performTextReplacement("Call bank ^30m")
        shown("A reminder before the due time needs a due date").assertIsDisplayed()
        gone("High priority")
    }

    @Test fun backspaceTurnsAChipBackIntoTextThenDeletes() {
        launch()
        openSheet()
        field.performTextInput("Watch Tomorrow")
        shown("Tomorrow").assertIsDisplayed()
        backspace()
        gone("Tomorrow")
        assertEquals("the key only undid the guess", "Watch Tomorrow", text())
        // Typing on keeps it as text.
        field.performTextInput(" Never Dies")
        assertEquals("Watch Tomorrow Never Dies", text())
        compose.waitForIdle()
        backspace(2)
        assertEquals("Watch Tomorrow Never Di", text())
        shown("Add").performClick()
        sheetCloses()
        assertNull(task("Watch Tomorrow Never Di").task.dueDate)
    }

    private fun goesTo(list: String) =
        eventually { compose.onAllNodesWithContentDescription("Goes to $list").fetchSemanticsNodes().isNotEmpty() }

    /** Types [text] a character at a time, as keys. */
    private fun typeKeys(text: String) = text.forEach {
        field.performTextInput(it.toString())
        compose.waitForIdle()
    }

    /** D45 (dogfood item 16): one key turns the chip back, then one key per character. */
    @Test fun backspaceThroughATurnedBackListThenTypeAnother() {
        runBlocking {
            data.lists.create("Personal")
            data.lists.create("Work")
        }
        launch()
        openSheet()
        field.performTextInput("Something +Personal")
        goesTo("Personal")
        var presses = 0
        backspace().also { presses++ }
        assertEquals("the key only undid the guess", "Something +Personal", text())
        goesTo("Inbox")
        repeat(8) {
            backspace().also { presses++ }
            goesTo("Inbox")
        }
        assertEquals("Something +", text())
        assertEquals(9, presses)
        typeKeys("Work").also { presses += 4 }
        goesTo("Work")
        assertEquals(13, presses)
        shown("Add").performClick()
        sheetCloses()
        assertEquals("Work", task("Something").list!!.name)
    }

    /** Your example: a typo deleted back, then typing on is read again; a space after a turned-back word isn't. */
    @Test fun typingOnATurnedBackWordReadsItAgain() {
        runBlocking { data.lists.create("Personal") }
        launch()
        openSheet()
        field.performTextInput("Buy Groceries +Persomal")
        shown("No list “Persomal”").assertIsDisplayed()
        backspace(4)
        assertEquals("Buy Groceries +Perso", text())
        goesTo("Inbox")
        typeKeys("n")
        goesTo("Personal")
        shown("Add").performClick()
        sheetCloses()
        assertEquals("Personal", task("Buy Groceries").list!!.name)

        openSheet()
        field.performTextInput("Email +Personal")
        goesTo("Personal")
        backspace()
        typeKeys(" about rent")
        goesTo("Inbox")
        shown("Add").performClick()
        sheetCloses()
        assertEquals("Inbox", task("Email +Personal about rent").list!!.name)
    }

    @Test fun anUnknownListIsOfferedAndCreated() {
        launch()
        openSheet()
        field.performTextInput("Renew passport +travel")
        shown("No list “travel”").assertIsDisplayed()
        compose.onNodeWithContentDescription("Goes to Inbox").assertIsDisplayed()
        shown("Create list “Travel”").performClick()
        eventually { "Travel" in names() }
        eventually { compose.onAllNodesWithContentDescription("Goes to Travel").fetchSemanticsNodes().isNotEmpty() }
        gone("Create list “Travel”")
        shown("Add").performClick()
        // From Home, which shows no tasks.
        says("Added “Renew passport” to Travel")
        assertEquals("Travel", task("Renew passport").list!!.name)
    }

    @Test fun withoutTheOfferAnUnknownListFallsBack() {
        launch()
        add("Renew passport +travel")
        assertEquals("Inbox", task("Renew passport").list!!.name)
        assertEquals(listOf("Inbox"), names())
    }

    @Test fun contextsAutocompleteAfterTheSigil() {
        runBlocking {
            data.contexts.create("errands")
            data.contexts.create("deep work")
        }
        launch()
        openSheet()
        field.performTextInput("Buy stamps @Er")
        shown("@errands").performClick()
        eventually { text() == "Buy stamps @errands " }
        field.performTextInput("@de")
        shown("@deep work").performClick()
        eventually { text() == "Buy stamps @errands @\"deep work\" " }
        field.performImeAction()
        sheetCloses()
        assertEquals(listOf("deep work", "errands"), task("Buy stamps").contexts.map { it.name })
        assertEquals("no new ones", 2, runBlocking { data.contexts.names().first() }.size)
    }

    @Test fun eachScreenSuppliesItsDefaults() {
        val work = runBlocking {
            data.contexts.create("errands")
            data.lists.create("Work").id
        }
        launch()
        shown("Work").performClick()
        eventually { !onHome() }
        add("Email Sam")
        with(task("Email Sam").task) {
            assertEquals(work, listId)
            assertNull(dueDate)
        }
        saysNothing("Email Sam")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Today, 0 tasks").performClick()
        shown("Nothing due today")
        add("Stretch")
        assertEquals(LocalDate(2026, 11, 25), task("Stretch").task.dueDate)
        // It's in front of us, and a typed date wins.
        shown("Stretch").assertIsDisplayed()
        saysNothing("Stretch")
        add("Swim fri")
        assertEquals(LocalDate(2026, 11, 27), task("Swim").task.dueDate)
        // Today doesn't show Friday's tasks, so it says when.
        says("Added “Swim” to Inbox, due ", substring = true)
        compose.onNodeWithContentDescription("Back").performClick()

        // Contexts have their own page on Home (5.9).
        shown("Contexts").performClick()
        shown("errands").performClick()
        shown("No open tasks")
        eventually { compose.onAllNodesWithText("Added “Swim”", substring = true).fetchSemanticsNodes().isEmpty() }
        add("Buy milk")
        assertEquals(listOf("errands"), task("Buy milk").contexts.map { it.name })
        shown("Buy milk").assertIsDisplayed()
        saysNothing("Buy milk")
    }

    @Test fun addingSaysWhereOnlyWhenTheScreenDoesNotShowTheTask() {
        runBlocking { data.lists.create("Work") }
        launch()
        // Home shows no tasks.
        add("Buy milk")
        says("Added “Buy milk” to Inbox")
        shown("Work").performClick()
        eventually { !onHome() }
        gone("Added “Buy milk” to Inbox")

        // The list's own task needs no word: the row is there.
        add("Email Sam")
        shown("Email Sam").assertIsDisplayed()
        saysNothing("Email Sam")
        // Another list's.
        add("Call Pat +inbox")
        says("Added “Call Pat” to Inbox")
        assertEquals("Inbox", task("Call Pat").list!!.name)
        gone("Added “Call Pat” to Inbox")
        // An unknown list's falls back to this one, but says so.
        add("Renew passport +travel")
        says("Added “Renew passport” to Work. No list starts with “travel”")
        assertEquals("Work", task("Renew passport").list!!.name)
    }

    @Test fun nothingButTokensAsksForATitle() {
        launch()
        openSheet()
        field.performTextInput("tomorrow !high")
        shown("Add").performClick()
        shown("Type a title too. Everything here reads as dates, lists or other details.").assertIsDisplayed()
        assertEquals(0, tasks().size)
        field.performTextInput(" Pack")
        gone("Type a title too. Everything here reads as dates, lists or other details.")
    }

    @Test fun theSheetSavesThenClosesWithBackAndWithATapOnTheScrim() {
        launch()
        add("Buy milk")
        task("Buy milk")

        openSheet()
        pressBack()
        sheetCloses()

        openSheet()
        compose.onNodeWithContentDescription("Close sheet").performClick()
        sheetCloses()
        assertEquals("closing saved nothing", 1, tasks().size)
    }

    /**
     * 8.2: the sheet has no slide of its own, which ran beside the keyboard's
     * and left the card behind it. From the first frame it's where it stays,
     * until the keyboard's inset lifts it.
     */
    @Test fun theSheetIsInPlaceFromTheFirstFrame() {
        launch()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("New task").performClick()
        val sheetField = hasSetTextAction() and hasContentDescription("New task")
        var frames = 0
        while (compose.onAllNodes(sheetField).fetchSemanticsNodes().isEmpty()) {
            assertTrue("the sheet opens", frames++ < 60)
            compose.mainClock.advanceTimeByFrame()
        }
        val tops = List(30) {
            compose.mainClock.advanceTimeByFrame()
            field.fetchSemanticsNode().positionInRoot.y
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val settled = field.fetchSemanticsNode().positionInRoot.y
        // The editor's own entrance scales it by 4 %, so it moves a few pixels.
        val slack = with(compose.density) { 8.dp.toPx() }
        for ((frame, top) in tops.withIndex()) assertEquals("frame $frame", settled, top, slack)
    }

    @Test fun textSurvivesAnAccidentalCloseForAMinute() {
        launch()
        openSheet()
        field.performTextInput("Call bank")
        pressBack()
        sheetCloses()
        openSheet()
        assertEquals("Call bank", text())
        pressBack()
        sheetCloses()
        clockOffset += 61_000
        openSheet()
        assertEquals("", text())
    }

    @Test fun datesAreReadAsSettingsSays() {
        settings.setDateOrder(DateOrder.MONTH_DAY)
        launch()
        add("Pay tax 4/5")
        assertEquals(LocalDate(2027, 4, 5), task("Pay tax").task.dueDate)
    }
}
