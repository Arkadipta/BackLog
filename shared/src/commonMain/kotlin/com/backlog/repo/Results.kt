package com.backlog.repo

import com.backlog.model.ContextItem
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/*
 * What the repositories take and return. Writes report misuse (an unknown or
 * tombstoned id, a blank title, deleting the Inbox, a rule the UI should
 * never let the user break) by throwing IllegalArgumentException or
 * IllegalStateException; Swift sees those as errors because every write is
 * `@Throws`. A refusal the UI is expected to show, such as an indent that
 * isn't allowed, comes back as a typed result instead.
 */

/** A new row's id, and the [UndoSet] that tombstones it again. */
data class Created(val id: String, val undo: UndoSet)

/** How a task's reminder is set (D7). */
sealed interface ReminderSpec {
    /** A fixed instant, UTC epoch ms. It stays put when the task is rescheduled. */
    data class At(val atMillis: Long) : ReminderSpec

    /**
     * [minutes] before the due time, or before 09:00 on an all-day task. It
     * follows the task when its due date or time changes, and needs a due date.
     */
    data class BeforeDue(val minutes: Int) : ReminderSpec
}

/** A new top-level task's fields. Only [title] is required. */
data class TaskDraft(
    val title: String,
    val priority: Priority = Priority.NONE,
    val dueDate: LocalDate? = null,
    /** Needs [dueDate]. Null is all-day. */
    val dueTime: LocalTime? = null,
    val reminder: ReminderSpec? = null,
    /** An RRULE in the supported subset ([com.backlog.recur.RepeatRule]); anything else throws. */
    val rrule: String? = null,
    val repeatFrom: RepeatFrom = RepeatFrom.DUE,
    val notesMd: String? = null,
)

/**
 * The result of completing a task. Completing a parent leaves its sub-tasks
 * alone (spec, Integrity rules), so [openSubtaskIds] lists those still open,
 * in order, and the UI can offer to complete them too.
 *
 * [nextInstanceId] is the recurring task's next instance, created by this
 * completion or already there from an earlier one. It's null for a task that
 * doesn't repeat, whose series has ended, or that was already done.
 */
data class Completion(val undo: UndoSet, val openSubtaskIds: List<String>, val nextInstanceId: String?)

/** Why a task can't be indented under the task above it. */
enum class IndentRefusal {
    /** Sub-tasks can't have notes. */
    HAS_NOTES,

    /** Sub-tasks can't repeat. */
    HAS_REPEAT,

    /** Sub-tasks can't have contexts (D31). */
    HAS_CONTEXTS,

    /** Sub-tasks can't have key:value fields (D32). */
    HAS_FIELDS,

    /** It has sub-tasks of its own, and tasks nest only two levels deep. */
    HAS_SUBTASKS,

    /** It's already a sub-task. */
    IS_SUBTASK,

    /** No task above it in its group (open or completed) to go under. */
    NOTHING_ABOVE,
}

sealed interface IndentResult {
    /** It's now the last sub-task of [parentId]. */
    data class Indented(val parentId: String, val undo: UndoSet) : IndentResult

    /** Nothing was written. */
    data class Refused(val reason: IndentRefusal) : IndentResult
}

/** A context attached by name: [contextId] is the existing context with that name, or the one just made. */
data class Attached(val contextId: String, val undo: UndoSet)

/** The result of renaming a context. */
sealed interface ContextRenameResult {
    /**
     * Done. [contextId] is the context that now has the name: the renamed
     * one, or after a merge the one that survived it, which may be the other.
     */
    data class Renamed(val contextId: String, val undo: UndoSet) : ContextRenameResult

    /** Another context already has the name, ignoring case, and no merge was asked for. Nothing was written. */
    data class NameTaken(val existing: ContextItem) : ContextRenameResult
}
