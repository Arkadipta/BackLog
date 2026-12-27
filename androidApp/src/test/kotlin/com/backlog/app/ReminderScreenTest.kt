package com.backlog.app

import com.backlog.app.remind.ReminderQueue
import com.backlog.app.remind.ReminderSubtasks
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.TaskItem
import com.backlog.remind.PlannedReminder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the full-screen reminder lists, and in what order (8.8, D56). */
class ReminderScreenTest {
    private fun subtask(title: String, done: Boolean) = TaskItem(
        id = title, listId = "list", parentId = "task", title = title, notesMd = null, priority = Priority.NONE,
        dueDate = null, dueTime = null, reminder = null, rrule = null, repeatFrom = RepeatFrom.DUE, seriesId = null,
        completedAt = if (done) 1L else null, sortKey = title,
    )

    /** "a B c": capitals are done. */
    private fun lines(titles: String) = ReminderSubtasks.of(titles.split(' ').filter { it.isNotEmpty() }.map { subtask(it, it[0].isUpperCase()) })
        .let { it.shown.joinToString(" ") { item -> item.title } to it.more }

    @Test fun openSubtasksComeFirstAndSixFit() {
        assertEquals("" to 0, lines(""))
        assertEquals("b d A C" to 0, lines("A b C d"))
        assertEquals("A B" to 0, lines("A B"))
        assertEquals("a b c d e f" to 0, lines("a b c d e f"))
        assertEquals("b c d e f g" to 1, lines("A b c d e f g"))
        assertEquals("b d A C E F" to 2, lines("A b C d E F G H"))
    }

    private fun reminder(id: String, at: Long = 0) = PlannedReminder(id, id, at, null, null)

    @Test fun remindersWaitTheirTurn() {
        val queue = ReminderQueue().with(reminder("a")).with(reminder("b")).with(reminder("c"))
        assertEquals("a", queue.current?.taskId)
        assertEquals(2, queue.waiting)
        // One that rings again keeps its place, with its new time.
        assertEquals(listOf("a" to 0L, "b" to 9L, "c" to 0L), queue.with(reminder("b", 9)).reminders.map { it.taskId to it.fireAtMillis })
        assertEquals("b", queue.without("reminder:a").current?.taskId)
        assertEquals("a", queue.without("reminder:b").current?.taskId)
        assertEquals(listOf("c"), queue.only(setOf("reminder:c", "reminder:z")).reminders.map { it.taskId })
        assertNull(queue.only(emptySet()).current)
        assertEquals(0, ReminderQueue().waiting)
    }
}
