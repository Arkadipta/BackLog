package com.backlog.remind

import com.backlog.db.minutesToLocalTimeOrNull
import com.backlog.db.parseLocalDateOrNull
import com.backlog.repo.Schedule
import com.backlog.time.timeZoneOrNull
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The stored fields of an open task with a reminder. */
internal class ReminderRow(
    val taskId: String,
    val title: String,
    val dueDate: String?,
    val dueTime: Long?,
    val timeZone: String?,
    val reminderAt: Long,
    val offsetMin: Long?,
    val snoozedUntil: Long? = null,
    val listId: String? = null,
    val seriesId: String? = null,
)

/** Works out which reminders fire when (spec, Features › Reminders). Pure. */
internal object ReminderPlanner {
    val HORIZON: Duration = 14.days

    /**
     * Plans [rows] as seen at [now] (UTC epoch ms) on a device in [zone]. A
     * reminder at [now] or earlier has elapsed; one later than [now] + [horizon]
     * is left for a later plan. At most [cap] upcoming reminders are returned,
     * the earliest ones (D25).
     */
    fun plan(rows: List<ReminderRow>, now: Long, zone: TimeZone, cap: Int, horizon: Duration = HORIZON): ReminderPlan {
        require(cap >= 0) { "a negative cap: $cap" }
        val end = now + horizon.inWholeMilliseconds
        val (elapsed, ahead) = rows
            .mapNotNull { row ->
                firesAt(row, zone)?.let { at ->
                    PlannedReminder(
                        taskId = row.taskId,
                        title = row.title,
                        fireAtMillis = at,
                        dueDate = row.dueDate?.let(::parseLocalDateOrNull),
                        dueTime = row.dueTime?.let(::minutesToLocalTimeOrNull),
                        listId = row.listId,
                        seriesKey = row.seriesId ?: row.taskId,
                    )
                }
            }
            .sortedWith(compareBy({ it.fireAtMillis }, { it.taskId }))
            .partition { it.fireAtMillis <= now }
        return ReminderPlan(upcoming = ahead.filter { it.fireAtMillis <= end }.take(cap), elapsed = elapsed)
    }

    /**
     * When the reminder fires next: when it's set for ([fireAt]), or later if
     * it's snoozed (D24). A snooze only ever delays, so a reminder moved past it,
     * even on a device that hadn't seen the snooze, rings at its new time.
     */
    fun firesAt(row: ReminderRow, zone: TimeZone): Long? =
        fireAt(row, zone)?.let { maxOf(it, row.snoozedUntil ?: it) }

    /**
     * When the reminder is set for on a device in [zone], leaving snoozes aside, or null for a stored value
     * that isn't a usable time.
     *
     * - An offset counts back from the due time, or 09:00 for an all-day task,
     *   which floats (D6, D7). It's computed from the due date, not from
     *   `reminder_at`, so a merge that took the two from different devices
     *   still rings at the right time. With no due date, which only such a merge
     *   can leave, `reminder_at` is used as an absolute time.
     * - An absolute reminder keeps the wall time it has in the zone it was set
     *   in. With no zone, or one this device doesn't know, it's a fixed instant.
     */
    fun fireAt(row: ReminderRow, zone: TimeZone): Long? = runCatching {
        val due = row.dueDate?.let(::parseLocalDateOrNull)
        if (row.offsetMin != null && due != null) {
            Schedule.offsetReminder(due, row.dueTime?.let(::minutesToLocalTimeOrNull), row.offsetMin, zone)
        } else {
            floating(row.reminderAt, row.timeZone?.let(::timeZoneOrNull), zone)
        }
    }.getOrNull()

    /** [at]'s wall time in [from], as an instant in [zone]. A wall time in a DST gap resolves forward (D6). */
    @OptIn(ExperimentalTime::class)
    private fun floating(at: Long, from: TimeZone?, zone: TimeZone): Long {
        if (from == null) return at
        val instant = Instant.fromEpochMilliseconds(at)
        val wall = instant.toLocalDateTime(from)
        // Already right, as it always is in the zone it was set in. Going through the wall time
        // would lose an hour when the clocks go back: 01:30 happens twice, and it'd pick the first.
        if (instant.toLocalDateTime(zone) == wall) return at
        return wall.toInstant(zone).toEpochMilliseconds()
    }
}
