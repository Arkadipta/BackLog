package com.backlog.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/** D51's rules for device events (5.25): which days an event covers, its minutes, the order and Today's strip. */
@OptIn(ExperimentalTime::class)
class DeviceEventLayoutTest {
    private val kolkata = "Asia/Kolkata"
    private val losAngeles = "America/Los_Angeles"
    private val london = "Europe/London"

    private fun d(y: Int, m: Int, day: Int) = LocalDate(y, m, day)

    /** Epoch ms of a wall time in [zone]. */
    private fun at(zone: String, y: Int, m: Int, day: Int, h: Int, min: Int = 0): Long =
        LocalDateTime(y, m, day, h, min).toInstant(TimeZone.of(zone)).toEpochMilliseconds()

    private fun timed(id: String, start: Long, end: Long, title: String = id, calendar: String = "work", reply: EventReply = EventReply.NONE) =
        DeviceEvent.timed(id, calendar, title, null, 0xFF3366CC.toInt(), start, end, reply)

    private fun allDay(id: String, first: LocalDate, last: LocalDate = first, title: String = id, calendar: String = "work") =
        DeviceEvent.allDay(id, calendar, title, null, 0xFF33CC66.toInt(), first, last, EventReply.NONE)

    private fun List<EventDay>.on(date: LocalDate): List<EventOnDay> = single { it.date == date }.events

    private fun EventOnDay.minutes() = startMinute to endMinute

    // Covering days, and the minutes on each

    @Test
    fun aTimedEventOverMidnightCoversBothDaysWithItsMinutesOnEach() {
        val e = timed("late", at(kolkata, 2026, 12, 20, 23), at(kolkata, 2026, 12, 21, 1))
        val days = DeviceEventLayout.days(listOf(e), d(2026, 12, 19), d(2026, 12, 22), kolkata)

        assertEquals(listOf(0, 1, 1, 0), days.map { it.events.size })
        val first = days.on(d(2026, 12, 20)).single()
        assertEquals(1380 to 1440, first.minutes())
        assertFalse(first.continuesFromPreviousDay)
        assertTrue(first.continuesToNextDay)
        val second = days.on(d(2026, 12, 21)).single()
        assertEquals(0 to 60, second.minutes())
        assertTrue(second.continuesFromPreviousDay)
        assertFalse(second.continuesToNextDay)
    }

    @Test
    fun anEventEndingAtMidnightCoversOnlyItsFirstDay() {
        val e = timed("evening", at(kolkata, 2026, 12, 20, 22), at(kolkata, 2026, 12, 21, 0))
        val days = DeviceEventLayout.days(listOf(e), d(2026, 12, 20), d(2026, 12, 21), kolkata)

        val on = days.on(d(2026, 12, 20)).single()
        assertEquals(1320 to 1440, on.minutes())
        assertFalse(on.continuesToNextDay)
        assertEquals(emptyList(), days.on(d(2026, 12, 21)))
    }

    @Test
    fun anEventWithNoLengthCoversTheDayItStarts() {
        val tenOClock = timed("ping", at(kolkata, 2026, 12, 20, 10), at(kolkata, 2026, 12, 20, 10))
        val atMidnight = timed("midnight", at(kolkata, 2026, 12, 21, 0), at(kolkata, 2026, 12, 21, 0))
        val days = DeviceEventLayout.days(listOf(tenOClock, atMidnight), d(2026, 12, 20), d(2026, 12, 21), kolkata)

        val ten = days.on(d(2026, 12, 20)).single()
        assertEquals("ping", ten.event.id)
        assertEquals(600 to 600, ten.minutes())
        val midnight = days.on(d(2026, 12, 21)).single()
        assertEquals("midnight", midnight.event.id)
        assertEquals(0 to 0, midnight.minutes())
        assertFalse(midnight.continuesFromPreviousDay)
    }

    @Test
    fun anEndBeforeItsStartIsTreatedAsNoLength() {
        val e = timed("odd", at(kolkata, 2026, 12, 20, 10), at(kolkata, 2026, 12, 20, 9))
        val on = DeviceEventLayout.days(listOf(e), d(2026, 12, 20), d(2026, 12, 20), kolkata).single().events.single()
        assertEquals(600 to 600, on.minutes())
    }

