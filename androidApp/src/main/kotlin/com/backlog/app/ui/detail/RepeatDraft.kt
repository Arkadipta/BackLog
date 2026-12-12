package com.backlog.app.ui.detail

import com.backlog.model.RepeatFrom
import com.backlog.recur.Frequency
import com.backlog.recur.RepeatRule
import com.backlog.recur.WeekdayRule
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

/**
 * What the custom repeat builder edits (spec, Recurring tasks), as on the
 * Mac. [rule] makes the shared [RepeatRule], which checks it.
 */
data class RepeatDraft(
    val unit: Frequency = Frequency.WEEKLY,
    /** 0 while its field is empty. */
    val interval: Int = 1,
    /** Weekly: no days repeats on the due date's weekday, or a week after it's done. */
    val weekdays: Set<DayOfWeek> = emptySet(),
    val monthly: Monthly = Monthly.DAY,
    val monthDay: Int = 1,
    /** 1 to 5, or -1 for the last. */
    val ordinal: Int = 1,
    val ordinalWeekday: DayOfWeek = DayOfWeek.MONDAY,
    val end: End = End.NEVER,
    /** Instances in all, this one included (D22). 0 while its field is empty. */
    val count: Int = 5,
    val until: LocalDate,
    val repeatFrom: RepeatFrom = RepeatFrom.DUE,
    /** The rule it came from had parts the builder can't show, such as several month days. Saving replaces them. */
    val isApproximate: Boolean = false,
) {
    enum class Monthly {
        /** No `BYDAY` or `BYMONTHDAY`: the due date's own day, or a month after it's done. */
        SAME_DAY,

        /** `BYMONTHDAY=n`. */
        DAY,

        /** `BYDAY=2TU`, `BYDAY=-1FR`. */
        WEEKDAY,

        /** `BYMONTHDAY=-1` (D23). */
        LAST_DAY,
    }

    enum class End { NEVER, COUNT, UNTIL }

    /** @throws com.backlog.recur.RepeatRuleException when the parts can't go together. */
    fun rule(): RepeatRule {
        val inMonth = unit == Frequency.MONTHLY
        return RepeatRule(
            frequency = unit,
            interval = interval,
            byDay = when {
                unit == Frequency.WEEKLY -> weekdays.map { WeekdayRule(it, null) }
                inMonth && monthly == Monthly.WEEKDAY -> listOf(WeekdayRule(ordinalWeekday, ordinal))
                else -> emptyList()
            },
            byMonthDay = when {
                inMonth && monthly == Monthly.DAY -> listOf(monthDay)
                inMonth && monthly == Monthly.LAST_DAY -> listOf(-1)
                else -> emptyList()
            },
            count = count.takeIf { end == End.COUNT },
            until = until.takeIf { end == End.UNTIL },
        )
    }

    companion object {
        /** A new rule's defaults come from [date]: the due date, or today. */
        fun new(date: LocalDate): RepeatDraft {
            val nth = (date.day - 1) / 7 + 1
            return RepeatDraft(
                weekdays = setOf(date.dayOfWeek),
                monthDay = date.day,
                ordinal = if (nth <= 4) nth else -1,
                ordinalWeekday = date.dayOfWeek,
                until = date,
            )
        }

        /** The draft that shows [rule], with defaults from [date] for the rest. */
        fun of(rule: RepeatRule, from: RepeatFrom, date: LocalDate): RepeatDraft {
            val base = new(date).copy(
                unit = rule.frequency,
                interval = rule.interval,
                repeatFrom = from,
                end = if (rule.count != null) End.COUNT else if (rule.until != null) End.UNTIL else End.NEVER,
            ).let { it.copy(count = rule.count ?: it.count, until = rule.until ?: it.until) }
            val day = rule.byDay.singleOrNull()
            val monthDay = rule.byMonthDay.singleOrNull()
            val shown = when (rule.frequency) {
                Frequency.DAILY, Frequency.YEARLY -> base
                Frequency.WEEKLY -> base.copy(weekdays = rule.byDay.map { it.weekday }.toSet())
                Frequency.MONTHLY -> when {
                    rule.isPlain -> base.copy(monthly = Monthly.SAME_DAY)
                    rule.byDay.isEmpty() && monthDay == -1 -> base.copy(monthly = Monthly.LAST_DAY)
                    rule.byDay.isEmpty() && monthDay != null && monthDay > 0 -> base.copy(monthly = Monthly.DAY, monthDay = monthDay)
                    rule.byMonthDay.isEmpty() && day?.ordinal in ORDINALS ->
                        base.copy(monthly = Monthly.WEEKDAY, ordinal = day!!.ordinal!!, ordinalWeekday = day.weekday)
                    else -> base
                }
            }
            return shown.copy(isApproximate = shown.rule() != rule)
        }

        /** The weekdays of a month the builder offers: first to fifth, and last. */
        val ORDINALS = listOf(1, 2, 3, 4, 5, -1)
    }
}
