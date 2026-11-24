package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.parse.ListMatch
import com.backlog.parse.NOW
import com.backlog.parse.QuickAddParser
import com.backlog.parse.ZONE
import com.backlog.parse.context
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime

/** `TaskRepository.createFromQuickAdd` (1.8), on Wed 25 Nov 2026, 10:30 in Kolkata. */
@OptIn(ExperimentalTime::class)
class QuickAddCreateTest {
    private val inbox = Seeds.INBOX_ID

    private class Setup(val f: RepoFixture, val lists: Map<String, String>)

    private suspend fun setup(vararg names: String): Setup {
        val f = RepoFixture(ZONE)
        f.setLocal(LocalDateTime.parse(NOW))
        val lists = names.associateWith { f.lists.create(it).id }
        return Setup(f, lists)
    }

    private fun Setup.parse(text: String) = QuickAddParser.parse(text, context(lists = listOf("Inbox") + lists.keys))

    private fun millis(local: String, zone: TimeZone = ZONE) = LocalDateTime.parse(local).toInstant(zone).toEpochMilliseconds()

    @Test
    fun theSpecsExamplesBecomeTasks() = runTest {
        val s = setup("Finance", "Personal")
        val f = s.f

        val bank = f.task(f.tasks.createFromQuickAdd(s.parse("Call bank tomorrow 5pm !high @finance")).id)
        assertEquals("Call bank", bank.title)
        assertEquals(s.lists["Finance"], bank.list_id)
        assertEquals("2026-11-26", bank.due_date)
        assertEquals(17 * 60L, bank.due_time)
        assertEquals(3, bank.priority)
        assertEquals("Asia/Kolkata", bank.time_zone)
        assertNull(bank.reminder_at)

        val card = f.task(f.tasks.createFromQuickAdd(s.parse("Pay credit card every month on 5 ^9am")).id)
        assertEquals("Pay credit card", card.title)
        assertEquals(inbox, card.list_id)
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=5", card.rrule)
        assertEquals("due", card.repeat_from)
        assertEquals(card.id, card.series_id)
        assertEquals("2026-12-05", card.due_date)
        assertNull(card.due_time)
        assertEquals(millis("2026-12-05T09:00"), card.reminder_at)
        assertNull(card.reminder_offset_min, "an absolute reminder (D7)")
        assertEquals("Asia/Kolkata", card.time_zone)

        val plants = f.task(f.tasks.createFromQuickAdd(s.parse("Water plants every 3 days after done")).id)
        assertEquals("FREQ=DAILY;INTERVAL=3", plants.rrule)
        assertEquals("completion", plants.repeat_from)
        assertEquals("2026-11-25", plants.due_date)

        val paper = f.task(f.tasks.createFromQuickAdd(s.parse("Read Network Momentum paper fri // focus on the graph construction")).id)
        assertEquals("Read Network Momentum paper", paper.title)
        assertEquals("2026-11-27", paper.due_date)
        assertEquals("focus on the graph construction", paper.notes_md)

        val goa = f.tasks.createFromQuickAdd(s.parse("Plan Goa trip @personal\n- book flights\n- book hotel")).id
        assertEquals(s.lists["Personal"], f.task(goa).list_id)
        val subs = f.subtasks(goa).map(f::task)
        assertEquals(listOf("book flights", "book hotel"), subs.map { it.title })
        subs.forEach {
            assertEquals(goa, it.parent_id)
            assertEquals(s.lists["Personal"], it.list_id)
        }
    }

    @Test
    fun anOffsetReminderFollowsTheDueTimeOr0900() = runTest {
        val s = setup()
        val timed = s.f.task(s.f.tasks.createFromQuickAdd(s.parse("Call bank fri 5pm ^30m")).id)
        assertEquals(millis("2026-11-27T16:30"), timed.reminder_at)
        assertEquals(30, timed.reminder_offset_min)
        val allDay = s.f.task(s.f.tasks.createFromQuickAdd(s.parse("Call bank fri ^1h")).id)
        assertEquals(millis("2026-11-27T08:00"), allDay.reminder_at, "an hour before 09:00 (spec rule)")
        assertEquals(60, allDay.reminder_offset_min)
        // Rescheduling moves it with the task.
        s.f.tasks.setDue(allDay.id, kotlinx.datetime.LocalDate(2026, 12, 1), null)
        assertEquals(millis("2026-12-01T08:00"), s.f.task(allDay.id).reminder_at)
    }

