package com.backlog.remind

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** One task's reminder as a notification, at the instant it fires on this device. */
data class PlannedReminder(
    val taskId: String,
    val title: String,
    /** UTC epoch ms. */
    val fireAtMillis: Long,
    /** For the notification's body. */
    val dueDate: LocalDate?,
    val dueTime: LocalTime?,
    /**
     * The task's list and its series ([com.backlog.model.TaskItem.seriesKey]), which Android's full-screen
     * choices go by (8.9). A plan always has both; they're null only in an alarm set without them.
     */
    val listId: String? = null,
    val seriesKey: String? = null,
) {
    /**
     * Stable: a task has one reminder, so its id never changes, and scheduling
     * it again under this id replaces the earlier one. On Android, use it as
     * the notification tag and in the PendingIntent's data URI.
     */
    val notificationId: String get() = "reminder:$taskId"
}

/**
 * The reminders of every open task, at one moment. Both lists are ordered by
 * fire time, then task id.
 */
data class ReminderPlan(
    /** Still to fire, inside the window and the cap. The platform schedules exactly these. */
    val upcoming: List<PlannedReminder>,
    /**
     * Already past, on tasks that are still open. Their notifications may be on
     * screen and should stay there. Never scheduled.
     */
    val elapsed: List<PlannedReminder>,
) {
    /**
     * What turns [previous], the plan the platform last acted on, into this one.
     *
     * - A reminder that is new, or whose content or time changed, is scheduled.
     * - One that's gone is cancelled, whether it's pending or on screen: its
     *   task was completed, deleted or lost its reminder, or it fell outside
     *   the window or the cap.
     * - One that has simply fired since is left alone, so its notification
     *   stays on screen. If it was moved into the past instead, it's cancelled.
     */
    fun diffFrom(previous: ReminderPlan): ReminderDiff {
        val scheduled = previous.upcoming.associateBy { it.taskId }
        val kept = upcoming.mapTo(HashSet()) { it.taskId }
        // Elapsed reminders that stand where they stood: same task, same instant.
        val fired = elapsed.mapTo(HashSet()) { it.taskId to it.fireAtMillis }
        return ReminderDiff(
            schedule = upcoming.filter { scheduled[it.taskId] != it },
            cancel = (previous.elapsed + previous.upcoming)
                .filter { it.taskId !in kept && (it.taskId to it.fireAtMillis) !in fired }
                .map { it.notificationId },
        )
    }

    companion object {
        /** Before anything is scheduled: first launch, or after a reboot cleared the alarms. */
        val EMPTY = ReminderPlan(emptyList(), emptyList())
    }
}

/**
 * The least a platform has to do to follow a new plan. No id is in both lists.
 * Before scheduling, remove a notification still on screen under the same id
 * (a snoozed reminder).
 */
data class ReminderDiff(
    val schedule: List<PlannedReminder>,
    /** [PlannedReminder.notificationId]s. Remove both the pending and the shown notification. */
    val cancel: List<String>,
) {
    val isEmpty: Boolean get() = schedule.isEmpty() && cancel.isEmpty()
}
