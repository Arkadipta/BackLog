package com.backlog.parse

import com.backlog.model.Priority.HIGH
import com.backlog.model.RepeatFrom
import com.backlog.model.RepeatFrom.COMPLETION
import com.backlog.model.TextSpan
import com.backlog.parse.TokenKind.DATE
import com.backlog.parse.TokenKind.LIST
import com.backlog.parse.TokenKind.NOTES
import com.backlog.parse.TokenKind.PRIORITY
import com.backlog.parse.TokenKind.REMINDER
import com.backlog.parse.TokenKind.REPEAT
import com.backlog.parse.TokenKind.SUBTASK
import com.backlog.parse.TokenKind.TIME
import com.backlog.parse.TokenKind.WARNING
import com.backlog.recur.RepeatPreset
import com.backlog.recur.RepeatRule
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun before(minutes: Int) = QuickAddReminder.BeforeDue(minutes)

private fun at(date: String, time: String) = QuickAddReminder.At(LocalDate.parse(date), LocalTime.parse(time))

private const val WEEKDAYS = "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"

/**
 * Part B of the table (1.8): repeats and reminders. Today is Wed 25 Nov 2026,
 * 10:30 in Kolkata. Nov 2026: Mondays 2, 9, 16, 23, 30; Fridays 6, 13, 20, 27.
 * Dec 2026: Tuesdays 1, 8; Mondays 7, 14.
 */
