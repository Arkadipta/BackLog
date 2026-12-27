package com.backlog.app.remind

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.backlog.remind.PlannedReminder
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** What [ReminderReceiver] can be woken for. */
sealed interface ReminderEvent {
    /** An alarm went off. */
    data class Ring(val reminder: PlannedReminder) : ReminderEvent

    /** The notification's Complete. */
    data class Complete(val taskId: String) : ReminderEvent

    /** The notification's Snooze. */
    data class Snooze(val taskId: String, val minutes: Int) : ReminderEvent

    /** The full-screen reminder's Dismiss (8.8): only the notification goes, as when it's swiped away. */
    data class Dismiss(val taskId: String) : ReminderEvent

    /** The daily alarm. */
    data object Daily : ReminderEvent

    /** The clock, the time zone or the region changed. */
    data object TimeChanged : ReminderEvent

    /** Alarms may be gone, or inexact: a reboot, an app update, or exact alarms allowed again. */
    data object AlarmsLost : ReminderEvent
}

/**
 * The intents behind alarms and notification buttons. The data URI is the
 * notification id, `reminder:<task id>`, so each task's are distinct to
 * Android; the extras don't count for that, which is why each snooze has an
 * action of its own.
 */
internal object ReminderIntents {
    private const val RING = "com.backlog.app.RING"
    private const val COMPLETE = "com.backlog.app.COMPLETE"
    private const val SNOOZE_10 = "com.backlog.app.SNOOZE_10"
    private const val SNOOZE_60 = "com.backlog.app.SNOOZE_60"
    private const val DISMISS = "com.backlog.app.DISMISS"
    private const val SHOW = "com.backlog.app.SHOW_REMINDER"
    private const val DAILY = "com.backlog.app.DAILY"
    private const val OPEN_TASK = "com.backlog.app.OPEN_TASK"

    private const val TITLE = "title"
    private const val FIRE_AT = "fireAt"
    private const val DUE_DATE = "dueDate"
    private const val DUE_TIME = "dueTime"
    private const val LIST = "list"
    private const val SERIES = "series"

    fun ring(context: Context, reminder: PlannedReminder): Intent = ring(context, reminder.notificationId).put(reminder)

    /** Matches [ring]'s alarm for this id, to cancel it. */
    fun ring(context: Context, id: String): Intent = receiver(context, RING, id)

    fun complete(context: Context, id: String): Intent = receiver(context, COMPLETE, id)

    fun snooze10(context: Context, id: String): Intent = receiver(context, SNOOZE_10, id)

    fun snooze60(context: Context, id: String): Intent = receiver(context, SNOOZE_60, id)

    fun dismiss(context: Context, id: String): Intent = receiver(context, DISMISS, id)

    /** For [ReminderActivity]: show this reminder over the lock screen (8.8). */
    fun fullScreen(context: Context, reminder: PlannedReminder): Intent = Intent(context, ReminderActivity::class.java)
        .setAction(SHOW)
        .setData(reminder.notificationId.toUri())
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        .put(reminder)

    /** The reminder [fullScreen] asked for, or null for any other intent. */
    fun reminderToShow(intent: Intent): PlannedReminder? = if (intent.action == SHOW) planned(intent) else null

    fun daily(context: Context): Intent = Intent(context, ReminderReceiver::class.java).setAction(DAILY)

    /** For the activity: show this task. */
    fun openTask(context: Context, activity: Class<*>, id: String): Intent = Intent(context, activity)
        .setAction(OPEN_TASK)
        .setData(id.toUri())
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** The task [openTask] asked for, or null for any other intent. */
    fun taskToOpen(intent: Intent): String? = if (intent.action == OPEN_TASK) taskId(intent) else null

    /** Null for an intent this version doesn't know. */
    fun parse(intent: Intent): ReminderEvent? = when (intent.action) {
        RING -> planned(intent)?.let(ReminderEvent::Ring)
        COMPLETE -> taskId(intent)?.let(ReminderEvent::Complete)
        SNOOZE_10 -> taskId(intent)?.let { ReminderEvent.Snooze(it, 10) }
        SNOOZE_60 -> taskId(intent)?.let { ReminderEvent.Snooze(it, 60) }
        DISMISS -> taskId(intent)?.let(ReminderEvent::Dismiss)
        DAILY -> ReminderEvent.Daily
        Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED -> ReminderEvent.TimeChanged
        Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
        AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        -> ReminderEvent.AlarmsLost
        else -> null
    }

    // In the foreground queue, so a busy phone, such as one just started, doesn't hold a reminder back.
    private fun receiver(context: Context, action: String, id: String) = Intent(context, ReminderReceiver::class.java)
        .setAction(action)
        .setData(id.toUri())
        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)

    private fun taskId(intent: Intent): String? =
        intent.data?.takeIf { it.scheme == "reminder" }?.schemeSpecificPart?.takeIf { it.isNotEmpty() }

    private fun Intent.put(reminder: PlannedReminder): Intent = this
        .putExtra(TITLE, reminder.title)
        .putExtra(FIRE_AT, reminder.fireAtMillis)
        .putExtra(DUE_DATE, reminder.dueDate?.toString())
        .putExtra(DUE_TIME, reminder.dueTime?.toString())
        .putExtra(LIST, reminder.listId)
        .putExtra(SERIES, reminder.seriesKey)

    private fun planned(intent: Intent): PlannedReminder? {
        val id = taskId(intent) ?: return null
        val title = intent.getStringExtra(TITLE) ?: return null
        if (!intent.hasExtra(FIRE_AT)) return null
        return PlannedReminder(
            taskId = id,
            title = title,
            fireAtMillis = intent.getLongExtra(FIRE_AT, 0),
            dueDate = intent.getStringExtra(DUE_DATE)?.let(LocalDate::parse),
            dueTime = intent.getStringExtra(DUE_TIME)?.let(LocalTime::parse),
            listId = intent.getStringExtra(LIST),
            seriesKey = intent.getStringExtra(SERIES),
        )
    }
}
