package com.backlog.app

import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.model.SortBy
import com.backlog.model.TaskFilter
import com.backlog.model.TaskSort
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The list's Sort button, its chip, and drag under a sort (5.21, D46). */
@RunWith(AndroidJUnit4::class)
class ListSortTest : AppHarness() {
    private val inbox get() = lists().first { it.isInbox }.id
    private val today: LocalDate get() = runBlocking { data.dates.currentDate.first() }
    private val ongoing get() = statuses().single { it.name == "ONGOING" }

    /** A second on the database's clock, so every write below has its own time. */
    private fun tick() {
        clockOffset += 1_000
    }

    private fun add(title: String, due: LocalDate? = null, time: LocalTime? = null): String = runBlocking {
        tick()
        data.tasks.create(inbox, TaskDraft(title, dueDate = due, dueTime = time)).id
    }

    private fun openInbox(first: String) {
        shown("Inbox").performClick()
        eventually { !onHome() }
        shown(first)
    }

    /** The task rows' titles, top to bottom, by their checkboxes: open ones, or completed ones. */
    private fun rows(completed: Boolean = false): List<String> {
        val prefix = if (completed) "Mark “" else "Complete “"
        val suffix = if (completed) "” as not done" else "”"
        return compose.onAllNodes(
            SemanticsMatcher("a task's checkbox") { node ->
                node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }.orEmpty().any { it.startsWith(prefix) }
            },
        ).fetchSemanticsNodes()
            .sortedBy { it.boundsInRoot.top }
            .map { it.config[SemanticsProperties.ContentDescription].first().removePrefix(prefix).removeSuffix(suffix) }
    }

    private fun sortButton() = compose.onNodeWithContentDescription("Sort")
    private fun sortState() = sortButton().fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    /** Picks [item] (a sort or a direction) from the Sort menu. */
    private fun pick(item: String) {
        sortButton().performClick()
        shown("Sort by")
        compose.onNodeWithText(item).performClick()
        gone("Sort by")
    }

    private fun drag(title: String, byDp: Int) = shown(title).performTouchInput {
        down(center)
        advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
        repeat(20) { moveBy(Offset(0f, byDp.dp.toPx() / 20), delayMillis = 16) }
        up()
    }

    /**
     * Four open tasks made a second apart, then edited so each date sort has
     * one answer; titles with case and an accent; and two completed ones.
     */
    private fun seed() {
        val banana = add("banana", today.plus(2, DateTimeUnit.DAY))
        val apple = add("Apple", today.plus(1, DateTimeUnit.DAY), LocalTime(9, 0))
        add("éclair")
        val cherry = add("Cherry", today.plus(1, DateTimeUnit.DAY))
        val zucchini = add("Zucchini")
        val avocado = add("avocado")
        runBlocking {
            tick(); data.tasks.complete(avocado)
            tick(); data.tasks.complete(zucchini)
            tick(); data.tasks.setNotes(banana, "ripe")
            tick(); data.tasks.setStatus(cherry, ongoing.id)
            tick(); data.tasks.setNotes(apple, "green")
        }
    }

    @Test fun eachSortOrdersTheListAndIsKeptForIt() {
        seed()
        launch()
        openInbox("banana")
        val manual = listOf("banana", "Apple", "éclair", "Cherry")
        eventually { rows() == manual }
        assertEquals("Manual", sortState())
        assertFalse("no chip in manual order", isShown("Sort: Manual"))
        compose.onNodeWithText("Completed").performClick()
        eventually { rows(completed = true) == listOf("Zucchini", "avocado") }

        // Each sort in its default direction, then the other; the Completed group follows.
        val expected = listOf(
            Triple("Created", "Newest first", listOf("Cherry", "éclair", "Apple", "banana")),
            Triple("Created", "Oldest first", listOf("banana", "Apple", "éclair", "Cherry")),
            Triple("Modified", "Newest first", listOf("Apple", "Cherry", "banana", "éclair")),
            Triple("Modified", "Oldest first", listOf("éclair", "banana", "Cherry", "Apple")),
            // Only Cherry's status changed; the others count from when they were made.
            Triple("Status changed", "Newest first", listOf("Cherry", "éclair", "Apple", "banana")),
            Triple("Status changed", "Oldest first", listOf("banana", "Apple", "éclair", "Cherry")),
            Triple("Title", "A–Z", listOf("Apple", "banana", "Cherry", "éclair")),
            Triple("Title", "Z–A", listOf("éclair", "Cherry", "banana", "Apple")),
            // All-day before 9:00 on the same day; undated last either way.
            Triple("Due date", "Soonest first", listOf("Cherry", "Apple", "banana", "éclair")),
            Triple("Due date", "Latest first", listOf("banana", "Apple", "Cherry", "éclair")),
        )
        val completedBy = mapOf(
            "Created" to listOf("avocado", "Zucchini"),
            "Modified" to listOf("Zucchini", "avocado"),
            "Status changed" to listOf("Zucchini", "avocado"),
            "Title" to listOf("avocado", "Zucchini"),
            "Due date" to listOf("Zucchini", "avocado"),
        )
        for ((by, direction, order) in expected) {
            val default = TaskSort.of(SortBy.entries.single { it.label == by }).directionLabel
            if (direction == default) pick(by) else pick(direction)
            eventually { rows() == order }
            shown("Sort: $by, $direction").assertIsDisplayed()
            assertEquals("$by, $direction", sortState())
            if (direction == default) {
                val completed = completedBy.getValue(by)
                eventually { rows(completed = true) == completed }
            }
        }

        // Title Z–A, kept for the Inbox on this phone: away and back, it's still on.
        pick("Title")
        pick("Z–A")
        eventually { rows() == listOf("éclair", "Cherry", "banana", "Apple") }
        assertEquals("title:desc", settings.listSorts.value[inbox])
        compose.onNodeWithContentDescription("Back").performClick()
        newListButton()
        openInbox("banana")
        eventually { rows() == listOf("éclair", "Cherry", "banana", "Apple") }
        assertEquals("Title, Z–A", sortState())

        // The chip puts the list back in its own order, and forgets the sort.
        shown("Sort: Title, Z–A").performClick()
        eventually { rows() == manual }
        gone("Sort: Title, Z–A")
        assertEquals("Manual", sortState())
        assertNull(settings.listSorts.value[inbox])

        // So does Manual in the menu.
        pick("Due date")
        eventually { rows() == listOf("Cherry", "Apple", "banana", "éclair") }
        pick("Manual")
        eventually { rows() == manual }
        assertNull(settings.listSorts.value[inbox])
    }

    @Test fun theSortOrdersWhatTheFilterKeeps() {
        seed()
        launch()
        openInbox("banana")
        pick("Title")
        eventually { rows() == listOf("Apple", "banana", "Cherry", "éclair") }
        // TODO alone leaves out Cherry, which is ONGOING; the rest stay in title order.
        val todo = statuses().single { it.name == "TODO" }.id
        settings.setListFilter(inbox, TaskFilter(statusIds = setOf(todo)).encode())
        eventually { rows() == listOf("Apple", "banana", "éclair") }
        shown("3 of 4 open · 0 of 2 done")
        shown("Sort: Title, A–Z")
    }

    @Test fun dragIsOffUnderASort() {
        for (title in listOf("One", "Two", "Three")) add(title)
        launch()
        openInbox("One")
        eventually { rows() == listOf("One", "Two", "Three") }

        // Manual: a row drags, and TalkBack can move it.
        drag("One", 56 * 2)
        eventually { rows() == listOf("Two", "Three", "One") }
        assertTrue(hasMoveActions("Two"))

        // Under a sort, a long press that moves opens the row's menu, and nothing moves.
        pick("Title")
        eventually { rows() == listOf("One", "Three", "Two") }
        drag("One", 56 * 2)
        shown("Delete").assertIsDisplayed()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        gone("Delete")
        assertEquals(listOf("One", "Three", "Two"), rows())
        assertEquals("the list's own order is unchanged", listOf("Two", "Three", "One"), manualOrder())
        assertFalse("no Move up or down under a sort", hasMoveActions("Two"))

        // A new task takes the end of the manual order and shows where the sort puts it.
        add("Avocado")
        eventually { rows() == listOf("Avocado", "One", "Three", "Two") }
        assertEquals(listOf("Two", "Three", "One", "Avocado"), manualOrder())

        // Back to Manual, rows drag again.
        pick("Manual")
        eventually { rows() == listOf("Two", "Three", "One", "Avocado") }
        assertTrue(hasMoveActions("Two"))
    }

    private fun manualOrder(): List<String> = runBlocking { data.tasks.listContents(inbox).first()!!.open.map { it.task.title } }

    /** Whether [title]'s row offers TalkBack's Move up and Move down. */
    private fun hasMoveActions(title: String): Boolean {
        val actions = compose.onAllNodes(
            SemanticsMatcher("has custom actions") { it.config.contains(SemanticsActions.CustomActions) } and hasAnyDescendant(hasText(title)),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().flatMap { it.config[SemanticsActions.CustomActions] }.map { it.label }
        return "Move up" in actions || "Move down" in actions
    }
}
