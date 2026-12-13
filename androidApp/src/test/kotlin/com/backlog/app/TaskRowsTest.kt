package com.backlog.app

import com.backlog.app.remind.dueText
import com.backlog.app.ui.lists.taskMove
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.nextWeek
import com.backlog.app.ui.tasks.quoted
import com.backlog.model.ListColor
import com.backlog.model.ListContents
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.StatusCategory
import com.backlog.model.TaskItem
import com.backlog.model.TaskList
import com.backlog.model.TaskStatus
import com.backlog.model.TaskSummary
import com.backlog.remind.PlannedReminder
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class TaskRowsTest {
    private val saturday = LocalDate(2026, 12, 12)

    /** What `getBestDateTimePattern` gives in the UK. */
    private fun formats(is24Hour: Boolean = true) = DateFormats.of(Locale.UK, is24Hour) {
        mapOf(
            "EEE" to "EEE", "dMMM" to "d MMM", "dMMMyyyy" to "d MMM yyyy", "EEEdMMM" to "EEE, d MMM",
            "Hm" to "HH:mm", "hm" to "h:mm a", "EEEEdMMMM" to "EEEE d MMMM", "MMMMyyyy" to "MMMM yyyy",
        ).getValue(it)
    }

    private fun due(date: LocalDate, time: LocalTime? = null) = formats().due(date, time, saturday)

    @Test fun dueChipsReadAsOnTheMac() {
        assertEquals("Yesterday", due(LocalDate(2026, 12, 11)))
        assertEquals("Today", due(saturday))
        assertEquals("Tomorrow 17:00", due(LocalDate(2026, 12, 13), LocalTime(17, 0)))
        assertEquals("Mon", due(LocalDate(2026, 12, 14)))
        assertEquals("Fri", due(LocalDate(2026, 12, 18)))
        assertEquals("19 Dec", due(LocalDate(2026, 12, 19)))
        assertEquals("10 Dec", due(LocalDate(2026, 12, 10)))
        assertEquals("2 Jan 2027", due(LocalDate(2027, 1, 2)))
        assertEquals("Today 5:30 pm", formats(is24Hour = false).due(saturday, LocalTime(17, 30), saturday).lowercase().replace("today", "Today"))
    }

    @Test fun aNotificationSaysWhenTheTaskIsDue() {
        fun text(date: LocalDate?, time: LocalTime? = null) = dueText(PlannedReminder("t", "Call bank", 0, date, time), saturday, formats())
        assertEquals("Due today 17:00", text(saturday, LocalTime(17, 0)))
        assertEquals("Due yesterday", text(LocalDate(2026, 12, 11)))
        assertEquals("Due tomorrow", text(LocalDate(2026, 12, 13)))
        assertEquals("Due Mon", text(LocalDate(2026, 12, 14)))
        assertEquals("Due 19 Dec", text(LocalDate(2026, 12, 19)))
        assertNull(text(null))
    }

    @Test fun nextWeekIsTheComingMonday() {
        assertEquals(LocalDate(2026, 12, 14), nextWeek(saturday))
        assertEquals("from a Sunday", LocalDate(2026, 12, 14), nextWeek(LocalDate(2026, 12, 13)))
        assertEquals("from a Monday", LocalDate(2026, 12, 21), nextWeek(LocalDate(2026, 12, 14)))
    }

    @Test fun longTitlesAreCutShort() {
        assertEquals("“Call bank”", quoted("Call bank"))
        assertEquals("“" + "a".repeat(39) + "…”", quoted("a".repeat(41)))
        // Never half an emoji.
        assertEquals("“" + "a".repeat(38) + "…”", quoted("a".repeat(38) + "🏠🏠"))
    }

    private fun task(id: String, done: Boolean) = TaskSummary(
        TaskItem(
            id, "list", null, id, null, Priority.NONE, null, null, null, null, RepeatFrom.DUE, null,
            if (done) 1L else null, id,
        ),
        progress = null,
        status = TaskStatus("s", "s", if (done) StatusCategory.DONE else StatusCategory.OPEN, "s"),
    )

    private val contents = ListContents(
        TaskList("list", "List", ListColor.SKY, null, "a", isInbox = false),
        open = listOf("a", "b", "c").map { task(it, done = false) },
        completed = listOf("x", "y").map { task(it, done = true) },
        statuses = emptyList(),
    )

    @Test fun aDropGoesAfterTheTaskAboveItInItsGroup() {
        val move = taskMove(contents, "a", listOf("b", "a", "c", "x", "y"))!!
        assertEquals("b", move.afterId)
        assertEquals(listOf("b", "a", "c"), move.shown.open.map { it.task.id })
        assertNull("first in the list", taskMove(contents, "c", listOf("c", "a", "b"))!!.afterId)
        val done = taskMove(contents, "y", listOf("a", "b", "c", "y", "x"))!!
        assertNull("first of the completed, not after c", done.afterId)
        assertEquals(listOf("y", "x"), done.shown.completed.map { it.task.id })
        assertEquals(contents.open, done.shown.open)
    }

    @Test fun anUnchangedOrderOrAGoneTaskIsNoMove() {
        assertNull(taskMove(contents, "b", listOf("a", "b", "c", "x", "y")))
        assertNull(taskMove(contents, "gone", listOf("gone", "a")))
    }
}
