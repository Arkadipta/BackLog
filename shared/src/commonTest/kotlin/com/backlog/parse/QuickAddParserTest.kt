package com.backlog.parse

import com.backlog.model.Priority
import com.backlog.model.Priority.HIGH
import com.backlog.model.Priority.LOW
import com.backlog.model.Priority.MEDIUM
import com.backlog.model.Priority.NONE
import com.backlog.model.RepeatFrom
import com.backlog.model.TextSpan
import com.backlog.parse.DateOrder.DAY_MONTH
import com.backlog.parse.DateOrder.MONTH_DAY
import com.backlog.parse.TokenKind.DATE
import com.backlog.parse.TokenKind.LIST
import com.backlog.parse.TokenKind.NOTES
import com.backlog.parse.TokenKind.PRIORITY
import com.backlog.parse.TokenKind.SUBTASK
import com.backlog.parse.TokenKind.TIME
import com.backlog.time.TestClock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/** The lists `+name` can match, in sidebar order. */
internal val LISTS = listOf("Inbox", "Work", "Finance", "Personal", "Home admin", "Health", "Shopping")

/** The contexts `@name` can match. */
internal val CONTEXTS = listOf("errands", "Deep work", "Phone", "workout")

/** Wednesday 25 November 2026, 10:30 in Kolkata, unless a case says otherwise. */
internal const val NOW = "2026-11-25T10:30"
internal val ZONE = TimeZone.of("Asia/Kolkata")

@OptIn(ExperimentalTime::class)
internal fun context(
    now: String = NOW,
    zone: TimeZone = ZONE,
    order: DateOrder = DAY_MONTH,
    lists: List<String> = LISTS,
    contexts: List<String> = CONTEXTS,
    literal: List<TextSpan> = emptyList(),
) = QuickAddContext(
    clock = TestClock(LocalDateTime.parse(now).toInstant(zone).toEpochMilliseconds()),
    timeZone = zone,
    dateOrder = order,
    listNames = lists,
    contextNames = contexts,
    literalRanges = literal,
)

/**
 * One row of the table. Every field is checked, so a field a row doesn't
 * mention must come out empty: a stray token fails the row.
 */
internal class Case(
    val input: String,
    val title: String,
    val list: ListMatch? = null,
    val priority: Priority = NONE,
    /** `YYYY-MM-DD`. */
    val date: String? = null,
    /** `HH:mm`. */
    val time: String? = null,
    val notes: String? = null,
    val subtasks: List<String> = emptyList(),
    /** The rule's RRULE text. */
    val repeat: String? = null,
    val from: RepeatFrom = RepeatFrom.DUE,
    val reminder: QuickAddReminder? = null,
    val contexts: List<ContextMatch> = emptyList(),
    /** `key=value` pairs. */
    val fields: List<String> = emptyList(),
    val order: DateOrder = DAY_MONTH,
    val now: String = NOW,
    val lists: List<String> = LISTS,
    val contextNames: List<String> = CONTEXTS,
    /** Substrings of [input] to pass as literal ranges (the first occurrence of each). */
    val literal: List<String> = emptyList(),
    /** When given, the kinds of the tokens, in text order. */
    val kinds: List<TokenKind>? = null,
) {
    fun run(): String? {
        val ranges = literal.map {
            val at = input.indexOf(it)
            check(at >= 0) { "literal '$it' not in '$input'" }
            TextSpan(at, at + it.length)
        }
        val r = QuickAddParser.parse(input, context(now = now, order = order, lists = lists, contexts = contextNames, literal = ranges))
        val want = listOf(
            "title" to title,
            "list" to list,
            "priority" to priority,
            "date" to date?.let(LocalDate::parse),
            "time" to time?.let(LocalTime::parse),
            "notes" to notes,
            "subtasks" to subtasks,
            "repeat" to repeat,
            "from" to from,
            "reminder" to reminder,
            "contexts" to contexts,
            "fields" to fields,
        )
        val got = listOf(
            r.title, r.list, r.priority, r.dueDate, r.dueTime, r.notes, r.subtasks, r.repeat?.toRRule(), r.repeatFrom, r.reminder,
            r.contexts, r.fields.map { "${it.key}=${it.value}" },
        )
        val wrong = want.zip(got).filter { (w, g) -> w.second != g }.map { (w, g) -> "${w.first}: want ${w.second}, got $g" }
        val kindsWrong = kinds?.takeIf { it != r.tokens.map { t -> t.kind } }?.let { listOf("kinds: want $it, got ${r.tokens.map { t -> t.kind }}") }
        val all = wrong + kindsWrong.orEmpty()
        return if (all.isEmpty()) null else "${input.replace("\n", "⏎")}  →  ${all.joinToString("; ")}"
    }
}

