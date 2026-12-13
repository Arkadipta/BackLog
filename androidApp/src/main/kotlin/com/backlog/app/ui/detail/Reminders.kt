package com.backlog.app.ui.detail

import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.offsetLabel
import com.backlog.model.Reminder
import com.backlog.model.TaskItem
import kotlinx.datetime.DateTimeUnit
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

/** The reminder tile's words: [value] is the time it rings, and [detail] says how far before the due time, or on which day. */
internal data class ReminderWords(val value: String, val detail: String)

/** "09:00" and "1 hour before", or "09:00" and "Rings Wed 9 Dec" (or "Rang …" once it's past). */
internal fun reminderWords(reminder: Reminder, nowMillis: Long, zone: TimeZone, formats: DateFormats): ReminderWords {
    val at = localTime(reminder.atMillis, zone)
    val detail = when (reminder) {
        is Reminder.BeforeDue -> offsetLabel(reminder.minutes)
        is Reminder.Absolute -> "${if (reminder.atMillis > nowMillis) "Rings" else "Rang"} ${formats.weekdayAndDay(at.date)}"
    }
    return ReminderWords(formats.time(at.time), detail)
}

/**
 * What the reminder tile has no room for: an offset on an all-day task counts
 * back from 09:00, and with notifications off ([canNotify]) one still to come
 * won't show. Null when neither holds.
 */
internal fun reminderWarning(task: TaskItem, nowMillis: Long, formats: DateFormats, canNotify: Boolean = true): String? {
    val reminder = task.reminder ?: return null
    val ahead = reminder.atMillis > nowMillis
    val allDay = reminder is Reminder.BeforeDue && task.dueTime == null
    return listOfNotNull(
        if (allDay) "The task is all-day, so the reminder counts back from ${formats.time(NINE)}." else null,
        if (ahead && !canNotify) "BackLog’s notifications are off, so the reminder won’t show: see Settings." else null,
    ).joinToString(" ").ifEmpty { null }
}

internal fun localTime(millis: Long, zone: TimeZone): LocalDateTime = Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)

/** Where an all-day task's offsets count from, and the time a date first gets: quick-add's `morning`. */
internal val NINE = LocalTime(9, 0)
