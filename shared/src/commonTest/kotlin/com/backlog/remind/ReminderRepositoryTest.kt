package com.backlog.remind

import com.backlog.db.Seeds
import com.backlog.model.RepeatFrom
import com.backlog.repo.RepoFixture
import com.backlog.repo.ReminderSpec
import com.backlog.repo.SeriesIds
import com.backlog.repo.TaskDraft
import com.backlog.repo.record
import com.backlog.sync.Relay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/** Plans over real tasks, the diffs between them, and the notification actions (D24). */
@OptIn(ExperimentalTime::class)
class ReminderRepositoryTest {
    private val inbox = Seeds.INBOX_ID
    private val day = LocalDate(2026, 12, 3)

    private fun fixture(zone: String = "Europe/London") =
        RepoFixture(TimeZone.of(zone)).apply { setLocal(LocalDateTime(day, LocalTime(8, 0))) }

    private fun RepoFixture.local(h: Int, m: Int = 0, date: LocalDate = day): Long =
        LocalDateTime(date, LocalTime(h, m)).toInstant(zone).toEpochMilliseconds()

    private suspend fun RepoFixture.remind(title: String, h: Int, m: Int = 0): String =
        tasks.create(inbox, TaskDraft(title, reminder = ReminderSpec.At(local(h, m)))).id

    private suspend fun RepoFixture.plan(cap: Int = 60) = reminders.plan(cap)

    private fun ReminderDiff.summary() = schedule.map { it.title } to cancel

    private fun idOf(taskId: String) = "reminder:$taskId"

    // What's planned -------------------------------------------------------------------------

    @Test
    fun onlyOpenLiveTasksAndSubTasksAreThere() = runTest {
        val f = fixture()
        f.remind("open", 9)
        f.tasks.complete(f.remind("done", 9))
        f.tasks.delete(f.remind("deleted", 9))
        f.tasks.create(inbox, TaskDraft("no reminder", dueDate = day))
        val list = f.lists.create("Work").id
        f.tasks.create(list, TaskDraft("in a deleted list", reminder = ReminderSpec.At(f.local(9))))
        f.lists.delete(list)
        val parent = f.tasks.create(inbox, TaskDraft("parent")).id
        val sub = f.tasks.createSubtask(parent, "sub-task").id
        f.tasks.setReminder(sub, ReminderSpec.At(f.local(10)))
        f.tasks.setReminder(f.remind("cleared", 9), null)
        assertEquals(listOf("open", "sub-task"), f.plan().upcoming.map { it.title })
    }

    @Test
    fun aTimeZoneChangeReplansEveryReminderAtItsWallTime() = runTest {
        val f = fixture("Asia/Kolkata")
        val a = f.remind("absolute", 9)
        val b = f.tasks.create(inbox, TaskDraft("offset", dueDate = day, dueTime = LocalTime(10, 0), reminder = ReminderSpec.BeforeDue(30))).id
        val before = f.plan()
        assertEquals(listOf(f.local(9), f.local(9, 30)), before.upcoming.map { it.fireAtMillis })

        f.zone = TimeZone.of("Europe/London")
        val after = f.plan()
        assertEquals(listOf(f.local(9), f.local(9, 30)), after.upcoming.map { it.fireAtMillis })
        assertEquals(listOf(a, b), after.diffFrom(before).schedule.map { it.taskId })
        assertTrue(after.diffFrom(before).cancel.isEmpty())
    }

    // What Android's full-screen choices go by (8.9) ---------------------------------------------

    @Test
    fun aReminderCarriesItsListAndItsSeries() = runTest {
        val f = fixture()
        val work = f.lists.create("Work").id
        val once = f.remind("once", 9)
        val daily = f.tasks.create(
            work, TaskDraft("daily", dueDate = day, dueTime = LocalTime(10, 0), reminder = ReminderSpec.BeforeDue(0), rrule = "FREQ=DAILY"),
        ).id
        fun ReminderPlan.keys() = upcoming.map { Triple(it.title, it.listId, it.seriesKey) }
        assertEquals(listOf(Triple("once", inbox, once), Triple("daily", work, daily)), f.plan().keys())

        // Each next instance is a new task in the same series.
        repeat(2) {
            f.tasks.complete(f.plan().upcoming.first { it.title == "daily" }.taskId)
            val next = f.plan().upcoming.single { it.title == "daily" }
            assertTrue(next.taskId != daily)
            assertEquals(daily, next.seriesKey)
            assertEquals(daily, assertNotNull(f.tasks.detail(next.taskId).first()).task.seriesKey)
        }
    }