private fun found(name: String) = ListMatch.Found(name)
private fun unknown(name: String) = ListMatch.Unknown(name)

/** Today is Wed 25 Nov 2026; tomorrow Thu 26; Fri 27; next week starts Mon 30 Nov. */
internal val PART_A_CASES = listOf(
    // The spec's examples that this part covers.
    Case("Call bank tomorrow 5pm !high +finance", "Call bank", found("Finance"), HIGH, "2026-11-26", "17:00",
        kinds = listOf(DATE, TIME, PRIORITY, LIST)),
    Case("Read Network Momentum paper fri // focus on the graph construction", "Read Network Momentum paper",
        date = "2026-11-27", notes = "focus on the graph construction", kinds = listOf(DATE, NOTES)),
    Case("Plan Goa trip +personal\n- book flights\n- book hotel", "Plan Goa trip", found("Personal"),
        subtasks = listOf("book flights", "book hotel"), kinds = listOf(LIST, SUBTASK, SUBTASK)),
    Case("Book flights // check Revolut fx first", "Book flights", notes = "check Revolut fx first"),

    // Lists
    Case("Email Sam +work", "Email Sam", found("Work")),
    Case("Email Sam +WORK", "Email Sam", found("Work")),
    Case("Email Sam +wo", "Email Sam", found("Work")),
    Case("Fix tap +h", "Fix tap", found("Home admin")),
    Case("Fix tap +hea", "Fix tap", found("Health")),
    Case("Fix tap +\"Home admin\"", "Fix tap", found("Home admin")),
    Case("Fix tap +“home ad”", "Fix tap", found("Home admin")),
    Case("Fix tap +\"Garden shed\"", "Fix tap", unknown("Garden shed")),
    Case("Buy gift +birthday", "Buy gift", unknown("birthday")),
    Case("Email Sam +work", "Email Sam", unknown("work"), lists = emptyList()),
    Case("+work Email Sam", "Email Sam", found("Work")),
    Case("Email Sam +work +finance", "Email Sam +work", found("Finance")),
    Case("+inbox stuff", "stuff", found("Inbox")),
    Case("Email bob@example.com", "Email bob@example.com"),
    Case("Meet + cafe", "Meet + cafe"),
    Case("Meet +", "Meet +"),
    Case("Fix tap +\"Home admin", "Fix tap +\"Home admin"),
    Case("Fix tap \\+home", "Fix tap +home"),
    Case("Fix tap +\"\"", "Fix tap +\"\""),

    // Priority
    Case("Pay rent !", "Pay rent", priority = LOW),
    Case("Pay rent !!", "Pay rent", priority = MEDIUM),
    Case("Pay rent !!!", "Pay rent", priority = HIGH),
    Case("Pay rent !!!!", "Pay rent !!!!"),
    Case("Pay rent !low", "Pay rent", priority = LOW),
    Case("Pay rent !med", "Pay rent", priority = MEDIUM),
    Case("Pay rent !medium", "Pay rent", priority = MEDIUM),
    Case("Pay rent !HIGH", "Pay rent", priority = HIGH),
    Case("!!! Pay rent", "Pay rent", priority = HIGH),
    Case("Pay rent ! !!!", "Pay rent !", priority = HIGH),
    Case("Pay rent \\!!!", "Pay rent !!!"),
    Case("Pay rent !urgent", "Pay rent !urgent"),
    Case("Wow! Great idea", "Wow! Great idea"),

    // Date words
    Case("Call mom today", "Call mom", date = "2026-11-25"),
    Case("Call mom tod", "Call mom", date = "2026-11-25"),
    Case("Call mom tomorrow", "Call mom", date = "2026-11-26"),
    Case("Call mom tmr", "Call mom", date = "2026-11-26"),
    Case("Call mom TMRW", "Call mom", date = "2026-11-26"),
    Case("Call mom fri", "Call mom", date = "2026-11-27"),
    Case("Call mom Friday", "Call mom", date = "2026-11-27"),
    Case("Call mom mon", "Call mom", date = "2026-11-30"),
    Case("Call mom tues", "Call mom", date = "2026-12-01"),
    Case("Call mom thu", "Call mom", date = "2026-11-26"),
    Case("Call mom wed", "Call mom", date = "2026-12-02"),
    Case("Call mom wed 5pm", "Call mom", date = "2026-11-25", time = "17:00"),
    Case("Call mom wed 9am", "Call mom", date = "2026-12-02", time = "09:00"),
    Case("Call mom 10:30 wed", "Call mom", date = "2026-12-02", time = "10:30"),
    Case("Call mom next mon", "Call mom", date = "2026-11-30"),
    Case("Call mom next fri", "Call mom", date = "2026-12-04"),
    Case("Call mom next wed", "Call mom", date = "2026-12-02"),
    Case("Call mom next mon", "Call mom", date = "2026-11-30", now = "2026-11-29T10:00"),
    Case("Call mom next sun", "Call mom", date = "2026-12-13", now = "2026-11-30T10:00"),
    Case("Call mom in 3 days", "Call mom", date = "2026-11-28"),
    Case("Call mom in 1 day", "Call mom", date = "2026-11-26"),
    Case("Call mom in 2 weeks", "Call mom", date = "2026-12-09"),
    Case("Call mom in a week", "Call mom", date = "2026-12-02"),
    Case("Call mom in 1 month", "Call mom", date = "2026-12-25"),
    Case("Renew passport in 3 months", "Renew passport", date = "2027-02-25"),
    Case("Call mom in 1 month", "Call mom", date = "2027-02-28", now = "2027-01-31T10:00"),
    Case("Call mom in 0 days", "Call mom in 0 days"),
    Case("Call mom on fri", "Call mom", date = "2026-11-27"),
    Case("Call mom on dec 5", "Call mom", date = "2026-12-05"),
    Case("Call mom fri tomorrow", "Call mom fri", date = "2026-11-26"),

    // Calendar dates
    Case("Party dec 5", "Party", date = "2026-12-05"),
    Case("Party 5 dec", "Party", date = "2026-12-05"),
    Case("Party December 5th", "Party", date = "2026-12-05"),
    Case("Party 1st jan", "Party", date = "2027-01-01"),
    Case("Party jan 3", "Party", date = "2027-01-03"),
    Case("Party nov 25", "Party", date = "2026-11-25"),
    Case("Party nov 24", "Party", date = "2027-11-24"),
    Case("Party dec 5 2027", "Party", date = "2027-12-05"),
    Case("Party 5th Dec 2027", "Party", date = "2027-12-05"),
    Case("Party may 5 1000 times", "Party 1000 times", date = "2027-05-05"),
    Case("Leap day 29 feb", "Leap day", date = "2028-02-29"),
    Case("Report feb 30", "Report feb 30"),
    Case("Party 2026-12-05", "Party", date = "2026-12-05"),
    Case("Party 2026-02-30", "Party 2026-02-30"),
    Case("Party 5/12", "Party", date = "2026-12-05"),
    Case("Party 5/12", "Party", date = "2027-05-12", order = MONTH_DAY),
    Case("Party 12/25", "Party", date = "2026-12-25", order = MONTH_DAY),
    Case("Party 12/25", "Party 12/25"),
    Case("Party 25/12/26", "Party", date = "2026-12-25"),
    Case("Party 25/12/2027", "Party", date = "2027-12-25"),
    Case("Report 31/4", "Report 31/4"),
    Case("Lunch with May", "Lunch with May"),
    Case("May 5 lunch", "lunch", date = "2027-05-05"),
    Case("Buy 5 apples", "Buy 5 apples"),
    Case("March forward", "March forward"),
    Case("Carry on", "Carry on"),
    Case("Fill in forms", "Fill in forms"),
    Case("Next steps", "Next steps"),
    Case("Today show recap", "show recap", date = "2026-11-25"),

    // Times
    Case("Gym 5pm", "Gym", date = "2026-11-25", time = "17:00"),
    Case("Gym 9am", "Gym", date = "2026-11-26", time = "09:00"),
    Case("Gym 5PM", "Gym", date = "2026-11-25", time = "17:00"),
    Case("Gym 5 pm", "Gym", date = "2026-11-25", time = "17:00"),
    Case("Gym 5:30 pm", "Gym", date = "2026-11-25", time = "17:30"),
    Case("Gym 5.30pm", "Gym", date = "2026-11-25", time = "17:30"),
    Case("Gym 5 p.m.", "Gym", date = "2026-11-25", time = "17:00"),
    Case("Gym 17:00", "Gym", date = "2026-11-25", time = "17:00"),
    Case("Gym 9:05", "Gym", date = "2026-11-26", time = "09:05"),
    Case("Gym 10:30", "Gym", date = "2026-11-26", time = "10:30"),
    Case("Gym 10:31", "Gym", date = "2026-11-25", time = "10:31"),
    Case("Gym at 9", "Gym", date = "2026-11-26", time = "09:00"),
    Case("Gym at 21", "Gym", date = "2026-11-25", time = "21:00"),
    Case("Gym at 5pm", "Gym", date = "2026-11-25", time = "17:00"),
    Case("Gym at 5 pm", "Gym", date = "2026-11-25", time = "17:00"),
    Case("Gym at 18.45", "Gym", date = "2026-11-25", time = "18:45"),
    Case("Gym at noon", "Gym", date = "2026-11-25", time = "12:00"),
    Case("Gym noon", "Gym", date = "2026-11-25", time = "12:00"),
    Case("Gym morning", "Gym", date = "2026-11-26", time = "09:00"),
    Case("Gym evening", "Gym", date = "2026-11-25", time = "18:00"),
    Case("Gym 12am", "Gym", date = "2026-11-26", time = "00:00"),
    Case("Gym 12pm", "Gym", date = "2026-11-25", time = "12:00"),
    Case("Gym 13pm", "Gym 13pm"),
    Case("Gym 25:00", "Gym 25:00"),
    Case("Gym 9:60", "Gym 9:60"),
    Case("Gym at", "Gym at"),
    Case("Meet at cafe", "Meet at cafe"),
    Case("Gym tomorrow at noon", "Gym", date = "2026-11-26", time = "12:00"),
    Case("Gym today 8am", "Gym", date = "2026-11-25", time = "08:00"),
    Case("Gym 5pm", "Gym", date = "2026-11-26", time = "17:00", now = "2026-11-25T18:00"),
    Case("Gym 11pm", "Gym", date = "2026-11-26", time = "23:00", now = "2026-11-25T23:30"),
    Case("Gym 5pm 6pm", "Gym 5pm", date = "2026-11-25", time = "18:00"),

    // Notes
    Case("Book flights //check fx", "Book flights", notes = "check fx"),
    Case("Book flights //", "Book flights", kinds = listOf(NOTES)),
    Case("Book flights // check fx tomorrow !high +work", "Book flights", notes = "check fx tomorrow !high +work"),
    Case("Book flights // a // b", "Book flights", notes = "a // b"),
    Case("// only notes", "", notes = "only notes"),
    Case("Read https://example.com/a fri", "Read https://example.com/a", date = "2026-11-27"),
    Case("Ratio a//b", "Ratio a//b"),
    Case("Book flights \\// not notes", "Book flights // not notes"),

    // Sub-task and notes lines
    Case("Plan trip\n * book flights\n• pack", "Plan trip", subtasks = listOf("book flights", "pack")),
    Case("Plan trip\r\n- a\r\n- b", "Plan trip", subtasks = listOf("a", "b")),
    Case("Plan trip\n- [ ] book flights\n- [x] pack", "Plan trip", subtasks = listOf("book flights", "pack")),
    Case("Plan trip\n- book tomorrow !high", "Plan trip", subtasks = listOf("book tomorrow !high")),
    Case("Plan trip\n-\n- a", "Plan trip", notes = "-", subtasks = listOf("a")),
    Case("Plan trip\n-a", "Plan trip", notes = "-a"),
    Case("Plan trip\nsome context\n\nmore\n- a", "Plan trip", notes = "some context\n\nmore", subtasks = listOf("a")),
    Case("Plan trip // first\nsecond\n- a", "Plan trip", notes = "first\nsecond", subtasks = listOf("a")),
    Case("\n\n  Plan trip fri\n- a", "Plan trip", date = "2026-11-27", subtasks = listOf("a")),

    // Escapes and quotes
    Case("Watch \"Friday Night Lights\"", "Watch \"Friday Night Lights\""),
    Case("Buy “tomorrow” magazine fri", "Buy “tomorrow” magazine", date = "2026-11-27"),
    Case("Read \"1/2\" chapter", "Read \"1/2\" chapter"),
    Case("Fix \\fri bug", "Fix fri bug"),
    Case("Call mom next \\mon", "Call mom next mon"),
    Case("Copy C:\\tmp", "Copy C:\\tmp"),
    Case("Lone \\ backslash", "Lone \\ backslash"),
    Case("Say \"hi", "Say \"hi"),

    // Literal ranges (Backspace on a chip)
    Case("Call mom fri", "Call mom fri", literal = listOf("fri")),
    Case("Call mom next mon", "Call mom next mon", literal = listOf("next mon")),
    Case("Call fri tomorrow", "Call tomorrow", date = "2026-11-27", literal = listOf("tomorrow")),
    Case("Email +work", "Email +work", literal = listOf("+work")),
    Case("Pay rent !!!", "Pay rent !!!", literal = listOf("!!!")),
    Case("Book // x fri", "Book // x fri", literal = listOf("// x fri")),
    Case("Plan\n- a", "Plan", notes = "- a", literal = listOf("- a")),

    // Whitespace and emoji
    Case("🎉 Party fri 🎉", "🎉 Party 🎉", date = "2026-11-27"),
    Case("  Call mom  tomorrow   ", "Call mom", date = "2026-11-26"),
    Case("Call\tmom\ttomorrow", "Call mom", date = "2026-11-26"),
    Case("Call mom\u00A0fri", "Call mom", date = "2026-11-27"),
    Case("tomorrow", "", date = "2026-11-26"),
    Case("", ""),
    Case("   ", ""),
)