    @Test
    fun aThreeDayAllDayEventCoversTheSameDatesInEveryZone() {
        val trip = allDay("trip", d(2026, 12, 20), d(2026, 12, 22))
        for (zone in listOf(kolkata, losAngeles)) {
            val days = DeviceEventLayout.days(listOf(trip), d(2026, 12, 19), d(2026, 12, 23), zone)
            assertEquals(listOf(0, 1, 1, 1, 0), days.map { it.events.size }, zone)
            val (first, middle, last) = (20..22).map { days.on(d(2026, 12, it)).single() }
            assertEquals(listOf(0 to 1440, 0 to 1440, 0 to 1440), listOf(first, middle, last).map { it.minutes() }, zone)
            assertEquals(listOf(false, true, true), listOf(first, middle, last).map { it.continuesFromPreviousDay }, zone)
            assertEquals(listOf(true, true, false), listOf(first, middle, last).map { it.continuesToNextDay }, zone)
            assertTrue(first.isAllDay)
        }
    }

    @Test
    fun aOneDayAllDayEventContinuesNowhere() {
        val e = allDay("holiday", d(2026, 12, 25))
        val on = DeviceEventLayout.days(listOf(e), d(2026, 12, 24), d(2026, 12, 26), kolkata).on(d(2026, 12, 25)).single()
        assertFalse(on.continuesFromPreviousDay)
        assertFalse(on.continuesToNextDay)
    }

    @Test
    fun theSameInstantLandsOnDifferentDaysInDifferentZones() {
        // 03:00 UTC on 20 Dec: 08:30 that day in Kolkata, 19:00 the day before in Los Angeles.
        val start = at("UTC", 2026, 12, 20, 3)
        val e = timed("call", start, start + 30 * 60_000)

        val inKolkata = DeviceEventLayout.days(listOf(e), d(2026, 12, 19), d(2026, 12, 20), kolkata)
        assertEquals(emptyList(), inKolkata.on(d(2026, 12, 19)))
        assertEquals(510 to 540, inKolkata.on(d(2026, 12, 20)).single().minutes())

        val inLosAngeles = DeviceEventLayout.days(listOf(e), d(2026, 12, 19), d(2026, 12, 20), losAngeles)
        assertEquals(1140 to 1170, inLosAngeles.on(d(2026, 12, 19)).single().minutes())
        assertEquals(emptyList(), inLosAngeles.on(d(2026, 12, 20)))
    }

    // Daylight saving: minutes by the wall clock

    @Test
    fun minutesFollowTheWallClockWhenTheClocksGoForward() {
        // 28 Mar 2027: London's clocks go from 01:00 GMT to 02:00 BST.
        val across = timed("across", at(london, 2027, 3, 28, 0, 30), at(london, 2027, 3, 28, 3))
        val overnight = timed("overnight", at(london, 2027, 3, 27, 23), at(london, 2027, 3, 28, 2, 30))
        assertEquals(90 * 60_000L, across.timing.let { it as EventTiming.Timed }.run { endMs - startMs })

        val days = DeviceEventLayout.days(listOf(across, overnight), d(2027, 3, 27), d(2027, 3, 28), london)
        assertEquals(1380 to 1440, days.on(d(2027, 3, 27)).single().minutes())
        val sunday = days.on(d(2027, 3, 28)).associate { it.event.id to it.minutes() }
        assertEquals(30 to 180, sunday["across"])
        assertEquals(0 to 150, sunday["overnight"])
    }

    @Test
    fun minutesFollowTheWallClockWhenTheClocksGoBack() {
        // 31 Oct 2027: London's clocks go from 02:00 BST back to 01:00 GMT.
        val across = timed("across", at(london, 2027, 10, 31, 0, 30), at(london, 2027, 10, 31, 3))
        val evening = timed("evening", at(london, 2027, 10, 31, 22), at(london, 2027, 11, 1, 0))
        assertEquals(210 * 60_000L, across.timing.let { it as EventTiming.Timed }.run { endMs - startMs })

        val days = DeviceEventLayout.days(listOf(across, evening), d(2027, 10, 31), d(2027, 11, 1), london)
        val sunday = days.on(d(2027, 10, 31)).associate { it.event.id to it.minutes() }
        assertEquals(30 to 180, sunday["across"])
        // The day is 25 hours long, but the evening still ends at the wall clock's 1440.
        assertEquals(1320 to 1440, sunday["evening"])
        assertEquals(emptyList(), days.on(d(2027, 11, 1)))
    }