    @Test
    fun aMovedTaskIsScheduledAgainWithItsNewListAndOneThatStartsRepeatingIsNot() = runTest {
        val f = fixture()
        val work = f.lists.create("Work").id
        val a = f.remind("a", 9)
        val before = f.plan()
        f.tasks.setRepeat(a, "FREQ=DAILY")
        assertTrue(f.plan().diffFrom(before).isEmpty, "its series key was its own id already")
        f.tasks.move(a, work)
        val diff = f.plan().diffFrom(before)
        assertEquals(listOf("a") to emptyList(), diff.summary())
        assertEquals(work, diff.schedule.single().listId)
    }

    @Test
    fun openSeriesLeavesOutTheOnesThatAreOver() = runTest {
        val f = fixture()
        val open = f.remind("open", 9)
        val done = f.remind("done", 9)
        val deleted = f.remind("deleted", 9)
        val daily = f.tasks.create(inbox, TaskDraft("daily", dueDate = day, rrule = "FREQ=DAILY")).id
        f.remind("not asked about", 9)
        val completed = f.tasks.complete(done)
        f.tasks.delete(deleted)
        f.tasks.complete(daily)
        val keys = setOf(open, done, deleted, daily, "never existed")
        assertEquals(setOf(open, daily), f.reminders.openSeries(keys).first())
        f.history.undo(completed.undo)
        assertEquals(setOf(open, done, daily), f.reminders.openSeries(keys).first())
        assertEquals(emptySet(), f.reminders.openSeries(emptySet()).first())
    }

    // Diffs ------------------------------------------------------------------------------------

    @Test
    fun aDiffFromNothingSchedulesEverythingAndFromItselfNothing() = runTest {
        val f = fixture()
        f.remind("past", 7)
        f.remind("a", 9)
        f.remind("b", 10)
        val plan = f.plan()
        assertEquals(listOf("a", "b") to emptyList(), plan.diffFrom(ReminderPlan.EMPTY).summary())
        assertTrue(plan.diffFrom(plan).isEmpty)
        f.tick()
        f.tasks.create(inbox, TaskDraft("unrelated"))
        assertTrue(f.plan().diffFrom(plan).isEmpty)
    }

    @Test
    fun anEditReschedulesOnlyThatReminder() = runTest {
        val f = fixture()
        val a = f.remind("a", 9)
        f.remind("b", 10)
        var plan = f.plan()
        suspend fun diff(): ReminderDiff = f.plan().let { next -> next.diffFrom(plan).also { plan = next } }

        f.tasks.setReminder(a, ReminderSpec.At(f.local(11)))
        assertEquals(listOf(f.local(11)), diff().also { assertEquals(listOf("a") to emptyList(), it.summary()) }.schedule.map { it.fireAtMillis })
        f.tasks.setTitle(a, "renamed")
        assertEquals(listOf("renamed") to emptyList(), diff().summary())
        f.tasks.setDue(a, day, null)
        assertEquals(listOf("renamed") to emptyList(), diff().summary())
        f.tasks.setNotes(a, "not shown in a notification")
        assertTrue(diff().isEmpty)
        f.tasks.setReminder(a, null)
        assertEquals(emptyList<String>() to listOf(idOf(a)), diff().summary())
    }

    @Test
    fun anOffsetReminderFollowsTheDueTime() = runTest {
        val f = fixture()
        val a = f.tasks.create(inbox, TaskDraft("a", dueDate = day, dueTime = LocalTime(10, 0), reminder = ReminderSpec.BeforeDue(30))).id
        val plan = f.plan()
        f.tasks.setDue(a, day, LocalTime(12, 0))
        assertEquals(f.local(11, 30), f.plan().diffFrom(plan).schedule.single().fireAtMillis)
    }

