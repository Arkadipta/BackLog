package com.backlog.app.remind

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.backlog.app.MainActivity
import com.backlog.app.R
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.remind.PlannedReminder
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toKotlinLocalDate

/** The notification channels. Their names show in the phone's settings. */
object Channels {
    const val REMINDERS = "reminders"

    /** `AndroidSyncSystem` posts here when sync keeps failing. */
    const val SYNC_PROBLEMS = "sync-problems"

    /** Creating one that exists only renames it, so this runs at every start. */
    fun create(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(REMINDERS, "Reminders", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(SYNC_PROBLEMS, "Sync problems", NotificationManager.IMPORTANCE_LOW),
            ),
        )
    }
}

/**
 * [ReminderSystem] on the real `AlarmManager` and `NotificationManager`.
 *
 * @param fullScreen whether this reminder's list or task is turned on (8.9): it opens full screen while the phone is
 *   locked or asleep. Read as it rings.
 * @param isAway whether it's locked or asleep now.
 */
class AndroidReminderSystem(
    context: Context,
    private val fullScreen: (PlannedReminder) -> Boolean = { false },
    private val isAway: () -> Boolean = { isAway(context) },
) : ReminderSystem {
    private val context = context.applicationContext
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = NotificationManagerCompat.from(context)

    /**
     * Exact, and while the phone dozes. Not `setAlarmClock`, which would put
     * an alarm clock icon in the status bar whenever a reminder is waiting.
     */
    @SuppressLint("MissingPermission") // Checked just before, which lint can't follow.
    override fun setAlarm(reminder: PlannedReminder) {
        val ring = broadcast(ReminderIntents.ring(context, reminder))
        if (canSetExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.fireAtMillis, ring)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.fireAtMillis, ring)
        }
    }

    override fun cancelAlarm(id: String) {
        val ring = PendingIntent.getBroadcast(
            context, 0, ReminderIntents.ring(context, id), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        alarms.cancel(ring)
        ring.cancel()
    }

    /** Neither exact nor waking the phone: the plan reaches 14 days ahead, so a late one does no harm. */
    override fun setDailyReplan() = alarms.setInexactRepeating(
        AlarmManager.RTC,
        System.currentTimeMillis() + AlarmManager.INTERVAL_DAY,
        AlarmManager.INTERVAL_DAY,
        broadcast(ReminderIntents.daily(context)),
    )

    @SuppressLint("MissingPermission") // canNotify() checks it.
    override fun show(reminder: PlannedReminder) {
        if (!canNotify()) return
        val id = reminder.notificationId
        val locale = context.resources.configuration.locales[0]
        val formats = DateFormats.of(locale, DateFormat.is24HourFormat(context)) { DateFormat.getBestDateTimePattern(locale, it) }
        val notification = NotificationCompat.Builder(context, Channels.REMINDERS)
            .setSmallIcon(R.drawable.ic_backlog)
            .setContentTitle(reminder.title)
            .setContentText(dueText(reminder, java.time.LocalDate.now().toKotlinLocalDate(), formats))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setWhen(reminder.fireAtMillis)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setGroup(GROUP)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(
                PendingIntent.getActivity(context, 0, ReminderIntents.openTask(context, MainActivity::class.java, id), FLAGS),
            )
            .addAction(0, "Complete", broadcast(ReminderIntents.complete(context, id)))
            .addAction(0, "Snooze 10 min", broadcast(ReminderIntents.snooze10(context, id)))
            .addAction(0, "Snooze 1 h", broadcast(ReminderIntents.snooze60(context, id)))
            .apply {
                // Android would hold it back while the phone is in use, but the heads-up would then stay up,
                // and open full screen when the phone is next locked. So it's asked for only when it's wanted now.
                if (fullScreen(reminder) && isAway() && canShowFullScreen()) {
                    setFullScreenIntent(PendingIntent.getActivity(context, 0, ReminderIntents.fullScreen(context, reminder), FLAGS), true)
                }
            }
            .build()
        notifications.notify(id, NOTIFICATION, notification)
        summarise(shownIds() + id)
    }

    override fun dismiss(id: String) {
        notifications.cancel(id, NOTIFICATION)
        summarise(shownIds() - id)
    }

    /**
     * The head of the group that several reminders make. Without one, Android
     * 16 groups them itself, and a tap on its group clears every reminder in it.
     * This one opens the app and leaves them.
     *
     * @param shown the reminders on screen. Android lists a change only a moment later, so the caller counts its own.
     */
    @SuppressLint("MissingPermission") // Only after a reminder was shown.
    private fun summarise(shown: Set<String>) {
        // Cancelling it takes the reminders still in the group with it, so it
        // stays for the last one. Android shows a group of one as just that one.
        if (shown.isEmpty()) return notifications.cancel(SUMMARY, NOTIFICATION)
        if (!canNotify() || (shown.size == 1 && notifications.activeNotifications.none { it.tag == SUMMARY })) return
        val open = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val summary = NotificationCompat.Builder(context, Channels.REMINDERS)
            .setSmallIcon(R.drawable.ic_backlog)
            .setContentTitle(if (shown.size == 1) "1 reminder" else "${shown.size} reminders")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setGroup(GROUP)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(PendingIntent.getActivity(context, 0, open, FLAGS))
            .build()
        notifications.notify(SUMMARY, NOTIFICATION, summary)
    }

    override fun shownIds(): Set<String> =
        notifications.activeNotifications.mapNotNullTo(HashSet()) { shown -> shown.tag?.takeIf { it.startsWith("reminder:") } }

    override fun canNotify(): Boolean = notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannel(Channels.REMINDERS)?.importance != NotificationManager.IMPORTANCE_NONE

    override fun canSetExactAlarms(): Boolean = alarms.canScheduleExactAlarms()

    override fun canShowFullScreen(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || notifications.canUseFullScreenIntent()

    private fun broadcast(intent: Intent) = PendingIntent.getBroadcast(context, 0, intent, FLAGS)

    private companion object {
        /** The tag tells notifications apart; a number made from the task id could collide. */
        const val NOTIFICATION = 1
        const val GROUP = "reminders"

        /** The summary's tag; a reminder's is `reminder:<task id>`. */
        const val SUMMARY = "reminder-summary"
        const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    }
}

/** Asleep, or at the lock screen. Not while [ReminderActivity] is in front there: it takes a new reminder itself. */
private fun isAway(context: Context): Boolean =
    !context.getSystemService(PowerManager::class.java).isInteractive ||
        (context.getSystemService(KeyguardManager::class.java).isKeyguardLocked && !ReminderActivity.inFront)

/** "Due today 17:00", as on the Mac; null with no due date. */
internal fun dueText(reminder: PlannedReminder, today: LocalDate, formats: DateFormats): String? {
    val due = formats.due(reminder.dueDate ?: return null, reminder.dueTime, today)
    val relative = listOf("Yesterday", "Today", "Tomorrow").any(due::startsWith)
    return "Due " + if (relative) due.replaceFirstChar(Char::lowercase) else due
}
