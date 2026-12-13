package com.backlog.app

import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.widget.WidgetData
import com.backlog.app.widget.WidgetRow
import com.backlog.app.widget.WidgetTarget
import com.backlog.app.widget.WidgetView
import com.backlog.model.ListColor
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.StatusCategory
import com.backlog.model.SubtaskProgress
import com.backlog.model.TaskItem
import com.backlog.model.TaskList
import com.backlog.model.TaskStatus
import com.backlog.model.TaskSummary
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The list widget's text (4.7), worked out without a home screen. */
class WidgetViewTest {
    private val saturday = LocalDate(2026, 12, 12)

    private val formats = DateFormats.of(Locale.UK, is24Hour = true) {
        mapOf(
            "EEE" to "EEE", "dMMM" to "d MMM", "dMMMyyyy" to "d MMM yyyy", "EEEdMMM" to "EEE, d MMM",
            "Hm" to "HH:mm", "hm" to "h:mm a", "EEEEdMMMM" to "EEEE d MMMM", "MMMMyyyy" to "MMMM yyyy",
        ).getValue(it)
    }

    private val home = TaskList("home", "Home", ListColor.MINT, "house", "a", isInbox = false)
    private val work = TaskList("work", "Work", ListColor.CORAL, null, "b", isInbox = false)
    private val lists = listOf(home, work).associateBy { it.id }

    private fun task(
        id: String,
        list: TaskList = home,
        date: LocalDate? = null,
        time: LocalTime? = null,
        progress: SubtaskProgress? = null,
    ) = TaskSummary(
        TaskItem(id, list.id, null, "Task $id", null, Priority.NONE, date, time, null, null, RepeatFrom.DUE, null, null, id),
        progress = progress,
        status = TaskStatus("todo", "TODO", StatusCategory.OPEN, "a"),
    )

    private fun view(target: WidgetTarget, tasks: List<TaskSummary>?, ticked: Set<String> = emptySet()) =
        WidgetView.of(WidgetData(target, saturday, lists, tasks, ticked), formats)

    @Test fun targetsSurviveTheirEncoding() {
        for (target in listOf(WidgetTarget.Today, WidgetTarget.OneList("019b-list"))) {
            assertEquals(target, WidgetTarget.parse(target.encode()))
        }
        assertNull("not set up", WidgetTarget.parse(null))
        assertNull(WidgetTarget.parse("list:"))
        assertNull("from a later version", WidgetTarget.parse("context:abc"))
    }

    @Test fun aListsRowsSayWhenTheyreDueAndHowFarAlongTheyAre() {
        val view = view(
            WidgetTarget.OneList("home"),
            listOf(
                task("a"),
                task("b", date = LocalDate(2026, 12, 13), time = LocalTime(17, 0)),
                task("c", date = LocalDate(2026, 12, 10), progress = SubtaskProgress(2, 5)),
                task("d", date = saturday),
            ),
        )
        assertEquals("Home", view.title)
        assertEquals(ListColor.MINT, view.color)
        assertEquals(home, view.list)
        assertEquals(4, view.count)
        assertEquals("No tasks", view.empty)
        assertEquals(
            listOf(
                WidgetRow("a", "Task a", null, overdue = false, ticked = false, ListColor.MINT),
                WidgetRow("b", "Task b", "Tomorrow 17:00", overdue = false, ticked = false, ListColor.MINT),
                WidgetRow("c", "Task c", "10 Dec · 2/5", overdue = true, ticked = false, ListColor.MINT),
                WidgetRow("d", "Task d", "Today", overdue = false, ticked = false, ListColor.MINT),
            ),
            view.rows,
        )
    }

    @Test fun todaysRowsGiveTheTimeAndTheList() {
        val view = view(
            WidgetTarget.Today,
            listOf(
                task("late", work, LocalDate(2026, 12, 11)),
                task("all-day", home, saturday),
                task("timed", work, saturday, LocalTime(9, 30), SubtaskProgress(1, 3)),
            ),
        )
        assertEquals("Today", view.title)
        assertNull("the theme's colour", view.color)
        assertNull(view.list)
        assertEquals("Nothing due today", view.empty)
        assertEquals(listOf("Yesterday · Work", "Home", "09:30 · 1/3 · Work"), view.rows.map { it.detail })
        assertEquals(listOf(true, false, false), view.rows.map { it.overdue })
        assertEquals("each tick in its own list's colour", listOf(ListColor.CORAL, ListColor.MINT, ListColor.CORAL), view.rows.map { it.color })
    }

    @Test fun aTickedTaskStaysButIsntCounted() {
        val view = view(WidgetTarget.OneList("home"), listOf(task("a"), task("b")), ticked = setOf("a"))
        assertEquals(listOf(true, false), view.rows.map { it.ticked })
        assertEquals(1, view.count)
    }

    @Test fun aLongListEndsWithHowManyMore() {
        val view = view(WidgetTarget.OneList("home"), List(WidgetView.MAX_ROWS + 7) { task("t$it") })
        assertEquals(WidgetView.MAX_ROWS, view.rows.size)
        assertEquals(7, view.more)
        assertEquals(WidgetView.MAX_ROWS + 7, view.count)
    }

    @Test fun aDeletedListShowsNothing() {
        val gone = view(WidgetTarget.OneList("gone"), null)
        assertTrue(gone.missing)
        assertEquals("Deleted list", gone.title)
        assertTrue(gone.rows.isEmpty())
        assertEquals(0, gone.count)
        // Its tasks can briefly outlive the list's row while a delete arrives.
        assertTrue(view(WidgetTarget.OneList("gone"), listOf(task("a"))).missing)
        assertFalse(view(WidgetTarget.Today, emptyList()).missing)
    }
}
