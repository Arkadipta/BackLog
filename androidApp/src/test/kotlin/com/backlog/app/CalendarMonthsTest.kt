package com.backlog.app

import com.backlog.app.ui.calendar.CalendarMonths
import com.backlog.app.ui.tasks.DateFormats
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** The calendar's pages and grids (5.2). */
class CalendarMonthsTest {
    private fun date(y: Int, m: Int, d: Int) = LocalDate(y, m, d)

    @Test fun aPageIsAMonth() {
        val page = CalendarMonths.page(date(2026, 12, 13))
        assertEquals(date(2026, 12, 1), CalendarMonths.firstOfPage(page))
        assertEquals(date(2027, 1, 1), CalendarMonths.firstOfPage(page + 1))
        assertEquals(date(2026, 11, 1), CalendarMonths.firstOfPage(page - 1))
        assertEquals(page, CalendarMonths.page(date(2026, 12, 31)))
        assertEquals(date(1900, 1, 1), CalendarMonths.firstOfPage(0))
        assertEquals(date(2199, 12, 1), CalendarMonths.firstOfPage(CalendarMonths.PAGE_COUNT - 1))
        assertEquals("clamped", 0, CalendarMonths.page(date(1850, 6, 1)))
    }

    @Test fun aMonthShowsSixWeeksFromTheWeekOfItsFirst() {
        // 1 December 2026 is a Tuesday.
        val monday = CalendarMonths.grid(date(2026, 12, 13), DayOfWeek.MONDAY)
        assertEquals(42, monday.size)
        assertEquals(date(2026, 11, 30), monday.first())
        assertEquals(date(2027, 1, 10), monday.last())
        assertEquals(DayOfWeek.MONDAY, monday[7].dayOfWeek)

        val sunday = CalendarMonths.grid(date(2026, 12, 13), DayOfWeek.SUNDAY)
        assertEquals(date(2026, 11, 29), sunday.first())

        val saturday = CalendarMonths.grid(date(2026, 12, 13), DayOfWeek.SATURDAY)
        assertEquals(date(2026, 11, 28), saturday.first())

        // February 2027 starts on a Monday, so a Monday-first grid starts on the 1st.
        assertEquals(date(2027, 2, 1), CalendarMonths.grid(date(2027, 2, 20), DayOfWeek.MONDAY).first())
    }

    @Test fun theDaysReadCoverTheMonthsEitherSide() {
        val range = CalendarMonths.range(date(2026, 12, 13), DayOfWeek.MONDAY)
        // November's grid starts Mon 26 Oct (1 Nov is a Sunday); January's ends 41 days after Mon 28 Dec.
        assertEquals(date(2026, 10, 26), range.start)
        assertEquals(date(2027, 2, 7), range.endInclusive)
        for (month in listOf(date(2026, 11, 1), date(2026, 12, 1), date(2027, 1, 1))) {
            val grid = CalendarMonths.grid(month, DayOfWeek.MONDAY)
            assert(grid.first() in range && grid.last() in range) { "$month's grid is read" }
        }
    }

    @Test fun turningAPageKeepsTheDayOrTakesTheMonthsLast() {
        assertEquals(date(2027, 2, 28), CalendarMonths.addingMonths(1, date(2027, 1, 31)))
        assertEquals(date(2027, 2, 28), CalendarMonths.addingMonths(-1, date(2027, 3, 31)))
        assertEquals(date(2029, 2, 28), CalendarMonths.addingMonths(12, date(2028, 2, 29)))
        assertEquals(date(2027, 1, 13), CalendarMonths.addingMonths(1, date(2026, 12, 13)))
    }

    @Test fun theColumnsStartOnTheFirstWeekday() {
        assertEquals(
            listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY),
            CalendarMonths.weekdays(DayOfWeek.SUNDAY),
        )
        assertEquals(DayOfWeek.SATURDAY, CalendarMonths.weekdays(DayOfWeek.SATURDAY).first())
        assertEquals(DayOfWeek.FRIDAY, CalendarMonths.weekdays(DayOfWeek.SATURDAY).last())
        assertEquals(date(2026, 12, 12), CalendarMonths.startOfWeek(date(2026, 12, 18), DayOfWeek.SATURDAY))
        assertEquals(date(2026, 12, 12), CalendarMonths.startOfWeek(date(2026, 12, 12), DayOfWeek.SATURDAY))
    }

    @Test fun theCalendarsWords() {
        val formats = DateFormats.of(Locale.UK, is24Hour = true) {
            mapOf("EEEEdMMMM" to "EEEE d MMMM", "MMMMyyyy" to "MMMM yyyy").getOrDefault(it, it)
        }
        assertEquals("Sunday 13 December", formats.longDay(date(2026, 12, 13)))
        assertEquals("December 2026", formats.monthAndYear(date(2026, 12, 13)))
        assertEquals("M", formats.narrowWeekday(DayOfWeek.MONDAY))
    }
}
