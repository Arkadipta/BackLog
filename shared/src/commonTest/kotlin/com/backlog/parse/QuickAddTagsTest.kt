package com.backlog.parse

import com.backlog.model.Priority.HIGH
import com.backlog.model.Priority.MEDIUM
import com.backlog.model.TaskField
import com.backlog.model.TextSpan
import com.backlog.parse.TokenKind.CONTEXT
import com.backlog.parse.TokenKind.DATE
import com.backlog.parse.TokenKind.FIELD
import com.backlog.parse.TokenKind.LIST
import com.backlog.parse.TokenKind.NOTES
import com.backlog.parse.TokenKind.PRIORITY
import com.backlog.parse.TokenKind.REMINDER
import com.backlog.parse.TokenKind.REPEAT
import com.backlog.parse.TokenKind.SUBTASK
import com.backlog.parse.TokenKind.TIME
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun found(name: String) = ListMatch.Found(name)
private fun unknown(name: String) = ListMatch.Unknown(name)
private fun known(name: String) = ContextMatch.Found(name)
private fun new(name: String) = ContextMatch.New(name)

/**
 * Part C (1.11): `+list` (D30), `@context` (D31) and `key:value` (D32).
 * Today is Wed 25 Nov 2026, 10:30; the contexts are [CONTEXTS].
 */