    @Test
    fun anEventInTheRepeatedHourNeverEndsBeforeItStarts() {
        // 01:45 BST to 01:15 GMT is half an hour, but the wall clock runs backwards.
        val start = at("UTC", 2027, 10, 31, 0, 45)
        val e = timed("repeat", start, start + 30 * 60_000)
        val on = DeviceEventLayout.days(listOf(e), d(2027, 10, 31), d(2027, 10, 31), london).single().events.single()
        assertEquals(105 to 105, on.minutes())
    }

    // The range

    @Test
    fun eventsAreClippedToTheRangeAndEmptyDaysAreKept() {
        val week = timed("conference", at(kolkata, 2026, 12, 18, 9), at(kolkata, 2026, 12, 25, 17))
        val longTrip = allDay("trip", d(2026, 12, 10), d(2026, 12, 31))
        val outside = timed("later", at(kolkata, 2027, 1, 5, 9), at(kolkata, 2027, 1, 5, 10))

        val days = DeviceEventLayout.days(listOf(week, longTrip, outside), d(2026, 12, 20), d(2026, 12, 21), kolkata)
        assertEquals(listOf(d(2026, 12, 20), d(2026, 12, 21)), days.map { it.date })
        for (day in days) {
            assertEquals(listOf("trip", "conference"), day.events.map { it.event.id })
            assertTrue(day.events.all { it.continuesFromPreviousDay && it.continuesToNextDay })
            assertEquals(0 to 1440, day.events[1].minutes())
        }

        val empty = DeviceEventLayout.days(emptyList(), d(2026, 12, 1), d(2026, 12, 7), kolkata)
        assertEquals(7, empty.size)
        assertTrue(empty.all { it.events.isEmpty() })
        assertEquals(d(2026, 12, 7), empty.last().date)

        assertEquals(emptyList(), DeviceEventLayout.days(listOf(week), d(2026, 12, 21), d(2026, 12, 20), kolkata))
    }

    @Test
    fun theWindowCoversTheRangesDaysInZonesFarFromUtc() {
        for (zone in listOf("Pacific/Kiritimati", "Pacific/Pago_Pago")) {
            val window = DeviceEventLayout.window(d(2026, 12, 20), d(2026, 12, 21), zone)
            // Every instant of the range's days in the zone…
            assertTrue(window.startMs <= at(zone, 2026, 12, 20, 0), zone)
            assertTrue(window.endMs >= at(zone, 2026, 12, 22, 0), zone)
            // …and the UTC midnights an all-day event can be keyed to, both ends of each day.
            for (day in 20..22) {
                val utcMidnight = at("UTC", 2026, 12, day, 0)
                assertTrue(utcMidnight in window.startMs..window.endMs, "$zone $day")
            }
            // It runs from the zone's midnight before the range to its midnight after the day after.
            assertEquals(at(zone, 2026, 12, 19, 0), window.startMs, zone)
            assertEquals(at(zone, 2026, 12, 23, 0), window.endMs, zone)
        }
    }

    @Test
    fun aTimedEventFetchedThroughTheWindowStillLandsOnlyOnItsLocalDay() {
        val zone = "Pacific/Kiritimati"
        val window = DeviceEventLayout.window(d(2026, 12, 20), d(2026, 12, 20), zone)
        // Inside the window but on the day before, locally.
        val before = timed("before", window.startMs + 60_000, window.startMs + 120_000)
        val on = timed("on", at(zone, 2026, 12, 20, 9), at(zone, 2026, 12, 20, 10))
        val days = DeviceEventLayout.days(listOf(before, on), d(2026, 12, 20), d(2026, 12, 20), zone)
        assertEquals(listOf("on"), days.single().events.map { it.event.id })
    }

    // Order

