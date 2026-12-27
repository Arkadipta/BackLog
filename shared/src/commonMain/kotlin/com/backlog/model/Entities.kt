package com.backlog.model

import com.backlog.recur.RepeatRule
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/*
 * What the apps read. These are the shared core's own types, not SQLDelight's
 * generated rows, which are hidden from Swift (shared/build.gradle.kts).
 *
 * Names: `Task` and `List` would shadow `_Concurrency.Task` and `SwiftUI.List`
 * in the Mac app, hence `TaskItem` and `TaskList`. Ids are plain UUID strings,
 * because Swift erases value classes to `Any` (0.2 notes). Tombstoned rows
 * never become models.
 */

/** A list, including the Inbox. */
data class TaskList(
    val id: String,
    val name: String,
    val color: ListColor,
    /** An SF Symbol or Material icon name. */
    val icon: String?,
    /** Fractional index; ties go by [id] (D8). */
    val sortKey: String,
    val isInbox: Boolean,
    /** When the list deletes its completed tasks (D49); null means never. */
    val clearCompleted: ClearCompleted? = null,
)

/** A task or a sub-task (a task with a [parentId]). */
data class TaskItem(
    val id: String,
    val listId: String,
    /** The parent task, for a sub-task. Sub-tasks nest one level only. */
    val parentId: String?,
    val title: String,
    /** Markdown source. Top-level tasks only. */
    val notesMd: String?,
    val priority: Priority,
    /** A floating local date (D6). */
    val dueDate: LocalDate?,
    /** A floating wall time on [dueDate]; null means all-day (D6). */
    val dueTime: LocalTime?,
    val reminder: Reminder?,
    /** An RFC 5545 RRULE in the supported subset (1.6). */
    val rrule: String?,
    val repeatFrom: RepeatFrom,
    /** The id of the series' first instance (D21). */
    val seriesId: String?,
    /** UTC epoch ms; null while open. Swift reads it as `KotlinLong?`, so prefer [isCompleted]. */
    val completedAt: Long?,
    /** Order among siblings; ties go by [id] (D8). */
    val sortKey: String,
) {
    val isCompleted: Boolean get() = completedAt != null
    val isSubtask: Boolean get() = parentId != null

    /** The same for every instance of a repeating task, and the task's own id if it has never repeated. */
    val seriesKey: String get() = seriesId ?: id

    /** Whether a row shows the notes mark (D47): notes that are only white space don't count. */
    val hasNotes: Boolean get() = !notesMd.isNullOrBlank()

    /** [rrule] parsed; null when the task doesn't repeat, or has a rule outside the subset, which never makes a next instance. */
    val repeatRule: RepeatRule? get() = rrule?.let(RepeatRule::parseOrNull)
}

/**
 * A task's single reminder. [atMillis] is always the instant it fires.
 * [timeZone] is the zone it was set in, which the planner (1.9) uses to keep
 * its wall time when the device changes zone (D6); null means treat
 * [atMillis] as a fixed instant.
 */
sealed interface Reminder {
    val atMillis: Long
    val timeZone: String?

    /** A fixed time that stays put when the task is rescheduled (D7). */
    data class Absolute(override val atMillis: Long, override val timeZone: String?) : Reminder

    /**
     * [minutes] before the due time, or before 09:00 for an all-day task. It
     * follows the task when the due date or time changes (D7).
     */
    data class BeforeDue(val minutes: Int, override val atMillis: Long, override val timeZone: String?) : Reminder
}

/**
 * A context (D31), such as "errands" in `@errands`: a label a top-level task
 * can carry any number of, across lists. Names are unique ignoring case.
 * Not called `Context`, which Android's `android.content.Context` would clash with.
 */
data class ContextItem(val id: String, val name: String)

/** A `key:value` field on a top-level task (D32). Keys are unique per task ignoring case; values are never empty. */
data class TaskField(val key: String, val value: String)

/**
 * A task status (D33), such as ONGOING. Statuses are global; each list uses
 * TODO and DONE plus a subset of the others. Not called `Status`, the name of
 * the generated row class for the `status` table, which Swift would find
 * first (as with `Context`).
 */
data class TaskStatus(
    val id: String,
    val name: String,
    val category: StatusCategory,
    /** Fractional index; ties go by [id] (D8). */
    val sortKey: String,
) {
    /** TODO and DONE: every list has them, and they can't be deleted or taken off a list. */
    val isBuiltIn: Boolean get() = id == TODO_ID || id == DONE_ID

    companion object {
        /** TODO's fixed id: `uuidV5(NS_BACKLOG, "status:todo")`. */
        val TODO_ID: String = com.backlog.sync.StatusIds.seed("todo")

        /** DONE's fixed id: `uuidV5(NS_BACKLOG, "status:done")`. */
        val DONE_ID: String = com.backlog.sync.StatusIds.seed("done")

        /** What a new list uses besides TODO and DONE (D33): ONGOING and CANCELLED, by their fixed ids. */
        val NEW_LIST_IDS: List<String> get() = com.backlog.sync.StatusSeeds.NEW_LIST
    }
}