    @Test
    fun aReminderTimeWithNoDueDateSetsOnlyTheReminder() = runTest {
        val s = setup()
        val t = s.f.task(s.f.tasks.createFromQuickAdd(s.parse("Call bank ^9am")).id)
        assertNull(t.due_date)
        assertEquals(millis("2026-11-26T09:00"), t.reminder_at)
        assertNull(t.reminder_offset_min)
        assertEquals("Asia/Kolkata", t.time_zone)
        // An offset with no date stays in the title (its warning is the UI's business).
        val warned = s.f.task(s.f.tasks.createFromQuickAdd(s.parse("Call bank ^30m")).id)
        assertEquals("Call bank ^30m", warned.title)
        assertNull(warned.reminder_at)
        assertNull(warned.time_zone)
    }

    @Test
    fun theListFallsBackToTheGivenListThenTheInbox() = runTest {
        val s = setup("Work", "Errands")
        val f = s.f
        val unknown = s.parse("Buy gift @birthday")
        assertEquals(ListMatch.Unknown("birthday"), unknown.list)
        assertEquals(inbox, f.task(f.tasks.createFromQuickAdd(unknown).id).list_id)
        assertEquals(s.lists["Errands"], f.task(f.tasks.createFromQuickAdd(unknown, s.lists["Errands"]).id).list_id)
        assertEquals(s.lists["Errands"], f.task(f.tasks.createFromQuickAdd(s.parse("Buy gift"), s.lists["Errands"]).id).list_id)
        // A named list wins over the fallback.
        assertEquals(s.lists["Work"], f.task(f.tasks.createFromQuickAdd(s.parse("Email @wo"), s.lists["Errands"]).id).list_id)
        // A list renamed (in case only) or deleted since the parse.
        val parsed = s.parse("Email @work")
        f.lists.rename(s.lists["Work"]!!, "WORK")
        assertEquals(s.lists["Work"], f.task(f.tasks.createFromQuickAdd(parsed).id).list_id)
        f.lists.delete(s.lists["Work"]!!)
        assertEquals(inbox, f.task(f.tasks.createFromQuickAdd(parsed).id).list_id)
        // The fallback itself must be live.
        assertFailsWith<IllegalArgumentException> { f.tasks.createFromQuickAdd(s.parse("Email"), s.lists["Work"]) }
    }

    @Test
    fun aTitleOfOnlyTokensIsRefused() = runTest {
        val s = setup()
        val before = s.f.dump()
        assertFailsWith<IllegalArgumentException> { s.f.tasks.createFromQuickAdd(s.parse("tomorrow 5pm !high")) }
        assertFailsWith<IllegalArgumentException> { s.f.tasks.createFromQuickAdd(s.parse("// only notes")) }
        assertEquals(before, s.f.dump(), "nothing was written")
    }

    @Test
    fun oneUndoRemovesTheTaskAndItsSubTasks() = runTest {
        val s = setup("Personal")
        val f = s.f
        val parsed = s.parse("Plan Goa trip every fri ^9am @personal // budget 40k\n- book flights\n- book hotel")
        val created = f.tasks.createFromQuickAdd(parsed)
        val subs = f.subtasks(created.id)
        assertEquals(2, subs.size)
        f.tick()
        val rows = listOf(created.id) + subs
        val redo = f.history.undo(created.undo)
        // A synced row is never removed: the inverse of a create tombstones it (D15).
        assertEquals(rows, rows.filter { f.task(it).deleted_at != null })
        assertEquals(emptyList(), f.order(s.lists["Personal"]!!))
        f.tick()
        f.history.undo(redo)
        assertEquals(rows, rows.filter { f.task(it).deleted_at == null })
        assertEquals(subs, f.subtasks(created.id))
        assertEquals("budget 40k", f.task(created.id).notes_md)
    }
}