class QuickAddParserTest {
    @Test
    fun theTableIsGreen() {
        assertTrue(PART_A_CASES.size >= 70, "only ${PART_A_CASES.size} cases")
        val failures = PART_A_CASES.mapNotNull { it.run() }
        assertTrue(failures.isEmpty(), "${failures.size} of ${PART_A_CASES.size} cases failed:\n" + failures.joinToString("\n"))
    }

    @Test
    fun tokenRangesAreUtf16OffsetsIntoTheInput() {
        val r = QuickAddParser.parse("Call bank tomorrow 5pm !high +finance", context())
        assertEquals(
            listOf(TextSpan(10, 18), TextSpan(19, 22), TextSpan(23, 28), TextSpan(29, 37)),
            r.tokens.map { it.range },
        )
        // 🎉 is two UTF-16 units.
        val emoji = QuickAddParser.parse("🎉 Party fri", context())
        assertEquals(listOf(TextSpan(9, 12)), emoji.tokens.map { it.range })
        val quoted = QuickAddParser.parse("Fix +\"Home admin\" next fri", context())
        assertEquals(listOf(TextSpan(4, 17), TextSpan(18, 26)), quoted.tokens.map { it.range })
        val lines = QuickAddParser.parse("Plan // x\n  - a  \nnote ", context())
        assertEquals(listOf(TextSpan(5, 9), TextSpan(12, 15), TextSpan(18, 22)), lines.tokens.map { it.range })
    }

