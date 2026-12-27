package com.backlog.app

import com.backlog.app.remind.ReminderSystem
import com.backlog.remind.PlannedReminder
import java.util.concurrent.ConcurrentHashMap

/** Android, as far as reminders see it. It outlives a process, as the real one does. */
class FakeReminderSystem : ReminderSystem {
    val alarms = ConcurrentHashMap<String, PlannedReminder>()
    val shown = ConcurrentHashMap<String, PlannedReminder>()
    @Volatile var alarmsSet = 0
    @Volatile var timesShown = 0
    @Volatile var dailyReplans = 0
    @Volatile var notificationsOn = true
    @Volatile var fullScreenAllowed = true

    override fun setAlarm(reminder: PlannedReminder) {
        alarms[reminder.notificationId] = reminder
        alarmsSet++
    }
    override fun cancelAlarm(id: String) { alarms.remove(id) }
    override fun setDailyReplan() { dailyReplans++ }
    override fun show(reminder: PlannedReminder) {
        shown[reminder.notificationId] = reminder
        timesShown++
    }
    override fun dismiss(id: String) { shown.remove(id) }
    override fun shownIds(): Set<String> = shown.keys.toSet()
    override fun canNotify() = notificationsOn
    override fun canSetExactAlarms() = true
    override fun canShowFullScreen() = fullScreenAllowed
}
