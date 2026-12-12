package com.backlog.app.remind

import android.content.Context
import androidx.core.content.edit
import com.backlog.remind.PlannedReminder

/**
 * The alarms that are set and haven't rung: task id to fire time. Android
 * can't list an app's alarms, and they vanish on a reboot or a force stop, so
 * this is how a new process knows what it has to cancel, and what it missed.
 *
 * Written with `commit`, because the process may be killed at any moment.
 */
class PendingReminders(context: Context, name: String = "reminders") {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    fun all(): Map<String, Long> = prefs.all.mapNotNull { (id, at) -> (at as? Long)?.let { id to it } }.toMap()

    fun replace(reminders: List<PlannedReminder>) = prefs.edit(commit = true) {
        clear()
        reminders.forEach { putLong(it.taskId, it.fireAtMillis) }
    }

    /** Removes the reminder, and says whether it was there: whoever removes one shows it, so it shows once. */
    fun take(reminder: PlannedReminder): Boolean {
        if (prefs.getLong(reminder.taskId, Long.MIN_VALUE) != reminder.fireAtMillis) return false
        prefs.edit(commit = true) { remove(reminder.taskId) }
        return true
    }
}