    @Test
    fun aDayListsAllDayEventsThenTimedOnesByStartEndTitleAndId() {
        val day = d(2026, 12, 20)
        val nine = at(kolkata, 2026, 12, 20, 9)
        val ten = at(kolkata, 2026, 12, 20, 10)
        val eleven = at(kolkata, 2026, 12, 20, 11)
        val events = listOf(
            timed("t-late", eleven, eleven + 1),
            timed("t-long", nine, eleven),
            timed("t-short", nine, ten, title = "Zebra"),
            timed("t-b", ten, eleven, title = "Ecole"),
            timed("t-a", ten, eleven, title = "école"),
            timed("t-title", ten, eleven, title = "Apple"),
            timed("t-from-yesterday", at(kolkata, 2026, 12, 19, 22), nine),
            allDay("a-2", day, title = "Banana"),
            allDay("a-1", day, title = "banana"),
            allDay("a-trip", d(2026, 12, 18), d(2026, 12, 20), title = "Zoo"),
            allDay("a-first", day, title = "Apple"),
        ).shuffled(kotlin.random.Random(7))

        val ids = DeviceEventLayout.days(events, day, day, kolkata).single().events.map { it.event.id }
        assertEquals(
            listOf(
                // All-day: by first date, last date, folded title ("Banana" = "banana"), then id.
                "a-trip", "a-first", "a-1", "a-2",
                // Timed: by start, then end, then folded title ("Ecole" = "école"), then id.
                "t-from-yesterday", "t-short", "t-long", "t-title", "t-a", "t-b", "t-late",
            ),
            ids,
        )
    }

    // Today's strip

    @Test
    fun theStripListsAllDayEventsFirstAndMarksEndedOnes() {
        val today = d(2026, 12, 20)
        val now = at(kolkata, 2026, 12, 20, 12)
        val ended = timed("standup", at(kolkata, 2026, 12, 20, 10), at(kolkata, 2026, 12, 20, 10, 30))
        val endsNow = timed("review", at(kolkata, 2026, 12, 20, 11), now)
        val inProgress = timed("lunch", at(kolkata, 2026, 12, 20, 11, 30), at(kolkata, 2026, 12, 20, 13))
        val later = timed("call", at(kolkata, 2026, 12, 20, 16), at(kolkata, 2026, 12, 20, 17))
        val tomorrow = timed("tomorrow", at(kolkata, 2026, 12, 21, 9), at(kolkata, 2026, 12, 21, 10))
        val yesterday = timed("yesterday", at(kolkata, 2026, 12, 19, 9), at(kolkata, 2026, 12, 19, 10))
        val holiday = allDay("holiday", today)
        val trip = allDay("trip", d(2026, 12, 21), d(2026, 12, 23))
        val events = listOf(later, tomorrow, inProgress, ended, holiday, yesterday, endsNow, trip)

        val strip = DeviceEventLayout.schedule(events, today, now, kolkata, hideEnded = false)
        assertEquals(listOf("holiday", "standup", "review", "lunch", "call"), strip.items.map { it.event.id })
        assertEquals(listOf(false, true, true, false, false), strip.items.map { it.ended })
        assertEquals(listOf(false, false, false, true, false), strip.items.map { it.inProgress })
        assertEquals(at(kolkata, 2026, 12, 20, 13), strip.nextChangeMs)

        val hiding = DeviceEventLayout.schedule(events, today, now, kolkata, hideEnded = true)
        assertEquals(listOf("holiday", "lunch", "call"), hiding.items.map { it.event.id })
        assertTrue(hiding.items.none { it.ended })
        assertEquals(at(kolkata, 2026, 12, 20, 13), hiding.nextChangeMs)
    }

    @Test
    fun theStripKeepsAnEventThatRunsIntoTomorrowAndWaitsForItsStartButNotItsEnd() {
        val today = d(2026, 12, 20)
        val now = at(kolkata, 2026, 12, 20, 18)
        val overnight = timed("flight", at(kolkata, 2026, 12, 20, 22), at(kolkata, 2026, 12, 21, 6))
        val fromYesterday = timed("shift", at(kolkata, 2026, 12, 19, 22), at(kolkata, 2026, 12, 20, 6))

        val strip = DeviceEventLayout.schedule(listOf(overnight, fromYesterday), today, now, kolkata, hideEnded = false)
        assertEquals(listOf("shift", "flight"), strip.items.map { it.event.id })
        assertEquals(listOf(true, false), strip.items.map { it.ended })
        assertEquals(0 to 360, strip.items[0].onDay.minutes())
        assertEquals(1320 to 1440, strip.items[1].onDay.minutes())
        assertEquals(at(kolkata, 2026, 12, 20, 22), strip.nextChangeMs)

        val onBoard = DeviceEventLayout.schedule(listOf(overnight), today, at(kolkata, 2026, 12, 20, 23), kolkata, hideEnded = false)
        assertTrue(onBoard.items.single().inProgress)
        assertNull(onBoard.nextChangeMs)
    }

