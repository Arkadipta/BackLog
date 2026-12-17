package com.backlog.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/*
 * Read-only events from the device's own calendars (D51). Each app reads its
 * OS (EventKit on the Mac, CalendarContract on Android) into these types, and
 * the rules below put them on days and in Today's Schedule strip, so both apps
 * show the same event on the same days in the same order. Events are never
 * stored or synced, and they're never a CalendarEntry: the screens get them as
 * a separate input, so nothing that walks a day's tasks can reach one.
 *
 * Times are epoch ms, as `reminder_at` is, and zones are IANA id strings, so
 * Swift passes plain values (`TimeZone.current.identifier`).
 */

/** One calendar the OS has: what each app's picker in Settings lists. */
data class DeviceCalendar(
    /** The OS's id for it, which the hidden-calendars setting stores. */
    val id: String,
    val title: String,
    /** The account it belongs to (iCloud, a Google address…), which the picker groups by. */
    val accountName: String,
    /** ARGB, from the OS at run time (D51). */
    val color: Int,
)

/** When an event happens. */
sealed interface EventTiming {
    /**
     * An all-day event: the dates it covers, both included. Dates as the OS
     * gives them, so it never moves between days when the zone changes.
     */
    data class AllDay(val first: LocalDate, val last: LocalDate) : EventTiming

    /**
     * A timed event: a fixed instant (unlike a task's floating time, D6), shown
     * in the device's current zone. [endMs] is exclusive: an event that ends at
     * midnight doesn't cover the next day.
     */
    data class Timed(val startMs: Long, val endMs: Long) : EventTiming
}

/**
 * Your reply to an event's invitation (D53), as the OS gives it. An event you
 * organise, or one with no attendees, is [NONE].
 */
enum class EventReply {
    NONE,
    ACCEPTED,
    TENTATIVE,

    /** Invited, and not yet answered: Android's "invited", EventKit's "pending". */
    NEEDS_ACTION,
    DECLINED,
}

/** One occurrence of an event. A repeating event comes as one of these per occurrence, from the OS. */
data class DeviceEvent(
    /** Unique per occurrence: the OS's event id plus the occurrence's start. */
    val id: String,
    val calendarId: String,
    val title: String,
    val location: String?,
    /** ARGB: the event's own colour, or its calendar's, as the OS resolves it. */
    val color: Int,
    val timing: EventTiming,
    /** Your reply to its invitation (D53). */
    val reply: EventReply,
) {
    val isAllDay: Boolean get() = timing is EventTiming.AllDay

    /** You've declined the invitation (D51's "Hide declined invitations"). */
    val declined: Boolean get() = reply == EventReply.DECLINED

    companion object {
        /** An all-day event, for callers that would rather not build an [EventTiming]. */
        fun allDay(
            id: String, calendarId: String, title: String, location: String?, color: Int,
            first: LocalDate, last: LocalDate, reply: EventReply,
        ) = DeviceEvent(id, calendarId, title, location, color, EventTiming.AllDay(first, last), reply)

        /** A timed event, for callers that would rather not build an [EventTiming]. */
        fun timed(
            id: String, calendarId: String, title: String, location: String?, color: Int,
            startMs: Long, endMs: Long, reply: EventReply,
        ) = DeviceEvent(id, calendarId, title, location, color, EventTiming.Timed(startMs, endMs), reply)
    }
}

/** The epoch-ms range to ask the OS for, [startMs] included and [endMs] excluded. */
data class EventWindow(val startMs: Long, val endMs: Long)

/** An event on one day it covers. */
data class EventOnDay(
    val event: DeviceEvent,
    val date: LocalDate,
    /**
     * Minutes from [date]'s midnight, by the wall clock, where the event starts
     * on this day: 0 when it carries over from the day before. 0 for an all-day event.
     */
    val startMinute: Int,
    /**
     * Minutes from [date]'s midnight, by the wall clock, where it ends on this
     * day: 1440 when it carries over to the next day, and never less than
     * [startMinute]. 1440 for an all-day event.
     */
    val endMinute: Int,
    /** It began on an earlier day. */
    val continuesFromPreviousDay: Boolean,
    /** It goes on into the next day. */
    val continuesToNextDay: Boolean,
) {
    val isAllDay: Boolean get() = event.isAllDay

    /** Unique within a range: the event's id and the date. */
    val key: String get() = "${event.id}@$date"
}

/** A day of a range and the events that cover it, in [DeviceEventLayout]'s order. */
data class EventDay(val date: LocalDate, val events: List<EventOnDay>)

/** One line or chip of Today's Schedule strip. */
data class ScheduleItem(
    val onDay: EventOnDay,
    /** A timed event whose end is at or before now; the apps fade it. Never true for an all-day one. */
    val ended: Boolean,
    /**
     * A timed event that has started (its start is at or before now) and not
     * yet ended (D53). Never true for an all-day one, nor together with [ended].
     */
    val inProgress: Boolean = false,
) {
    val event: DeviceEvent get() = onDay.event
}

/** What Today's Schedule strip shows (D51). */
data class Schedule(
    /** Today's all-day events, then its timed events by start. Empty hides the strip. */
    val items: List<ScheduleItem>,
    /**
     * When the strip next changes, in epoch ms: the next start or end, after
     * now and up to midnight, of one of the strip's timed events, so an event
     * turns in progress when it starts and ended when it ends (D53). Null when
     * nothing starts or ends before midnight. An event the strip has dropped
     * (ended, with "Hide events that have ended") doesn't count. The apps set
     * a timer for it instead of polling; the date changing at midnight comes
     * through their usual date signal.
     */
    val nextChangeMs: Long?,
)