internal val PART_B_CASES = listOf(
    // The spec's examples that this part covers.
    Case("Pay credit card every month on 5 ^9am", "Pay credit card", date = "2026-12-05",
        repeat = "FREQ=MONTHLY;BYMONTHDAY=5", reminder = at("2026-12-05", "09:00"), kinds = listOf(REPEAT, REMINDER)),
    Case("Water plants every 3 days after done", "Water plants", date = "2026-11-25",
        repeat = "FREQ=DAILY;INTERVAL=3", from = COMPLETION, kinds = listOf(REPEAT)),

    // Frequencies alone start today, and weekly/monthly take the due date's day.
    Case("Standup daily", "Standup", date = "2026-11-25", repeat = "FREQ=DAILY"),
    Case("Standup every day", "Standup", date = "2026-11-25", repeat = "FREQ=DAILY"),
    Case("Standup everyday", "Standup", date = "2026-11-25", repeat = "FREQ=DAILY"),
    Case("Standup DAILY", "Standup", date = "2026-11-25", repeat = "FREQ=DAILY"),
    Case("Review weekly", "Review", date = "2026-11-25", repeat = "FREQ=WEEKLY;BYDAY=WE"),
    Case("Review every week", "Review", date = "2026-11-25", repeat = "FREQ=WEEKLY;BYDAY=WE"),
    Case("Review weekly fri", "Review", date = "2026-11-27", repeat = "FREQ=WEEKLY;BYDAY=FR"),
    Case("Review fri weekly", "Review", date = "2026-11-27", repeat = "FREQ=WEEKLY;BYDAY=FR"),
    Case("Rent monthly", "Rent", date = "2026-11-25", repeat = "FREQ=MONTHLY;BYMONTHDAY=25"),
    Case("Rent monthly dec 1", "Rent", date = "2026-12-01", repeat = "FREQ=MONTHLY;BYMONTHDAY=1"),
    Case("Rent every month", "Rent", date = "2026-11-25", repeat = "FREQ=MONTHLY;BYMONTHDAY=25"),
    Case("Birthday yearly dec 5", "Birthday", date = "2026-12-05", repeat = "FREQ=YEARLY"),
    Case("Birthday every year on dec 5", "Birthday", date = "2026-12-05", repeat = "FREQ=YEARLY"),
    Case("Taxes annually", "Taxes", date = "2026-11-25", repeat = "FREQ=YEARLY"),
    Case("Standup daily 9am", "Standup", date = "2026-11-26", time = "09:00", repeat = "FREQ=DAILY"),
    Case("Standup daily 11am", "Standup", date = "2026-11-25", time = "11:00", repeat = "FREQ=DAILY"),
    Case("Review weekly 9am", "Review", date = "2026-11-26", time = "09:00", repeat = "FREQ=WEEKLY;BYDAY=TH"),

    // Intervals
    Case("Backup every 3 days", "Backup", date = "2026-11-25", repeat = "FREQ=DAILY;INTERVAL=3"),
    Case("Sync every 2 weeks", "Sync", date = "2026-11-25", repeat = "FREQ=WEEKLY;INTERVAL=2;BYDAY=WE"),
    Case("Sync every 2 weeks fri", "Sync", date = "2026-11-27", repeat = "FREQ=WEEKLY;INTERVAL=2;BYDAY=FR"),
    Case("Sync every other week", "Sync", date = "2026-11-25", repeat = "FREQ=WEEKLY;INTERVAL=2;BYDAY=WE"),
    Case("Run every other day", "Run", date = "2026-11-25", repeat = "FREQ=DAILY;INTERVAL=2"),
    Case("Dentist every 6 months", "Dentist", date = "2026-11-25", repeat = "FREQ=MONTHLY;INTERVAL=6;BYMONTHDAY=25"),
    Case("Renew every 2 years", "Renew", date = "2026-11-25", repeat = "FREQ=YEARLY;INTERVAL=2"),
    Case("Run every 1 day", "Run", date = "2026-11-25", repeat = "FREQ=DAILY"),
    Case("Run every 0 days", "Run every 0 days"),
    Case("Run every 1000 days", "Run every 1000 days"),
    Case("Run every a day", "Run every a day"),

    // Weekdays: the first matching day, counting today.
    Case("Standup every weekday", "Standup", date = "2026-11-25", repeat = WEEKDAYS),
    Case("Standup every weekdays", "Standup", date = "2026-11-25", repeat = WEEKDAYS),
    Case("Standup every weekday 9:30", "Standup", date = "2026-11-26", time = "09:30", repeat = WEEKDAYS),
    Case("Standup every weekday 11am", "Standup", date = "2026-11-25", time = "11:00", repeat = WEEKDAYS),
    Case("Standup every weekday", "Standup", date = "2026-11-30", repeat = WEEKDAYS, now = "2026-11-28T10:00"),
    Case("Clean every weekend", "Clean", date = "2026-11-28", repeat = "FREQ=WEEKLY;BYDAY=SA,SU"),
    Case("Gym every mon wed", "Gym", date = "2026-11-25", repeat = "FREQ=WEEKLY;BYDAY=MO,WE", kinds = listOf(REPEAT)),
    Case("Gym every wed mon", "Gym", date = "2026-11-25", repeat = "FREQ=WEEKLY;BYDAY=MO,WE"),
    Case("Gym every mon wed 7am", "Gym", date = "2026-11-30", time = "07:00", repeat = "FREQ=WEEKLY;BYDAY=MO,WE"),
    Case("Gym every mon, wed and fri", "Gym", date = "2026-11-25", repeat = "FREQ=WEEKLY;BYDAY=MO,WE,FR"),
    Case("Gym every tue & thu", "Gym", date = "2026-11-26", repeat = "FREQ=WEEKLY;BYDAY=TU,TH"),
    Case("Gym every mon and", "Gym and", date = "2026-11-30", repeat = "FREQ=WEEKLY;BYDAY=MO"),
    Case("Gym every mon, wed,", "Gym every mon, wed,"),
    Case("Gym every fri", "Gym", date = "2026-11-27", repeat = "FREQ=WEEKLY;BYDAY=FR"),
    Case("Gym every wed", "Gym", date = "2026-11-25", repeat = "FREQ=WEEKLY;BYDAY=WE"),
    Case("Church every sunday", "Church", date = "2026-11-29", repeat = "FREQ=WEEKLY;BYDAY=SU"),
    Case("Yoga weekly on tuesdays", "Yoga", date = "2026-12-01", repeat = "FREQ=WEEKLY;BYDAY=TU"),
    Case("Yoga every week on mon thu", "Yoga", date = "2026-11-26", repeat = "FREQ=WEEKLY;BYDAY=MO,TH"),
    Case("Sync every 2 weeks on mon thu", "Sync", date = "2026-11-26", repeat = "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH"),
    Case("Gym every week on", "Gym on", date = "2026-11-25", repeat = "FREQ=WEEKLY;BYDAY=WE"),
    Case("Gym every mon dec 5", "Gym", date = "2026-12-05", repeat = "FREQ=WEEKLY;BYDAY=MO"),

    // Days of the month
    Case("Pay every month on the 15th", "Pay", date = "2026-12-15", repeat = "FREQ=MONTHLY;BYMONTHDAY=15"),
    Case("Pay every month on 15th", "Pay", date = "2026-12-15", repeat = "FREQ=MONTHLY;BYMONTHDAY=15"),
    Case("Pay monthly on 15", "Pay", date = "2026-12-15", repeat = "FREQ=MONTHLY;BYMONTHDAY=15"),
    Case("Pay every month on 25", "Pay", date = "2026-11-25", repeat = "FREQ=MONTHLY;BYMONTHDAY=25"),
    Case("Pay every month on 25 9am", "Pay", date = "2026-12-25", time = "09:00", repeat = "FREQ=MONTHLY;BYMONTHDAY=25"),
    Case("Pay every month on 31", "Pay", date = "2026-12-31", repeat = "FREQ=MONTHLY;BYMONTHDAY=31"),
    Case("Pay every month on last day", "Pay", date = "2026-11-30", repeat = "FREQ=MONTHLY;BYMONTHDAY=-1"),
    Case("Pay monthly on the last day", "Pay", date = "2026-11-30", repeat = "FREQ=MONTHLY;BYMONTHDAY=-1"),
    Case("Pay every 2 months on 1", "Pay", date = "2026-12-01", repeat = "FREQ=MONTHLY;INTERVAL=2;BYMONTHDAY=1"),
    Case("Pay every month on 32", "Pay on 32", date = "2026-11-25", repeat = "FREQ=MONTHLY;BYMONTHDAY=25"),
    Case("Pay every month on time", "Pay on time", date = "2026-11-25", repeat = "FREQ=MONTHLY;BYMONTHDAY=25"),

    // Weekdays of the month
    Case("Review every last fri", "Review", date = "2026-11-27", repeat = "FREQ=MONTHLY;BYDAY=-1FR"),
    Case("Review every 2nd tue", "Review", date = "2026-12-08", repeat = "FREQ=MONTHLY;BYDAY=2TU"),
    Case("Review every second tuesday", "Review", date = "2026-12-08", repeat = "FREQ=MONTHLY;BYDAY=2TU"),
    Case("Review every first mon", "Review", date = "2026-12-07", repeat = "FREQ=MONTHLY;BYDAY=1MO"),
    Case("Review every 5th mon", "Review", date = "2026-11-30", repeat = "FREQ=MONTHLY;BYDAY=5MO"),
    Case("Review every month on the last fri", "Review", date = "2026-11-27", repeat = "FREQ=MONTHLY;BYDAY=-1FR"),
    Case("Review every month on 2nd tue", "Review", date = "2026-12-08", repeat = "FREQ=MONTHLY;BYDAY=2TU"),
    Case("Review every last one", "Review every last one"),

    // After done: repeat from completion, and weekly/monthly stay plain.
    Case("Water plants daily after done", "Water plants", date = "2026-11-25", repeat = "FREQ=DAILY", from = COMPLETION),
    Case("Water plants weekly after done", "Water plants", date = "2026-11-25", repeat = "FREQ=WEEKLY", from = COMPLETION),
    Case("Haircut every 6 weeks after done", "Haircut", date = "2026-11-25", repeat = "FREQ=WEEKLY;INTERVAL=6", from = COMPLETION),
    Case("Mop every month after done", "Mop", date = "2026-11-25", repeat = "FREQ=MONTHLY", from = COMPLETION),
    Case("Water plants every 3 days after done tomorrow", "Water plants", date = "2026-11-26",
        repeat = "FREQ=DAILY;INTERVAL=3", from = COMPLETION),
    Case("Gym every mon after done", "Gym", date = "2026-11-30", repeat = "FREQ=WEEKLY;BYDAY=MO", from = COMPLETION),
    Case("Water plants after done", "Water plants after done"),
    Case("Water plants every 3 days after", "Water plants after", date = "2026-11-25", repeat = "FREQ=DAILY;INTERVAL=3"),

    // Words that only look like repeats
    Case("Read every chapter", "Read every chapter"),
    Case("every", "every"),
    Case("Every day counts", "counts", date = "2026-11-25", repeat = "FREQ=DAILY"),
    Case("Gym every day every week", "Gym every day", date = "2026-11-25", repeat = "FREQ=WEEKLY;BYDAY=WE"),
    Case("Gym \\every day", "Gym every day"),
    Case("Gym \"every day\"", "Gym \"every day\""),
    Case("Gym every mon", "Gym every mon", literal = listOf("every mon")),
    Case("Standup every weekday !high @work", "Standup", found("Work"), HIGH, date = "2026-11-25", repeat = WEEKDAYS,
        kinds = listOf(REPEAT, PRIORITY, LIST)),
    Case("Standup // every day", "Standup", notes = "every day"),

    // Offset reminders need a due date; without one there's no time to count back from.
    Case("Call bank fri 5pm ^30m", "Call bank", date = "2026-11-27", time = "17:00", reminder = before(30),
        kinds = listOf(DATE, TIME, REMINDER)),
    Case("Call bank fri ^30m", "Call bank", date = "2026-11-27", reminder = before(30)),
    Case("Call bank fri ^1h", "Call bank", date = "2026-11-27", reminder = before(60)),
    Case("Call bank fri ^1h30m", "Call bank", date = "2026-11-27", reminder = before(90)),
    Case("Call bank fri ^90min", "Call bank", date = "2026-11-27", reminder = before(90)),
    Case("Call bank fri ^2d", "Call bank", date = "2026-11-27", reminder = before(2880)),
    Case("Call bank fri ^30 min", "Call bank", date = "2026-11-27", reminder = before(30)),
    Case("Call bank fri ^1 day", "Call bank", date = "2026-11-27", reminder = before(1440)),
    Case("Call bank fri ^0m", "Call bank", date = "2026-11-27", reminder = before(0)),
    Case("Call bank fri ^30M", "Call bank", date = "2026-11-27", reminder = before(30)),
    Case("Call bank 5pm ^30m", "Call bank", date = "2026-11-25", time = "17:00", reminder = before(30)),
    Case("Call bank ^30m 5pm", "Call bank", date = "2026-11-25", time = "17:00", reminder = before(30)),
    Case("Call bank daily ^15m", "Call bank", date = "2026-11-25", repeat = "FREQ=DAILY", reminder = before(15)),
    Case("Call bank ^30m", "Call bank ^30m", kinds = listOf(WARNING)),
    Case("^30m", "^30m", kinds = listOf(WARNING)),
    Case("Call bank ^30m !high", "Call bank ^30m", priority = HIGH, kinds = listOf(WARNING, PRIORITY)),
    Case("Call bank ^30m", "Call bank ^30m", literal = listOf("^30m"), kinds = emptyList()),
    Case("Call bank \\^30m", "Call bank ^30m", kinds = emptyList()),

    // Reminder times are on the due date, or alone like a time with no date.
    Case("Call bank fri ^9am", "Call bank", date = "2026-11-27", reminder = at("2026-11-27", "09:00")),
    Case("Call bank fri ^9:30", "Call bank", date = "2026-11-27", reminder = at("2026-11-27", "09:30")),
    Case("Call bank fri ^9", "Call bank", date = "2026-11-27", reminder = at("2026-11-27", "09:00")),
    Case("Call bank fri ^18.45", "Call bank", date = "2026-11-27", reminder = at("2026-11-27", "18:45")),
    Case("Call bank fri ^9 pm", "Call bank", date = "2026-11-27", reminder = at("2026-11-27", "21:00")),
    Case("Call bank fri ^noon", "Call bank", date = "2026-11-27", reminder = at("2026-11-27", "12:00")),
    Case("Call bank fri 5pm ^4pm", "Call bank", date = "2026-11-27", time = "17:00", reminder = at("2026-11-27", "16:00")),
    Case("Call bank today ^9am", "Call bank", date = "2026-11-25", reminder = at("2026-11-25", "09:00")),
    Case("Call bank ^9am", "Call bank", reminder = at("2026-11-26", "09:00"), kinds = listOf(REMINDER)),
    Case("Call bank ^11am", "Call bank", reminder = at("2026-11-25", "11:00")),
    Case("Call bank ^10:30", "Call bank", reminder = at("2026-11-26", "10:30")),

    // Reminders that aren't
    Case("Call bank fri ^30m ^1h", "Call bank ^30m", date = "2026-11-27", reminder = before(60)),
    Case("Call bank fri ^1h ^9am", "Call bank ^1h", date = "2026-11-27", reminder = at("2026-11-27", "09:00")),
    Case("Call bank fri ^", "Call bank ^", date = "2026-11-27"),
    Case("Call bank fri ^abc", "Call bank ^abc", date = "2026-11-27"),
    Case("Call bank fri ^25:00", "Call bank ^25:00", date = "2026-11-27"),
    Case("Call bank fri ^30", "Call bank ^30", date = "2026-11-27"),
    Case("Call bank fri ^1m1h", "Call bank ^1m1h", date = "2026-11-27"),
    Case("Call bank fri ^1000m", "Call bank ^1000m", date = "2026-11-27"),
    Case("Call bank fri ^ 9am", "Call bank ^", date = "2026-11-27", time = "09:00"),
    Case("Solve x^2 fri", "Solve x^2", date = "2026-11-27"),
    Case("Call bank fri // ^1h", "Call bank", date = "2026-11-27", notes = "^1h"),

    // Everything together
    Case("Plan trip every fri ^9am @personal\n- pack\n- book", "Plan trip", found("Personal"), date = "2026-11-27",
        subtasks = listOf("pack", "book"), repeat = "FREQ=WEEKLY;BYDAY=FR", reminder = at("2026-11-27", "09:00"),
        kinds = listOf(REPEAT, REMINDER, LIST, SUBTASK, SUBTASK)),
    Case("Pay rent every month on 1 ^1d !!! // transfer from savings", "Pay rent", priority = HIGH, date = "2026-12-01",
        notes = "transfer from savings", repeat = "FREQ=MONTHLY;BYMONTHDAY=1", reminder = before(1440),
        kinds = listOf(REPEAT, REMINDER, PRIORITY, NOTES)),
)

