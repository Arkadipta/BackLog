package com.backlog.app.widget

import com.backlog.LocalData
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.model.ListColor
import com.backlog.model.StatusCategory
import com.backlog.model.TaskList
import com.backlog.model.TaskSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate

/** What a list widget shows: one list, Today or Planned. Kept in the widget's Glance state as [encode] gives it. */
sealed interface WidgetTarget {
    data object Today : WidgetTarget

    /** Every open dated task, overdue first, as the app's Planned (D50). */
    data object Planned : WidgetTarget

    data class OneList(val listId: String) : WidgetTarget

    fun encode(): String = when (this) {
        Today -> TODAY
        Planned -> PLANNED
        is OneList -> LIST + listId
    }

    companion object {
        private const val TODAY = "today"
        private const val PLANNED = "planned"
        private const val LIST = "list:"

        /** Null for a widget not set up yet, or a value this version doesn't know. */
        fun parse(text: String?): WidgetTarget? = when {
            text == TODAY -> Today
            text == PLANNED -> Planned
            text != null && text.startsWith(LIST) && text.length > LIST.length -> OneList(text.removePrefix(LIST))
            else -> null
        }
    }
}

/** Everything one widget draws, as the database has it. Equal values draw the same. */
data class WidgetData(
    val target: WidgetTarget,
    val today: LocalDate,
    /** Every live list, by id. */
    val lists: Map<String, TaskList>,
    /**
     * Open top-level tasks: the list's in its order, Today's overdue then
     * today's (D10), or Planned's in its groups' order. Null once the list is deleted.
     */
    val tasks: List<TaskSummary>?,
    /** Ticked in a widget and not yet written, so still open here (`ListWidgets.tick`). */
    val ticked: Set<String>,
)

fun LocalData.widgetData(target: WidgetTarget, ticked: Flow<Set<String>> = flowOf(emptySet())): Flow<WidgetData> {
    val tasks: Flow<List<TaskSummary>?> = when (target) {
        WidgetTarget.Today -> dates.today().map { sections -> sections.flatMap { it.tasks } }
        WidgetTarget.Planned -> dates.planned().map { sections -> sections.flatMap { it.tasks } }
        is WidgetTarget.OneList -> this.tasks.listContents(target.listId).map { it?.open }
    }
    return combine(dates.currentDate, lists.lists(), tasks, ticked) { today, lists, open, ticks ->
        WidgetData(target, today, lists.associate { it.list.id to it.list }, open, ticks)
    }.distinctUntilChanged()
}

/** What the smart-lists widget shows (D50): the counts on Home's Today and Planned tiles. */
data class SmartCounts(val today: Int, val planned: Int)

/** Home's Planned tile's count: every open dated task, as Planned lists them. */
fun LocalData.plannedCount(): Flow<Int> =
    dates.planned().map { sections -> sections.sumOf { it.tasks.size } }.distinctUntilChanged()

fun LocalData.smartCounts(): Flow<SmartCounts> =
    combine(dates.todayCount(), plannedCount(), ::SmartCounts).distinctUntilChanged()

/** A widget's text, worked out from [WidgetData] so it can be tested without a home screen. */
data class WidgetView(
    val target: WidgetTarget,
    val title: String,
    /** The list's colour; null for Today and Planned, which take the theme's (D41). */
    val color: ListColor?,
    /** The list, for its icon; null for Today, Planned, or a deleted list. */
    val list: TaskList?,
    val rows: List<WidgetRow>,
    /** Open tasks past the [MAX_ROWS] shown. */
    val more: Int,
    /** Open tasks, not counting ticked ones: the header's "N open". */
    val count: Int,
    /** How many of [count] are past their date: the header's "M overdue". */
    val overdue: Int,
    /** The list was deleted, so there's nothing to show. */
    val missing: Boolean,
) {
    /** Every open task, shown or not. */
    val total: Int get() = rows.size + more

    companion object {
        /** A widget lists at most this many; a long list ends with "N more". */
        const val MAX_ROWS = 50

        /** What an empty list, Today or Planned shows (D50). */
        const val ALL_CLEAR = "All clear"

        fun of(data: WidgetData, formats: DateFormats): WidgetView {
            val target = data.target
            val list = (target as? WidgetTarget.OneList)?.let { data.lists[it.listId] }
            val tasks = data.tasks.takeIf { target !is WidgetTarget.OneList || list != null }.orEmpty()
            val counted = tasks.filter { it.task.id !in data.ticked }
            return WidgetView(
                target = target,
                title = when (target) {
                    WidgetTarget.Today -> "Today"
                    WidgetTarget.Planned -> "Planned"
                    is WidgetTarget.OneList -> list?.name ?: "Deleted list"
                },
                color = if (target is WidgetTarget.OneList) list?.color ?: ListColor.SLATE else null,
                list = list,
                rows = tasks.take(MAX_ROWS).map { row(it, data, formats) },
                more = (tasks.size - MAX_ROWS).coerceAtLeast(0),
                count = counted.size,
                overdue = counted.count { summary -> summary.task.dueDate.let { it != null && it < data.today } },
                missing = target is WidgetTarget.OneList && (list == null || data.tasks == null),
            )
        }

        private fun row(summary: TaskSummary, data: WidgetData, formats: DateFormats): WidgetRow {
            val task = summary.task
            val ticked = task.id in data.ticked
            return WidgetRow(
                id = task.id,
                title = task.title,
                tag = tag(summary, data, formats),
                category = if (ticked) StatusCategory.DONE else summary.status.category,
                ticked = ticked,
                color = data.lists[task.listId]?.color ?: ListColor.SLATE,
            )
        }

        /** The first that applies (D50): overdue, today, a later date, then sub-task progress. */
        private fun tag(summary: TaskSummary, data: WidgetData, formats: DateFormats): WidgetTag? {
            val task = summary.task
            val date = task.dueDate
            val time = task.dueTime
            val words = { day: LocalDate -> formats.due(day, null, data.today).let { if (time == null) it else "$it · ${formats.time(time)}" } }
            return when {
                date == null -> null
                date < data.today -> WidgetTag(TagKind.OVERDUE, words(date))
                // Today's own widget says only the time: the date is its title.
                date == data.today && data.target == WidgetTarget.Today -> time?.let { WidgetTag(TagKind.TODAY, formats.time(it)) }
                date == data.today -> WidgetTag(TagKind.TODAY, words(date))
                else -> WidgetTag(TagKind.DATE, words(date))
            } ?: summary.progress?.let { WidgetTag(TagKind.PROGRESS, "${it.done}/${it.total}") }
        }
    }
}

data class WidgetRow(
    val id: String,
    val title: String,
    /** The one tag at the row's end, if any (D50). */
    val tag: WidgetTag?,
    /** The glyph: the status's category, or Done while a tick waits. */
    val category: StatusCategory,
    /** Ticked a moment ago: shown done, and a second tap takes it back. */
    val ticked: Boolean,
    /** The glyph's colour: the task's list's accent. */
    val color: ListColor,
)

data class WidgetTag(val kind: TagKind, val text: String)

enum class TagKind {
    /** A past date, in the error colours. */
    OVERDUE,

    /** Today, in primary. */
    TODAY,

    /** A later date, neutral. */
    DATE,

    /** Sub-tasks done of all, neutral, with the checklist icon. */
    PROGRESS,
}
