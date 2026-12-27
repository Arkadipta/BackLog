package com.backlog.app.remind

import com.backlog.model.TaskItem

/** The sub-tasks a reminder has room for (D56): open ones first, each in their own order, then how many more there are. */
internal data class ReminderSubtasks(val shown: List<TaskItem>, val more: Int) {
    companion object {
        const val MAX = 6

        fun of(subtasks: List<TaskItem>): ReminderSubtasks {
            // Stable, so open and done each keep the task's order.
            val ordered = subtasks.sortedBy { it.isCompleted }
            return ReminderSubtasks(ordered.take(MAX), (ordered.size - MAX).coerceAtLeast(0))
        }
    }
}
