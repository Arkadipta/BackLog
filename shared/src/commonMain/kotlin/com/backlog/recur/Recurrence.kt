package com.backlog.recur

import com.backlog.model.RepeatFrom
import kotlinx.datetime.DateTimeArithmeticException
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus

/**
 * Dates of a [RepeatRule]'s instances. The current instance's date stands in
 * for `DTSTART`, so each step needs only the instance before it.
 *
 * Periods (days, weeks starting on Monday as RFC 5545's default `WKST`,
 * months, years) are counted from the one holding that date, every
 * `INTERVAL` periods, and each period expands to the dates the rule picks in
 * it. Dates that don't exist are skipped, as RFC 5545 says (D23): the 31st in
 * a 30-day month, a fifth Monday in a month with four, 29 February in a common
 * year. So a monthly rule on the 31st never drifts to the 30th.
 */
internal object Recurrence {
    /** Periods searched before giving up on a rule that can never match, such as `FREQ=MONTHLY;INTERVAL=12;BYMONTHDAY=30` from February. */
    private const val MAX_PERIODS = 5_000

    /** RFC 5545 dates have four-digit years. */
    private const val MAX_YEAR = 9999

    /** Ghost occurrences returned at most by one call. */
    private const val MAX_OCCURRENCES = 1_000

    /**
     * The date of the instance after the one at [from], or null when the
     * series ends: `COUNT=1` (D22), the date would pass `UNTIL` (inclusive), or
     * the rule never matches again.
     *
     * - [RepeatFrom.DUE]: [from] is the current instance's due date, and the
     *   result is the rule's first date after it.
     * - [RepeatFrom.COMPLETION]: [from] is the day the instance was completed.
     *   A plain rule adds `INTERVAL` days, weeks, months or years to it; a
     *   month or year that lacks the day gives its last day, so "monthly after
     *   done" from 31 January is 28 February. A rule with `BYDAY` or
     *   `BYMONTHDAY` gives its first date after [from], with periods counted
     *   from [from]'s, so "every weekday after done" from a Tuesday is the
     *   Wednesday.
     */
    fun next(rule: RepeatRule, from: LocalDate, mode: RepeatFrom): LocalDate? {
        if (rule.count == 1) return null
        val date = try {
            when {
                mode == RepeatFrom.COMPLETION && rule.isPlain -> when (rule.frequency) {
                    Frequency.DAILY -> from.plus(rule.interval.toLong(), DateTimeUnit.DAY)
                    Frequency.WEEKLY -> from.plus(rule.interval * 7L, DateTimeUnit.DAY)
                    Frequency.MONTHLY -> from.plus(rule.interval.toLong(), DateTimeUnit.MONTH)
                    Frequency.YEARLY -> from.plus(rule.interval * 12L, DateTimeUnit.MONTH)
                }
                else -> firstAfter(rule, from)
            }
        } catch (_: DateTimeArithmeticException) {
            null
        } ?: return null
        val until = rule.until
        return if (date.year > MAX_YEAR || (until != null && date > until)) null else date
    }

    /**
     * The dates of the instances after the one at [start] that fall in
     * [first]..[last], for the calendar's ghosts (D26). Each step follows
     * [next], with `COUNT` lowered per instance (D22), so the ghosts are the
     * instances that completing each one on its due date would create. At
     * most [MAX_OCCURRENCES] dates.
     */
    fun occurrences(rule: RepeatRule, start: LocalDate, first: LocalDate, last: LocalDate, mode: RepeatFrom): List<LocalDate> {
        val out = mutableListOf<LocalDate>()
        var current: RepeatRule? = rule
        var date = start
        while (out.size < MAX_OCCURRENCES) {
            val r = current ?: break
            val n = next(r, date, mode) ?: break
            if (n > last) break
            if (n >= first) out += n
            date = n
            current = r.successor()
        }
        return out
    }