    @Test
    fun aCompletionAndADeletionCancelAndUndoReschedules() = runTest {
        val f = fixture()
        val a = f.remind("a", 9)
        val b = f.remind("b", 10)
        val plan = f.plan()
        f.tick()
        val undo = f.tasks.complete(a).undo
        val completed = f.plan()
        assertEquals(emptyList<String>() to listOf(idOf(a)), completed.diffFrom(plan).summary())
        f.tasks.delete(b)
        val deleted = f.plan()
        assertEquals(emptyList<String>() to listOf(idOf(b)), deleted.diffFrom(completed).summary())
        f.history.undo(undo)
        assertEquals(listOf("a") to emptyList(), f.plan().diffFrom(deleted).summary())
    }

    @Test
    fun completingARecurringTaskCancelsItsReminderAndSchedulesTheNext() = runTest {
        val f = fixture()
        val a = f.tasks.create(
            inbox,
            TaskDraft("water plants", dueDate = day, reminder = ReminderSpec.BeforeDue(0), rrule = "FREQ=DAILY", repeatFrom = RepeatFrom.DUE),
        ).id
        val plan = f.plan()
        f.tasks.complete(a)
        val diff = f.plan().diffFrom(plan)
        assertEquals(listOf(idOf(a)), diff.cancel)
        val next = diff.schedule.single()
        assertEquals(SeriesIds.next(a), next.taskId)
        assertEquals(f.local(9, date = LocalDate(2026, 12, 4)), next.fireAtMillis)
    }

    @Test
    fun aFiredReminderStaysOnScreenUntilItsTaskIsDone() = runTest {
        val f = fixture()
        val a = f.remind("a", 9)
        val plan = f.plan()
        f.clock.set(f.local(9))
        val fired = f.plan()
        assertEquals(listOf(a), fired.elapsed.map { it.taskId })
        assertTrue(fired.diffFrom(plan).isEmpty)
        // Completed on the other device, arriving by sync: the shown notification goes.
        f.tasks.complete(a)
        assertEquals(listOf(idOf(a)), f.plan().diffFrom(fired).cancel)
        // The same when no plan was made between firing and completing.
        assertEquals(listOf(idOf(a)), f.plan().diffFrom(plan).cancel)
    }

    @Test
    fun aReminderMovedIntoThePastIsCancelled() = runTest {
        val f = fixture()
        val a = f.remind("a", 9)
        val plan = f.plan()
        f.tasks.setReminder(a, ReminderSpec.At(f.local(7)))
        assertEquals(emptyList<String>() to listOf(idOf(a)), f.plan().diffFrom(plan).summary())
    }

    @Test
    fun anEarlierReminderPushesOneOutOfTheCapAndBackIn() = runTest {
        val f = fixture()
        f.remind("a", 10)
        val b = f.remind("b", 11)
        val plan = f.plan(cap = 2)
        val c = f.remind("c", 9)
        val pushed = f.plan(cap = 2)
        assertEquals(listOf("c") to listOf(idOf(b)), pushed.diffFrom(plan).summary())
        f.tasks.delete(c)
        assertEquals(listOf("b") to listOf(idOf(c)), f.plan(cap = 2).diffFrom(pushed).summary())
    }

