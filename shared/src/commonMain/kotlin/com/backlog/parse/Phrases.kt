package com.backlog.parse

import com.backlog.model.Priority
import com.backlog.model.TaskField
import com.backlog.recur.Frequency
import com.backlog.recur.RepeatRule
import com.backlog.recur.WeekdayRule
import com.backlog.sync.TagIds
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus

/*
 * The phrase matchers. Each one looks at the units from a position and, if
 * they start a phrase it knows, returns how many units the phrase takes and
 * what it means. The parser takes the longest phrase at each position.
 * Numbers are bounded by the patterns (two digits, three for counts, four for
 * years), so nothing here can overflow or throw.
 */

/** What phrases are resolved against. */
internal class Env(
    val today: LocalDate,
    val now: LocalTime,
    val dateOrder: DateOrder,
    val listNames: List<String>,
    val contextNames: List<String>,
)

internal sealed interface Piece {
    val kind: TokenKind
}

internal class ListPiece(val match: ListMatch) : Piece {
    override val kind get() = TokenKind.LIST
}

internal class ContextPiece(val match: ContextMatch) : Piece {
    override val kind get() = TokenKind.CONTEXT
}

internal class FieldPiece(val field: TaskField) : Piece {
    override val kind get() = TokenKind.FIELD
}

internal class PriorityPiece(val priority: Priority) : Piece {
    override val kind get() = TokenKind.PRIORITY
}

/** A date phrase. A weekday is resolved last, because it depends on the time (spec rule). */
internal sealed interface DatePiece : Piece {
    override val kind get() = TokenKind.DATE

    class Fixed(val date: LocalDate) : DatePiece

    /** `fri`, or with [nextWeek] `next fri`: that day in the next Monday-to-Sunday week. */
    class Weekday(val day: DayOfWeek, val nextWeek: Boolean) : DatePiece
}

internal class TimePiece(val time: LocalTime) : Piece {
    override val kind get() = TokenKind.TIME
}

/**
 * A repeat phrase. [rule] holds the days the phrase named. When [implicitDay]
 * is set (`weekly`, `every 2 months`), it named none, and a rule repeating
 * from the due date takes the due date's weekday or day of the month once the
 * date is known.
 */
internal class RepeatPiece(val rule: RepeatRule, val implicitDay: Boolean, val fromCompletion: Boolean) : Piece {
    override val kind get() = TokenKind.REPEAT
}

/** `^30m` ([minutes]) or `^9am` ([time]); exactly one is set. */
internal class ReminderPiece(val minutes: Int?, val time: LocalTime?) : Piece {
    override val kind get() = TokenKind.REMINDER
}

/** The units a phrase can use: those before the notes, by match key. */
internal class Words(private val units: List<TextUnit>, private val end: Int) {
    fun key(i: Int): String? = if (i in 0 until end) units[i].key else null
    fun unit(i: Int): TextUnit = units[i]
}

/** A phrase found at a position: its length in units and its meaning. */
internal class Phrase(val length: Int, val piece: Piece)

internal typealias Matcher = (Words, Int, Env) -> Phrase?

internal val matchers: List<Matcher> =
    listOf(::listAt, ::contextAt, ::fieldAt, ::priorityAt, ::dateAt, ::timeAt, ::repeatAt, ::reminderAt)

// Lists and contexts

/**
 * The name after [sigil] in this unit: `+name`, or `+"Name with spaces"`
 * (any characters, trimmed). Null when the unit isn't one, or [plain]
 * refuses an unquoted name.
 */
private fun sigilName(w: Words, i: Int, sigil: Char, plain: (String) -> Boolean): String? {
    val unit = w.unit(i)
    if (unit.literal || unit.raw[0] != sigil) return null
    val name = when (unit.shape) {
        UnitShape.QUOTED_SIGIL -> unit.raw.substring(2, unit.raw.length - 1).trim()
        UnitShape.WORD -> unit.raw.substring(1).takeIf { it.isNotEmpty() && !isQuote(it[0]) && plain(it) } ?: return null
        UnitShape.QUOTED -> return null
    }
    return name.ifEmpty { null }
}

