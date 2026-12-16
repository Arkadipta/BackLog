package com.backlog.app

import com.backlog.app.ui.tasks.DateFormats
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.backlog.app.widget.ListWidgetLayout
import com.backlog.app.widget.SmartListsLayout
import com.backlog.app.widget.TagKind
import com.backlog.app.widget.WidgetData
import com.backlog.app.widget.WidgetTag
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

/** The list widget's text (4.7, 5.23), worked out without a home screen. */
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
        category: StatusCategory = StatusCategory.OPEN,
    ) = TaskSummary(
        TaskItem(id, list.id, null, "Task $id", null, Priority.NONE, date, time, null, null, RepeatFrom.DUE, null, null, id),
        progress = progress,
        status = TaskStatus(category.name.lowercase(), category.name, category, "a"),
    )

    private fun view(target: WidgetTarget, tasks: List<TaskSummary>?, ticked: Set<String> = emptySet()) =
        WidgetView.of(WidgetData(target, saturday, lists, tasks, ticked), formats)

    private fun tag(kind: TagKind, text: String) = WidgetTag(kind, text)

    @Test fun targetsSurviveTheirEncoding() {
        for (target in listOf(WidgetTarget.Today, WidgetTarget.Planned, WidgetTarget.OneList("019b-list"))) {
            assertEquals(target, WidgetTarget.parse(target.encode()))
        }
        assertNull("not set up", WidgetTarget.parse(null))
        assertNull(WidgetTarget.parse("list:"))
        assertNull("from a later version", WidgetTarget.parse("context:abc"))
    }

    /** D50's order: overdue, today, a later date, then progress; only the first shows. */
    @Test fun aRowShowsTheFirstTagThatApplies() {
        val view = view(
            WidgetTarget.OneList("home"),
            listOf(
                task("plain"),
                task("late", date = LocalDate(2026, 12, 10), progress = SubtaskProgress(2, 5)),
                task("late-timed", date = LocalDate(2026, 12, 10), time = LocalTime(13, 0)),
                task("yesterday", date = LocalDate(2026, 12, 11)),
                task("today", date = saturday, progress = SubtaskProgress(1, 3)),
                task("today-timed", date = saturday, time = LocalTime(17, 0)),
                task("tomorrow", date = LocalDate(2026, 12, 13)),
                task("friday", date = LocalDate(2026, 12, 18), time = LocalTime(17, 0)),
                task("later", date = LocalDate(2027, 1, 20)),
                task("steps", progress = SubtaskProgress(0, 1)),
            ),
        )
        assertEquals(
            listOf(
                null,
                tag(TagKind.OVERDUE, "10 Dec"),
                tag(TagKind.OVERDUE, "10 Dec · 13:00"),
                tag(TagKind.OVERDUE, "Yesterday"),
                tag(TagKind.TODAY, "Today"),
                tag(TagKind.TODAY, "Today · 17:00"),
                tag(TagKind.DATE, "Tomorrow"),
                tag(TagKind.DATE, "Fri · 17:00"),
                tag(TagKind.DATE, "20 Jan 2027"),
                tag(TagKind.PROGRESS, "0/1"),
            ),
            view.rows.map { it.tag },
        )
    }

    @Test fun aListsHeaderCountsWhatsOpenAndWhatsOverdue() {
        val view = view(
            WidgetTarget.OneList("home"),
            listOf(task("a"), task("b", date = LocalDate(2026, 12, 10)), task("c", date = LocalDate(2026, 12, 11)), task("d", date = saturday)),
        )
        assertEquals("Home", view.title)
        assertEquals(ListColor.MINT, view.color)
        assertEquals(home, view.list)
        assertEquals(4, view.count)
        assertEquals("today isn't overdue", 2, view.overdue)
        assertEquals(4, view.total)
        assertFalse(view.missing)
    }

    @Test fun theTodayWidgetsTagIsOnlyTheTime() {
        val view = view(
            WidgetTarget.Today,
            listOf(
                task("late", work, LocalDate(2026, 12, 11)),
                task("all-day", home, saturday),
                task("all-day-steps", home, saturday, progress = SubtaskProgress(1, 3)),
                task("timed", work, saturday, LocalTime(9, 30), SubtaskProgress(1, 3)),
            ),
        )
        assertEquals("Today", view.title)
        assertNull("the theme's colours", view.color)
        assertNull(view.list)
        assertEquals(
            listOf(tag(TagKind.OVERDUE, "Yesterday"), null, tag(TagKind.PROGRESS, "1/3"), tag(TagKind.TODAY, "09:30")),
            view.rows.map { it.tag },
        )
        assertEquals(1, view.overdue)
        assertEquals("each glyph in its own list's colour", listOf(ListColor.CORAL, ListColor.MINT, ListColor.MINT, ListColor.CORAL), view.rows.map { it.color })
    }

    @Test fun plannedShowsEveryDatedTaskInItsOrder() {
        val view = view(
            WidgetTarget.Planned,
            listOf(
                task("late", work, LocalDate(2026, 12, 11)),
                task("today", home, saturday, LocalTime(17, 0)),
                task("monday", work, LocalDate(2026, 12, 14)),
            ),
        )
        assertEquals("Planned", view.title)
        assertNull(view.color)
        assertEquals(listOf("late", "today", "monday"), view.rows.map { it.id })
        assertEquals(
            listOf(tag(TagKind.OVERDUE, "Yesterday"), tag(TagKind.TODAY, "Today · 17:00"), tag(TagKind.DATE, "Mon")),
            view.rows.map { it.tag },
        )
        assertEquals(3, view.count)
        assertEquals(1, view.overdue)
    }

    @Test fun aGlyphShowsTheStatusAndATickShowsDone() {
        val view = view(
            WidgetTarget.OneList("home"),
            listOf(
                task("a", category = StatusCategory.ACTIVE),
                task("b", category = StatusCategory.STALLED, date = LocalDate(2026, 12, 1)),
                task("c"),
            ),
            ticked = setOf("b"),
        )
        assertEquals(listOf(StatusCategory.ACTIVE, StatusCategory.DONE, StatusCategory.OPEN), view.rows.map { it.category })
        assertEquals(listOf(false, true, false), view.rows.map { it.ticked })
        assertEquals("a ticked task isn't counted", 2, view.count)
        assertEquals("nor is it overdue", 0, view.overdue)
    }

    @Test fun anEmptyTargetIsAllClear() {
        for (target in listOf(WidgetTarget.OneList("home"), WidgetTarget.Today, WidgetTarget.Planned)) {
            val view = view(target, emptyList())
            assertTrue(view.rows.isEmpty())
            assertFalse(view.missing)
            assertEquals(0, view.count)
        }
        assertEquals("All clear", WidgetView.ALL_CLEAR)
    }

    @Test fun aLongListEndsWithHowManyMore() {
        val view = view(WidgetTarget.OneList("home"), List(WidgetView.MAX_ROWS + 7) { task("t$it") })
        assertEquals(WidgetView.MAX_ROWS, view.rows.size)
        assertEquals(7, view.more)
        assertEquals(WidgetView.MAX_ROWS + 7, view.count)
        assertEquals(WidgetView.MAX_ROWS + 7, view.total)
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
        assertFalse(view(WidgetTarget.Planned, emptyList()).missing)
    }

    /** D50's breakpoints: wide or narrow first, then tall; a narrow widget fits rows to its height. */
    @Test fun theLayoutFollowsTheSize() {
        assertEquals(ListWidgetLayout.COMPACT, ListWidgetLayout.of(DpSize(171.dp, 171.dp)))
        assertEquals(ListWidgetLayout.COMPACT, ListWidgetLayout.of(DpSize(150.dp, 500.dp)))
        assertEquals(ListWidgetLayout.MEDIUM, ListWidgetLayout.of(DpSize(358.dp, 201.dp)))
        assertEquals("the Pixel launcher's 4x2", ListWidgetLayout.MEDIUM, ListWidgetLayout.of(DpSize(360.dp, 234.dp)))
        assertEquals(ListWidgetLayout.LARGE, ListWidgetLayout.of(DpSize(358.dp, 378.dp)))
        assertEquals(ListWidgetLayout.LARGE, ListWidgetLayout.of(DpSize(260.dp, 300.dp)))
        assertEquals("the handoff's 2x2", 3, ListWidgetLayout.compactRows(171.dp))
        assertEquals(1, ListWidgetLayout.compactRows(110.dp))
        assertEquals(ListWidgetLayout.MAX_COMPACT_ROWS, ListWidgetLayout.compactRows(900.dp))
        // What a launcher shows: of the sizes that fit, the nearest (RemoteViews' own rule), else the smallest.
        fun shown(widget: DpSize): ListWidgetLayout {
            val fits = ListWidgetLayout.sizes.filter { it.width <= widget.width && it.height <= widget.height }
            val size = fits.minByOrNull { (widget.width - it.width).value.let { w -> w * w } + (widget.height - it.height).value.let { h -> h * h } }
                ?: ListWidgetLayout.sizes.minBy { it.width.value * it.height.value }
            return ListWidgetLayout.of(size)
        }
        assertEquals("Pixel launcher 2x2", ListWidgetLayout.COMPACT, shown(DpSize(180.dp, 234.dp)))
        assertEquals("Pixel launcher 3x2", ListWidgetLayout.MEDIUM, shown(DpSize(266.dp, 234.dp)))
        assertEquals("Pixel launcher 4x2", ListWidgetLayout.MEDIUM, shown(DpSize(360.dp, 234.dp)))
        assertEquals("Pixel launcher 3x3", ListWidgetLayout.LARGE, shown(DpSize(266.dp, 359.dp)))
        assertEquals("Pixel launcher 4x3", ListWidgetLayout.LARGE, shown(DpSize(360.dp, 359.dp)))
        assertEquals("Pixel launcher 4x5", ListWidgetLayout.LARGE, shown(DpSize(360.dp, 600.dp)))
        assertEquals("Pixel launcher 2x5", ListWidgetLayout.COMPACT, shown(DpSize(180.dp, 600.dp)))
        assertEquals("the handoff's 4x2", ListWidgetLayout.MEDIUM, shown(DpSize(358.dp, 201.dp)))
        assertEquals("the handoff's 2x2", ListWidgetLayout.COMPACT, shown(DpSize(171.dp, 171.dp)))
        assertEquals("smaller than every size", ListWidgetLayout.COMPACT, shown(DpSize(100.dp, 100.dp)))
        // A wide widget of any height never takes the compact layout.
        for (height in 110..900 step 5) {
            for (width in listOf(240, 266, 300, 360, 420)) {
                assertTrue("${width}x$height", shown(DpSize(width.dp, height.dp)) != ListWidgetLayout.COMPACT)
            }
        }
        assertTrue(ListWidgetLayout.sizes.size <= 16)
        // Every size the launcher can pick resolves to the layout it was made for.
        for (size in ListWidgetLayout.sizes) {
            val expected = when {
                size.width < ListWidgetLayout.WIDE -> ListWidgetLayout.COMPACT
                size.height < ListWidgetLayout.TALL -> ListWidgetLayout.MEDIUM
                else -> ListWidgetLayout.LARGE
            }
            assertEquals(expected, ListWidgetLayout.of(size))
        }
    }

    /** 5.24: the smart-lists widget leaves its icons out when narrower than a phone's 4×1. */
    @Test fun theSmartListsLayoutFollowsTheWidth() {
        fun shown(widget: DpSize): SmartListsLayout {
            val fits = SmartListsLayout.sizes.filter { it.width <= widget.width && it.height <= widget.height }
            val size = fits.minByOrNull { (widget.width - it.width).value.let { w -> w * w } + (widget.height - it.height).value.let { h -> h * h } }
                ?: SmartListsLayout.sizes.minBy { it.width.value * it.height.value }
            return SmartListsLayout.of(size)
        }
        assertEquals("the handoff's 4×1", SmartListsLayout.FULL, shown(DpSize(358.dp, 80.dp)))
        assertEquals("Pixel launcher 4×1", SmartListsLayout.FULL, shown(DpSize(360.dp, 117.dp)))
        assertEquals("Pixel launcher 3×1", SmartListsLayout.NARROW, shown(DpSize(266.dp, 117.dp)))
        assertEquals("its narrowest", SmartListsLayout.NARROW, shown(DpSize(180.dp, 60.dp)))
        assertEquals("a tablet's 5×1", SmartListsLayout.FULL, shown(DpSize(480.dp, 100.dp)))
        assertEquals("smaller than every size", SmartListsLayout.NARROW, shown(DpSize(150.dp, 40.dp)))
    }
}