    /** The rule's first date after [anchor], counting periods from [anchor]'s. */
    private fun firstAfter(rule: RepeatRule, anchor: LocalDate): LocalDate? {
        for (k in 0 until MAX_PERIODS) {
            val step = k.toLong() * rule.interval
            // RFC dates have four-digit years; past that the rule has nothing left.
            if (periodStartYear(rule, anchor, step) > MAX_YEAR) return null
            val candidates = when (rule.frequency) {
                Frequency.DAILY -> listOfNotNull(daily(rule, anchor.plus(step, DateTimeUnit.DAY)))
                Frequency.WEEKLY -> weekly(rule, anchor, step)
                Frequency.MONTHLY -> monthly(rule, anchor, firstOfMonth(anchor).plus(step, DateTimeUnit.MONTH))
                Frequency.YEARLY -> listOfNotNull(dateOrNull(anchor.year + step, anchor.month.number, anchor.day))
            }
            candidates.firstOrNull { it > anchor }?.let { return it }
        }
        return null
    }

    private fun periodStartYear(rule: RepeatRule, anchor: LocalDate, step: Long): Long = when (rule.frequency) {
        Frequency.DAILY -> anchor.year + step / 366
        Frequency.WEEKLY -> anchor.year + step * 7 / 366
        Frequency.MONTHLY -> anchor.year + step / 12
        Frequency.YEARLY -> anchor.year + step
    }

    /** A day passes when it matches every filter the rule has. */
    private fun daily(rule: RepeatRule, day: LocalDate): LocalDate? {
        if (rule.byDay.isNotEmpty() && rule.byDay.none { it.weekday == day.dayOfWeek }) return null
        if (rule.byMonthDay.isNotEmpty() && rule.byMonthDay.none { resolveMonthDay(it, day) == day.day }) return null
        return day
    }

    private fun weekly(rule: RepeatRule, anchor: LocalDate, step: Long): List<LocalDate> {
        val weekStart = anchor.minus(anchor.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY).plus(step * 7, DateTimeUnit.DAY)
        val days = if (rule.byDay.isEmpty()) listOf(anchor.dayOfWeek) else rule.byDay.map { it.weekday }
        return days.map { weekStart.plus(it.isoDayNumber - 1, DateTimeUnit.DAY) }.sorted()
    }

    private fun monthly(rule: RepeatRule, anchor: LocalDate, monthStart: LocalDate): List<LocalDate> {
        val length = monthLength(monthStart)
        val byMonthDay = rule.byMonthDay.map { resolveMonthDay(it, monthStart) }.filter { it in 1..length }.toSet()
        val byDay = rule.byDay.flatMap { weekdaysOf(it, monthStart, length) }.toSet()
        val days = when {
            rule.byMonthDay.isNotEmpty() && rule.byDay.isNotEmpty() -> byMonthDay intersect byDay
            rule.byMonthDay.isNotEmpty() -> byMonthDay
            rule.byDay.isNotEmpty() -> byDay
            else -> setOf(anchor.day).filter { it <= length }.toSet()
        }
        return days.sorted().map { LocalDate(monthStart.year, monthStart.month, it) }
    }

    /** The days of the month that a `BYDAY` entry picks: every such weekday, or the nth from the start or end. */
    private fun weekdaysOf(rule: WeekdayRule, monthStart: LocalDate, length: Int): List<Int> {
        val first = 1 + (rule.weekday.isoDayNumber - monthStart.dayOfWeek.isoDayNumber + 7) % 7
        val all = (first..length step 7).toList()
        val n = rule.ordinal ?: return all
        return listOfNotNull(if (n > 0) all.getOrNull(n - 1) else all.getOrNull(all.size + n))
    }

    /** A `BYMONTHDAY` value as a day of [inMonth]'s month: -1 is its last day. May fall outside the month. */
    private fun resolveMonthDay(value: Int, inMonth: LocalDate): Int =
        if (value > 0) value else monthLength(inMonth) + 1 + value

    private fun firstOfMonth(d: LocalDate) = LocalDate(d.year, d.month, 1)

    private fun monthLength(d: LocalDate): Int {
        val first = firstOfMonth(d)
        return first.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY).day
    }

    private fun dateOrNull(year: Long, month: Int, day: Int): LocalDate? {
        if (year > MAX_YEAR) return null
        return try {
            LocalDate(year.toInt(), month, day)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