    /** A platform that only ever does what the diffs say, against 3 × 300 random edits, clock jumps and zone changes. */
    @Test
    fun followingTheDiffsAlwaysMatchesThePlan() = runTest {
        for (seed in 1..3) {
            val random = Random(seed)
            val f = fixture()
            val zones = listOf("Europe/London", "Asia/Kolkata", "America/New_York").map { TimeZone.of(it) }
            val ids = mutableListOf<String>()
            val pending = mutableMapOf<String, PlannedReminder>()
            val shown = mutableSetOf<String>()
            var plan = ReminderPlan.EMPTY
            repeat(300) { step ->
                val at = f.clock.nowMillis() + random.nextLong(-3, 20) * 3_600_000
                val id = ids.randomOrNull(random)?.takeIf { f.task(it).deleted_at == null }
                when (random.nextInt(10)) {
                    0, 1, 2 -> ids += f.tasks.create(inbox, TaskDraft("t$step", reminder = ReminderSpec.At(at))).id
                    3 -> if (id != null) f.tasks.setReminder(id, ReminderSpec.At(at))
                    4 -> if (id != null) f.tasks.complete(id)
                    5 -> if (id != null) f.tasks.uncomplete(id)
                    6 -> if (id != null) f.tasks.delete(id)
                    7 -> if (id != null) f.reminders.snooze(id, random.nextInt(1, 200))
                    8 -> f.zone = zones.random(random)
                    else -> f.clock.advanceMillis(random.nextLong(6 * 3_600_000))
                }
                // Alarms that came due go off.
                val due = pending.values.filter { it.fireAtMillis <= f.clock.nowMillis() }
                due.forEach { pending -= it.notificationId; shown += it.notificationId }

                val next = f.plan(cap = 8)
                val diff = next.diffFrom(plan)
                plan = next
                for (c in diff.cancel) { pending -= c; shown -= c }
                for (s in diff.schedule) { shown -= s.notificationId; pending[s.notificationId] = s }

                assertEquals(next.upcoming, pending.values.sortedWith(compareBy({ it.fireAtMillis }, { it.taskId })), "seed $seed step $step")
                assertTrue(next.elapsed.map { it.notificationId }.containsAll(shown), "seed $seed step $step: a stale notification is on screen")
                assertTrue(diff.cancel.none { c -> diff.schedule.any { it.notificationId == c } })
            }
        }
    }

    // Actions ------------------------------------------------------------------------------------

    @Test
    fun snoozeDelaysTheReminderAndLeavesItAsItWasSet() = runTest {
        val f = fixture()
        val a = f.tasks.create(inbox, TaskDraft("a", dueDate = day, dueTime = LocalTime(10, 0), reminder = ReminderSpec.BeforeDue(30))).id
        val before = f.plan()
        val row = f.task(a)
        f.clock.set(f.local(9, 30))
        f.assertUndoable { f.reminders.snooze(a, 10) }
        f.clock.set(f.local(9, 31))
        f.reminders.snooze(a, 60)
        val diff = f.plan().diffFrom(before)
        assertEquals(listOf(f.local(10, 31)), diff.schedule.map { it.fireAtMillis })
        assertTrue(diff.cancel.isEmpty())
        // Only the snooze was written.
        assertEquals(row.copy(snoozed_until = f.local(10, 31), updated_at = f.clock.nowMillis()), f.task(a))
        assertFailsWith<IllegalArgumentException> { f.reminders.snooze(a, 0) }
    }

    @Test
    fun snoozingARecurringTaskNeverChangesLaterReminders() = runTest {
        val tomorrow = LocalDate(2026, 12, 4)
        for (repeatFrom in RepeatFrom.entries) {
            for (offset in listOf(true, false)) {
                // Snoozed by 10 minutes, for hours, and past midnight.
                for (snoozes in listOf(listOf(10), listOf(10, 60, 60), listOf(16 * 60))) {
                    val f = fixture()
                    f.clock.set(f.local(8))
                    val reminder = if (offset) ReminderSpec.BeforeDue(0) else ReminderSpec.At(f.local(9))
                    val a = f.tasks.create(inbox, TaskDraft("a", dueDate = day, reminder = reminder, rrule = "FREQ=DAILY", repeatFrom = repeatFrom)).id
                    f.clock.set(f.local(9))
                    for (m in snoozes) {
                        f.reminders.snooze(a, m)
                        f.clock.set(f.task(a).snoozed_until!!)
                    }
                    // Completed on the day it was due: only the last snooze reaches past midnight.
                    if (snoozes == listOf(16 * 60)) f.clock.set(f.local(23))
                    var id = a
                    repeat(3) { n ->
                        id = assertNotNull(f.reminders.complete(id)?.nextInstanceId)
                        val date = LocalDate.fromEpochDays(tomorrow.toEpochDays() + n)
                        assertNull(f.task(id).snoozed_until)
                        val what = "$repeatFrom offset=$offset $snoozes, instance $n"
                        assertEquals(listOf(f.local(9, date = date)), f.plan().upcoming.map { it.fireAtMillis }, what)
                        f.clock.set(f.local(9, 5, date))
                    }
                }
            }
        }
    }