internal val PART_C_CASES = listOf(
    // `+list`
    Case("Pay rent +fin", "Pay rent", found("Finance")),
    Case("Fix tap +\"2027 goals\"", "Fix tap", unknown("2027 goals")),
    Case("Fix tap +work,", "Fix tap", unknown("work,")),
    Case("Fix tap ＋work", "Fix tap ＋work"),

    // `+` that isn't a list: a phone number, C++, sums
    Case("Call +919876543210", "Call +919876543210"),
    Case("Call +91 98765 43210 fri", "Call +91 98765 43210", date = "2026-11-27"),
    Case("Call +1-555-0100", "Call +1-555-0100"),
    Case("Learn C++ fri", "Learn C++", date = "2026-11-27"),
    Case("Check 2+2", "Check 2+2"),
    Case("Rate it ++", "Rate it ++"),
    Case("Tolerance +-5", "Tolerance +-5"),
    Case("Rate +5 stars", "Rate +5 stars"),

    // `@` that isn't a context
    Case("Email a@b.com", "Email a@b.com"),
    Case("Email a@b.com +work", "Email a@b.com", found("Work")),
    Case("Ping @phone, then email", "Ping @phone, then email"),
    Case("Shout @!", "Shout @!"),
    Case("Range @-5", "Range @-5"),
    Case("Set @_tmp", "Set @_tmp"),
    Case("Meet @\"\"", "Meet @\"\""),
    Case("Meet @\"phone", "Meet @\"phone"),
    Case("Ssh @phone:22", "Ssh @phone:22"),

    // Exact contexts versus new ones
    Case("Buy milk @errands", "Buy milk", contexts = listOf(known("errands"))),
    Case("Buy milk @ERRANDS", "Buy milk", contexts = listOf(known("errands"))),
    Case("Buy milk @errand", "Buy milk", contexts = listOf(new("errand"))),
    Case("Run @work", "Run", contexts = listOf(new("work"))),
    Case("Write @\"deep work\"", "Write", contexts = listOf(known("Deep work"))),
    Case("Write @“Deep Work”", "Write", contexts = listOf(known("Deep work"))),
    Case("Write @\" Deep work \"", "Write", contexts = listOf(known("Deep work"))),
    Case("Write @\"Garden shed\"", "Write", contexts = listOf(new("Garden shed"))),
    Case("Buy milk @errands", "Buy milk", contexts = listOf(new("errands")), contextNames = emptyList()),
    Case("Plan @deep_work-2", "Plan", contexts = listOf(new("deep_work-2"))),
    Case("Plan @2027", "Plan", contexts = listOf(new("2027"))),
    Case("Plan @café", "Plan", contexts = listOf(new("café"))),
    Case("@phone Call mom", "Call mom", contexts = listOf(known("Phone"))),
    Case("@phone", "", contexts = listOf(known("Phone")), kinds = listOf(CONTEXT)),

    // Several contexts
    Case("Call @phone @errands", "Call", contexts = listOf(known("Phone"), known("errands"))),
    Case("Call @garden @phone @shed", "Call", contexts = listOf(new("garden"), known("Phone"), new("shed"))),
    Case("Call @phone mom @errands", "Call mom", contexts = listOf(known("Phone"), known("errands"))),
    Case("Call @phone @PHONE", "Call", contexts = listOf(known("Phone")), kinds = listOf(CONTEXT, CONTEXT)),
    Case("Call @Shed @shed", "Call", contexts = listOf(new("Shed"))),
    Case("Call +work @phone", "Call", found("Work"), contexts = listOf(known("Phone")), kinds = listOf(LIST, CONTEXT)),

    // Escaped and quoted sigils
    Case("Call \\@phone", "Call @phone"),
    Case("Fix \\+work tap", "Fix +work tap"),
    Case("Call \"@phone\"", "Call \"@phone\""),
    Case("Fix \"+work\" tap", "Fix \"+work\" tap"),
    Case("Call @phone", "Call @phone", literal = listOf("@phone")),
    Case("Call @phone @errands", "Call @phone", contexts = listOf(known("errands")), literal = listOf("@phone")),
    Case("Book // @phone +work", "Book", notes = "@phone +work"),
    Case("Plan\n- call @phone", "Plan", subtasks = listOf("call @phone")),

    // Fields
    Case("Read book author:Tolkien", "Read book", fields = listOf("author=Tolkien"), kinds = listOf(FIELD)),
    Case("Pay bill amount:4500 due:fri", "Pay bill", fields = listOf("amount=4500", "due=fri")),
    Case("Fix bug ticket:BL-42 !high", "Fix bug", priority = HIGH, fields = listOf("ticket=BL-42")),
    Case("Track time:10:30", "Track", fields = listOf("time=10:30")),
    Case("Note key_1-x:v", "Note", fields = listOf("key_1-x=v")),
    Case("Note k:v", "Note", fields = listOf("k=v")),
    Case("Note clé:été", "Note", fields = listOf("clé=été")),
    Case("Note key:\"quoted\"", "Note", fields = listOf("key=\"quoted\"")),
    Case("Mail mailto:me@x.com", "Mail", fields = listOf("mailto=me@x.com")),
    Case("Watch ep:3 at 9", "Watch", date = "2026-11-26", time = "09:00", fields = listOf("ep=3")),

    // Not fields: URLs, times, paths and the like
    Case("Read https://example.com", "Read https://example.com"),
    Case("Read http://x.y/a:b fri", "Read http://x.y/a:b", date = "2026-11-27"),
    Case("Meet 10:30 pm", "Meet", date = "2026-11-25", time = "22:30"),
    Case("Meet 17:45", "Meet", date = "2026-11-25", time = "17:45"),
    Case("Copy D:/backup", "Copy D:/backup"),
    Case("Copy E:\\x", "Copy E:\\x"),
    Case("Score 3:2", "Score 3:2"),
    Case("Re: lunch", "Re: lunch"),
    Case("Note key: value", "Note key: value"),
    Case("Note key :value", "Note key :value"),
    Case("Note :value", "Note :value"),
    Case("Note _key:value", "Note _key:value"),
    Case("Note ke.y:value", "Note ke.y:value"),
    Case("Ssh bob@host:22", "Ssh bob@host:22"),
    Case("Mail \\mailto:me@x.com", "Mail mailto:me@x.com"),
    Case("Mail \"mailto:me@x.com\"", "Mail \"mailto:me@x.com\""),
    Case("Note key:value", "Note key:value", literal = listOf("key:value")),
    Case("Note // key:value", "Note", notes = "key:value"),
    Case("Plan\n- key:value", "Plan", subtasks = listOf("key:value")),

    // A repeated key: the last one wins, and the earlier ones stay in the title
    Case("Buy size:M size:L", "Buy size:M", fields = listOf("size=L"), kinds = listOf(FIELD)),
    Case("Buy Size:M size:L", "Buy Size:M", fields = listOf("size=L")),
    Case("Buy size:M colour:red SIZE:XL", "Buy size:M", fields = listOf("colour=red", "SIZE=XL")),
    Case("Buy size:M colour:red", "Buy", fields = listOf("size=M", "colour=red")),
    // Backspace on the winning chip makes it text, and the earlier one takes effect.
    Case("Buy size:M size:L", "Buy size:L", fields = listOf("size=M"), literal = listOf("size:L")),

    // Every kind in one line
    Case(
        "Call bank tomorrow 5pm !high +finance @phone ref:AC-12 every mon ^30m // ask about fees\n- find statement",
        "Call bank", found("Finance"), HIGH, "2026-11-26", "17:00",
        notes = "ask about fees", subtasks = listOf("find statement"), repeat = "FREQ=WEEKLY;BYDAY=MO",
        reminder = QuickAddReminder.BeforeDue(30), contexts = listOf(known("Phone")), fields = listOf("ref=AC-12"),
        kinds = listOf(DATE, TIME, PRIORITY, LIST, CONTEXT, FIELD, REPEAT, REMINDER, NOTES, SUBTASK),
    ),
    Case(
        "@errands ref:1 +shop Buy @\"Deep work\" milk sat 9am !! ^1h qty:2",
        "Buy milk", found("Shopping"), priority = MEDIUM, date = "2026-11-28", time = "09:00",
        reminder = QuickAddReminder.BeforeDue(60), contexts = listOf(known("errands"), known("Deep work")),
        fields = listOf("ref=1", "qty=2"),
        kinds = listOf(CONTEXT, FIELD, LIST, CONTEXT, DATE, TIME, PRIORITY, REMINDER, FIELD),
    ),
)