/** `+name` (D30). An unquoted name starts with a letter, so `+919876543210`, `+1` and `++` stay text. */
private fun listAt(w: Words, i: Int, env: Env): Phrase? =
    sigilName(w, i, '+') { it[0].isLetter() }?.let { Phrase(1, ListPiece(matchList(it, env.listNames))) }

/**
 * `@name` (D31): letters, digits, `_` and `-`, starting with a letter or a
 * digit, so `@home,` and `@!` stay text. Quote anything else: `@"Deep work"`.
 */
private fun contextAt(w: Words, i: Int, env: Env): Phrase? =
    sigilName(w, i, '@') { name -> name[0].isLetterOrDigit() && name.all { it.isLetterOrDigit() || it == '_' || it == '-' } }
        ?.let { Phrase(1, ContextPiece(matchContext(it, env.contextNames))) }

/** Exact, ignoring case: contexts never prefix-match, so `@work` can't attach "workout" (D31). */
internal fun matchContext(name: String, contexts: List<String>): ContextMatch {
    val key = TagIds.contextName(name)
    return contexts.firstOrNull { TagIds.contextName(it) == key }?.let { ContextMatch.Found(it) } ?: ContextMatch.New(name)
}

/** Exact (ignoring case) beats prefix; among prefixes the first in sidebar order wins. */
internal fun matchList(name: String, lists: List<String>): ListMatch {
    val wanted = name.lowercase()
    val hit = lists.firstOrNull { it.lowercase() == wanted } ?: lists.firstOrNull { it.lowercase().startsWith(wanted) }
    return if (hit != null) ListMatch.Found(hit) else ListMatch.Unknown(name)
}

// Fields

/**
 * `key:value` in one unit (D32). The key is a letter, then letters, digits,
 * `_` or `-`; the value is everything after the first colon, and can't be
 * empty or start with `//`. A one-letter key before `\` or `/` is a drive
 * letter, not a field. So `10:30`, `https://x`, `Re:`, `C:\tmp` and `D:/x`
 * stay text, and `time:10:30` is the key `time` with the value `10:30`.
 */
private fun fieldAt(w: Words, i: Int, env: Env): Phrase? {
    if (w.key(i) == null) return null
    val raw = w.unit(i).raw
    val colon = raw.indexOf(':')
    if (colon < 1 || colon == raw.length - 1) return null
    val key = raw.substring(0, colon)
    if (!key[0].isLetter() || !key.all { it.isLetterOrDigit() || it == '_' || it == '-' }) return null
    val value = raw.substring(colon + 1)
    if (value.startsWith("//") || (key.length == 1 && (value[0] == '\\' || value[0] == '/'))) return null
    return Phrase(1, FieldPiece(TaskField(key, value)))
}

// Priority

private val priorities = mapOf(
    "!" to Priority.LOW,
    "!!" to Priority.MEDIUM,
    "!!!" to Priority.HIGH,
    "!low" to Priority.LOW,
    "!med" to Priority.MEDIUM,
    "!medium" to Priority.MEDIUM,
    "!high" to Priority.HIGH,
)

private fun priorityAt(w: Words, i: Int, env: Env): Phrase? =
    priorities[w.key(i)]?.let { Phrase(1, PriorityPiece(it)) }

// Dates

private val weekdays = mapOf(
    "mon" to DayOfWeek.MONDAY, "monday" to DayOfWeek.MONDAY,
    "tue" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY, "tuesday" to DayOfWeek.TUESDAY,
    "wed" to DayOfWeek.WEDNESDAY, "weds" to DayOfWeek.WEDNESDAY, "wednesday" to DayOfWeek.WEDNESDAY,
    "thu" to DayOfWeek.THURSDAY, "thur" to DayOfWeek.THURSDAY, "thurs" to DayOfWeek.THURSDAY,
    "thursday" to DayOfWeek.THURSDAY,
    "fri" to DayOfWeek.FRIDAY, "friday" to DayOfWeek.FRIDAY,
    "sat" to DayOfWeek.SATURDAY, "saturday" to DayOfWeek.SATURDAY,
    "sun" to DayOfWeek.SUNDAY, "sunday" to DayOfWeek.SUNDAY,
)

