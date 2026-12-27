package com.backlog.app.remind

import com.backlog.remind.PlannedReminder

/**
 * The reminders [ReminderActivity] has to show, one after the other: the first
 * is on screen, and one that rings meanwhile waits behind it.
 */
internal data class ReminderQueue(val reminders: List<PlannedReminder> = emptyList()) {
    val current: PlannedReminder? get() = reminders.firstOrNull()

    /** How many wait behind [current]. */
    val waiting: Int get() = (reminders.size - 1).coerceAtLeast(0)

    /** A task has one reminder, so one that rings again (a snooze) takes its old place. */
    fun with(reminder: PlannedReminder): ReminderQueue =
        if (reminders.any { it.taskId == reminder.taskId }) {
            ReminderQueue(reminders.map { if (it.taskId == reminder.taskId) reminder else it })
        } else {
            ReminderQueue(reminders + reminder)
        }

    /** Without the one with this [PlannedReminder.notificationId]. */
    fun without(id: String) = ReminderQueue(reminders.filter { it.notificationId != id })

    /** Only those whose notification is still up. */
    fun only(ids: Set<String>) = ReminderQueue(reminders.filter { it.notificationId in ids })
}
