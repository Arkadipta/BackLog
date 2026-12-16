package com.backlog.model

import kotlinx.datetime.LocalDate

/*
 * What the read Flows emit (1.5). Each value is an immutable snapshot; a Flow
 * emits a new one after any write or sync that changes it, and never emits
 * the same snapshot twice in a row. Tombstoned rows never appear. Orders
 * follow (sort_key, id) (D8).
 */

/** A sidebar row: a list and how many open top-level tasks it holds. */
data class ListSummary(
    val list: TaskList,
    /** Open top-level tasks. Sub-tasks and completed tasks don't count. */
    val openCount: Int,
)

/** A task's checklist progress, shown on its row as `done/total`. */
data class SubtaskProgress(val done: Int, val total: Int)

/** A task row: the task, its sub-tasks' progress, its contexts and fields as chips, and its status. */
data class TaskSummary(
    val task: TaskItem,
    /** Null when the task has no live sub-tasks. */
    val progress: SubtaskProgress?,
    /** By name, ignoring case. */
    val contexts: List<ContextItem> = emptyList(),
    /** By key, ignoring case. */
    val fields: List<TaskField> = emptyList(),
    /**
     * The task's status (D33): TODO or DONE unless it has another its list
     * uses. Its category's [StatusCategory.isClosed] always agrees with
     * [TaskItem.isCompleted].
     */
    val status: TaskStatus,
)

/** A list's screen. */
data class ListContents(
    val list: TaskList,
    /** Open top-level tasks, in the list's order. */
    val open: List<TaskSummary>,
    /** The "Completed" group: completed top-level tasks, in the list's order. */
    val completed: List<TaskSummary>,
    /**
     * The statuses the list uses, in order: TODO and DONE, plus the ones
     * added to it. With only those two, the list hides all status UI (D33).
     */
    val statuses: List<TaskStatus>,
    /** Each top-level task's times, by id, for [sorted]'s date sorts (D46). Read them with [timesOf]. */
    val times: Map<String, TaskTimes> = emptyMap(),
)

/** A task's live sub-tasks in checklist order. */
data class Checklist(val items: List<TaskItem>) {
    val done: Int get() = items.count { it.isCompleted }
    val total: Int get() = items.size

    /** Null when there are no sub-tasks, as on [TaskSummary]. */
    val progress: SubtaskProgress? get() = if (items.isEmpty()) null else SubtaskProgress(done, total)
}

/** Everything the inspector or detail screen shows for one task. */
data class TaskDetail(
    val task: TaskItem,
    /** The task's list; null only while a synced task's list hasn't arrived. */
    val list: TaskList?,
    /** The parent of a sub-task; null for a top-level task. */
    val parent: TaskItem?,
    /** The task's sub-tasks; always empty for a sub-task. */
    val checklist: Checklist,
    /** By name, ignoring case; always empty for a sub-task. */
    val contexts: List<ContextItem> = emptyList(),
    /** By key, ignoring case; always empty for a sub-task. */
    val fields: List<TaskField> = emptyList(),
    /** As on [TaskSummary]. A sub-task's is TODO or DONE. */
    val status: TaskStatus,
    /** What the task can be set to: its list's statuses, as on [ListContents]. Empty for a sub-task, which has only the checkbox. */
    val statuses: List<TaskStatus>,
)

/** A sidebar row in the Contexts section (D31). */
data class ContextSummary(
    val context: ContextItem,
    /** Open, live, top-level tasks in live lists that carry it. */
    val openCount: Int,
    /** The same, completed ones included: the tasks that deleting it takes it from. */
    val taskCount: Int = openCount,
)

/**
 * A context's screen (D31): its open, live, top-level tasks across all lists,
 * in the sidebar's list order, then each list's own order (as in D10).
 */
data class ContextContents(val context: ContextItem, val tasks: List<TaskSummary>)

/** The groups of the Today and Planned views (D10). */
enum class DueGroup {
    /** Due before today. */
    OVERDUE,
    TODAY,
    TOMORROW,

    /** After tomorrow, up to and including the last day of the current week (system locale). */
    THIS_WEEK,
    LATER,
}

/**
 * One group of Today or Planned. Tasks are open, top-level and dated, ordered
 * by date, then all-day before timed, then time, then the sidebar's list
 * order, then each list's own order.
 */
data class DueSection(val group: DueGroup, val tasks: List<TaskSummary>)

/**
 * A run of text in a string, as UTF-16 offsets ([start] inclusive, [end]
 * exclusive). Kotlin, Compose and `NSString`/`String.utf16` all count UTF-16
 * units.
 */
data class TextSpan(val start: Int, val end: Int)

/** An excerpt of a task's notes around the matches, with the matches marked. */
data class Snippet(
    /** Plain text; `…` marks where the excerpt cuts the notes. */
    val text: String,
    val highlights: List<TextSpan>,
)

/**
 * A search result. Every word of the query matched, as a prefix, in the
 * title or the notes.
 */
data class SearchHit(
    /** A task or a sub-task ([TaskItem.parentId] says which). */
    val task: TaskItem,
    /** Matched words in [TaskItem.title]; empty when only the notes matched. */
    val titleHighlights: List<TextSpan>,
    /** Null when nothing matched in the notes. */
    val notesSnippet: Snippet?,
)

/**
 * A task on one day of the calendar (5.1): a real task on its due date, or a
 * ghost, a future occurrence of a recurring task (D26). A ghost is
 * display-only: it can't be dragged or completed, and it never rings. Its
 * [summary] is the open instance it was computed from, and it sits at that
 * instance's due time.
 */
data class CalendarEntry(
    val summary: TaskSummary,
    /** The day it's on: the task's due date, or the ghost's date. */
    val date: LocalDate,
    val isGhost: Boolean,
) {
    val task: TaskItem get() = summary.task

    /** Unique within a range: the task's id, or for a ghost the id and the date. */
    val id: String get() = if (isGhost) "${summary.task.id}@$date" else summary.task.id
}

/**
 * One day of the calendar. [allDay] is the band at the top; [timed] are the
 * tasks with a due time, by time. Within each, open tasks come first, then
 * ghosts, then completed tasks, each in D10's order: the sidebar's list
 * order, then each list's own order.
 */
data class CalendarDay(
    val date: LocalDate,
    val allDay: List<CalendarEntry>,
    val timed: List<CalendarEntry>,
) {
    /** Both, all-day first: the order the keys step through a day. */
    val entries: List<CalendarEntry> get() = allDay + timed
}