private val months = mapOf(
    "jan" to 1, "january" to 1, "feb" to 2, "february" to 2, "mar" to 3, "march" to 3,
    "apr" to 4, "april" to 4, "may" to 5, "jun" to 6, "june" to 6, "jul" to 7, "july" to 7,
    "aug" to 8, "august" to 8, "sep" to 9, "sept" to 9, "september" to 9,
    "oct" to 10, "october" to 10, "nov" to 11, "november" to 11, "dec" to 12, "december" to 12,
)

private val spans = mapOf(
    "day" to DateTimeUnit.DAY, "days" to DateTimeUnit.DAY,
    "week" to DateTimeUnit.WEEK, "weeks" to DateTimeUnit.WEEK,
    "month" to DateTimeUnit.MONTH, "months" to DateTimeUnit.MONTH,
    "year" to DateTimeUnit.YEAR, "years" to DateTimeUnit.YEAR,
)

private val isoDate = Regex("""(\d{4})-(\d{2})-(\d{2})""")
private val numericDate = Regex("""(\d{1,2})/(\d{1,2})(?:/(\d{4}|\d{2}))?""")
private val dayOfMonth = Regex("""(\d{1,2})(?:st|nd|rd|th)?""")
private val count = Regex("""\d{1,3}""")
private val year = Regex("""\d{4}""")

/** Four-digit years outside this range stay title text ("May 5 1000 times"). */
private val years = 2000..2199

internal fun dateOrNull(year: Int, month: Int, day: Int): LocalDate? =
    if (month in 1..12 && day in 1..31) runCatching { LocalDate(year, month, day) }.getOrNull() else null

/** The first date on or after [today] with this month and day, looking up to 8 years ahead (29 Feb). */
private fun upcoming(month: Int, day: Int, today: LocalDate): LocalDate? {
    for (y in today.year..today.year + 8) {
        val d = dateOrNull(y, month, day) ?: continue
        if (d >= today) return d
    }
    return null
}

private fun dateAt(w: Words, i: Int, env: Env): Phrase? {
    if (w.key(i) == "on") dateCore(w, i + 1, env, relative = false)?.let { return Phrase(it.length + 1, it.piece) }
    return dateCore(w, i, env, relative = true)
}

/** [relative] allows the phrases that don't read well after `on`: `today`, `next fri`, `in 3 days`. */
private fun dateCore(w: Words, i: Int, env: Env, relative: Boolean): Phrase? {
    val a = w.key(i) ?: return null
    if (relative) {
        when (a) {
            "today", "tod" -> return Phrase(1, DatePiece.Fixed(env.today))
            "tomorrow", "tmr", "tmrw" -> return Phrase(1, DatePiece.Fixed(env.today.plus(1, DateTimeUnit.DAY)))
            "next" -> weekdays[w.key(i + 1)]?.let { return Phrase(2, DatePiece.Weekday(it, nextWeek = true)) }
            "in" -> {
                val n = countOf(w.key(i + 1))
                val unit = spans[w.key(i + 2)]
                if (n != null && unit != null) return Phrase(3, DatePiece.Fixed(env.today.plus(n, unit)))
            }
        }
    }
    weekdays[a]?.let { return Phrase(1, DatePiece.Weekday(it, nextWeek = false)) }
    isoDate.matchEntire(a)?.let { m ->
        val (y, mo, d) = m.destructured
        return dateOrNull(y.toInt(), mo.toInt(), d.toInt())?.let { Phrase(1, DatePiece.Fixed(it)) }
    }
    numericDate.matchEntire(a)?.let { m ->
        val (x, y, yr) = m.destructured
        val (day, month) = if (env.dateOrder == DateOrder.DAY_MONTH) x.toInt() to y.toInt() else y.toInt() to x.toInt()
        val date = when (yr.length) {
            0 -> upcoming(month, day, env.today)
            2 -> dateOrNull(2000 + yr.toInt(), month, day)
            else -> dateOrNull(yr.toInt(), month, day)
        }
        return date?.let { Phrase(1, DatePiece.Fixed(it)) }
    }
    // Month names count only next to a number, so "Lunch with May" stays a title.
    val monthFirst = months[a]?.let { m -> dayOf(w.key(i + 1))?.let { d -> m to d } }
    val dayFirst = dayOf(a)?.let { d -> months[w.key(i + 1)]?.let { m -> m to d } }
    val (month, day) = monthFirst ?: dayFirst ?: return null
    yearOf(w.key(i + 2))?.let { y -> dateOrNull(y, month, day)?.let { return Phrase(3, DatePiece.Fixed(it)) } }
    return upcoming(month, day, env.today)?.let { Phrase(2, DatePiece.Fixed(it)) }
}

