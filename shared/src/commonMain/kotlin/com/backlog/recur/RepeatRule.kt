package com.backlog.recur

import com.backlog.model.RepeatFrom
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** How often a rule repeats: RRULE's `FREQ`. */
enum class Frequency(internal val token: String) {
    DAILY("DAILY"),
    WEEKLY("WEEKLY"),
    MONTHLY("MONTHLY"),
    YEARLY("YEARLY"),
}

/**
 * One `BYDAY` entry: a weekday, optionally with an ordinal. `2MO` is the
 * second Monday of the month and `-1FR` the last Friday. Ordinals (1..5 and
 * -5..-1) only go with [Frequency.MONTHLY].
 */
data class WeekdayRule(val weekday: DayOfWeek, val ordinal: Int?) {
    override fun toString(): String = (ordinal?.toString() ?: "") + weekday.token
}

/** Thrown for RRULE text outside the supported subset, or a rule that can't hold. */
class RepeatRuleException(message: String) : IllegalArgumentException(message)

/**
 * A repeat rule in BackLog's RRULE subset (spec, Features › Recurring tasks;
 * D22, D23): `FREQ`, `INTERVAL`, `BYDAY` with ordinals, `BYMONTHDAY`
 * including negative days (`-1` is the last day), and `COUNT` or `UNTIL`.
 *
 * The task's due date plays the part of `DTSTART`. A rule's lists are kept
 * in a canonical order, so equal rules always serialize to the same text,
 * which is what `task.rrule` stores.
 *
 * Combinations RFC 5545 doesn't define, or that need parts outside the subset
 * (`BYMONTH`), are rejected:
 * - `BYDAY` ordinals only with `MONTHLY`.
 * - `BYMONTHDAY` only with `DAILY` or `MONTHLY`.
 * - Neither `BYDAY` nor `BYMONTHDAY` with `YEARLY`, which repeats on the
 *   due date's month and day.
 * - `COUNT` and `UNTIL` together.
 *
 * `UNTIL` is a date and the boundary is inclusive. A `DATE-TIME` value parses
 * to its date, because instances repeat by day; it serializes back as a
 * `DATE`.
 *
 * @throws RepeatRuleException for a rule that breaks any of the above.
 */
class RepeatRule(
    val frequency: Frequency,
    /** At least 1. */
    val interval: Int,
    byDay: List<WeekdayRule>,
    byMonthDay: List<Int>,
    /** Instances left, this one included (D22): 1 means this is the last. */
    val count: Int?,
    /** The last date an instance may fall on. */
    val until: LocalDate?,
) {
    /** Sorted Monday first, then by ordinal, without duplicates. */
    val byDay: List<WeekdayRule> = byDay.distinct().sortedWith(compareBy({ it.weekday.ordinal }, { ordinalOrder(it.ordinal) }))

    /** Sorted 1..31, then -31..-1, without duplicates. */
    val byMonthDay: List<Int> = byMonthDay.distinct().sortedWith(compareBy({ it < 0 }, { it }))

    init {
        fail(interval >= 1) { "INTERVAL must be 1 or more, not $interval" }
        fail(count == null || count >= 1) { "COUNT must be 1 or more, not $count" }
        fail(count == null || until == null) { "a rule can't have both COUNT and UNTIL" }
        for (d in this.byDay) {
            val n = d.ordinal ?: continue
            fail(n != 0 && n in -5..5) { "BYDAY ordinal must be 1..5 or -5..-1, not $n" }
            fail(frequency == Frequency.MONTHLY) { "BYDAY=$d needs FREQ=MONTHLY; ordinals only work within a month" }
        }
        for (d in this.byMonthDay) fail(d != 0 && d in -31..31) { "BYMONTHDAY must be 1..31 or -31..-1, not $d" }
        if (this.byMonthDay.isNotEmpty()) {
            fail(frequency == Frequency.DAILY || frequency == Frequency.MONTHLY) { "BYMONTHDAY needs FREQ=MONTHLY or DAILY" }
        }
        if (frequency == Frequency.YEARLY) {
            fail(this.byDay.isEmpty()) { "BYDAY with FREQ=YEARLY needs BYMONTH, which isn't supported" }
        }
    }

    /** True when the rule has no `BYDAY` or `BYMONTHDAY`, so it repeats on the start date's own day. */
    val isPlain: Boolean get() = byDay.isEmpty() && byMonthDay.isEmpty()

    /** The rule a next instance stores: `COUNT` lowered by one (D22). Null when this is the last instance. */
    internal fun successor(): RepeatRule? = when (count) {
        null -> this
        1 -> null
        else -> copy(count = count - 1)
    }

    internal fun copy(
        frequency: Frequency = this.frequency,
        interval: Int = this.interval,
        byDay: List<WeekdayRule> = this.byDay,
        byMonthDay: List<Int> = this.byMonthDay,
        count: Int? = this.count,
        until: LocalDate? = this.until,
    ) = RepeatRule(frequency, interval, byDay, byMonthDay, count, until)

    /** The canonical RRULE text, without the `RRULE:` prefix, e.g. `FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE`. */
    fun toRRule(): String = buildList {
        add("FREQ=${frequency.token}")
        if (interval != 1) add("INTERVAL=$interval")
        if (byDay.isNotEmpty()) add("BYDAY=" + byDay.joinToString(","))
        if (byMonthDay.isNotEmpty()) add("BYMONTHDAY=" + byMonthDay.joinToString(","))
        if (count != null) add("COUNT=$count")
        if (until != null) add("UNTIL=" + until.toString().replace("-", ""))
    }.joinToString(";")

    /**
     * The first date on or after [start] that the rule picks: [start] itself
     * for a plain rule, else the first date its `BYDAY` or `BYMONTHDAY` names.
     * `INTERVAL`, `COUNT` and `UNTIL` don't matter here, because [start]
     * becomes the first instance's date. Quick-add and the repeat menus use it
     * to date a repeating task that has no due date, so both date it alike.
     */
    fun firstDateFrom(start: LocalDate): LocalDate {
        if (isPlain) return start
        // The days alone decide: with INTERVAL=1, the first match after the day before is the first on or after start.
        val days = copy(interval = 1, count = null, until = null)
        return Recurrence.next(days, start.minus(1, DateTimeUnit.DAY), RepeatFrom.DUE) ?: start
    }

    /** A readable summary for the UIs, such as "Every 2 weeks on Mon, Wed". */
    fun describe(): String = Descriptions.describe(this)

    override fun equals(other: Any?): Boolean = other is RepeatRule && other.toRRule() == toRRule()

    override fun hashCode(): Int = toRRule().hashCode()

    override fun toString(): String = toRRule()

    companion object {
        /**
         * Parses RRULE text, with or without the `RRULE:` prefix. Names and
         * values are case-insensitive, and empty parts (`;;`) are ignored.
         *
         * @throws RepeatRuleException for anything outside the subset, naming
         *   the part at fault.
         */
        @Throws(RepeatRuleException::class)
        fun parse(text: String): RepeatRule = RRuleParser.parse(text)

        /** [parse], or null when the text isn't a supported rule. */
        fun parseOrNull(text: String): RepeatRule? = try {
            parse(text)
        } catch (_: RepeatRuleException) {
            null
        }

        /** A rule with only a frequency and an interval, such as "every 3 days". */
        fun every(frequency: Frequency, interval: Int): RepeatRule = RepeatRule(frequency, interval, emptyList(), emptyList(), null, null)
    }
}

