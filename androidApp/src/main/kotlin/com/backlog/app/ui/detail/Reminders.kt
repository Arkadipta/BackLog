package com.backlog.app.ui.detail

import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.offsetLabel
import com.backlog.model.Reminder
import com.backlog.model.TaskItem
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** What the reminder menu offers (spec, Reminders; D7). */
sealed interface ReminderChoice {
    data object None : ReminderChoice

    /** Counts back from the due time, and follows it. */
    data class Before(val minutes: Int) : ReminderChoice

    /** A fixed time, picked next. */
    data object At : ReminderChoice

    companion object {
        private val OFFSETS = listOf(0, 5, 10, 15, 30, 60, 120, 1440, 2880, 10080)

        fun of(reminder: Reminder?): ReminderChoice = when (reminder) {
            null -> None
            is Reminder.Absolute -> At
            is Reminder.BeforeDue -> Before(reminder.minutes)
        }

        /** An offset needs a due date to count back from. A different one, from quick-add's `^45m`, is listed too. */
        fun all(task: TaskItem): List<ReminderChoice> {
            val own = (task.reminder as? Reminder.BeforeDue)?.minutes
            val offsets = if (task.dueDate != null || own != null) (OFFSETS + listOfNotNull(own)).distinct().sorted() else emptyList()
            return listOf(None) + offsets.map(::Before) + At
        }
    }
}

internal val ReminderChoice.label: String
    get() = when (this) {
        ReminderChoice.None -> "None"
        is ReminderChoice.Before -> offsetLabel(minutes)
        ReminderChoice.At -> "Pick a date and time"
    }

/** Where the picker starts: the reminder's own time, else the due time, or 09:00 on the due date, if that's ahead, else the next whole hour. */
internal fun reminderStart(task: TaskItem, nowMillis: Long, zone: TimeZone): LocalDateTime {
    (task.reminder as? Reminder.Absolute)?.let { return localTime(it.atMillis, zone) }
    val now = localTime(nowMillis, zone)
    task.dueDate?.atTime(task.dueTime ?: NINE)?.let { if (it > now) return it }
    // The hour as this zone's clocks show it, which isn't UTC's everywhere.
    return now.date.atTime(now.hour, 0).toInstant(zone).plus(1, DateTimeUnit.HOUR).toLocalDateTime(zone)
}

/** "30 minutes before", or a fixed reminder's date and time. */
internal fun reminderValue(reminder: Reminder, today: LocalDate, zone: TimeZone, formats: DateFormats): String = when (reminder) {
    is Reminder.BeforeDue -> offsetLabel(reminder.minutes)
    is Reminder.Absolute -> localTime(reminder.atMillis, zone).let { formats.due(it.date, it.time, today) }
}

/**
 * "Rings Sat 12 Dec 16:30.", or "Rang" once it's past. With notifications off
 * ([canNotify]), one still to come says it won't show.
 */
internal fun reminderNote(
    task: TaskItem,
    nowMillis: Long,
    zone: TimeZone,
    formats: DateFormats,
    canNotify: Boolean = true,
): String? {
    val reminder = task.reminder ?: return null
    val at = localTime(reminder.atMillis, zone)
    val ahead = reminder.atMillis > nowMillis
    val verb = if (ahead) "Rings" else "Rang"
    val allDay = reminder is Reminder.BeforeDue && task.dueTime == null
    return listOfNotNull(
        "$verb ${formats.weekdayAndDay(at.date)} ${formats.time(at.time)}.",
        if (allDay) "The task is all-day, so this counts back from ${formats.time(NINE)}." else null,
        if (ahead && !canNotify) "BackLog’s notifications are off, so it won’t show: see Settings." else null,
    ).joinToString(" ")
}

internal fun localTime(millis: Long, zone: TimeZone): LocalDateTime = Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)

/** Where an all-day task's offsets count from, and the time a date first gets: quick-add's `morning`. */
internal val NINE = LocalTime(9, 0)