private fun countOf(key: String?): Int? = when {
    key == null -> null
    key == "a" || key == "an" -> 1
    count.matches(key) -> key.toInt().takeIf { it > 0 }
    else -> null
}

private fun dayOf(key: String?): Int? =
    key?.let { dayOfMonth.matchEntire(it) }?.groupValues?.get(1)?.toInt()?.takeIf { it in 1..31 }

private fun yearOf(key: String?): Int? = key?.takeIf { year.matches(it) }?.toInt()?.takeIf { it in years }

// Times

private val twelveHour = Regex("""(\d{1,2})(?:[:.](\d{2}))?(am|pm|a\.m\.|p\.m\.)""")
private val clock = Regex("""(\d{1,2})(?:[:.](\d{2}))?""")
private val twentyFourHour = Regex("""(\d{1,2}):(\d{2})""")

private val namedTimes = mapOf(
    "noon" to LocalTime(12, 0),
    "midday" to LocalTime(12, 0),
    "morning" to LocalTime(9, 0),
    "evening" to LocalTime(18, 0),
)

private fun meridiem(key: String?): Boolean? = when (key) {
    "am", "a.m." -> false
    "pm", "p.m." -> true
    else -> null
}

private fun twelve(hour: String, minute: String, pm: Boolean): LocalTime? {
    val h = hour.toInt()
    val m = if (minute.isEmpty()) 0 else minute.toInt()
    if (h !in 1..12 || m !in 0..59) return null
    return LocalTime(h % 12 + if (pm) 12 else 0, m)
}

private fun twentyFour(hour: String, minute: String): LocalTime? {
    val h = hour.toInt()
    val m = if (minute.isEmpty()) 0 else minute.toInt()
    return if (h in 0..23 && m in 0..59) LocalTime(h, m) else null
}

private fun timeAt(w: Words, i: Int, env: Env): Phrase? {
    if (w.key(i) == "at") {
        // After `at`, a bare hour or 17.30 is a 24-hour time: `at 9` is 09:00.
        return clockAt(w.key(i + 1) ?: return null, w.key(i + 2))?.let { (n, t) -> Phrase(n + 1, TimePiece(t)) }
    }
    return timeCore(w.key(i) ?: return null, w.key(i + 1))?.let { (n, t) -> Phrase(n, TimePiece(t)) }
}

/** [timeCore], or else a bare hour or `17.30` read as a 24-hour time, as after `at` and `^`. */
private fun clockAt(a: String, b: String?): Pair<Int, LocalTime>? {
    timeCore(a, b)?.let { return it }
    val m = clock.matchEntire(a) ?: return null
    return twentyFour(m.groupValues[1], m.groupValues[2])?.let { 1 to it }
}

/** A time starting with the key [a], [b] being the next key: how many units it takes, and the time. */
private fun timeCore(a: String, b: String?): Pair<Int, LocalTime>? {
    twelveHour.matchEntire(a)?.let { m ->
        val (h, min, mer) = m.destructured
        return twelve(h, min, meridiem(mer) ?: return null)?.let { 1 to it }
    }
    val pm = meridiem(b)
    if (pm != null) {
        clock.matchEntire(a)?.let { m ->
            twelve(m.groupValues[1], m.groupValues[2], pm)?.let { return 2 to it }
        }
    }
    twentyFourHour.matchEntire(a)?.let { m ->
        return twentyFour(m.groupValues[1], m.groupValues[2])?.let { 1 to it }
    }
    return namedTimes[a]?.let { 1 to it }
}

// Repeats

private val repeatWeekdays = weekdays + mapOf(
    "mondays" to DayOfWeek.MONDAY, "tuesdays" to DayOfWeek.TUESDAY, "wednesdays" to DayOfWeek.WEDNESDAY,
    "thursdays" to DayOfWeek.THURSDAY, "fridays" to DayOfWeek.FRIDAY, "saturdays" to DayOfWeek.SATURDAY,
    "sundays" to DayOfWeek.SUNDAY,
)

