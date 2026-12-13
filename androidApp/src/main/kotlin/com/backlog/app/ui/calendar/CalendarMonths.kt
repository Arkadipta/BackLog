package com.backlog.app.ui.calendar

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus

/**
 * The calendar's months as pages, and the days each one shows. Due dates
 * float (D6), so this is plain date arithmetic, with no time zone.
 *
 * A month shows six whole weeks from the week of its 1st, so every month is
 * the same height and the agenda under it never jumps.
 */
internal object CalendarMonths {
    const val WEEKS = 6
    const val DAYS = WEEKS * 7

    /** January 1900 is page 0. */
    private const val FIRST_YEAR = 1900

    /** Up to December 2199. */
    const val PAGE_COUNT = (2200 - FIRST_YEAR) * 12

    /** The month's page. Dates outside the pages are clamped to the first or last. */
    fun page(date: LocalDate): Int = ((date.year - FIRST_YEAR) * 12 + date.month.number - 1).coerceIn(0, PAGE_COUNT - 1)

    /** The 1st of the page's month. */
    fun firstOfPage(page: Int): LocalDate = LocalDate(FIRST_YEAR + page / 12, page % 12 + 1, 1)

    fun firstOfMonth(date: LocalDate): LocalDate = LocalDate(date.year, date.month, 1)

    fun isSameMonth(a: LocalDate, b: LocalDate): Boolean = a.year == b.year && a.month == b.month

    /** The first day of the week that holds [date]. */
    fun startOfWeek(date: LocalDate, firstDayOfWeek: DayOfWeek): LocalDate =
        date.minus((date.dayOfWeek.isoDayNumber - firstDayOfWeek.isoDayNumber + 7) % 7, DateTimeUnit.DAY)

    /** The first of the [DAYS] days the month of [date] shows. */
    fun gridStart(date: LocalDate, firstDayOfWeek: DayOfWeek): LocalDate = startOfWeek(firstOfMonth(date), firstDayOfWeek)

    /** The [DAYS] days the month of [date] shows, in rows of seven. */
    fun grid(date: LocalDate, firstDayOfWeek: DayOfWeek): List<LocalDate> {
        val start = gridStart(date, firstDayOfWeek)
        return List(DAYS) { start.plus(it, DateTimeUnit.DAY) }
    }

    /**
     * The days to read for the month of [date]: its grid and the grids of the
     * months either side, so a page half swiped in already has its dots.
     */
    fun range(date: LocalDate, firstDayOfWeek: DayOfWeek): ClosedRange<LocalDate> {
        val month = firstOfMonth(date)
        val start = gridStart(month.minus(1, DateTimeUnit.MONTH), firstDayOfWeek)
        val end = gridStart(month.plus(1, DateTimeUnit.MONTH), firstDayOfWeek).plus(DAYS - 1, DateTimeUnit.DAY)
        return start..end
    }

    /**
     * The same day [months] on, or that month's last day when it's shorter,
     * as the Mac's Page Up and Down do (5.1).
     */
    fun addingMonths(months: Int, to: LocalDate): LocalDate = to.plus(months, DateTimeUnit.MONTH)

    /** The seven weekdays in the grid's column order. */
    fun weekdays(firstDayOfWeek: DayOfWeek): List<DayOfWeek> =
        List(7) { DayOfWeek((firstDayOfWeek.isoDayNumber - 1 + it) % 7 + 1) }
}
