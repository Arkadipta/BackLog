package com.backlog.time

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime

/**
 * The date source under the date-based views. The wall clock here is the
 * test's virtual time, so the ticker's own timer is what moves the date.
 */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTime::class)
class DayTickerTest {
    private class Rig(scope: TestScope, start: LocalDateTime, var zone: TimeZone) {
        /** [start] is the wall time now, however much virtual time has already passed. */
        private val origin = start.toInstant(zone).toEpochMilliseconds() - scope.testScheduler.currentTime

        /** Virtual time, plus a settable jump for a wall clock that's been changed. */
        var jump = 0L
        val clock = object : Clock {
            override fun nowMillis() = origin + jump + scope.testScheduler.currentTime
        }
        var firstDay = DayOfWeek.MONDAY
        val ticker = DayTicker(clock, { zone }, { firstDay })
        val dates = mutableListOf<LocalDate>()

        init {
            scope.backgroundScope.launch { ticker.days.collect { dates += it.date } }
            scope.runCurrent()
        }
    }

    private fun TestScope.advanceMillis(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun ticksAtLocalMidnightOnItsOwn() = runTest {
        val london = TimeZone.of("Europe/London")
        val rig = Rig(this, LocalDateTime(2026, 11, 25, 22, 0), london)
        assertEquals(listOf(LocalDate(2026, 11, 25)), rig.dates)
        advanceMillis(2.hours.inWholeMilliseconds - 1)
        assertEquals(listOf(LocalDate(2026, 11, 25)), rig.dates, "1 ms before midnight")
        advanceMillis(1)
        assertEquals(listOf(LocalDate(2026, 11, 25), LocalDate(2026, 11, 26)), rig.dates)
        advanceMillis(24.hours.inWholeMilliseconds)
        assertEquals(LocalDate(2026, 11, 27), rig.dates.last())
        assertEquals(3, rig.dates.size, "one emission per day, however often it re-checks")
    }

    @Test
    fun aShortDayAndAMidnightDstGapStillTickAtTheDaysFirstInstant() = runTest {
        // London's spring-forward day is 23 hours long.
        val london = TimeZone.of("Europe/London")
        val rig = Rig(this, LocalDateTime(2026, 3, 29, 0, 0), london)
        advanceMillis(23.hours.inWholeMilliseconds - 1)
        assertEquals(listOf(LocalDate(2026, 3, 29)), rig.dates)
        advanceMillis(1)
        assertEquals(LocalDate(2026, 3, 30), rig.dates.last())

        // Where the clocks jump at midnight, the next day starts at 01:00.
        val santiago = TimeZone.of("America/Santiago")
        val eve = LocalDate(2026, 9, 5)
        val gapRig = Rig(this, LocalDateTime(eve, LocalTime(23, 0)), santiago)
        val start = eve.plus(1, DateTimeUnit.DAY).atStartOfDayIn(santiago).toEpochMilliseconds()
        val wait = start - gapRig.clock.nowMillis()
        advanceMillis(wait - 1)
        assertEquals(listOf(eve), gapRig.dates)
        advanceMillis(1)
        assertEquals(listOf(eve, LocalDate(2026, 9, 6)), gapRig.dates)
    }

    @Test
    fun aNudgeReReadsTheZoneAndClockAtOnce() = runTest {
        val rig = Rig(this, LocalDateTime(2026, 11, 25, 23, 0), TimeZone.of("Europe/London"))
        rig.zone = TimeZone.of("Asia/Tokyo")
        runCurrent()
        assertEquals(listOf(LocalDate(2026, 11, 25)), rig.dates, "nothing re-reads the zone yet")
        rig.ticker.nudge()
        runCurrent()
        assertEquals(LocalDate(2026, 11, 26), rig.dates.last())

        // A wall clock set back a day.
        rig.jump = -24.hours.inWholeMilliseconds
        rig.ticker.nudge()
        runCurrent()
        assertEquals(LocalDate(2026, 11, 25), rig.dates.last())
    }

    @Test
    fun aMissedSignalIsCaughtWithinFiveMinutes() = runTest {
        // Midnight is hours away, so only the re-check notices the new zone.
        val rig = Rig(this, LocalDateTime(2026, 11, 25, 12, 0), TimeZone.of("Europe/London"))
        rig.zone = TimeZone.of("Pacific/Kiritimati") // UTC+14: already the 26th there
        advanceMillis(5.minutes.inWholeMilliseconds - 1)
        assertEquals(listOf(LocalDate(2026, 11, 25)), rig.dates)
        advanceMillis(1)
        assertEquals(LocalDate(2026, 11, 26), rig.dates.last())
    }

    @Test
    fun weekdaysFromSundayFirstNumbering() {
        assertEquals(DayOfWeek.SUNDAY, dayOfWeekFromSundayFirst(1))
        assertEquals(DayOfWeek.MONDAY, dayOfWeekFromSundayFirst(2))
        assertEquals(DayOfWeek.SATURDAY, dayOfWeekFromSundayFirst(7))
    }
}
