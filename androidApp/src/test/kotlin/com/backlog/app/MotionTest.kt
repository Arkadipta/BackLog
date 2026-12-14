package com.backlog.app

import com.backlog.app.data.AppSettings
import com.backlog.app.ui.common.numberRuns
import com.backlog.app.ui.tasks.Closing
import com.backlog.app.ui.tasks.lingering
import com.backlog.model.ListColor
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.StatusCategory
import com.backlog.model.TaskItem
import com.backlog.model.TaskList
import com.backlog.model.TaskStatus
import com.backlog.model.TaskSummary
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.4: what a screen shows while a task closed from its row lingers, rolling counts, and the "all clear" once a day. */
class MotionTest {
    private val list = TaskList("inbox", "Inbox", ListColor.SKY, "tray", "a", isInbox = true)
    private val todo = TaskStatus(TaskStatus.TODO_ID, "TODO", StatusCategory.OPEN, "a")
    private val done = TaskStatus(TaskStatus.DONE_ID, "DONE", StatusCategory.DONE, "z")
    private val cancelled = TaskStatus("cancelled", "CANCELLED", StatusCategory.CANCELLED, "y")

    private fun task(id: String, completed: Boolean = false, status: TaskStatus = if (completed) done else todo) = TaskSummary(
        TaskItem(
            id = id, listId = list.id, parentId = null, title = id, notesMd = null, priority = Priority.NONE,
            dueDate = null, dueTime = null, reminder = null, rrule = null, repeatFrom = RepeatFrom.DUE, seriesId = null,
            completedAt = if (completed) 5L else null, sortKey = id,
        ),
        progress = null,
        status = status,
    )

    private val a = task("a")
    private val b = task("b")
    private val c = task("c")
    private fun ids(rows: List<TaskSummary>) = rows.map { it.task.id }

    @Test fun nothingClosingShowsTheDataAsItIs() {
        val shown = lingering(listOf(a, b), listOf(task("z", completed = true)), previous = listOf(a, b), closing = emptyMap())
        assertEquals(listOf("a", "b"), ids(shown.open))
        assertEquals(listOf("z"), ids(shown.closed))
    }

    @Test fun beforeTheWriteLandsTheRowIsShownClosedWhereItIs() {
        val shown = lingering(listOf(a, b, c), emptyList(), listOf(a, b, c), mapOf("b" to Closing(null)))
        assertEquals(listOf("a", "b", "c"), ids(shown.open))
        val row = shown.open[1]
        assertTrue("drawn done at once", row.task.isCompleted)
        assertEquals(StatusCategory.DONE, row.status.category)
    }

    @Test fun onceTheWriteLandsTheRowStaysWhereItWasAndIsntShownTwice() {
        val closedB = task("b", completed = true)
        val z = task("z", completed = true)
        val shown = lingering(listOf(a, c), listOf(closedB, z), listOf(a, b, c), mapOf("b" to Closing(null)))
        assertEquals(listOf("a", "b", "c"), ids(shown.open))
        assertEquals("the stored row, not a made-up one", closedB, shown.open[1])
        assertEquals(listOf("z"), ids(shown.closed))
    }

    @Test fun aClosedStatusIsShownAsTheTaskWillHaveIt() {
        val shown = lingering(listOf(a), emptyList(), listOf(a), mapOf("a" to Closing(cancelled)))
        assertEquals(StatusCategory.CANCELLED, shown.open.single().status.category)
    }

    @Test fun theRowFollowsTheOneThatWasAboveItEvenWhenOthersMove() {
        // b closes while a leaves too (moved to another list on another device): b goes first.
        val first = lingering(listOf(c), emptyList(), listOf(a, b, c), mapOf("b" to Closing(null)))
        assertEquals(listOf("b", "c"), ids(first.open))
        // A new task arrives above a, which b followed: b stays after a.
        val d = task("d")
        val second = lingering(listOf(d, a, c), emptyList(), listOf(a, b, c), mapOf("b" to Closing(null)))
        assertEquals(listOf("d", "a", "b", "c"), ids(second.open))
    }

    @Test fun aTaskNeverShownHereDoesntAppear() {
        val shown = lingering(listOf(a), listOf(task("x", completed = true)), listOf(a), mapOf("x" to Closing(null)))
        assertEquals(listOf("a"), ids(shown.open))
        assertEquals("it stays in its own group", listOf("x"), ids(shown.closed))
    }

    @Test fun theLastTaskLingersInAnEmptyList() {
        val shown = lingering(emptyList(), emptyList(), listOf(a), mapOf("a" to Closing(null)))
        assertEquals(listOf("a"), ids(shown.open))
        assertTrue(shown.open.single().task.isCompleted)
    }

    @Test fun numbersAreCutFromTheWordsAroundThem() {
        assertEquals(listOf("1", " of ", "3"), numberRuns("1 of 3"))
        assertEquals(listOf("12", " open · ", "0", " done"), numberRuns("12 open · 0 done"))
        assertEquals(listOf("300"), numberRuns("300"))
        assertEquals(listOf("none yet"), numberRuns("none yet"))
        assertEquals(listOf(""), numberRuns(""))
    }

    @Test fun theAllClearShowsOnceADayForEachScreen() {
        val monday = LocalDate(2026, 12, 14)
        val first = AppSettings.allClearClaimed(null, "list:a", monday)
        assertEquals("2026-12-14|list:a", first)
        assertNull("not twice in a day", AppSettings.allClearClaimed(first, "list:a", monday))
        val second = AppSettings.allClearClaimed(first, "today", monday)
        assertEquals("2026-12-14|list:a,today", second)
        assertEquals("a new day starts afresh", "2026-12-15|list:a", AppSettings.allClearClaimed(second, "list:a", LocalDate(2026, 12, 15)))
    }
}