/** D51's rules for placing events on days, in pure functions with no database. */
@OptIn(ExperimentalTime::class)
object DeviceEventLayout {
    private const val DAY_MINUTES = 24 * 60

    /**
     * The range an app asks its OS for to show the days [from]..[to] in [zone].
     * It runs from the midnight of the day before [from] to the midnight after
     * the day after [to], so an all-day event the OS keys to UTC midnights
     * (as Android does) is never cut off in a zone far from UTC. [days] drops
     * what falls outside the range.
     */
    fun window(from: LocalDate, to: LocalDate, zone: String): EventWindow {
        val tz = TimeZone.of(zone)
        val start = from.minus(1, DateTimeUnit.DAY).atStartOfDayIn(tz)
        val end = to.plus(2, DateTimeUnit.DAY).atStartOfDayIn(tz)
        return EventWindow(start.toEpochMilliseconds(), end.toEpochMilliseconds())
    }

    /** The events not in a hidden calendar, without declined ones when [hideDeclined] (D51). */
    fun shown(events: List<DeviceEvent>, hiddenCalendarIds: Set<String>, hideDeclined: Boolean): List<DeviceEvent> =
        events.filter { it.calendarId !in hiddenCalendarIds && !(hideDeclined && it.declined) }

    /**
     * Each day of [from]..[to] (both included), with the events that cover it
     * in [zone], in order: all-day events, then timed ones by start, then end,
     * then title (folded, as Title sort folds it), then id. Days with no
     * events are included, with an empty list.
     *
     * A timed event covers every day its `[start, end)` overlaps; one with no
     * length covers the day it starts. So one that ends exactly at midnight
     * doesn't cover the next day.
     */
    fun days(events: List<DeviceEvent>, from: LocalDate, to: LocalDate, zone: String): List<EventDay> {
        if (to < from) return emptyList()
        val tz = TimeZone.of(zone)
        val sorted = events.sortedWith(ORDER)
        val result = ArrayList<EventDay>()
        var date = from
        var dayStart = date.atStartOfDayIn(tz).toEpochMilliseconds()
        while (date <= to) {
            val next = date.plus(1, DateTimeUnit.DAY)
            val nextStart = next.atStartOfDayIn(tz).toEpochMilliseconds()
            val onDay = sorted.mapNotNull { place(it, date, dayStart, nextStart, tz) }
            result += EventDay(date, onDay)
            date = next
            dayStart = nextStart
        }
        return result
    }

    /**
     * Today's Schedule strip (D51): today's all-day events, then the timed
     * events that cover [today], in [days]'s order. A timed event that has
     * ended at [nowMs] is kept and marked ended, or left out with [hideEnded];
     * one that has started and not ended is marked in progress.
     */
    fun schedule(
        events: List<DeviceEvent>,
        today: LocalDate,
        nowMs: Long,
        zone: String,
        hideEnded: Boolean,
    ): Schedule {
        val placed = days(events, today, today, zone).single().events
        val items = placed.mapNotNull { onDay ->
            val timing = onDay.event.timing
            val ended = timing is EventTiming.Timed && timing.endMs <= nowMs
            val inProgress = timing is EventTiming.Timed && !ended && timing.startMs <= nowMs
            if (ended && hideEnded) null else ScheduleItem(onDay, ended, inProgress)
        }
        val midnight = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(TimeZone.of(zone)).toEpochMilliseconds()
        val nextChange = items.asSequence()
            .mapNotNull { it.event.timing as? EventTiming.Timed }
            .flatMap { sequenceOf(it.startMs, it.endMs) }
            .filter { it in (nowMs + 1)..midnight }
            .minOrNull()
        return Schedule(items, nextChange)
    }

    private fun place(event: DeviceEvent, date: LocalDate, dayStart: Long, nextStart: Long, tz: TimeZone): EventOnDay? =
        when (val t = event.timing) {
            is EventTiming.AllDay -> {
                val last = maxOf(t.first, t.last)
                if (date < t.first || date > last) null
                else EventOnDay(event, date, 0, DAY_MINUTES, date > t.first, date < last)
            }
            is EventTiming.Timed -> {
                val end = maxOf(t.startMs, t.endMs)
                val covers = if (end == t.startMs) t.startMs in dayStart until nextStart
                else t.startMs < nextStart && end > dayStart
                if (!covers) null
                else {
                    val fromBefore = t.startMs < dayStart
                    val toNext = end > nextStart
                    val startMinute = if (fromBefore) 0 else wallMinute(t.startMs, tz)
                    val endMinute = if (end >= nextStart) DAY_MINUTES else wallMinute(end, tz)
                    EventOnDay(event, date, startMinute, maxOf(startMinute, endMinute), fromBefore, toNext)
                }
            }
        }

    private fun wallMinute(ms: Long, tz: TimeZone): Int {
        val time = Instant.fromEpochMilliseconds(ms).toLocalDateTime(tz).time
        return time.hour * 60 + time.minute
    }

    /** All-day first, then by start, end, folded title and id. All-day events compare by their dates. */
    private val ORDER: Comparator<DeviceEvent> = compareBy<DeviceEvent> { if (it.isAllDay) 0 else 1 }
        .thenComparator { a, b ->
            val ta = a.timing
            val tb = b.timing
            when {
                ta is EventTiming.AllDay && tb is EventTiming.AllDay ->
                    compareValuesBy(ta, tb, { it.first }, { it.last })
                ta is EventTiming.Timed && tb is EventTiming.Timed ->
                    compareValuesBy(ta, tb, { it.startMs }, { it.endMs })
                else -> 0
            }
        }
        .thenBy { foldForSort(it.title) }
        .thenBy { it.id }
}