private fun found(name: String) = ListMatch.Found(name)

class QuickAddRepeatTest {
    @Test
    fun theCombinedTableIsGreen() {
        val all = PART_A_CASES + PART_B_CASES
        assertTrue(all.size >= 100, "only ${all.size} cases")
        assertTrue(PART_B_CASES.size >= 30, "only ${PART_B_CASES.size} part B cases")
        val failures = PART_B_CASES.mapNotNull { it.run() }
        assertTrue(failures.isEmpty(), "${failures.size} of ${PART_B_CASES.size} cases failed:\n" + failures.joinToString("\n"))
    }

    /** The spec's five examples, verbatim, with every field checked. */
    @Test
    fun theSpecsExamples() {
        val ctx = context()
        val bank = QuickAddParser.parse("Call bank tomorrow 5pm !high @finance", ctx)
        assertEquals("Call bank", bank.title)
        assertEquals(found("Finance"), bank.list)
        assertEquals(LocalDate(2026, 11, 26), bank.dueDate)
        assertEquals(LocalTime(17, 0), bank.dueTime)
        assertEquals(HIGH, bank.priority)
        assertNull(bank.repeat)
        assertNull(bank.reminder)

        val card = QuickAddParser.parse("Pay credit card every month on 5 ^9am", ctx)
        assertEquals("Pay credit card", card.title)
        assertEquals(RepeatPreset.MonthlyOnDay(5), RepeatPreset.of(card.repeat!!))
        assertEquals("Monthly on day 5", card.repeat?.describe())
        assertEquals(RepeatFrom.DUE, card.repeatFrom)
        assertEquals(LocalDate(2026, 12, 5), card.dueDate)
        assertNull(card.dueTime)
        assertEquals(at("2026-12-05", "09:00"), card.reminder)

        val plants = QuickAddParser.parse("Water plants every 3 days after done", ctx)
        assertEquals("Water plants", plants.title)
        assertEquals("FREQ=DAILY;INTERVAL=3", plants.repeat!!.toRRule())
        assertEquals(COMPLETION, plants.repeatFrom)
        assertEquals(LocalDate(2026, 11, 25), plants.dueDate)

        val paper = QuickAddParser.parse("Read Network Momentum paper fri // focus on the graph construction", ctx)
        assertEquals("Read Network Momentum paper", paper.title)
        assertEquals(LocalDate(2026, 11, 27), paper.dueDate)
        assertEquals("focus on the graph construction", paper.notes)

        val goa = QuickAddParser.parse("Plan Goa trip @personal\n- book flights\n- book hotel", ctx)
        assertEquals("Plan Goa trip", goa.title)
        assertEquals(found("Personal"), goa.list)
        assertEquals(listOf("book flights", "book hotel"), goa.subtasks)
        assertNull(goa.dueDate)
    }

