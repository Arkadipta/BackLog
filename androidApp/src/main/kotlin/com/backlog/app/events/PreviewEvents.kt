package com.backlog.app.events

import com.backlog.model.DeviceCalendar
import com.backlog.model.DeviceEvent
import com.backlog.model.DeviceEventLayout
import com.backlog.model.EventOnDay
import com.backlog.model.EventReply
import com.backlog.model.Schedule
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Made-up calendars and a week of events around today, for `@Preview`s and
 * screenshots: never the phone's own. Like the Mac's `PreviewData.events`
 * (5.26): a birthday, a three-day conference, a declined invitation, a flight
 * across midnight, and events that overlap; and an accepted, a tentative and
 * an unanswered invitation (D53).
 */
@OptIn(ExperimentalTime::class)
internal object PreviewEvents {
    val calendars = listOf(
        DeviceCalendar("1", "Work", "me@work.example", 0xFF3F51B5.toInt()),
        DeviceCalendar("2", "Home", "me@mail.example", 0xFF2E7D32.toInt()),
        DeviceCalendar("3", "Birthdays", "me@mail.example", 0xFF8E24AA.toInt()),
        DeviceCalendar("4", "Holidays", "me@mail.example", 0xFFF4511E.toInt()),
    )

    val calendarsById = calendars.associateBy { it.id }

    private fun color(calendar: String) = calendarsById.getValue(calendar).color

    /** A week of events around [today], timed ones in [zone]. */
    fun events(today: LocalDate, zone: TimeZone = TimeZone.currentSystemDefault()): List<DeviceEvent> {
        var next = 100L
        fun at(day: Int, hour: Int, minute: Int = 0) =
            LocalDateTime(today.plus(day, DateTimeUnit.DAY), LocalTime(hour, minute)).toInstant(zone).toEpochMilliseconds()
        fun timed(calendar: String, title: String, start: Long, end: Long, location: String? = null, reply: EventReply = EventReply.NONE) =
            DeviceEvent.timed(EventLink.id(next++, start), calendar, title, location, color(calendar), start, end, reply)
        fun allDay(calendar: String, title: String, first: Int, last: Int = first) =
            DeviceEvent.allDay(EventLink.id(next++, at(first, 0)), calendar, title, null, color(calendar), today.plus(first, DateTimeUnit.DAY), today.plus(last, DateTimeUnit.DAY), EventReply.NONE)
        return listOf(
            allDay("3", "Sam’s birthday", 0),
            allDay("1", "Design conference", -1, 1),
            allDay("4", "Winter holiday", 6),
            timed("1", "Standup", at(0, 9, 30), at(0, 9, 45), reply = EventReply.ACCEPTED),
            timed("1", "Design review", at(0, 10, 30), at(0, 11, 30), "Room 4", EventReply.NEEDS_ACTION),
            timed("2", "Lunch with Alex", at(0, 13), at(0, 14), "Corner Café", EventReply.TENTATIVE),
            timed("1", "Budget sync", at(0, 15), at(0, 16), reply = EventReply.DECLINED),
            timed("2", "Flight to Lisbon", at(0, 22, 30), at(1, 6, 15), "Terminal 2"),
            timed("2", "Dentist", at(1, 15), at(1, 15, 30)),
            timed("1", "Planning", at(3, 14), at(3, 15, 30)),
            timed("2", "Yoga", at(-2, 18), at(-2, 19)),
        )
    }