    @Test
    fun tokenValuesMatchTheResult() {
        val r = QuickAddParser.parse("Call mom wed 5pm !! +wo // ring twice\n- buy flowers", context())
        assertEquals(
            listOf(
                QuickAddToken.DueDate(TextSpan(9, 12), LocalDate(2026, 11, 25)),
                QuickAddToken.DueTime(TextSpan(13, 16), LocalTime(17, 0)),
                QuickAddToken.PriorityLevel(TextSpan(17, 19), MEDIUM),
                QuickAddToken.ListName(TextSpan(20, 23), found("Work")),
                QuickAddToken.Notes(TextSpan(24, 37), "ring twice"),
                QuickAddToken.Subtask(TextSpan(38, 51), "buy flowers"),
            ),
            r.tokens,
        )
    }

    @Test
    fun backspaceOnAChipTurnsItIntoTitleText() {
        val text = "Lunch fri 1pm"
        val first = QuickAddParser.parse(text, context())
        assertEquals("Lunch", first.title)
        val chip = first.tokens.first { it.kind == DATE }.range
        val second = QuickAddParser.parse(text, context(literal = listOf(chip)))
        assertEquals("Lunch fri", second.title)
        assertEquals(LocalTime(13, 0), second.dueTime)
        assertEquals(LocalDate(2026, 11, 25), second.dueDate) // 1pm is still ahead today
        // Ranges past the end, or empty, are ignored.
        val odd = QuickAddParser.parse(text, context(literal = listOf(TextSpan(50, 60), TextSpan(6, 6), TextSpan(9, 2))))
        assertEquals(first, odd)
    }

    @Test
    fun aTimeAloneUsesTheZonesClock() {
        // 04:00 UTC is 09:30 in Kolkata but 23:00 the day before in New York.
        val kolkata = QuickAddParser.parse("Gym 9am", context(now = "2026-11-25T09:30"))
        assertEquals(LocalDate(2026, 11, 26), kolkata.dueDate)
        val ny = QuickAddParser.parse("Gym 9am", context(now = "2026-11-24T23:00", zone = TimeZone.of("America/New_York")))
        assertEquals(LocalDate(2026, 11, 25), ny.dueDate)
    }
}