    @Test
    fun aSnoozePastMidnightDoesntShiftTheNextReminderByADay() = runTest {
        val f = fixture()
        val a = f.tasks.create(inbox, TaskDraft("a", dueDate = day, reminder = ReminderSpec.At(f.local(9)), rrule = "FREQ=DAILY")).id
        f.clock.set(f.local(23, 55))
        f.reminders.snooze(a, 60)
        val fourth = LocalDate(2026, 12, 4)
        assertEquals(listOf(f.local(0, 55, fourth)), f.plan().upcoming.map { it.fireAtMillis })
        f.clock.set(f.local(1, 0, fourth))
        f.reminders.complete(a)
        assertEquals(listOf(f.local(9, 0, fourth)), f.plan().upcoming.map { it.fireAtMillis })
    }

    @Test
    fun anInstanceThatComesBackAfterAnUndoIsntSnoozed() = runTest {
        val f = fixture()
        val a = f.tasks.create(inbox, TaskDraft("a", dueDate = day, reminder = ReminderSpec.BeforeDue(0), rrule = "FREQ=DAILY")).id
        val done = f.tasks.complete(a)
        val next = done.nextInstanceId!!
        f.reminders.snooze(next, 10)
        f.tick()
        f.history.undo(done.undo)
        f.tick()
        f.tasks.complete(a)
        assertNull(f.task(next).deleted_at)
        assertNull(f.task(next).snoozed_until)
    }

    @Test
    fun settingMovingOrClearingTheReminderEndsTheSnooze() = runTest {
        val f = fixture()
        val offset = f.tasks.create(inbox, TaskDraft("offset", dueDate = day, dueTime = LocalTime(9, 0), reminder = ReminderSpec.BeforeDue(0))).id
        val absolute = f.remind("absolute", 9)
        f.clock.set(f.local(9))
        suspend fun snoozed(id: String, edit: suspend () -> Any): Boolean {
            f.reminders.snooze(id, 180)
            f.tick()
            edit()
            return f.task(id).snoozed_until != null
        }
        // Edits that leave the reminder where it is keep the snooze.
        assertTrue(snoozed(offset) { f.tasks.setTitle(offset, "renamed") })
        assertTrue(snoozed(offset) { f.tasks.setDue(offset, day, LocalTime(9, 0)) })
        assertTrue(snoozed(absolute) { f.tasks.setDue(absolute, LocalDate(2026, 12, 9), null) })
        // Edits that move it don't.
        assertTrue(!snoozed(offset) { f.tasks.setDue(offset, day, LocalTime(10, 0)) })
        assertTrue(!snoozed(absolute) { f.tasks.setReminder(absolute, ReminderSpec.At(f.local(10))) })
        assertEquals(listOf(f.local(10), f.local(10)), f.plan().upcoming.map { it.fireAtMillis })
        assertTrue(!snoozed(absolute) { f.tasks.setReminder(absolute, null) })
        assertTrue(!snoozed(offset) { f.tasks.setDue(offset, null, null) })
        assertEquals(ReminderPlan.EMPTY, f.plan())
    }

    @Test
    fun aReminderRescheduledOfflineBeatsAnEarlierSnooze() = runTest {
        val relay = Relay()
        val mac = fixture()
        val phone = fixture()
        val a = mac.remind("a", 9)
        mac.sync(relay)
        phone.sync(relay)
        listOf(mac, phone).forEach { it.clock.set(it.local(9)) }
        phone.reminders.snooze(a, 10)
        // The Mac never saw the snooze, so it has nothing to clear.
        mac.tick()
        mac.tasks.setReminder(a, ReminderSpec.At(mac.local(15)))
        for (d in listOf(mac, phone, mac)) d.sync(relay)
        for (d in listOf(mac, phone)) assertEquals(listOf(d.local(15)), d.plan().upcoming.map { it.fireAtMillis })
    }

