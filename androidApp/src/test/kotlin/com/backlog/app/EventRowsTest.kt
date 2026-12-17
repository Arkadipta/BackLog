package com.backlog.app

import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import com.backlog.app.events.CalendarRows
import com.backlog.app.events.EventLink
import com.backlog.app.events.EventText
import com.backlog.app.events.InstanceRows
import com.backlog.app.events.ProviderRow
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.model.DeviceCalendar
import com.backlog.model.DeviceEvent
import com.backlog.model.EventReply
import com.backlog.model.EventTiming
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale
import kotlin.time.ExperimentalTime

/**
 * Reading the calendar provider's rows into events (5.27). A JVM test has no
 * real `Cursor`, so the rows are maps with the provider's column names, read
 * by the same code the app's cursor goes through.
 */
@OptIn(ExperimentalTime::class)
class EventRowsTest {
    private class Row(private val values: Map<String, Any?>) : ProviderRow {
        override fun long(column: String) = (values[column] as Number?)?.toLong()
        override fun string(column: String) = values[column] as String?
    }

    private val savedZone = java.util.TimeZone.getDefault()

    /** West of Greenwich, where reading an all-day event in the device's zone would move it a day back. */
    @Before fun westOfGreenwich() = java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Los_Angeles"))

    @After fun restoreZone() = java.util.TimeZone.setDefault(savedZone)

    private fun utc(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0) =
        LocalDateTime(y, m, d, h, min).toInstant(TimeZone.UTC).toEpochMilliseconds()

    private fun instance(vararg values: Pair<String, Any?>): DeviceEvent? {
        val base = mapOf<String, Any?>(
            Instances.EVENT_ID to 42L,
            Instances.CALENDAR_ID to 7L,
            Instances.TITLE to "Standup",
            Instances.DISPLAY_COLOR to 0xFF3F51B5.toInt(),
            Instances.ALL_DAY to 0,
        )
        return InstanceRows.event(Row(base + values))
    }

    @Test fun anAllDayEventIsReadInUtcWithItsEndExcluded() {
        // The provider keys a three-day event, 24–26 December, to UTC midnights.
        val event = instance(Instances.ALL_DAY to 1, Instances.BEGIN to utc(2026, 12, 24), Instances.END to utc(2026, 12, 27))!!
        assertEquals(EventTiming.AllDay(LocalDate(2026, 12, 24), LocalDate(2026, 12, 26)), event.timing)
        assertTrue(event.isAllDay)
        assertEquals("42@${utc(2026, 12, 24)}", event.id)
    }

    @Test fun aOneDayAllDayEventCoversOneDateEvenWithNoLength() {
        val one = instance(Instances.ALL_DAY to 1, Instances.BEGIN to utc(2026, 12, 25), Instances.END to utc(2026, 12, 26))!!
        assertEquals(EventTiming.AllDay(LocalDate(2026, 12, 25), LocalDate(2026, 12, 25)), one.timing)
        val none = instance(Instances.ALL_DAY to 1, Instances.BEGIN to utc(2026, 12, 25), Instances.END to utc(2026, 12, 25))!!
        assertEquals(EventTiming.AllDay(LocalDate(2026, 12, 25), LocalDate(2026, 12, 25)), none.timing)
        val noEnd = instance(Instances.ALL_DAY to 1, Instances.BEGIN to utc(2026, 12, 25), Instances.END to null)!!
        assertEquals(EventTiming.AllDay(LocalDate(2026, 12, 25), LocalDate(2026, 12, 25)), noEnd.timing)
    }

    @Test fun aTimedEventKeepsItsInstants() {
        val start = utc(2026, 12, 17, 4, 30)
        val event = instance(
            Instances.BEGIN to start,
            Instances.END to start + 30 * 60_000,
            Instances.EVENT_LOCATION to "Room 4",
            Instances.SELF_ATTENDEE_STATUS to Attendees.ATTENDEE_STATUS_ACCEPTED,
        )!!
        assertEquals(EventTiming.Timed(start, start + 30 * 60_000), event.timing)
        assertEquals("42@$start", event.id)
        assertEquals("7", event.calendarId)
        assertEquals("Standup", event.title)
        assertEquals("Room 4", event.location)
        assertEquals(0xFF3F51B5.toInt(), event.color)
        assertFalse(event.declined)
    }

    @Test fun aMissingColourFallsBackToTheCalendarsThenGrey() {
        val begin = Instances.BEGIN to utc(2026, 12, 17, 9)
        assertEquals(0xFF2E7D32.toInt(), instance(begin, Instances.DISPLAY_COLOR to null, Instances.CALENDAR_COLOR to 0xFF2E7D32.toInt())!!.color)
        assertEquals(InstanceRows.NO_COLOR, instance(begin, Instances.DISPLAY_COLOR to null, Instances.CALENDAR_COLOR to null)!!.color)
        // Some sync adapters store plain RGB: it's drawn opaque, as the calendar app draws it.
        assertEquals(0xFF0099CC.toInt(), instance(begin, Instances.DISPLAY_COLOR to 0x0099CC)!!.color)
    }

