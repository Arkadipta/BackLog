package com.backlog.app.widget

import com.backlog.LocalData
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.model.ListColor
import com.backlog.model.TaskList
import com.backlog.model.TaskSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate

/** What a list widget shows: one list, or Today. Kept in the widget's Glance state as [encode] gives it. */
sealed interface WidgetTarget {
    data object Today : WidgetTarget

    data class OneList(val listId: String) : WidgetTarget

    fun encode(): String = when (this) {
        Today -> TODAY
        is OneList -> LIST + listId
    }

    companion object {
        private const val TODAY = "today"
        private const val LIST = "list:"

        /** Null for a widget not set up yet, or a value this version doesn't know. */
        fun parse(text: String?): WidgetTarget? = when {
            text == TODAY -> Today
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
    /** Open top-level tasks: the list's in its order, or Today's overdue then today's (D10). Null once the list is deleted. */
    val tasks: List<TaskSummary>?,
    /** Ticked in a widget and not yet written, so still open here (`ListWidgets.tick`). */
    val ticked: Set<String>,
)

fun LocalData.widgetData(target: WidgetTarget, ticked: Flow<Set<String>> = flowOf(emptySet())): Flow<WidgetData> {
    val tasks: Flow<List<TaskSummary>?> = when (target) {
        WidgetTarget.Today -> dates.today().map { sections -> sections.flatMap { it.tasks } }
        is WidgetTarget.OneList -> this.tasks.listContents(target.listId).map { it?.open }
    }
    return combine(dates.currentDate, lists.lists(), tasks, ticked) { today, lists, open, ticks ->
        WidgetData(target, today, lists.associate { it.list.id to it.list }, open, ticks)
    }.distinctUntilChanged()
}

/** A widget's text, worked out from [WidgetData] so it can be tested without a home screen. */
data class WidgetView(
    val title: String,
    /** The list's colour; null is Today's, the theme's primary. */
    val color: ListColor?,
    /** The list, for its icon; null for Today, or a deleted list. */
    val list: TaskList?,
    val rows: List<WidgetRow>,
    /** Open tasks past the [MAX_ROWS] shown. */
    val more: Int,
    /** Open tasks, not counting ticked ones. */
    val count: Int,
    /** The list was deleted, so there's nothing to show. */
    val missing: Boolean,
) {
    val empty: String get() = if (color == null) "Nothing due today" else "No tasks"

    companion object {
        /** A widget lists at most this many; a long list ends with "N more". */
        const val MAX_ROWS = 50

        fun of(data: WidgetData, formats: DateFormats): WidgetView {
            val list = (data.target as? WidgetTarget.OneList)?.let { data.lists[it.listId] }
            val tasks = data.tasks.takeIf { data.target == WidgetTarget.Today || list != null }
            return WidgetView(
                title = if (data.target == WidgetTarget.Today) "Today" else list?.name ?: "Deleted list",
                color = if (data.target == WidgetTarget.Today) null else list?.color ?: ListColor.SLATE,
                list = list,
                rows = tasks.orEmpty().take(MAX_ROWS).map { row(it, data, formats) },
                more = (tasks.orEmpty().size - MAX_ROWS).coerceAtLeast(0),
                count = tasks.orEmpty().count { it.task.id !in data.ticked },
                missing = tasks == null,
            )
        }

        private fun row(summary: TaskSummary, data: WidgetData, formats: DateFormats): WidgetRow {
            val task = summary.task
            val date = task.dueDate
            val list = data.lists[task.listId]
            val today = data.target == WidgetTarget.Today
            // Today says the date only when it's past, and the time if there is one.
            val due = when {
                date == null -> null
                today && date == data.today -> task.dueTime?.let(formats::time)
                else -> formats.due(date, task.dueTime, data.today)
            }
            val progress = summary.progress?.let { "${it.done}/${it.total}" }
            val listName = list?.name?.takeIf { today }
            return WidgetRow(
                id = task.id,
                title = task.title,
                detail = listOfNotNull(due, progress, listName).joinToString(" · ").ifEmpty { null },
                overdue = date != null && date < data.today,
                ticked = task.id in data.ticked,
                color = list?.color ?: ListColor.SLATE,
            )
        }
    }
}

data class WidgetRow(
    val id: String,
    val title: String,
    /** "Tomorrow 17:00 · 2/5", plus the list on Today. */
    val detail: String?,
    /** The detail is in the error colour. */
    val overdue: Boolean,
    /** Ticked a moment ago: shown done, and a second tap takes it back. */
    val ticked: Boolean,
    /** The checkbox's colour when ticked. */
    val color: ListColor,
)
