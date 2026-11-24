package com.backlog.recur

import com.backlog.model.RepeatFrom
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecurrenceTest {
    private fun rule(text: String) = RepeatRule.parse(text)

    private fun d(text: String) = LocalDate.parse(text)

    /** The next [n] instance dates from [start], lowering COUNT as instances do (D22). */
    private fun chain(text: String, start: String, n: Int, mode: RepeatFrom = RepeatFrom.DUE): List<String> {
        var r: RepeatRule? = rule(text)
        var date = d(start)
        val out = mutableListOf<String>()
        while (out.size < n) {
            val current = r ?: break
            date = Recurrence.next(current, date, mode) ?: break
            out += date.toString()
            r = current.successor()
        }
        return out
    }

    // Month ends (D23) ---------------------------------------------------------------

    @Test
    fun theThirtyFirstSkipsMonthsWithoutOne() {
        assertEquals(
            listOf("2026-03-31", "2026-05-31", "2026-07-31", "2026-08-31", "2026-10-31", "2026-12-31", "2027-01-31"),
            chain("FREQ=MONTHLY;BYMONTHDAY=31", "2026-01-31", 7),
        )
        // A plain monthly rule repeats on the start's day, and skips the same way (RFC 5545).
        assertEquals(listOf("2026-03-31", "2026-05-31"), chain("FREQ=MONTHLY", "2026-01-31", 2))
    }

    @Test
    fun theThirtiethSkipsOnlyFebruary() {
        assertEquals(listOf("2026-03-30", "2026-04-30"), chain("FREQ=MONTHLY;BYMONTHDAY=30", "2026-01-30", 2))
        assertEquals(listOf("2027-01-30", "2027-03-30"), chain("FREQ=MONTHLY;BYMONTHDAY=30", "2026-12-30", 2))
        // The 29th skips February only in common years.
        assertEquals(listOf("2027-03-29"), chain("FREQ=MONTHLY;BYMONTHDAY=29", "2027-01-29", 1))
        assertEquals(listOf("2028-02-29"), chain("FREQ=MONTHLY;BYMONTHDAY=29", "2028-01-29", 1))
    }

    @Test
    fun theLastDayOfTheMonthIsMinusOne() {
        assertEquals(
            listOf("2026-02-28", "2026-03-31", "2026-04-30", "2027-02-28", "2028-02-29"),
            chain("FREQ=MONTHLY;BYMONTHDAY=-1", "2026-01-31", 3) +
                chain("FREQ=MONTHLY;BYMONTHDAY=-1;INTERVAL=12", "2026-02-28", 2),
        )
        // The 2nd to last day.
        assertEquals(listOf("2026-02-27", "2026-03-30"), chain("FREQ=MONTHLY;BYMONTHDAY=-2", "2026-01-30", 2))
    }

    @Test
    fun the29thOfFebruaryYearlySkipsCommonYears() {
        assertEquals(listOf("2032-02-29", "2036-02-29"), chain("FREQ=YEARLY", "2028-02-29", 2))
        // 2100 isn't a leap year; 2400 is.
        assertEquals(listOf("2400-02-29"), chain("FREQ=YEARLY;INTERVAL=100", "2000-02-29", 1))
    }

    @Test
    fun theLastFridayOfEachMonth() {
        assertEquals(
            listOf("2026-02-27", "2026-03-27", "2026-04-24", "2026-05-29", "2026-06-26"),
            chain("FREQ=MONTHLY;BYDAY=-1FR", "2026-01-30", 5),
        )
    }

    @Test
    fun aFifthMondaySkipsMonthsWithFour() {
        assertEquals(
            listOf("2026-06-29", "2026-08-31", "2026-11-30", "2027-03-29", "2027-05-31"),
            chain("FREQ=MONTHLY;BYDAY=5MO", "2026-03-30", 5),
        )
    }

    @Test
    fun theSecondMondayAndTheFridayThe13th() {
        assertEquals(listOf("2026-12-14", "2027-01-11"), chain("FREQ=MONTHLY;BYDAY=2MO", "2026-11-09", 2))
        // BYDAY and BYMONTHDAY together take the dates both pick (RFC 5545).
        assertEquals(listOf("2026-11-13", "2027-08-13"), chain("FREQ=MONTHLY;BYDAY=FR;BYMONTHDAY=13", "2026-03-13", 2))
    }

    // Weeks ---------------------------------------------------------------------------

    @Test
    fun weeklyOnSeveralDaysEveryOtherWeek() {
        assertEquals(
            listOf("2026-11-25", "2026-11-27", "2026-12-07", "2026-12-09", "2026-12-11", "2026-12-21"),
            chain("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE,FR", "2026-11-23", 6),
        )
        // Weeks start on Monday (RFC 5545's default WKST), so a Sunday ends its week.
        assertEquals(
            listOf("2026-12-07", "2026-12-13", "2026-12-21"),
            chain("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,SU", "2026-11-29", 3),
        )
        // Without BYDAY, a weekly rule repeats on the start's weekday.
        assertEquals(listOf("2026-12-08", "2026-12-22"), chain("FREQ=WEEKLY;INTERVAL=2", "2026-11-24", 2))
    }

    @Test
    fun dailyWithFilters() {
        assertEquals(listOf("2026-11-30", "2026-12-01"), chain("FREQ=DAILY;BYDAY=MO,TU,WE,TH,FR", "2026-11-27", 2))
        assertEquals(listOf("2026-11-27", "2026-11-30"), chain("FREQ=DAILY;INTERVAL=3", "2026-11-24", 2))
    }

    // COUNT and UNTIL (D22) -------------------------------------------------------------

    @Test
    fun countRunsOutAfterItsInstances() {
        // COUNT=3 on the first instance: it and two more.
        assertEquals(listOf("2026-11-26", "2026-11-27"), chain("FREQ=DAILY;COUNT=3", "2026-11-25", 10))
        assertEquals("FREQ=DAILY;COUNT=2", rule("FREQ=DAILY;COUNT=3").successor()?.toRRule())
        assertNull(rule("FREQ=DAILY;COUNT=1").successor())
        assertNull(Recurrence.next(rule("FREQ=DAILY;COUNT=1"), d("2026-11-25"), RepeatFrom.DUE))
    }

    @Test
    fun untilIsInclusive() {
        assertEquals(listOf("2026-11-29", "2026-11-30"), chain("FREQ=DAILY;UNTIL=20261130", "2026-11-28", 10))
        assertNull(Recurrence.next(rule("FREQ=DAILY;UNTIL=20261130"), d("2026-11-30"), RepeatFrom.DUE))
        // A DATE-TIME UNTIL counts by its date.
        assertEquals(listOf("2026-11-30"), chain("FREQ=WEEKLY;UNTIL=20261130T090000Z", "2026-11-23", 10))
        assertEquals(listOf("2026-11-30", "2026-12-07"), chain("FREQ=WEEKLY;UNTIL=20261207", "2026-11-23", 10, RepeatFrom.COMPLETION))
    }

    // From completion -------------------------------------------------------------------

    @Test
    fun fromCompletionAddsTheIntervalToTheCompletionDate() {
        fun after(text: String, completed: String) = Recurrence.next(rule(text), d(completed), RepeatFrom.COMPLETION).toString()
        assertEquals("2026-11-28", after("FREQ=DAILY;INTERVAL=3", "2026-11-25"))
        assertEquals("2026-12-09", after("FREQ=WEEKLY;INTERVAL=2", "2026-11-25"))
        assertEquals("2027-02-28", after("FREQ=MONTHLY;INTERVAL=2", "2026-12-31"), "a short month gives its last day")
        assertEquals("2026-02-28", after("FREQ=MONTHLY", "2026-01-31"))
        assertEquals("2029-02-28", after("FREQ=YEARLY", "2028-02-29"))
        assertEquals("2030-11-25", after("FREQ=YEARLY;INTERVAL=4", "2026-11-25"))
    }

    @Test
    fun fromCompletionWithDaysTakesTheNextMatchingDate() {
        fun after(text: String, completed: String) = Recurrence.next(rule(text), d(completed), RepeatFrom.COMPLETION).toString()
        assertEquals("2026-11-25", after("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", "2026-11-24"), "Tuesday → Wednesday")
        assertEquals("2026-11-30", after("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", "2026-11-27"), "Friday → Monday")
        assertEquals("2026-12-15", after("FREQ=MONTHLY;BYMONTHDAY=15", "2026-11-20"))
        assertEquals("2026-11-15", after("FREQ=MONTHLY;BYMONTHDAY=15", "2026-11-10"))
        // Every other week: the completion's own week counts as the first.
        assertEquals("2026-12-07", after("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO", "2026-11-25"))
    }

    // Ghosts (D26) -----------------------------------------------------------------------

    @Test
    fun occurrencesInARangeForTheCalendar() {
        val weekly = rule("FREQ=WEEKLY;BYDAY=TU,TH")
        assertEquals(
            listOf("2026-12-01", "2026-12-03", "2026-12-08", "2026-12-10"),
            Recurrence.occurrences(weekly, d("2026-11-24"), d("2026-12-01"), d("2026-12-10"), RepeatFrom.DUE).map { it.toString() },
        )
        // The current instance isn't a ghost, and COUNT limits them.
        assertEquals(
            listOf("2026-11-25", "2026-11-26"),
            Recurrence.occurrences(rule("FREQ=DAILY;COUNT=3"), d("2026-11-24"), d("2026-11-01"), d("2026-12-31"), RepeatFrom.DUE).map { it.toString() },
        )
        assertEquals(
            1000,
            Recurrence.occurrences(rule("FREQ=DAILY"), d("2026-01-01"), d("2026-01-01"), d("2099-12-31"), RepeatFrom.DUE).size,
            "capped",
        )
    }

    @Test
    fun aRuleThatCanNeverMatchAgainEnds() {
        // February every 12 months never has a 30th.
        assertNull(Recurrence.next(rule("FREQ=MONTHLY;INTERVAL=12;BYMONTHDAY=30"), d("2026-02-14"), RepeatFrom.DUE))
        // Every 7 days from a Tuesday never lands on a Monday.
        assertNull(Recurrence.next(rule("FREQ=DAILY;INTERVAL=7;BYDAY=MO"), d("2026-11-24"), RepeatFrom.DUE))
        assertNull(Recurrence.next(rule("FREQ=YEARLY;INTERVAL=8000"), d("2026-11-24"), RepeatFrom.DUE), "past year 9999")
        assertNull(Recurrence.next(rule("FREQ=MONTHLY;INTERVAL=999999999"), d("2026-11-24"), RepeatFrom.COMPLETION))
    }

    // Property: the period-by-period engine agrees with a day-by-day reference --------------

    @Test
    fun nextAgreesWithADayByDayReferenceOnRandomRules() {
        val random = Random(1_6)
        val days = DayOfWeek.entries
        repeat(400) { i ->
            val freq = Frequency.entries[random.nextInt(4)]
            val byDay = when (freq) {
                Frequency.MONTHLY -> List(random.nextInt(3)) {
                    val n = listOf(null, 1, 2, 3, 4, 5, -1, -2, -5)[random.nextInt(9)]
                    WeekdayRule(days[random.nextInt(7)], n)
                }
                Frequency.WEEKLY, Frequency.DAILY -> List(random.nextInt(4)) { WeekdayRule(days[random.nextInt(7)], null) }
                Frequency.YEARLY -> emptyList()
            }
            val byMonthDay = if (freq == Frequency.MONTHLY || freq == Frequency.DAILY) {
                List(random.nextInt(3)) { listOf(1, 13, 15, 28, 29, 30, 31, -1, -2, -31)[random.nextInt(10)] }
            } else {
                emptyList()
            }
            val r = RepeatRule(freq, 1 + random.nextInt(3), byDay, byMonthDay, null, null)
            val start = LocalDate(2024, 1, 1).plus(random.nextInt(1500), DateTimeUnit.DAY)
            var date = start
            repeat(6) {
                val expected = reference(r, start, date)
                val actual = Recurrence.next(r, date, RepeatFrom.DUE)
                assertEquals(expected, actual, "case $i, $r from $start, after $date")
                date = actual ?: return@repeat
            }
        }
    }

    /**
     * The first day after [after] that belongs to [r]'s series from [start],
     * found by testing every day, up to 10 years ahead. Periods count from
     * [start]'s; a rule without BYDAY or BYMONTHDAY uses [start]'s day.
     */
    private fun reference(r: RepeatRule, start: LocalDate, after: LocalDate): LocalDate? {
        var day = after.plus(1, DateTimeUnit.DAY)
        val end = after.plus(10 * 366, DateTimeUnit.DAY)
        // Chained steps re-anchor at each instance; for an instance of the series that changes nothing.
        while (day <= end) {
            if (matches(r, start, day)) return day
            day = day.plus(1, DateTimeUnit.DAY)
        }
        return null
    }

    private fun matches(r: RepeatRule, start: LocalDate, day: LocalDate): Boolean {
        val n = r.interval
        val length = LocalDate(day.year, day.month, 1).plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY).day
        val monthDayOk = r.byMonthDay.isEmpty() || r.byMonthDay.any { it == day.day || length + 1 + it == day.day }
        val weekdayOk = r.byDay.isEmpty() || r.byDay.any { w ->
            w.weekday == day.dayOfWeek && when (val o = w.ordinal) {
                null -> true
                else -> if (o > 0) (day.day - 1) / 7 + 1 == o else -((length - day.day) / 7 + 1) == o
            }
        }
        return when (r.frequency) {
            Frequency.DAILY -> start.daysUntil(day) % n == 0 && monthDayOk && weekdayOk
            Frequency.WEEKLY -> {
                val weeks = weekStart(start).daysUntil(weekStart(day)) / 7
                val dow = if (r.byDay.isEmpty()) start.dayOfWeek == day.dayOfWeek else weekdayOk
                weeks % n == 0 && dow
            }
            Frequency.MONTHLY -> {
                val months = (day.year - start.year) * 12 + day.month.number - start.month.number
                val pick = if (r.isPlain) day.day == start.day else monthDayOk && weekdayOk
                months % n == 0 && pick
            }
            Frequency.YEARLY -> (day.year - start.year) % n == 0 && day.month == start.month && day.day == start.day
        }
    }

    private fun weekStart(d: LocalDate) = d.minus(d.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
}