    @Test fun theReplyIsTheSelfAttendeeStatus() {
        val begin = Instances.BEGIN to utc(2026, 12, 17, 9)
        val expected = mapOf(
            Attendees.ATTENDEE_STATUS_NONE to EventReply.NONE,
            Attendees.ATTENDEE_STATUS_ACCEPTED to EventReply.ACCEPTED,
            Attendees.ATTENDEE_STATUS_TENTATIVE to EventReply.TENTATIVE,
            Attendees.ATTENDEE_STATUS_INVITED to EventReply.NEEDS_ACTION,
            Attendees.ATTENDEE_STATUS_DECLINED to EventReply.DECLINED,
            null to EventReply.NONE,
            99 to EventReply.NONE,
        )
        for ((status, reply) in expected) {
            val event = instance(begin, Instances.SELF_ATTENDEE_STATUS to status)!!
            assertEquals("$status", reply, event.reply)
            assertEquals("$status", reply == EventReply.DECLINED, event.declined)
        }
        // A row without the column at all.
        assertEquals(EventReply.NONE, InstanceRows.event(Row(mapOf(Instances.EVENT_ID to 42L, Instances.BEGIN to 0L)))!!.reply)
    }

    @Test fun aBlankTitleAndLocationAndAMissingIdOrStart() {
        val event = instance(Instances.BEGIN to 0L, Instances.TITLE to "  ", Instances.EVENT_LOCATION to "")!!
        assertEquals(InstanceRows.NO_TITLE, event.title)
        assertNull(event.location)
        assertEquals("no end is no length", EventTiming.Timed(0L, 0L), event.timing)
        assertNull(instance(Instances.EVENT_ID to null, Instances.BEGIN to 0L))
        assertNull(instance(Instances.BEGIN to null))
    }

    @Test fun anEventsLinkGivesItsIdStartAndEnd() {
        val begin = utc(2026, 12, 24)
        val allDay = instance(Instances.ALL_DAY to 1, Instances.BEGIN to begin, Instances.END to utc(2026, 12, 27))!!
        assertEquals(42L to begin, EventLink.parse(allDay.id))
        assertEquals(utc(2026, 12, 27), EventLink.end(allDay))
        val timed = instance(Instances.BEGIN to begin, Instances.END to begin + 1000)!!
        assertEquals(begin + 1000, EventLink.end(timed))
        assertNull(EventLink.parse("not-ours"))
        assertNull(EventLink.parse("x@1"))
    }

    @Test fun calendarsAreReadAndOrderedByAccountThenName() {
        fun calendar(id: Long, name: String?, account: String?, color: Int?) = CalendarRows.calendar(
            Row(mapOf(Calendars._ID to id, Calendars.CALENDAR_DISPLAY_NAME to name, Calendars.ACCOUNT_NAME to account, Calendars.CALENDAR_COLOR to color)),
        )!!
        val work = calendar(3, "Work", "me@work.example", 0x3F51B5)
        assertEquals(DeviceCalendar("3", "Work", "me@work.example", 0xFF3F51B5.toInt()), work)
        val birthdays = calendar(1, "Birthdays", "me@mail.example", null)
        assertEquals(InstanceRows.NO_COLOR, birthdays.color)
        val home = calendar(2, "home", "me@mail.example", 0xFF2E7D32.toInt())
        val unnamed = calendar(4, null, null, 0)
        assertEquals("Calendar", unnamed.title)
        assertEquals("", unnamed.accountName)
        assertEquals(listOf(unnamed, birthdays, home, work), listOf(work, home, unnamed, birthdays).sortedWith(CalendarRows.ORDER))
        assertNull(CalendarRows.calendar(Row(mapOf(Calendars._ID to null))))
    }

    @Test fun talkBackReadsAnEventAsTheMacDoes() {
        val formats = DateFormats.of(Locale.UK, is24Hour = true) { mapOf("Hm" to "HH:mm").getOrDefault(it, it) }
        val zone = TimeZone.of("Asia/Kolkata")
        val start = LocalDateTime(2026, 12, 17, 10, 0).toInstant(zone).toEpochMilliseconds()
        val standup = DeviceEvent.timed("1@0", "w", "Standup", null, 0, start, start + 30 * 60_000, EventReply.NONE)
        val work = DeviceCalendar("w", "Work", "me", 0)
        assertEquals("Event, Standup, 10:00 to 10:30, Work", EventText.spoken(standup, work, formats, zone = zone))
        assertEquals("Event, Standup, 10:00 to 10:30, Work, ended", EventText.spoken(standup, work, formats, ended = true, zone = zone))
        assertEquals("10:00 – 10:30", EventText.span(standup, formats, zone))
        val birthday = DeviceEvent.allDay("2@0", "b", "Sam’s birthday", null, 0, LocalDate(2026, 12, 17), LocalDate(2026, 12, 17), EventReply.NONE)
        assertEquals("Event, Sam’s birthday, all day", EventText.spoken(birthday, null, formats, zone = zone))
        assertEquals("All day", EventText.span(birthday, formats, zone))
    }
}