class QuickAddTagsTest {
    @Test
    fun theTableIsGreen() {
        assertTrue(PART_C_CASES.size >= 60, "only ${PART_C_CASES.size} part C cases")
        val failures = PART_C_CASES.mapNotNull { it.run() }
        assertTrue(failures.isEmpty(), "${failures.size} of ${PART_C_CASES.size} cases failed:\n" + failures.joinToString("\n"))
    }

    /** The example the spec gained with D30–D32, verbatim. */
    @Test
    fun theSpecsExample() {
        val r = QuickAddParser.parse("Call plumber sat @phone @home ref:HX-42", context())
        assertEquals("Call plumber", r.title)
        assertEquals(kotlinx.datetime.LocalDate(2026, 11, 28), r.dueDate)
        assertEquals(listOf(known("Phone"), new("home")), r.contexts)
        assertEquals(listOf(TaskField("ref", "HX-42")), r.fields)
        assertEquals(null, r.list)
    }

    @Test
    fun contextAndFieldTokensCoverTheirText() {
        val r = QuickAddParser.parse("Call @phone @\"Garden shed\" ref:AC-12", context())
        assertEquals(
            listOf(
                QuickAddToken.ContextName(TextSpan(5, 11), known("Phone")),
                QuickAddToken.ContextName(TextSpan(12, 26), new("Garden shed")),
                QuickAddToken.Field(TextSpan(27, 36), TaskField("ref", "AC-12")),
            ),
            r.tokens,
        )
        val list = QuickAddParser.parse("Fix +\"Home admin\" tap", context())
        assertEquals(listOf(QuickAddToken.ListName(TextSpan(4, 17), found("Home admin"))), list.tokens)
    }

    @Test
    fun backspaceOnAContextOrFieldChipTurnsItIntoTitleText() {
        val text = "Call @phone @errands ref:7"
        val first = QuickAddParser.parse(text, context())
        assertEquals("Call", first.title)
        val chips = first.tokens.map { it.range }
        val second = QuickAddParser.parse(text, context(literal = listOf(chips[0], chips[2])))
        assertEquals("Call @phone ref:7", second.title)
        assertEquals(listOf<ContextMatch>(known("errands")), second.contexts)
        assertEquals(emptyList(), second.fields)
    }
}