    @Test
    fun weeklyAndMonthlyFromTheDueDateArePresets() {
        val ctx = context()
        fun preset(text: String) = RepeatPreset.of(QuickAddParser.parse(text, ctx).repeat!!)
        assertEquals(RepeatPreset.Daily, preset("Run daily"))
        assertEquals(RepeatPreset.Weekdays, preset("Run every weekday"))
        assertEquals(RepeatPreset.Weekly(listOf(DayOfWeek.FRIDAY)), preset("Run weekly fri"))
        assertEquals(RepeatPreset.MonthlyOnDay(25), preset("Run monthly"))
        assertEquals(RepeatPreset.MonthlyOnWeekday(-1, DayOfWeek.FRIDAY), preset("Run every last fri"))
        assertEquals(RepeatPreset.MonthlyOnLastDay, preset("Run every month on last day"))
        assertEquals(RepeatPreset.Yearly, preset("Run yearly"))
    }

    @Test
    fun repeatAndReminderTokensCoverTheirPhrases() {
        val r = QuickAddParser.parse("Water plants every 3 days after done ^9am", context())
        assertEquals(
            listOf(
                QuickAddToken.Repeat(TextSpan(13, 36), RepeatRule.parse("FREQ=DAILY;INTERVAL=3"), COMPLETION),
                QuickAddToken.Reminder(TextSpan(37, 41), at("2026-11-25", "09:00")),
            ),
            r.tokens,
        )
        val warned = QuickAddParser.parse("Call bank ^30m", context())
        assertEquals(listOf(QuickAddToken.Warning(TextSpan(10, 14), QuickAddWarning.REMINDER_NEEDS_DUE_DATE)), warned.tokens)
        // Backspace on the repeat chip turns the whole phrase, `after done` included, into title text.
        val text = "Water plants every 3 days after done"
        val chip = QuickAddParser.parse(text, context()).tokens.single().range
        val back = QuickAddParser.parse(text, context(literal = listOf(chip)))
        assertEquals(text, back.title)
        assertNull(back.repeat)
        assertEquals(RepeatFrom.DUE, back.repeatFrom)
    }

    @Test
    fun aReminderTimeAloneUsesTheZonesClock() {
        // 04:00 UTC is 09:30 in Kolkata but 23:00 the day before in New York.
        val kolkata = QuickAddParser.parse("Gym ^9am", context(now = "2026-11-25T09:30"))
        assertEquals(at("2026-11-26", "09:00"), kolkata.reminder)
        val ny = QuickAddParser.parse(
            "Gym ^9am",
            context(now = "2026-11-24T23:00", zone = kotlinx.datetime.TimeZone.of("America/New_York")),
        )
        assertEquals(at("2026-11-25", "09:00"), ny.reminder)
        assertNull(ny.dueDate)
    }
}