private val WORK_DAYS = listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
private val WEEKEND = listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

private val frequencyUnits = mapOf(
    "day" to Frequency.DAILY, "days" to Frequency.DAILY,
    "week" to Frequency.WEEKLY, "weeks" to Frequency.WEEKLY,
    "month" to Frequency.MONTHLY, "months" to Frequency.MONTHLY,
    "year" to Frequency.YEARLY, "years" to Frequency.YEARLY,
)

private val adverbs = mapOf(
    "daily" to Frequency.DAILY, "everyday" to Frequency.DAILY,
    "weekly" to Frequency.WEEKLY,
    "monthly" to Frequency.MONTHLY,
    "yearly" to Frequency.YEARLY, "annually" to Frequency.YEARLY,
)

private val ordinals = mapOf(
    "first" to 1, "1st" to 1, "second" to 2, "2nd" to 2, "third" to 3, "3rd" to 3,
    "fourth" to 4, "4th" to 4, "fifth" to 5, "5th" to 5, "last" to -1,
)

/** A repeat's days, and how many units they took. */
private class Days(val length: Int, val byDay: List<WeekdayRule> = emptyList(), val byMonthDay: List<Int> = emptyList())

/**
 * Repeat phrases, optionally followed by `after done`:
 * - `daily`, `weekly`, `monthly`, `yearly` (and `everyday`, `annually`);
 * - `every day|week|month|year`, `every other week`, `every 3 days`;
 * - `every weekday`, `every weekend`, `every mon wed`, `every mon, wed and fri`;
 * - `every last fri`, `every 2nd tue` (monthly);
 * - after a weekly frequency, `on` and weekdays: `every 2 weeks on mon`;
 * - after a monthly one, `on` and a day: `every month on 15`, `on the 15th`,
 *   `on last day`, `on the last fri`.
 */
private fun repeatAt(w: Words, i: Int, env: Env): Phrase? {
    val (length, piece) = repeatHead(w, i) ?: return null
    val done = w.key(i + length) == "after" && w.key(i + length + 1) == "done"
    if (!done) return Phrase(length, piece)
    return Phrase(length + 2, RepeatPiece(piece.rule, piece.implicitDay, fromCompletion = true))
}

private fun repeatHead(w: Words, i: Int): Pair<Int, RepeatPiece>? {
    val a = w.key(i) ?: return null
    adverbs[a]?.let { return withDays(w, i + 1, 1, it, 1) }
    if (a != "every") return null
    val b = w.key(i + 1) ?: return null
    frequencyUnits[b]?.let { return withDays(w, i + 2, 2, it, 1) }
    if (b == "other") frequencyUnits[w.key(i + 2)]?.let { return withDays(w, i + 3, 3, it, 2) }
    countOf(b)?.takeIf { b != "a" && b != "an" }?.let { n ->
        val f = frequencyUnits[w.key(i + 2)] ?: return null
        return withDays(w, i + 3, 3, f, n)
    }
    when (b) {
        "weekday", "weekdays" -> return 2 to explicit(Frequency.WEEKLY, 1, WORK_DAYS.map { WeekdayRule(it, null) })
        "weekend", "weekends" -> return 2 to explicit(Frequency.WEEKLY, 1, WEEKEND.map { WeekdayRule(it, null) })
    }
    weekdayList(w, i + 1)?.let { return it.length + 1 to explicit(Frequency.WEEKLY, 1, it.byDay) }
    nthWeekday(w, i + 1)?.let { return it.length + 1 to explicit(Frequency.MONTHLY, 1, it.byDay) }
    return null
}

/** [frequency] every [interval], then an optional `on …` naming its days, starting at [at]. */
private fun withDays(w: Words, at: Int, length: Int, frequency: Frequency, interval: Int): Pair<Int, RepeatPiece>? {
    val days = if (w.key(at) == "on") {
        when (frequency) {
            Frequency.WEEKLY -> weekdayList(w, at + 1)
            Frequency.MONTHLY -> monthDays(w, at + 1)
            else -> null
        }
    } else {
        null
    }
    if (days == null) return length to piece(frequency, interval, emptyList(), emptyList(), implicit = frequency != Frequency.DAILY && frequency != Frequency.YEARLY)
    return length + 1 + days.length to piece(frequency, interval, days.byDay, days.byMonthDay, implicit = false)
}

