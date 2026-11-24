package com.backlog.parse

import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.TextSpan
import com.backlog.recur.Frequency
import com.backlog.recur.Recurrence
import com.backlog.recur.RepeatRule
import com.backlog.recur.WeekdayRule
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * One parse of [text]:
 * 1. The first line that isn't blank is the title line. Later lines starting
 *    with `- `, `* ` or `• ` are sub-tasks; any other later lines are notes.
 * 2. On the title line, the first unit starting with `//` begins the notes,
 *    which run to the end of the line.
 * 3. Before that, phrases are matched left to right, the longest at each
 *    position. When a kind appears more than once, the last one wins and the
 *    earlier ones stay title text.
 * 4. Dates are resolved once the time is known. With no date, a repeat
 *    gets its first occurrence and a time alone gets today or tomorrow.
 * 5. The repeat takes its implicit day from the date, and the reminder is
 *    anchored to it. An offset reminder with no date can't be, so it stays
 *    title text under a warning.
 */
internal class Parse(private val text: String, private val ctx: QuickAddContext) {
    private val literalRanges = ctx.literalRanges.filter { it.start < it.end }

    private fun isLiteral(start: Int, end: Int) = literalRanges.any { it.start < end && start < it.end }

    private class Match(val from: Int, val to: Int, val piece: Piece)

    @OptIn(ExperimentalTime::class)
    fun run(): ParseResult {
        val now = Instant.fromEpochMilliseconds(ctx.clock.nowMillis()).toLocalDateTime(ctx.timeZone)
        val env = Env(now.date, now.time, ctx.dateOrder, ctx.listNames)
        val tokens = ArrayList<QuickAddToken>()

        val lines = linesOf(text)
        val titleIndex = lines.indexOfFirst { !isBlank(it) }
        if (titleIndex < 0) {
            return ParseResult("", null, Priority.NONE, null, null, null, emptyList(), null, RepeatFrom.DUE, null, emptyList())
        }
        val titleLine = lines[titleIndex]

        val units = unitsOf(text, titleLine.start, titleLine.end, ::isLiteral)
        val notesAt = units.indexOfFirst { it.shape == UnitShape.WORD && !it.literal && it.raw.startsWith("//") }
        val phraseEnd = if (notesAt < 0) units.size else notesAt
        val notesParts = ArrayList<String>()
        if (notesAt >= 0) {
            val start = units[notesAt].start
            val end = trimEnd(start, titleLine.end)
            val notes = text.substring(start + 2, end).trim()
            tokens += QuickAddToken.Notes(TextSpan(start, end), notes)
            if (notes.isNotEmpty()) notesParts += notes
        }

        val matches = matchPhrases(units, phraseEnd, env)
        val winners = matches.groupBy { it.piece.kind }.mapValues { it.value.last() }.toMutableMap()

        val time = (winners[TokenKind.TIME]?.piece as TimePiece?)?.time
        val datePiece = winners[TokenKind.DATE]?.piece as DatePiece?
        val repeatPiece = winners[TokenKind.REPEAT]?.piece as RepeatPiece?
        val date = when {
            datePiece != null -> resolve(datePiece, time, env)
            repeatPiece != null -> firstOccurrence(repeatPiece, time, env)
            time != null -> dayFor(time, env)
            else -> null
        }
        val repeat = repeatPiece?.let { finalRule(it, date!!) }
        val reminderPiece = winners[TokenKind.REMINDER]?.piece as ReminderPiece?
        val reminder = when {
            reminderPiece == null -> null
            reminderPiece.minutes != null -> date?.let { QuickAddReminder.BeforeDue(reminderPiece.minutes) }
            else -> reminderPiece.time!!.let { QuickAddReminder.At(date ?: dayFor(it, env), it) }
        }
        if (reminderPiece != null && reminder == null) {
            val m = winners.remove(TokenKind.REMINDER)!!
            tokens += QuickAddToken.Warning(rangeOf(units, m), QuickAddWarning.REMINDER_NEEDS_DUE_DATE)
        }

        val taken = BooleanArray(units.size)
        for (m in winners.values) for (k in m.from until m.to) taken[k] = true
        val title = (0 until phraseEnd).filterNot { taken[it] }.joinToString(" ") { units[it].titleText }
        for (m in winners.values) {
            val range = rangeOf(units, m)
            tokens += when (val p = m.piece) {
                is ListPiece -> QuickAddToken.ListName(range, p.match)
                is PriorityPiece -> QuickAddToken.PriorityLevel(range, p.priority)
                is DatePiece -> QuickAddToken.DueDate(range, date!!)
                is TimePiece -> QuickAddToken.DueTime(range, p.time)
                is RepeatPiece -> QuickAddToken.Repeat(range, repeat!!, repeatFromOf(p))
                is ReminderPiece -> QuickAddToken.Reminder(range, reminder!!)
            }
        }

        val subtasks = ArrayList<String>()
        val noteLines = ArrayList<Pair<Line, Boolean>>()
        for (line in lines.drop(titleIndex + 1)) {
            val subtask = subtaskOf(line)
            if (subtask != null) {
                tokens += subtask
                subtasks += subtask.title
            } else {
                noteLines += line to isBlank(line)
            }
        }
        // Blank lines inside the notes are paragraph breaks; at either end they're dropped.
        val firstNote = noteLines.indexOfFirst { !it.second }
        if (firstNote >= 0) {
            val lastNote = noteLines.indexOfLast { !it.second }
            val block = noteLines.subList(firstNote, lastNote + 1).map { (line, blank) ->
                if (blank) return@map ""
                val start = trimStart(line.start, line.end)
                val end = trimEnd(start, line.end)
                tokens += QuickAddToken.Notes(TextSpan(start, end), text.substring(start, end))
                text.substring(line.start, end)
            }
            notesParts += block.joinToString("\n")
        }

        return ParseResult(
            title = title,
            list = (winners[TokenKind.LIST]?.piece as ListPiece?)?.match,
            priority = (winners[TokenKind.PRIORITY]?.piece as PriorityPiece?)?.priority ?: Priority.NONE,
            dueDate = date,
            dueTime = time,
            notes = notesParts.joinToString("\n").ifEmpty { null },
            subtasks = subtasks,
            repeat = repeat,
            repeatFrom = repeatPiece?.let(::repeatFromOf) ?: RepeatFrom.DUE,
            reminder = reminder,
            tokens = tokens.sortedBy { it.range.start },
        )
    }