    fun today(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

    /** Today's Schedule at 11:00, with the standup ended and the review in progress. */
    fun todaySchedule(): Schedule {
        val zone = TimeZone.currentSystemDefault()
        val today = today()
        val eleven = LocalDateTime(today, LocalTime(11, 0)).toInstant(zone).toEpochMilliseconds()
        return DeviceEventLayout.schedule(events(today, zone), today, eleven, zone.id, hideEnded = false)
    }

    /** Today's Schedule at 11:00, as the handoff's six-event case: an all-day event, one ended, one on, one tentative (D53). */
    fun sixEvents(): Schedule = todaySchedule().let { all -> all.copy(items = all.items.filterNot { it.event.title == "Design conference" }) }

    /** The handoff's calendar (`today.png`): a green one named "Test". */
    val handoffCalendar = DeviceCalendar("5", "Test", "me@mail.example", 0xFF0BB656.toInt())

    /** For [EventColors]' previews and tests: a light yellow and a dark blue calendar, the hard cases (D53). */
    val lightYellow = DeviceCalendar("6", "Lemon", "me@mail.example", 0xFFFFF59D.toInt())
    val darkBlue = DeviceCalendar("7", "Navy", "me@mail.example", 0xFF1A237E.toInt())

    /** The handoff's two tentative events in "Test", 5:30–6:00 pm and 9:00–10:00 pm, seen at 11:00. */
    fun handoffSchedule(): Schedule {
        val zone = TimeZone.currentSystemDefault()
        val today = today()
        fun at(hour: Int, minute: Int = 0) = LocalDateTime(today, LocalTime(hour, minute)).toInstant(zone).toEpochMilliseconds()
        val color = handoffCalendar.color
        val events = listOf(
            DeviceEvent.timed(EventLink.id(200, at(17, 30)), handoffCalendar.id, "Tentative", null, color, at(17, 30), at(18), EventReply.NONE),
            DeviceEvent.timed(EventLink.id(201, at(21)), handoffCalendar.id, "Tentative", null, color, at(21), at(22), EventReply.NONE),
        )
        return DeviceEventLayout.schedule(events, today, at(11), zone.id, hideEnded = false)
    }

    /** Every calendar a preview may name. */
    val allById: Map<String, DeviceCalendar> = (calendars + handoffCalendar + lightYellow + darkBlue).associateBy { it.id }

    /** Each day of the week around today that has events. */
    fun days(): Map<LocalDate, List<EventOnDay>> {
        val zone = TimeZone.currentSystemDefault()
        val today = today()
        return DeviceEventLayout.days(events(today, zone), today.minus(7, DateTimeUnit.DAY), today.plus(7, DateTimeUnit.DAY), zone.id)
            .filter { it.events.isNotEmpty() }
            .associate { it.date to it.events }
    }

    /**
     * The agenda's preview (5.31): today an all-day birthday and two timed
     * events, one in a light yellow and one in a dark blue calendar, the hard
     * cases (D53); and bars in both colours on days around it.
     */
    fun agendaDays(): Map<LocalDate, List<EventOnDay>> {
        val zone = TimeZone.currentSystemDefault()
        val today = today()
        var next = 300L
        fun at(day: Int, hour: Int, minute: Int = 0) =
            LocalDateTime(today.plus(day, DateTimeUnit.DAY), LocalTime(hour, minute)).toInstant(zone).toEpochMilliseconds()
        fun timed(calendar: DeviceCalendar, title: String, start: Long, end: Long, reply: EventReply = EventReply.NONE) =
            DeviceEvent.timed(EventLink.id(next++, start), calendar.id, title, null, calendar.color, start, end, reply)
        val birthdays = calendarsById.getValue("3")
        val events = listOf(
            DeviceEvent.allDay(EventLink.id(next++, at(0, 0)), birthdays.id, "Sam’s birthday", null, birthdays.color, today, today, EventReply.NONE),
            timed(darkBlue, "Standup", at(0, 9, 30), at(0, 9, 45), EventReply.ACCEPTED),
            timed(lightYellow, "Lunch with Alex", at(0, 13), at(0, 14), EventReply.TENTATIVE),
            timed(lightYellow, "Dentist", at(1, 15), at(1, 15, 30)),
            timed(darkBlue, "Planning", at(3, 14), at(3, 15, 30)),
            timed(lightYellow, "Yoga", at(-2, 18), at(-2, 19)),
        )
        return DeviceEventLayout.days(events, today.minus(7, DateTimeUnit.DAY), today.plus(7, DateTimeUnit.DAY), zone.id)
            .filter { it.events.isNotEmpty() }
            .associate { it.date to it.events }
    }

    /** A source with these, as `BACKLOG_SEED=preview` does on the Mac. */
    fun source(): FakeEventSource = FakeEventSource(calendars, events(today()))
}
