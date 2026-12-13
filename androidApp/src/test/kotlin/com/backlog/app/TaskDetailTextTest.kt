package com.backlog.app

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import com.backlog.app.ui.detail.NotesLinks
import com.backlog.app.ui.detail.ReminderChoice
import com.backlog.app.ui.detail.RepeatDraft
import com.backlog.app.ui.detail.ReminderWords
import com.backlog.app.ui.detail.reminderWarning
import com.backlog.app.ui.detail.reminderStart
import com.backlog.app.ui.detail.reminderWords
import com.backlog.app.ui.detail.ruleOrProblem
import com.backlog.app.ui.detail.statusAfter
import com.backlog.app.ui.search.highlighted
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.offsetLabel
import com.backlog.model.Priority
import com.backlog.model.Reminder
import com.backlog.model.StatusCategory
import com.backlog.model.TaskStatus
import com.backlog.model.RepeatFrom
import com.backlog.model.TaskItem
import com.backlog.model.TextSpan
import com.backlog.recur.Frequency
import com.backlog.recur.RepeatRule
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The detail screen's builders and words (4.3). */
class TaskDetailTextTest {
    /** A Tuesday, the second one of its month. */
    private val date = LocalDate(2026, 12, 8)

    @Test fun everyRuleTheBuilderCanShowComesBackAsItWas() {
        val rules = listOf(
            "FREQ=DAILY", "FREQ=DAILY;INTERVAL=3", "FREQ=WEEKLY", "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR",
            "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE;COUNT=6", "FREQ=MONTHLY", "FREQ=MONTHLY;BYMONTHDAY=31",
            "FREQ=MONTHLY;BYMONTHDAY=-1", "FREQ=MONTHLY;BYDAY=2TU", "FREQ=MONTHLY;BYDAY=-1FR;UNTIL=20271231",
            "FREQ=YEARLY;INTERVAL=2",
        )
        for (text in rules) {
            val rule = RepeatRule.parse(text)
            val draft = RepeatDraft.of(rule, RepeatFrom.COMPLETION, date)
            assertEquals(text, draft.rule().toRRule())
            assertFalse(text, draft.isApproximate)
            assertEquals(RepeatFrom.COMPLETION, draft.repeatFrom)
        }
    }

    @Test fun partsTheBuilderCantShowAreSaid() {
        for (text in listOf("FREQ=MONTHLY;BYMONTHDAY=1,15", "FREQ=DAILY;BYDAY=MO,TU", "FREQ=MONTHLY;BYDAY=MO", "FREQ=MONTHLY;BYDAY=-2FR")) {
            assertTrue(text, RepeatDraft.of(RepeatRule.parse(text), RepeatFrom.DUE, date).isApproximate)
        }
    }

    @Test fun aNewRepeatStartsFromTheDate() {
        val draft = RepeatDraft.new(date)
        assertEquals("FREQ=WEEKLY;BYDAY=TU", draft.rule().toRRule())
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=8", draft.copy(unit = Frequency.MONTHLY).rule().toRRule())
        val weekday = draft.copy(unit = Frequency.MONTHLY, monthly = RepeatDraft.Monthly.WEEKDAY)
        assertEquals("FREQ=MONTHLY;BYDAY=2TU", weekday.rule().toRRule())
        // The 29th is a fifth weekday, which most months lack.
        assertEquals(-1, RepeatDraft.new(LocalDate(2026, 12, 29)).ordinal)
        // Fields of other units don't leak into the rule.
        val days = setOf(DayOfWeek.MONDAY)
        assertEquals("FREQ=DAILY", draft.copy(unit = Frequency.DAILY, weekdays = days).rule().toRRule())
    }

    @Test fun anEmptyNumberIsExplained() {
        val draft = RepeatDraft.new(date)
        assertEquals("Type how often, 1 or more.", draft.copy(interval = 0).ruleOrProblem().second)
        assertEquals("Type how many times, 1 or more.", draft.copy(end = RepeatDraft.End.COUNT, count = 0).ruleOrProblem().second)
        // A count that isn't used doesn't matter.
        assertEquals("FREQ=WEEKLY;BYDAY=TU", draft.copy(count = 0).ruleOrProblem().first!!.toRRule())
    }

    @Test fun offsets() {
        assertEquals("At due time", offsetLabel(0))
        assertEquals("1 minute before", offsetLabel(1))
        assertEquals("30 minutes before", offsetLabel(30))
        assertEquals("1 hour 30 minutes before", offsetLabel(90))
        assertEquals("1 day before", offsetLabel(1440))
        assertEquals("7 days before", offsetLabel(10080))
    }

    private val zone = TimeZone.of("Asia/Kolkata")
    private fun millis(local: String) = LocalDateTime.parse(local).toInstant(zone).toEpochMilliseconds()
    private fun task(date: LocalDate? = null, time: LocalTime? = null, reminder: Reminder? = null) = TaskItem(
        "id", "list", null, "Call bank", null, Priority.NONE, date, time, reminder, null, RepeatFrom.DUE, null, null, "a",
    )

