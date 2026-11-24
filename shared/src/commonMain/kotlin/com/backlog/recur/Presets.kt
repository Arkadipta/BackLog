package com.backlog.recur

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * The repeat menu's presets (spec, Features › Recurring tasks; D23). Each
 * maps to one rule with `INTERVAL=1` and no end; anything else is a custom
 * rule, built as a [RepeatRule] directly.
 */
sealed interface RepeatPreset {
    fun toRule(): RepeatRule

    data object Daily : RepeatPreset {
        override fun toRule() = RepeatRule.every(Frequency.DAILY, 1)
    }

    /** Monday to Friday. */
    data object Weekdays : RepeatPreset {
        override fun toRule() = weeklyOn(WEEKDAYS)
    }

    /** Weekly on one or more days. */
    data class Weekly(val days: List<DayOfWeek>) : RepeatPreset {
        override fun toRule() = weeklyOn(days)
    }

    /** Monthly on day 1..31. Months without that day are skipped (D23). */
    data class MonthlyOnDay(val day: Int) : RepeatPreset {
        override fun toRule() = RepeatRule(Frequency.MONTHLY, 1, emptyList(), listOf(day), null, null)
    }

    /** Monthly on the nth weekday: [ordinal] 1..5 from the start, or -1 for the last. */
    data class MonthlyOnWeekday(val ordinal: Int, val weekday: DayOfWeek) : RepeatPreset {
        override fun toRule() = RepeatRule(Frequency.MONTHLY, 1, listOf(WeekdayRule(weekday, ordinal)), emptyList(), null, null)
    }

    /** `BYMONTHDAY=-1` (D23). */
    data object MonthlyOnLastDay : RepeatPreset {
        override fun toRule() = RepeatRule(Frequency.MONTHLY, 1, emptyList(), listOf(-1), null, null)
    }

    /** Yearly on the due date's month and day. */
    data object Yearly : RepeatPreset {
        override fun toRule() = RepeatRule.every(Frequency.YEARLY, 1)
    }

    companion object {
        /** The preset [rule] matches exactly, or null for a custom rule. */
        fun of(rule: RepeatRule): RepeatPreset? {
            if (rule.interval != 1 || rule.count != null || rule.until != null) return null
            val days = rule.byDay
            val monthDays = rule.byMonthDay
            return when (rule.frequency) {
                Frequency.DAILY -> Daily.takeIf { rule.isPlain }
                Frequency.WEEKLY -> when {
                    days.isEmpty() -> null
                    days.map { it.weekday } == WEEKDAYS -> Weekdays
                    else -> Weekly(days.map { it.weekday })
                }
                Frequency.MONTHLY -> when {
                    days.isEmpty() && monthDays == listOf(-1) -> MonthlyOnLastDay
                    days.isEmpty() && monthDays.size == 1 && monthDays[0] > 0 -> MonthlyOnDay(monthDays[0])
                    monthDays.isEmpty() && days.size == 1 && days[0].ordinal != null -> MonthlyOnWeekday(days[0].ordinal!!, days[0].weekday)
                    else -> null
                }
                Frequency.YEARLY -> Yearly.takeIf { rule.isPlain }
            }
        }

        /**
         * The presets the repeat menu offers for a task due on [date], in
         * menu order: Daily, Weekdays, Weekly on its weekday, Monthly on its
         * day, Monthly on its nth weekday (when it's the 1st to 4th), on the
         * last such weekday (when it's in the month's last 7 days), on the last
         * day (when it's the month's last day), and Yearly.
         */
        fun suggestions(date: LocalDate): List<RepeatPreset> = buildList {
            add(Daily)
            add(Weekdays)
            add(Weekly(listOf(date.dayOfWeek)))
            add(MonthlyOnDay(date.day))
            val nth = (date.day - 1) / 7 + 1
            if (nth <= 4) add(MonthlyOnWeekday(nth, date.dayOfWeek))
            val nextMonth = LocalDate(date.year, date.month, 1).plus(1, DateTimeUnit.MONTH)
            if (date.plus(7, DateTimeUnit.DAY) >= nextMonth) add(MonthlyOnWeekday(-1, date.dayOfWeek))
            if (date == nextMonth.minus(1, DateTimeUnit.DAY)) add(MonthlyOnLastDay)
            add(Yearly)
        }
    }
}

private val WEEKDAYS = listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

private fun weeklyOn(days: List<DayOfWeek>) =
    RepeatRule(Frequency.WEEKLY, 1, days.map { WeekdayRule(it, null) }, emptyList(), null, null)

/** English descriptions, such as "Every 2 weeks on Mon, Wed". */
internal object Descriptions {
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    fun describe(rule: RepeatRule): String {
        val n = rule.interval
        val weekdaysOnly = rule.byMonthDay.isEmpty() && rule.byDay.all { it.ordinal == null } &&
            rule.byDay.map { it.weekday } == WEEKDAYS &&
            (rule.frequency == Frequency.WEEKLY || rule.frequency == Frequency.DAILY)
        val head = when {
            weekdaysOnly && n == 1 -> "Weekdays"
            weekdaysOnly -> "Every $n weeks on weekdays"
            n == 1 -> when (rule.frequency) {
                Frequency.DAILY -> "Daily"
                Frequency.WEEKLY -> "Weekly"
                Frequency.MONTHLY -> "Monthly"
                Frequency.YEARLY -> "Yearly"
            }
            else -> "Every $n " + when (rule.frequency) {
                Frequency.DAILY -> "days"
                Frequency.WEEKLY -> "weeks"
                Frequency.MONTHLY -> "months"
                Frequency.YEARLY -> "years"
            }
        }
        val on = if (weekdaysOnly) emptyList() else onParts(rule)
        val tail = when {
            rule.count == 1 -> ", once"
            rule.count != null -> ", ${rule.count} times"
            rule.until != null -> ", until " + date(rule.until)
            else -> ""
        }
        return head + (if (on.isEmpty()) "" else " on " + on.joinToString(", ")) + tail
    }

    private fun onParts(rule: RepeatRule): List<String> {
        val parts = mutableListOf<String>()
        val bare = rule.byDay.filter { it.ordinal == null }
        if (bare.isNotEmpty()) parts += bare.joinToString(", ") { it.weekday.shortName }
        for (d in rule.byDay.filter { it.ordinal != null }) parts += "the ${ordinal(d.ordinal!!)} ${d.weekday.shortName}"
        val positive = rule.byMonthDay.filter { it > 0 }
        when (positive.size) {
            0 -> {}
            1 -> parts += "day ${positive[0]}"
            else -> parts += "days " + positive.joinToString(", ")
        }
        for (d in rule.byMonthDay.filter { it < 0 }) parts += "the ${ordinal(d)} day"
        return parts
    }

    /** 1st, 2nd, 3rd, 4th, 5th…; last, 2nd to last… */
    private fun ordinal(n: Int): String = when {
        n == -1 -> "last"
        n < 0 -> "${ordinal(-n)} to last"
        n % 100 in 11..13 -> "${n}th"
        n % 10 == 1 -> "${n}st"
        n % 10 == 2 -> "${n}nd"
        n % 10 == 3 -> "${n}rd"
        else -> "${n}th"
    }

    private fun date(d: LocalDate) = "${d.day} ${MONTHS[d.month.ordinal]} ${d.year}"
}

internal val DayOfWeek.shortName: String
    get() = name.take(1) + name.substring(1, 3).lowercase()