/**
 * `mon wed`, `mon, wed and fri`, `mondays`: one or more weekdays. A comma
 * may end any weekday but the last, and `and` or `&` may come before the
 * last.
 */
private fun weekdayList(w: Words, at: Int): Days? {
    val days = ArrayList<DayOfWeek>()
    var kept = 0
    var end = at
    var i = at
    while (true) {
        val key = w.key(i) ?: break
        days += repeatWeekdays[key.removeSuffix(",")] ?: break
        i++
        if (key.endsWith(",")) continue
        kept = days.size
        end = i
        if ((w.key(i) == "and" || w.key(i) == "&") && repeatWeekdays[w.key(i + 1)?.removeSuffix(",")] != null) i++
    }
    if (kept == 0) return null
    return Days(end - at, days.take(kept).map { WeekdayRule(it, null) })
}

/** `last fri`, `2nd tue`, `the first mon`. */
private fun nthWeekday(w: Words, at: Int): Days? {
    val skip = if (w.key(at) == "the") 1 else 0
    val n = ordinals[w.key(at + skip)] ?: return null
    val day = repeatWeekdays[w.key(at + skip + 1)] ?: return null
    return Days(skip + 2, listOf(WeekdayRule(day, n)))
}

/** `15`, `15th`, `the 15th`, `last day`, `the last day`, or [nthWeekday]. */
private fun monthDays(w: Words, at: Int): Days? {
    nthWeekday(w, at)?.let { return it }
    val skip = if (w.key(at) == "the") 1 else 0
    val key = w.key(at + skip) ?: return null
    if (key == "last" && w.key(at + skip + 1) == "day") return Days(skip + 2, byMonthDay = listOf(-1))
    val day = dayOf(key) ?: return null
    return Days(skip + 1, byMonthDay = listOf(day))
}

private fun explicit(frequency: Frequency, interval: Int, byDay: List<WeekdayRule>): RepeatPiece =
    piece(frequency, interval, byDay, emptyList(), implicit = false)

private fun piece(frequency: Frequency, interval: Int, byDay: List<WeekdayRule>, byMonthDay: List<Int>, implicit: Boolean) =
    RepeatPiece(RepeatRule(frequency, interval, byDay, byMonthDay, null, null), implicit, fromCompletion = false)

// Reminders

private val offsetPart = Regex("""(\d{1,3})([a-z]+)""")

private val offsetUnits = mapOf(
    "d" to 1440, "day" to 1440, "days" to 1440,
    "h" to 60, "hr" to 60, "hrs" to 60, "hour" to 60, "hours" to 60,
    "m" to 1, "min" to 1, "mins" to 1, "minute" to 1, "minutes" to 1,
)

/** `^30m`, `^1h30m`, `^2 days`, or `^` with a time: `^9am`, `^9 am`, `^17:30`, `^9` (09:00), `^noon`. */
private fun reminderAt(w: Words, i: Int, env: Env): Phrase? {
    val a = w.key(i) ?: return null
    if (a.length < 2 || a[0] != '^') return null
    val rest = a.substring(1)
    offsetOf(rest)?.let { return Phrase(1, ReminderPiece(it, null)) }
    val next = w.key(i + 1)
    if (next != null && count.matches(rest)) {
        offsetUnits[next]?.let { return Phrase(2, ReminderPiece(rest.toInt() * it, null)) }
    }
    return clockAt(rest, next)?.let { (n, t) -> Phrase(n, ReminderPiece(null, t)) }
}

/** Minutes for `30m`, `1h`, `1h30m`, `2d`: units from days down to minutes, each at most once. */
private fun offsetOf(text: String): Int? {
    var minutes = 0
    var pos = 0
    var lastScale = Int.MAX_VALUE
    for (m in offsetPart.findAll(text)) {
        if (m.range.first != pos) return null
        val scale = offsetUnits[m.groupValues[2]] ?: return null
        if (scale >= lastScale) return null
        lastScale = scale
        minutes += m.groupValues[1].toInt() * scale
        pos = m.range.last + 1
    }
    return if (pos == text.length && pos > 0) minutes else null
}
