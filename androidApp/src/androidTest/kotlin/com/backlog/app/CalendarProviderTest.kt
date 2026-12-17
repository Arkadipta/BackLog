package com.backlog.app

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.app.events.AndroidEventSource
import com.backlog.model.DeviceEvent
import com.backlog.model.DeviceEventLayout
import com.backlog.model.EventReply
import com.backlog.model.EventTiming
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.todayIn
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * The real reader (5.27) against the emulator's calendar provider: a local
 * calendar with a timed, an all-day, a repeating, a declined and a tentative event, read
 * back through `AndroidEventSource` and placed on days by the shared rules.
 *
 * The app holds `READ_CALENDAR` (granted here) and never `WRITE_CALENDAR`:
 * the test writes as the shell, whose identity it adopts through
 * `UiAutomation` only while it writes. The emulator only: it adds and
 * deletes a calendar.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class CalendarProviderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver = context.contentResolver
    private val zone = TimeZone.currentSystemDefault()
    private val day: LocalDate = Clock.System.todayIn(zone).plus(40, DateTimeUnit.DAY)
    private var calendarId = -1L

    private fun asSyncAdapter(uri: Uri): Uri = uri.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME, ACCOUNT)
        .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        .build()

    /** [write] as the shell, which holds WRITE_CALENDAR; the app never does. */
    private fun <T> asShell(write: () -> T): T {
        instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.WRITE_CALENDAR, Manifest.permission.READ_CALENDAR)
        try {
            return write()
        } finally {
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    @Before fun addCalendar() {
        assumeTrue("the emulator only", Build.HARDWARE == "ranchu" || Build.PRODUCT.startsWith("sdk"))
        assertFalse(
            "the app never holds WRITE_CALENDAR",
            context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
                .requestedPermissions.orEmpty().contains(Manifest.permission.WRITE_CALENDAR),
        )
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.READ_CALENDAR)
        calendarId = asShell {
            val values = ContentValues().apply {
                put(Calendars.ACCOUNT_NAME, ACCOUNT)
                put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                put(Calendars.NAME, "BackLog test")
                put(Calendars.CALENDAR_DISPLAY_NAME, "BackLog test")
                put(Calendars.CALENDAR_COLOR, 0x2E7D32)
                put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
                put(Calendars.OWNER_ACCOUNT, ACCOUNT)
                put(Calendars.VISIBLE, 1)
                put(Calendars.SYNC_EVENTS, 1)
                put(Calendars.CALENDAR_TIME_ZONE, zone.id)
            }
            ContentUris.parseId(resolver.insert(asSyncAdapter(Calendars.CONTENT_URI), values)!!)
        }
    }

    @After fun deleteCalendar() {
        if (calendarId < 0) return
        asShell { resolver.delete(asSyncAdapter(ContentUris.withAppendedId(Calendars.CONTENT_URI, calendarId)), null, null) }
    }

    private fun at(date: LocalDate, hour: Int, minute: Int = 0) =
        LocalDateTime(date, LocalTime(hour, minute)).toInstant(zone).toEpochMilliseconds()

    private fun addEvent(title: String, configure: ContentValues.() -> Unit): Long = asShell {
        val values = ContentValues().apply {
            put(Events.CALENDAR_ID, calendarId)
            put(Events.TITLE, title)
            put(Events.EVENT_TIMEZONE, zone.id)
            configure()
        }
        ContentUris.parseId(resolver.insert(Events.CONTENT_URI, values)!!)
    }

    private fun addTimed(title: String, start: Long, end: Long) = addEvent(title) {
        put(Events.DTSTART, start)
        put(Events.DTEND, end)
    }

    /** Adds this calendar's owner to [event] as an attendee, with [status] as their reply. */
    private fun reply(event: Long, status: Int) = asShell {
        resolver.insert(
            Attendees.CONTENT_URI,
            ContentValues().apply {
                put(Attendees.EVENT_ID, event)
                put(Attendees.ATTENDEE_EMAIL, ACCOUNT)
                put(Attendees.ATTENDEE_RELATIONSHIP, Attendees.RELATIONSHIP_ATTENDEE)
                put(Attendees.ATTENDEE_TYPE, Attendees.TYPE_REQUIRED)
                put(Attendees.ATTENDEE_STATUS, status)
            },
        )
    }

    @Test fun readsEachKindOfEventOntoTheRightDays() = runBlocking {
        val source = AndroidEventSource(context)
        assertTrue(source.hasAccess())

        // 23:00 to 01:00: two days.
        addTimed("Late call", at(day, 23), at(day.plus(1, DateTimeUnit.DAY), 1))
        // Two days, all day: UTC midnights, as the provider wants them.
        addEvent("Conference") {
            put(Events.ALL_DAY, 1)
            put(Events.EVENT_TIMEZONE, "UTC")
            put(Events.DTSTART, day.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds())
            put(Events.DTEND, day.plus(2, DateTimeUnit.DAY).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds())
        }
        // Daily, three times: three instances.
        addEvent("Stretch") {
            put(Events.DTSTART, at(day, 9))
            put(Events.DURATION, "PT30M")
            put(Events.RRULE, "FREQ=DAILY;COUNT=3")
        }
        // An invitation this calendar's owner has declined.
        reply(addTimed("Budget sync", at(day, 15), at(day, 16)), Attendees.ATTENDEE_STATUS_DECLINED)
        // And one they've said maybe to (D53).
        reply(addTimed("Offsite", at(day, 17), at(day, 18)), Attendees.ATTENDEE_STATUS_TENTATIVE)

        val calendar = source.calendars().first().single { it.id == calendarId.toString() }
        assertEquals("BackLog test", calendar.title)
        assertEquals(ACCOUNT, calendar.accountName)
        assertEquals(0xFF2E7D32.toInt(), calendar.color)

        val last = day.plus(3, DateTimeUnit.DAY)
        val window = DeviceEventLayout.window(day, last, zone.id)
        val ours = source.events(window).first().filter { it.calendarId == calendarId.toString() }
        fun named(title: String) = ours.filter { it.title == title }

        val late = named("Late call").single()
        assertEquals(EventTiming.Timed(at(day, 23), at(day.plus(1, DateTimeUnit.DAY), 1)), late.timing)
        assertEquals("the calendar's colour, opaque", 0xFF2E7D32.toInt(), late.color)
        assertEquals(EventTiming.AllDay(day, day.plus(1, DateTimeUnit.DAY)), named("Conference").single().timing)
        assertEquals(
            (0..2).map { EventTiming.Timed(at(day.plus(it, DateTimeUnit.DAY), 9), at(day.plus(it, DateTimeUnit.DAY), 9, 30)) },
            named("Stretch").map { it.timing }.sortedBy { (it as EventTiming.Timed).startMs },
        )
        assertEquals("one id per occurrence", 3, named("Stretch").map { it.id }.toSet().size)
        assertTrue("declined", named("Budget sync").single().declined)
        assertEquals(EventReply.DECLINED, named("Budget sync").single().reply)
        assertEquals(EventReply.TENTATIVE, named("Offsite").single().reply)
        assertFalse(named("Offsite").single().declined)
        assertFalse(late.declined)
        assertEquals("no attendees", EventReply.NONE, late.reply)

        val days = DeviceEventLayout.days(ours, day, last, zone.id).associate { it.date to it.events.map { e -> e.event.title } }
        assertEquals(listOf("Conference", "Stretch", "Budget sync", "Offsite", "Late call"), days[day])
        assertEquals(listOf("Conference", "Late call", "Stretch"), days[day.plus(1, DateTimeUnit.DAY)])
        assertEquals(listOf("Stretch"), days[day.plus(2, DateTimeUnit.DAY)])
        assertEquals(emptyList<String>(), days[last])
    }

    @Test fun aNewEventComesThroughTheObserver() = runBlocking {
        val source = AndroidEventSource(context)
        val window = DeviceEventLayout.window(day, day, zone.id)
        fun List<DeviceEvent>.ours() = filter { it.calendarId == calendarId.toString() }.map { it.title }
        val seen = mutableListOf<List<String>>()
        withTimeout(10_000) {
            source.events(window).first { events ->
                seen += events.ours()
                // Once the first read is in, add one, as the calendar app would.
                if (seen.size == 1) addTimed("Added later", at(day, 12), at(day, 13))
                events.ours() == listOf("Added later")
            }
        }
        assertEquals(emptyList<String>(), seen.first())
    }

    private companion object {
        const val ACCOUNT = "backlog-test@local"
    }
}
