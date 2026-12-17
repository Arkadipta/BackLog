package com.backlog.app.events

import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import com.backlog.model.DeviceCalendar
import com.backlog.model.DeviceEvent
import com.backlog.model.EventReply
import com.backlog.model.EventTiming
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * One row of a provider query. A cursor in the app ([AndroidEventSource]);
 * a map in unit tests, since a JVM test has no real `Cursor`.
 */
internal interface ProviderRow {
    fun long(column: String): Long?
    fun string(column: String): String?
}

/** Reads `CalendarContract.Instances` rows into [DeviceEvent]s. */
internal object InstanceRows {
    val PROJECTION = arrayOf(
        Instances.EVENT_ID,
        Instances.BEGIN,
        Instances.END,
        Instances.ALL_DAY,
        Instances.TITLE,
        Instances.EVENT_LOCATION,
        Instances.DISPLAY_COLOR,
        Instances.CALENDAR_COLOR,
        Instances.CALENDAR_ID,
        Instances.SELF_ATTENDEE_STATUS,
    )

    /** Grey, for a row with no colour at all. */
    const val NO_COLOR = 0xFF9E9E9E.toInt()

    /** What the phone's calendar app calls an event with no title. */
    const val NO_TITLE = "(No title)"

    /**
     * The occurrence on [row], or null if it has no event id or start.
     *
     * An all-day occurrence's `BEGIN` and `END` are UTC midnights, `END`
     * excluded, so they're read in UTC: in the device's zone, west of
     * Greenwich, the event would move to the day before.
     */
    @OptIn(ExperimentalTime::class)
    fun event(row: ProviderRow): DeviceEvent? {
        val eventId = row.long(Instances.EVENT_ID) ?: return null
        val begin = row.long(Instances.BEGIN) ?: return null
        val end = row.long(Instances.END) ?: begin
        val timing = if (row.long(Instances.ALL_DAY) == 1L) {
            val first = utcDate(begin)
            // The day before the exclusive end; never before the first.
            val last = maxOf(first, utcDate(end).minus(1, DateTimeUnit.DAY))
            EventTiming.AllDay(first, last)
        } else {
            EventTiming.Timed(begin, end)
        }
        return DeviceEvent(
            id = EventLink.id(eventId, begin),
            calendarId = row.long(Instances.CALENDAR_ID)?.toString().orEmpty(),
            title = row.string(Instances.TITLE)?.takeIf { it.isNotBlank() } ?: NO_TITLE,
            location = row.string(Instances.EVENT_LOCATION)?.takeIf { it.isNotBlank() },
            color = opaque(row.long(Instances.DISPLAY_COLOR) ?: row.long(Instances.CALENDAR_COLOR)) ?: NO_COLOR,
            timing = timing,
            reply = reply(row.long(Instances.SELF_ATTENDEE_STATUS)),
        )
    }

    /**
     * Your reply, from `SELF_ATTENDEE_STATUS` (D53): "invited" is an
     * invitation not yet answered. None, missing or anything else is none, as
     * for an event you organise or one with no attendees.
     */
    fun reply(status: Long?): EventReply = when (status?.toInt()) {
        Attendees.ATTENDEE_STATUS_ACCEPTED -> EventReply.ACCEPTED
        Attendees.ATTENDEE_STATUS_TENTATIVE -> EventReply.TENTATIVE
        Attendees.ATTENDEE_STATUS_INVITED -> EventReply.NEEDS_ACTION
        Attendees.ATTENDEE_STATUS_DECLINED -> EventReply.DECLINED
        else -> EventReply.NONE
    }

    @OptIn(ExperimentalTime::class)
    private fun utcDate(ms: Long): LocalDate = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date
}

/** Reads `CalendarContract.Calendars` rows into [DeviceCalendar]s, for the picker. */
internal object CalendarRows {
    val PROJECTION = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.CALENDAR_COLOR)

    fun calendar(row: ProviderRow): DeviceCalendar? {
        val id = row.long(Calendars._ID) ?: return null
        return DeviceCalendar(
            id = id.toString(),
            title = row.string(Calendars.CALENDAR_DISPLAY_NAME)?.takeIf { it.isNotBlank() } ?: "Calendar",
            accountName = row.string(Calendars.ACCOUNT_NAME).orEmpty(),
            color = opaque(row.long(Calendars.CALENDAR_COLOR)) ?: InstanceRows.NO_COLOR,
        )
    }

    /** By account, then name, as the picker groups them. */
    val ORDER: Comparator<DeviceCalendar> = compareBy<DeviceCalendar>({ it.accountName.lowercase() }, { it.title.lowercase() }, { it.id })
}

/**
 * Sync adapters store colours as 24-bit RGB as often as ARGB, and the
 * calendar app draws both opaque, so the alpha is always full.
 */
private fun opaque(color: Long?): Int? = color?.let { it.toInt() or 0xFF000000.toInt() }

/** An occurrence's event id and start, kept in its [DeviceEvent.id], so a tap can open it in the calendar app. */
internal object EventLink {
    fun id(eventId: Long, begin: Long) = "$eventId@$begin"

    /** The event id and the occurrence's `BEGIN`, or null for an id this source didn't make. */
    fun parse(id: String): Pair<Long, Long>? {
        val at = id.indexOf('@')
        if (at < 0) return null
        val eventId = id.substring(0, at).toLongOrNull() ?: return null
        val begin = id.substring(at + 1).toLongOrNull() ?: return null
        return eventId to begin
    }

    /** The occurrence's `END` as the provider has it: an all-day one's is the UTC midnight after its last day. */
    @OptIn(ExperimentalTime::class)
    fun end(event: DeviceEvent): Long = when (val t = event.timing) {
        is EventTiming.Timed -> t.endMs
        is EventTiming.AllDay -> t.last.plus(1, DateTimeUnit.DAY).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
    }
}