    @Test
    fun theStripChangesAtAnEndThatFallsOnMidnight() {
        val today = d(2026, 12, 20)
        val midnight = at(kolkata, 2026, 12, 21, 0)
        val e = timed("party", at(kolkata, 2026, 12, 20, 20), midnight)
        val strip = DeviceEventLayout.schedule(listOf(e), today, at(kolkata, 2026, 12, 20, 21), kolkata, hideEnded = true)
        assertEquals(listOf("party"), strip.items.map { it.event.id })
        assertEquals(midnight, strip.nextChangeMs)
    }

    @Test
    fun anEmptyStripHasNothingAndNoChange() {
        val today = d(2026, 12, 20)
        val strip = DeviceEventLayout.schedule(
            listOf(timed("tomorrow", at(kolkata, 2026, 12, 21, 9), at(kolkata, 2026, 12, 21, 10))),
            today, at(kolkata, 2026, 12, 20, 8), kolkata, hideEnded = false,
        )
        assertEquals(emptyList(), strip.items)
        assertNull(strip.nextChangeMs)

        val allEnded = DeviceEventLayout.schedule(
            listOf(timed("standup", at(kolkata, 2026, 12, 20, 9), at(kolkata, 2026, 12, 20, 10))),
            today, at(kolkata, 2026, 12, 20, 11), kolkata, hideEnded = true,
        )
        assertEquals(emptyList(), allEnded.items)
        assertNull(allEnded.nextChangeMs)
    }

    // In progress, and when the strip changes (D53)

    @Test
    fun anEventIsInProgressFromItsStartToJustBeforeItsEnd() {
        val today = d(2026, 12, 20)
        val start = at(kolkata, 2026, 12, 20, 10)
        val end = at(kolkata, 2026, 12, 20, 11)
        val e = timed("standup", start, end)
        fun item(now: Long) = DeviceEventLayout.schedule(listOf(e), today, now, kolkata, hideEnded = false).items.single()

        assertEquals(false to false, item(start - 1).let { it.inProgress to it.ended })
        assertEquals(true to false, item(start).let { it.inProgress to it.ended })
        assertEquals(true to false, item(end - 1).let { it.inProgress to it.ended })
        assertEquals(false to true, item(end).let { it.inProgress to it.ended })
    }

    @Test
    fun anAllDayEventIsNeverInProgress() {
        val today = d(2026, 12, 20)
        val events = listOf(allDay("holiday", today), allDay("trip", d(2026, 12, 19), d(2026, 12, 21)))
        for (now in listOf(at(kolkata, 2026, 12, 20, 0), at(kolkata, 2026, 12, 20, 12), at(kolkata, 2026, 12, 20, 23, 59))) {
            val strip = DeviceEventLayout.schedule(events, today, now, kolkata, hideEnded = false)
            assertEquals(listOf("trip", "holiday"), strip.items.map { it.event.id })
            assertTrue(strip.items.none { it.inProgress || it.ended })
            assertNull(strip.nextChangeMs)
        }
    }

    @Test
    fun theStripChangesAtTheNextStartWhenItComesBeforeEveryEnd() {
        val today = d(2026, 12, 20)
        val now = at(kolkata, 2026, 12, 20, 9)
        val review = timed("review", at(kolkata, 2026, 12, 20, 14), at(kolkata, 2026, 12, 20, 15))
        val standup = timed("standup", at(kolkata, 2026, 12, 20, 10), at(kolkata, 2026, 12, 20, 10, 30))
        val strip = DeviceEventLayout.schedule(listOf(review, standup), today, now, kolkata, hideEnded = false)
        assertEquals(at(kolkata, 2026, 12, 20, 10), strip.nextChangeMs)
    }

    @Test
    fun theStripChangesAtTheNextEndWhenItComesBeforeEveryStart() {
        val today = d(2026, 12, 20)
        val now = at(kolkata, 2026, 12, 20, 10, 15)
        val standup = timed("standup", at(kolkata, 2026, 12, 20, 10), at(kolkata, 2026, 12, 20, 10, 30))
        val review = timed("review", at(kolkata, 2026, 12, 20, 14), at(kolkata, 2026, 12, 20, 15))
        val strip = DeviceEventLayout.schedule(listOf(review, standup), today, now, kolkata, hideEnded = false)
        assertEquals(at(kolkata, 2026, 12, 20, 10, 30), strip.nextChangeMs)
    }

