package com.backlog.parse

import com.backlog.model.Priority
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
)

internal sealed interface Piece {
    val kind: TokenKind
}

internal class ListPiece(val match: ListMatch) : Piece {
    override val kind get() = TokenKind.LIST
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

/** The units a phrase can use: those before the notes, by match key. */
internal class Words(private val units: List<TextUnit>, private val end: Int) {
    fun key(i: Int): String? = if (i in 0 until end) units[i].key else null
    fun unit(i: Int): TextUnit = units[i]
}

/** A phrase found at a position: its length in units and its meaning. */
internal class Phrase(val length: Int, val piece: Piece)

internal typealias Matcher = (Words, Int, Env) -> Phrase?

internal val matchers: List<Matcher> = listOf(::listAt, ::priorityAt, ::dateAt, ::timeAt)

// Lists

private fun listAt(w: Words, i: Int, env: Env): Phrase? {
    val unit = w.unit(i)
    if (unit.literal) return null
    val name = when (unit.shape) {
        UnitShape.QUOTED_LIST -> unit.raw.substring(2, unit.raw.length - 1).trim()
        UnitShape.WORD -> if (unit.raw.length > 1 && unit.raw[0] == '@' && !isQuote(unit.raw[1])) unit.raw.substring(1) else return null
        UnitShape.QUOTED -> return null
    }
    if (name.isEmpty()) return null
    return Phrase(1, ListPiece(matchList(name, env.listNames)))
}

/** Exact (ignoring case) beats prefix; among prefixes the first in sidebar order wins. */
internal fun matchList(name: String, lists: List<String>): ListMatch {
    val wanted = name.lowercase()
    val hit = lists.firstOrNull { it.lowercase() == wanted } ?: lists.firstOrNull { it.lowercase().startsWith(wanted) }
    return if (hit != null) ListMatch.Found(hit) else ListMatch.Unknown(name)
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
        timeCore(w, i + 1)?.let { return Phrase(it.length + 1, it.piece) }
        // After `at`, a bare hour or 17.30 is a 24-hour time: `at 9` is 09:00.
        clock.matchEntire(w.key(i + 1) ?: return null)?.let { m ->
            return twentyFour(m.groupValues[1], m.groupValues[2])?.let { Phrase(2, TimePiece(it)) }
        }
        return null
    }
    return timeCore(w, i)
}

private fun timeCore(w: Words, i: Int): Phrase? {
    val a = w.key(i) ?: return null
    twelveHour.matchEntire(a)?.let { m ->
        val (h, min, mer) = m.destructured
        return twelve(h, min, meridiem(mer) ?: return null)?.let { Phrase(1, TimePiece(it)) }
    }
    val pm = meridiem(w.key(i + 1))
    if (pm != null) {
        clock.matchEntire(a)?.let { m ->
            twelve(m.groupValues[1], m.groupValues[2], pm)?.let { return Phrase(2, TimePiece(it)) }
        }
    }
    twentyFourHour.matchEntire(a)?.let { m ->
        return twentyFour(m.groupValues[1], m.groupValues[2])?.let { Phrase(1, TimePiece(it)) }
    }
    return namedTimes[a]?.let { Phrase(1, TimePiece(it)) }
}