    private fun matchPhrases(units: List<TextUnit>, end: Int, env: Env): List<Match> {
        val words = Words(units, end)
        val out = ArrayList<Match>()
        var i = 0
        while (i < end) {
            var best: Phrase? = null
            for (matcher in matchers) {
                val p = matcher(words, i, env) ?: continue
                if (best == null || p.length > best.length) best = p
            }
            if (best != null) {
                out += Match(i, i + best.length, best.piece)
                i += best.length
            } else {
                i++
            }
        }
        return out
    }

    /**
     * A bare weekday is its next occurrence; today's weekday is a week out
     * unless the text also gives a time still ahead today (spec rule).
     */
    private fun resolve(piece: DatePiece, time: LocalTime?, env: Env): LocalDate = when (piece) {
        is DatePiece.Fixed -> piece.date
        is DatePiece.Weekday -> {
            val today = env.today.dayOfWeek.isoDayNumber
            val target = piece.day.isoDayNumber
            val days = if (piece.nextWeek) {
                (8 - today) + (target - 1)
            } else {
                val ahead = (target - today + 7) % 7
                if (ahead == 0 && (time == null || time <= env.now)) 7 else ahead
            }
            env.today.plus(days, DateTimeUnit.DAY)
        }
    }

    private fun rangeOf(units: List<TextUnit>, m: Match) = TextSpan(units[m.from].start, units[m.to - 1].end)

    private fun repeatFromOf(p: RepeatPiece) = if (p.fromCompletion) RepeatFrom.COMPLETION else RepeatFrom.DUE

    /** A time with no date: today if it's still ahead, else tomorrow (spec rule). */
    private fun dayFor(time: LocalTime, env: Env): LocalDate =
        if (time > env.now) env.today else env.today.plus(1, DateTimeUnit.DAY)

    /**
     * A repeat with no date starts on its first occurrence, counting today
     * unless the text gives a time that has already passed today. A repeat
     * that names no days (`daily`, `weekly`, `every 3 days`) starts on that
     * day itself; one that does (`every mon wed`, `every month on 15`,
     * `every last fri`) on the first date from there that it picks.
     */
    private fun firstOccurrence(piece: RepeatPiece, time: LocalTime?, env: Env): LocalDate {
        val start = if (time != null && time <= env.now) env.today.plus(1, DateTimeUnit.DAY) else env.today
        if (piece.rule.isPlain) return start
        // The days alone decide: with INTERVAL=1, the first match after the day before is the first on or after start.
        val days = piece.rule.copy(interval = 1)
        return Recurrence.next(days, start.minus(1, DateTimeUnit.DAY), RepeatFrom.DUE) ?: start
    }

    /**
     * The rule as stored. `weekly` and `monthly` repeating from the due date
     * name the due date's weekday or day, so the repeat menu shows them as
     * its presets (1.6). Repeating from completion, they stay plain: there
     * the interval counts from the day it's done.
     */
    private fun finalRule(piece: RepeatPiece, date: LocalDate): RepeatRule {
        val rule = piece.rule
        if (!piece.implicitDay || piece.fromCompletion) return rule
        return when (rule.frequency) {
            Frequency.WEEKLY -> rule.copy(byDay = listOf(WeekdayRule(date.dayOfWeek, null)))
            Frequency.MONTHLY -> rule.copy(byMonthDay = listOf(date.day))
            else -> rule
        }
    }

    /** A line starting with `- `, `* ` or `• ` and some text, unless it was turned back into plain text. */
    private fun subtaskOf(line: Line): QuickAddToken.Subtask? {
        val marker = trimStart(line.start, line.end)
        if (marker + 1 >= line.end || text[marker] !in "-*•" || !text[marker + 1].isWhitespace()) return null
        val end = trimEnd(marker, line.end)
        if (isLiteral(marker, end)) return null
        var body = text.substring(marker + 1, end).trim()
        // A pasted markdown checklist item: `- [ ] book flights`.
        for (box in listOf("[ ] ", "[x] ", "[X] ")) {
            if (body.startsWith(box) && body.length > box.length) body = body.substring(box.length).trim()
        }
        if (body.isEmpty()) return null
        return QuickAddToken.Subtask(TextSpan(marker, end), body)
    }

    private fun isBlank(line: Line) = (line.start until line.end).all { text[it].isWhitespace() }

    private fun trimStart(from: Int, to: Int): Int {
        var i = from
        while (i < to && text[i].isWhitespace()) i++
        return i
    }

    private fun trimEnd(from: Int, to: Int): Int {
        var i = to
        while (i > from && text[i - 1].isWhitespace()) i--
        return i
    }
}