    @Test
    fun theStripDoesNotChangeWhenNothingStartsOrEndsBeforeMidnight() {
        val today = d(2026, 12, 20)
        val now = at(kolkata, 2026, 12, 20, 20)
        val events = listOf(
            timed("standup", at(kolkata, 2026, 12, 20, 10), at(kolkata, 2026, 12, 20, 10, 30)),
            timed("flight", at(kolkata, 2026, 12, 20, 19), at(kolkata, 2026, 12, 21, 3)),
            timed("tomorrow", at(kolkata, 2026, 12, 21, 0, 30), at(kolkata, 2026, 12, 21, 1)),
            allDay("holiday", today),
        )
        assertNull(DeviceEventLayout.schedule(events, today, now, kolkata, hideEnded = false).nextChangeMs)
    }

    @Test
    fun anEndedEventTheStripHidesDoesNotCount() {
        val today = d(2026, 12, 20)
        val now = at(kolkata, 2026, 12, 20, 10)
        val standup = timed("standup", at(kolkata, 2026, 12, 20, 9), at(kolkata, 2026, 12, 20, 9, 30))
        val review = timed("review", at(kolkata, 2026, 12, 20, 16), at(kolkata, 2026, 12, 20, 17))

        val kept = DeviceEventLayout.schedule(listOf(standup, review), today, now, kolkata, hideEnded = false)
        assertEquals(listOf("standup", "review"), kept.items.map { it.event.id })
        assertEquals(at(kolkata, 2026, 12, 20, 16), kept.nextChangeMs)

        val hidden = DeviceEventLayout.schedule(listOf(standup, review), today, now, kolkata, hideEnded = true)
        assertEquals(listOf("review"), hidden.items.map { it.event.id })
        assertEquals(at(kolkata, 2026, 12, 20, 16), hidden.nextChangeMs)

        val onlyEnded = DeviceEventLayout.schedule(listOf(standup), today, now, kolkata, hideEnded = true)
        assertEquals(emptyList(), onlyEnded.items)
        assertNull(onlyEnded.nextChangeMs)
    }

    // What's shown

    @Test
    fun hiddenCalendarsAreFilteredOutAndDeclinedEventsKeptUnlessHidden() {
        val start = at(kolkata, 2026, 12, 20, 9)
        val work = timed("work", start, start + 1, calendar = "work")
        val birthday = allDay("birthday", d(2026, 12, 20), calendar = "birthdays")
        val declined = timed("declined", start, start + 1, calendar = "work", reply = EventReply.DECLINED)
        val events = listOf(work, birthday, declined)

        assertEquals(listOf("work", "birthday", "declined"), DeviceEventLayout.shown(events, emptySet(), false).map { it.id })
        assertEquals(listOf("work", "declined"), DeviceEventLayout.shown(events, setOf("birthdays"), false).map { it.id })
        assertEquals(listOf("work", "birthday"), DeviceEventLayout.shown(events, emptySet(), true).map { it.id })
        assertEquals(listOf("work"), DeviceEventLayout.shown(events, setOf("birthdays", "unknown"), true).map { it.id })
        assertEquals(emptyList(), DeviceEventLayout.shown(events, setOf("work", "birthdays"), false))
    }

    @Test
    fun declinedFollowsTheReply() {
        val start = at(kolkata, 2026, 12, 20, 9)
        assertEquals(
            listOf(false, false, false, false, true),
            EventReply.entries.map { timed(it.name, start, start + 1, reply = it).declined },
        )
    }

    @Test
    fun hidingDeclinedInvitationsHidesOnlyDeclinedOnes() {
        val start = at(kolkata, 2026, 12, 20, 9)
        val events = EventReply.entries.map { timed(it.name, start, start + 1, reply = it) }
        assertEquals(EventReply.entries.map { it.name }, DeviceEventLayout.shown(events, emptySet(), false).map { it.id })
        assertEquals(
            listOf("NONE", "ACCEPTED", "TENTATIVE", "NEEDS_ACTION"),
            DeviceEventLayout.shown(events, emptySet(), true).map { it.id },
        )
    }
}