    @Test fun offsetsNeedADueDateAndAnUnusualOneIsListed() {
        assertEquals(listOf(ReminderChoice.None, ReminderChoice.At), ReminderChoice.all(task()))
        val choices = ReminderChoice.all(task(date, reminder = Reminder.BeforeDue(45, 0, null)))
        assertEquals(13, choices.size)
        assertTrue(choices.indexOf(ReminderChoice.Before(45)) == choices.indexOf(ReminderChoice.Before(30)) + 1)
    }

    @Test fun aFixedReminderStartsAtTheDueTimeOrTheNextHour() {
        val now = millis("2026-12-08T10:20")
        fun start(task: TaskItem) = reminderStart(task, now, zone).toString()
        assertEquals("2026-12-08T17:00", start(task(date, LocalTime(17, 0))))
        assertEquals("2026-12-09T09:00", start(task(LocalDate(2026, 12, 9))))
        // Passed, or no date: the next whole hour here, though Kolkata is half an hour off UTC's.
        assertEquals("2026-12-08T11:00", start(task(date)))
        assertEquals("2026-12-08T11:00", start(task()))
        assertEquals("2026-12-09T00:00", reminderStart(task(), millis("2026-12-08T23:45"), zone).toString())
        assertEquals("2027-01-02T08:15", start(task(date, reminder = Reminder.Absolute(millis("2027-01-02T08:15"), null))))
    }

    @Test fun remindersSayWhenTheyRing() {
        val formats = DateFormats.of(Locale.UK, is24Hour = true) { mapOf("dMMM" to "d MMM", "dMMMyyyy" to "d MMM yyyy", "EEEdMMM" to "EEE d MMM", "Hm" to "HH:mm").getOrDefault(it, it) }
        val now = millis("2026-12-08T10:20")
        val fixed = Reminder.Absolute(millis("2026-12-09T09:00"), null)
        assertEquals(ReminderWords("09:00", "Rings Wed 9 Dec"), reminderWords(fixed, now, zone, formats))
        assertNull(reminderWarning(task(reminder = fixed), now, formats))
        val offset = Reminder.BeforeDue(60, millis("2026-12-08T08:00"), null)
        assertEquals(ReminderWords("08:00", "1 hour before"), reminderWords(offset, now, zone, formats))
        assertEquals(ReminderWords("09:00", "Rang Wed 9 Dec"), reminderWords(fixed, millis("2026-12-09T09:30"), zone, formats))
        assertEquals(
            "The task is all-day, so the reminder counts back from 09:00.",
            reminderWarning(task(date, reminder = offset), now, formats),
        )
        assertNull(reminderWarning(task(date, LocalTime(9, 0), offset), now, formats))
        assertNull(reminderWarning(task(), now, formats))
        assertEquals(
            "BackLog’s notifications are off, so the reminder won’t show: see Settings.",
            reminderWarning(task(reminder = fixed), now, formats, canNotify = false),
        )
        assertNull("once it's past, it doesn't matter", reminderWarning(task(date, LocalTime(9, 0), offset), now, formats, canNotify = false))
    }

    @Test fun theSplitButtonStepsToTheNextStatusAndWraps() {
        fun status(id: String, category: StatusCategory) = TaskStatus(id, id.uppercase(), category, id)
        val todo = status("todo", StatusCategory.OPEN)
        val ongoing = status("ongoing", StatusCategory.ACTIVE)
        val done = status("done", StatusCategory.DONE)
        val cancelled = status("cancelled", StatusCategory.CANCELLED)
        val set = listOf(todo, ongoing, done, cancelled)
        assertEquals(ongoing, statusAfter(todo, set))
        assertEquals(done, statusAfter(ongoing, set))
        assertEquals(cancelled, statusAfter(done, set))
        assertEquals("wraps to the first", todo, statusAfter(cancelled, set))
        assertEquals("one the list doesn't use steps to the first", todo, statusAfter(status("waiting", StatusCategory.STALLED), set))
        assertNull("nothing to step to", statusAfter(todo, listOf(todo)))
    }

    @Test fun notesOpenOnlyWebAndMailLinks() {
        for (link in listOf("https://a.com", "HTTP://a.com", "mailto:a@b.com")) assertTrue(link, NotesLinks.isAllowed(link))
        for (link in listOf("file:///etc", "intent://x", "tel:1", "javascript:x", "a.com", "")) assertFalse(link, NotesLinks.isAllowed(link))
    }

    @Test fun matchesAreMarked() {
        val mark = SpanStyle(fontWeight = FontWeight.Bold)
        val text = highlighted("Call bank", listOf(TextSpan(5, 9), TextSpan(7, 40)), mark)
        assertEquals("a span past the end is left out", listOf(5 to 9), text.spanStyles.map { it.start to it.end })
    }
}