    @Test
    fun snoozingInTheRepeatedHourRingsAfterTheSnoozeTime() = runTest {
        val f = fixture()
        // 25 Oct 2026, 01:25 GMT: the second 01:25 that night.
        f.clock.set(kotlin.time.Instant.parse("2026-10-25T01:25:00Z").toEpochMilliseconds())
        val a = f.tasks.create(inbox, TaskDraft("a", reminder = ReminderSpec.At(f.clock.nowMillis()))).id
        f.reminders.snooze(a, 10)
        assertEquals(f.clock.nowMillis() + 600_000, f.plan().upcoming.single().fireAtMillis)
    }

    @Test
    fun aSnoozeSyncsSoTheOtherDeviceRingsAgain() = runTest {
        val relay = Relay()
        val mac = fixture()
        val phone = fixture()
        val a = mac.remind("a", 9)
        mac.sync(relay)
        phone.sync(relay)
        listOf(mac, phone).forEach { it.clock.set(it.local(9, 1)) }
        val shown = phone.plan()
        mac.reminders.snooze(a, 10)
        mac.sync(relay)
        phone.sync(relay)
        assertEquals(listOf(phone.local(9, 11)), phone.plan().diffFrom(shown).schedule.map { it.fireAtMillis })
        // Completing on one cancels the other's at its next sync.
        val pending = mac.plan()
        phone.tick()
        assertNotNull(phone.reminders.complete(a))
        phone.sync(relay)
        mac.sync(relay)
        assertEquals(listOf(idOf(a)), mac.plan().diffFrom(pending).cancel)
    }

    @Test
    fun completeFromANotificationLeavesSubTasksAndCreatesTheNextInstance() = runTest {
        val f = fixture()
        val a = f.tasks.create(inbox, TaskDraft("a", dueDate = day, reminder = ReminderSpec.BeforeDue(0), rrule = "FREQ=DAILY")).id
        val sub = f.tasks.createSubtask(a, "sub").id
        f.tick()
        val done = assertNotNull(f.reminders.complete(a))
        assertEquals(SeriesIds.next(a), done.nextInstanceId)
        assertEquals(listOf(sub), done.openSubtaskIds)
        assertNotNull(f.task(a).completed_at)
        assertNull(f.task(sub).completed_at)
        f.history.undo(done.undo)
        assertNull(f.task(a).completed_at)
        assertNotNull(f.task(SeriesIds.next(a)).deleted_at)
    }

    @Test
    fun actionsOnAStaleNotificationDoNothing() = runTest {
        val f = fixture()
        val done = f.remind("done", 9).also { f.tasks.complete(it) }
        val deleted = f.remind("deleted", 9).also { f.tasks.delete(it) }
        val cleared = f.remind("cleared", 9).also { f.tasks.setReminder(it, null) }
        f.tick()
        val before = f.dump()
        val log = f.logSize()
        for (id in listOf(done, deleted, "missing")) {
            assertTrue(f.reminders.snooze(id, 10).isEmpty)
            assertNull(f.reminders.complete(id))
        }
        assertTrue(f.reminders.snooze(cleared, 10).isEmpty)
        assertEquals(before, f.dump())
        assertEquals(log, f.logSize())
    }

    // The Flow ---------------------------------------------------------------------------------------

    @Test
    fun plansReEmitAfterWritesAndZoneChangesAndNotOtherwise() = runTest {
        val f = fixture("Asia/Kolkata")
        val plans = record(f.reminders.plans(60))
        assertEquals(ReminderPlan.EMPTY, plans.last)
        val a = f.remind("a", 9)
        assertEquals(listOf("a"), plans.last.upcoming.map { it.title })
        val count = plans.count
        f.tasks.create(inbox, TaskDraft("unrelated"))
        f.dates.timeChanged()
        assertEquals(count, plans.count)

        // Same date, new zone: the day views don't change, but the reminder does.
        f.zone = TimeZone.of("Europe/London")
        f.dates.timeChanged()
        assertEquals(f.local(9), plans.last.upcoming.single().fireAtMillis)

        f.clock.set(f.local(9))
        f.dates.timeChanged()
        assertEquals(listOf(a), plans.last.elapsed.map { it.taskId })
        f.tasks.complete(a)
        assertEquals(ReminderPlan.EMPTY, plans.last)
    }
}