/** Positive ordinals first, so `1MO` < `2MO` < `-1MO`; a bare weekday sorts before both. */
private fun ordinalOrder(n: Int?): Int = when {
    n == null -> 0
    n > 0 -> n
    else -> 100 - n
}

private inline fun fail(ok: Boolean, message: () -> String) {
    if (!ok) throw RepeatRuleException(message())
}

internal val DayOfWeek.token: String
    get() = when (this) {
        DayOfWeek.MONDAY -> "MO"
        DayOfWeek.TUESDAY -> "TU"
        DayOfWeek.WEDNESDAY -> "WE"
        DayOfWeek.THURSDAY -> "TH"
        DayOfWeek.FRIDAY -> "FR"
        DayOfWeek.SATURDAY -> "SA"
        DayOfWeek.SUNDAY -> "SU"
    }

internal object RRuleParser {
    private val KNOWN = setOf("FREQ", "INTERVAL", "BYDAY", "BYMONTHDAY", "COUNT", "UNTIL")
    private val BYDAY = Regex("""([+-]?\d{1,2})?([A-Z]{2})""")
    private val UNTIL = Regex("""(\d{4})(\d{2})(\d{2})(T\d{6}Z?)?""")

    fun parse(text: String): RepeatRule {
        val body = text.trim().let { if (it.startsWith("RRULE:", ignoreCase = true)) it.substring(6) else it }
        val parts = LinkedHashMap<String, String>()
        for (part in body.split(';')) {
            if (part.isBlank()) continue
            val eq = part.indexOf('=')
            fail(eq > 0) { "'$part' isn't NAME=VALUE" }
            val name = part.substring(0, eq).trim().uppercase()
            val value = part.substring(eq + 1).trim().uppercase()
            fail(name in KNOWN) { "$name isn't supported; BackLog supports ${KNOWN.joinToString(", ")}" }
            fail(name !in parts) { "$name appears twice" }
            fail(value.isNotEmpty()) { "$name has no value" }
            parts[name] = value
        }
        val freqText = parts["FREQ"] ?: throw RepeatRuleException("a rule needs FREQ")
        val freq = Frequency.entries.firstOrNull { it.token == freqText }
            ?: throw RepeatRuleException("FREQ=$freqText isn't supported; use DAILY, WEEKLY, MONTHLY or YEARLY")
        return RepeatRule(
            frequency = freq,
            interval = parts["INTERVAL"]?.let { number("INTERVAL", it) } ?: 1,
            byDay = parts["BYDAY"]?.split(',')?.map(::weekday) ?: emptyList(),
            byMonthDay = parts["BYMONTHDAY"]?.split(',')?.map { number("BYMONTHDAY", it.trim()) } ?: emptyList(),
            count = parts["COUNT"]?.let { number("COUNT", it) },
            until = parts["UNTIL"]?.let(::untilDate),
        )
    }

    private fun number(name: String, value: String): Int {
        fail(value.matches(Regex("""[+-]?\d{1,9}"""))) { "$name=$value isn't a number" }
        return value.toInt()
    }

    private fun weekday(text: String): WeekdayRule {
        val m = BYDAY.matchEntire(text.trim()) ?: throw RepeatRuleException("BYDAY=$text isn't a weekday like MO or 2MO")
        val day = DayOfWeek.entries.firstOrNull { it.token == m.groupValues[2] }
            ?: throw RepeatRuleException("BYDAY=$text: ${m.groupValues[2]} isn't a weekday")
        return WeekdayRule(day, m.groupValues[1].takeIf { it.isNotEmpty() }?.toInt())
    }

    private fun untilDate(text: String): LocalDate {
        val m = UNTIL.matchEntire(text) ?: throw RepeatRuleException("UNTIL=$text isn't a date like 20261231")
        val (y, mo, d) = m.destructured
        return try {
            LocalDate(y.toInt(), mo.toInt(), d.toInt())
        } catch (_: IllegalArgumentException) {
            throw RepeatRuleException("UNTIL=$text isn't a real date")
        }
    }
}
