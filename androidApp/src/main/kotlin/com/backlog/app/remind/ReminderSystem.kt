package com.backlog.app.remind

import com.backlog.remind.PlannedReminder

/**
 * What the scheduler needs from Android: alarms and notifications. The app
 * uses [AndroidReminderSystem]; the tests use a fake.
 *
 * Every id is a [PlannedReminder.notificationId].
 */
interface ReminderSystem {
    /** Sets the reminder's alarm, replacing the one with its id. */
    fun setAlarm(reminder: PlannedReminder)

    fun cancelAlarm(id: String)

    /** Wakes the app about once a day to plan again, so reminders more than 14 days away get their alarms in time. */
    fun setDailyReplan()

    /** Shows the reminder's notification now, if notifications are allowed. */
    fun show(reminder: PlannedReminder)

    /** Takes the notification off the screen. */
    fun dismiss(id: String)

    /** The ids of the reminders on screen. */
    fun shownIds(): Set<String>

    /** Whether a reminder's notification would appear. */
    fun canNotify(): Boolean

    /** Whether alarms go off on time. Only Android 12 lets the user turn that off. */
    fun canSetExactAlarms(): Boolean

    /** Whether a reminder may open full screen (8.8). Android 14 and later let the user turn that off. */
    fun canShowFullScreen(): Boolean
}
