package com.backlog.recur

import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.TaskItem
import kotlinx.datetime.DayOfWeek.FRIDAY
import kotlinx.datetime.DayOfWeek.MONDAY
import kotlinx.datetime.DayOfWeek.SATURDAY
import kotlinx.datetime.DayOfWeek.TUESDAY
import kotlinx.datetime.DayOfWeek.WEDNESDAY
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RepeatRuleTest {
    private fun canonical(text: String) = RepeatRule.parse(text).toRRule()

    @Test
    fun parsesTheSubsetAndSerializesItCanonically() {
        val r = RepeatRule.parse("FREQ=MONTHLY;INTERVAL=2;BYDAY=2MO,-1FR;COUNT=5")
        assertEquals(Frequency.MONTHLY, r.frequency)
        assertEquals(2, r.interval)
        assertEquals(listOf(WeekdayRule(MONDAY, 2), WeekdayRule(FRIDAY, -1)), r.byDay)
        assertEquals(5, r.count)
        assertEquals("FREQ=MONTHLY;INTERVAL=2;BYDAY=2MO,-1FR;COUNT=5", r.toRRule())

        // Prefix, case, part order, spacing, empty parts, INTERVAL=1, `+` and duplicates normalize away.
        assertEquals("FREQ=WEEKLY;BYDAY=MO,WE", canonical(" rrule:byday=we, mo,MO;freq=weekly;interval=1;; "))
        assertEquals("FREQ=MONTHLY;BYDAY=MO,1MO,-1MO", canonical("FREQ=MONTHLY;BYDAY=-1MO,+1MO,MO"))
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=1,15,-2,-1", canonical("FREQ=MONTHLY;BYMONTHDAY=-1,15,1,-2"))
        assertEquals("FREQ=DAILY;UNTIL=20261231", canonical("FREQ=DAILY;UNTIL=20261231T235959Z"))
        assertEquals(LocalDate(2026, 12, 31), RepeatRule.parse("FREQ=DAILY;UNTIL=20261231").until)

        // Equal rules compare equal, whatever order they were written in.
        assertEquals(RepeatRule.parse("FREQ=WEEKLY;BYDAY=WE,MO"), RepeatRule.parse("BYDAY=MO,WE;FREQ=WEEKLY"))
    }

    @Test
    fun rejectsAnythingOutsideTheSubsetWithAClearMessage() {
        val bad = mapOf(
            "" to "needs FREQ",
            "INTERVAL=2" to "needs FREQ",
            "FREQ=HOURLY" to "FREQ=HOURLY isn't supported",
            "FREQ=DAILY;BYMONTH=3" to "BYMONTH isn't supported",
            "FREQ=MONTHLY;BYSETPOS=-1;BYDAY=MO" to "BYSETPOS isn't supported",
            "FREQ=WEEKLY;WKST=SU" to "WKST isn't supported",
            "FREQ=DAILY;INTERVAL=0" to "INTERVAL must be 1 or more",
            "FREQ=DAILY;INTERVAL=two" to "isn't a number",
            "FREQ=DAILY;COUNT=0" to "COUNT must be 1 or more",
            "FREQ=DAILY;COUNT=3;UNTIL=20261231" to "both COUNT and UNTIL",
            "FREQ=DAILY;FREQ=WEEKLY" to "FREQ appears twice",
            "FREQ=WEEKLY;BYDAY=2MO" to "needs FREQ=MONTHLY",
            "FREQ=MONTHLY;BYDAY=6MO" to "ordinal must be",
            "FREQ=MONTHLY;BYDAY=0MO" to "ordinal must be",
            "FREQ=MONTHLY;BYDAY=XX" to "XX isn't a weekday",
            "FREQ=MONTHLY;BYDAY=MONDAY" to "isn't a weekday like",
            "FREQ=MONTHLY;BYMONTHDAY=32" to "BYMONTHDAY must be",
            "FREQ=MONTHLY;BYMONTHDAY=0" to "BYMONTHDAY must be",
            "FREQ=WEEKLY;BYMONTHDAY=1" to "BYMONTHDAY needs",
            "FREQ=YEARLY;BYDAY=MO" to "needs BYMONTH",
            "FREQ=YEARLY;BYMONTHDAY=1" to "BYMONTHDAY needs",
            "FREQ=DAILY;UNTIL=20260230" to "isn't a real date",
            "FREQ=DAILY;UNTIL=2026-12-31" to "isn't a date like",
            "FREQ=DAILY;COUNT=" to "COUNT has no value",
            "FREQ" to "isn't NAME=VALUE",
        )
        for ((text, message) in bad) {
            val e = assertFailsWith<RepeatRuleException>(text) { RepeatRule.parse(text) }
            assertTrue(message in e.message.orEmpty(), "'$text' gave '${e.message}', expected '$message'")
            assertNull(RepeatRule.parseOrNull(text))
        }
        // The builder checks the same rules.
        assertFailsWith<RepeatRuleException> { RepeatRule(Frequency.WEEKLY, 1, listOf(WeekdayRule(MONDAY, 1)), emptyList(), null, null) }
        // It's an IllegalArgumentException, as the repositories document.
        assertIs<IllegalArgumentException>(RepeatRuleException("x"))
    }

    @Test
    fun presetsMapToRulesAndBack() {
        val presets = listOf(
            RepeatPreset.Daily to "FREQ=DAILY",
            RepeatPreset.Weekdays to "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR",
            RepeatPreset.Weekly(listOf(MONDAY, WEDNESDAY)) to "FREQ=WEEKLY;BYDAY=MO,WE",
            RepeatPreset.MonthlyOnDay(15) to "FREQ=MONTHLY;BYMONTHDAY=15",
            RepeatPreset.MonthlyOnWeekday(2, TUESDAY) to "FREQ=MONTHLY;BYDAY=2TU",
            RepeatPreset.MonthlyOnWeekday(-1, FRIDAY) to "FREQ=MONTHLY;BYDAY=-1FR",
            RepeatPreset.MonthlyOnLastDay to "FREQ=MONTHLY;BYMONTHDAY=-1",
            RepeatPreset.Yearly to "FREQ=YEARLY",
        )
        for ((preset, text) in presets) {
            assertEquals(text, preset.toRule().toRRule())
            assertEquals(preset, RepeatPreset.of(RepeatRule.parse(text)), text)
        }
        // Anything else is custom.
        for (text in listOf("FREQ=DAILY;INTERVAL=2", "FREQ=WEEKLY", "FREQ=WEEKLY;BYDAY=MO;COUNT=3", "FREQ=MONTHLY", "FREQ=MONTHLY;BYMONTHDAY=1,15", "FREQ=MONTHLY;BYDAY=FR", "FREQ=YEARLY;UNTIL=20301231", "FREQ=DAILY;BYDAY=MO")) {
            assertNull(RepeatPreset.of(RepeatRule.parse(text)), text)
        }
    }

    @Test
    fun firstDateIsTheFirstDayTheRulePicksFromTheStart() {
        // Wednesday 2 December 2026.
        val start = LocalDate(2026, 12, 2)
        val cases = listOf(
            "FREQ=DAILY" to start,
            "FREQ=WEEKLY;INTERVAL=3" to start,
            "FREQ=YEARLY;COUNT=1" to start,
            "FREQ=WEEKLY;BYDAY=WE" to start,
            "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,FR" to LocalDate(2026, 12, 4),
            "FREQ=MONTHLY;BYMONTHDAY=1" to LocalDate(2027, 1, 1),
            "FREQ=MONTHLY;BYMONTHDAY=-1" to LocalDate(2026, 12, 31),
            "FREQ=MONTHLY;BYDAY=-1FR;COUNT=1" to LocalDate(2026, 12, 25),
            "FREQ=MONTHLY;BYDAY=1WE;UNTIL=20261201" to LocalDate(2026, 12, 2),
            "FREQ=MONTHLY;BYDAY=1TU" to LocalDate(2027, 1, 5),
        )
        for ((text, expected) in cases) assertEquals(expected, RepeatRule.parse(text).firstDateFrom(start), text)
    }

    @Test
    fun suggestionsFollowTheDueDate() {
        // Wednesday 25 November 2026: the 4th Wednesday, and also the last.
        assertEquals(
            listOf(
                RepeatPreset.Daily,
                RepeatPreset.Weekdays,
                RepeatPreset.Weekly(listOf(WEDNESDAY)),
                RepeatPreset.MonthlyOnDay(25),
                RepeatPreset.MonthlyOnWeekday(4, WEDNESDAY),
                RepeatPreset.MonthlyOnWeekday(-1, WEDNESDAY),
                RepeatPreset.Yearly,
            ),
            RepeatPreset.suggestions(LocalDate(2026, 11, 25)),
        )
        // Saturday 31 October 2026: the 5th Saturday, the last Saturday and the last day.
        assertEquals(
            listOf(
                RepeatPreset.Daily,
                RepeatPreset.Weekdays,
                RepeatPreset.Weekly(listOf(SATURDAY)),
                RepeatPreset.MonthlyOnDay(31),
                RepeatPreset.MonthlyOnWeekday(-1, SATURDAY),
                RepeatPreset.MonthlyOnLastDay,
                RepeatPreset.Yearly,
            ),
            RepeatPreset.suggestions(LocalDate(2026, 10, 31)),
        )
        // Tuesday 3 November: the 1st Tuesday, nothing about the month's end.
        assertEquals(RepeatPreset.MonthlyOnWeekday(1, TUESDAY), RepeatPreset.suggestions(LocalDate(2026, 11, 3))[4])
        assertEquals(6, RepeatPreset.suggestions(LocalDate(2026, 11, 3)).size)
    }

    @Test
    fun descriptionsReadNaturally() {
        val cases = mapOf(
            "FREQ=DAILY" to "Daily",
            "FREQ=DAILY;INTERVAL=3" to "Every 3 days",
            "FREQ=WEEKLY" to "Weekly",
            "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR" to "Weekdays",
            "FREQ=DAILY;BYDAY=MO,TU,WE,TH,FR" to "Weekdays",
            "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TU,WE,TH,FR" to "Every 2 weeks on weekdays",
            "FREQ=WEEKLY;INTERVAL=2;BYDAY=WE,MO" to "Every 2 weeks on Mon, Wed",
            "FREQ=WEEKLY;BYDAY=SA,SU" to "Weekly on Sat, Sun",
            "FREQ=MONTHLY" to "Monthly",
            "FREQ=MONTHLY;BYMONTHDAY=15" to "Monthly on day 15",
            "FREQ=MONTHLY;BYMONTHDAY=1,15" to "Monthly on days 1, 15",
            "FREQ=MONTHLY;BYMONTHDAY=-1" to "Monthly on the last day",
            "FREQ=MONTHLY;BYMONTHDAY=-2" to "Monthly on the 2nd to last day",
            "FREQ=MONTHLY;BYDAY=2MO" to "Monthly on the 2nd Mon",
            "FREQ=MONTHLY;BYDAY=3TH" to "Monthly on the 3rd Thu",
            "FREQ=MONTHLY;BYDAY=1SU" to "Monthly on the 1st Sun",
            "FREQ=MONTHLY;INTERVAL=3;BYDAY=-1FR" to "Every 3 months on the last Fri",
            "FREQ=MONTHLY;BYDAY=FR;BYMONTHDAY=13" to "Monthly on Fri, day 13",
            "FREQ=YEARLY" to "Yearly",
            "FREQ=YEARLY;INTERVAL=2" to "Every 2 years",
            "FREQ=DAILY;COUNT=5" to "Daily, 5 times",
            "FREQ=DAILY;COUNT=1" to "Daily, once",
            "FREQ=WEEKLY;BYDAY=TU;UNTIL=20261231" to "Weekly on Tue, until 31 Dec 2026",
        )
        for ((text, expected) in cases) assertEquals(expected, RepeatRule.parse(text).describe(), text)
    }

    @Test
    fun aTaskRepeatsOnlyWithASupportedRule() {
        fun task(rrule: String?) = TaskItem(
            id = "t", listId = "l", parentId = null, title = "Water plants", notesMd = null, priority = Priority.NONE,
            dueDate = null, dueTime = null, reminder = null, rrule = rrule, repeatFrom = RepeatFrom.DUE,
            seriesId = null, completedAt = null, sortKey = "a0",
        )
        assertEquals(RepeatRule.parse("FREQ=DAILY;INTERVAL=3"), task("FREQ=DAILY;INTERVAL=3").repeatRule)
        for (rrule in listOf(null, "", "FREQ=HOURLY")) assertNull(task(rrule).repeatRule, "rrule: $rrule")
    }
}
