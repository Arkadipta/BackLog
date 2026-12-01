package com.backlog.remind

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** When each reminder fires (D6, D7), and which ones a plan holds. */
@OptIn(ExperimentalTime::class)
class ReminderPlannerTest {
    private val london = TimeZone.of("Europe/London")
    private val newYork = TimeZone.of("America/New_York")
    private val kolkata = TimeZone.of("Asia/Kolkata")

    private fun utc(text: String): Long = Instant.parse(text).toEpochMilliseconds()

    private fun wall(text: String, zone: TimeZone): Long = LocalDateTime.parse(text).toInstant(zone).toEpochMilliseconds()

    private fun at(millis: Long, zone: String?, id: String = "t") = ReminderRow(id, id, null, null, zone, millis, null)

    /** An offset reminder whose stored `reminder_at` is wrong on purpose: only the due time counts. */
    private fun before(minutes: Long, date: String, time: Long?, zone: TimeZone = london) =
        ReminderRow("t", "t", date, time, zone.id, 0, minutes)

    private fun assertFires(expectedUtc: String, row: ReminderRow, zone: TimeZone) =
        assertEquals(expectedUtc, Instant.fromEpochMilliseconds(assertNotNull(ReminderPlanner.fireAt(row, zone))).toString())

    // DST ---------------------------------------------------------------------------------

    @Test
    fun onASpringForwardDayWallTimesHold() {
        // London, 29 Mar 2026: 01:00 GMT becomes 02:00 BST.
        assertFires("2026-03-28T09:00:00Z", at(wall("2026-03-28T09:00", london), london.id), london)
        assertFires("2026-03-29T08:00:00Z", at(wall("2026-03-29T09:00", london), london.id), london)
        assertFires("2026-03-29T07:30:00Z", before(30, "2026-03-29", 9 * 60), london)
        // All-day: 09:00. A day before counts 24 hours, so it's 08:00 on the 28th.
        assertFires("2026-03-29T08:00:00Z", before(0, "2026-03-29", null), london)
        assertFires("2026-03-28T08:00:00Z", before(24 * 60, "2026-03-29", null), london)
        // New York, 8 Mar 2026: 02:00 EST becomes 03:00 EDT.
        assertFires("2026-03-08T13:00:00Z", at(wall("2026-03-08T09:00", newYork), newYork.id), newYork)
        assertFires("2026-03-08T12:00:00Z", before(60, "2026-03-08", 9 * 60, newYork), newYork)
    }

    @Test
    fun aTimeInsideTheGapResolvesForward() {
        // 01:30 doesn't exist in London on 29 Mar, so it's 02:30 BST. Every path agrees.
        assertFires("2026-03-29T01:30:00Z", before(0, "2026-03-29", 90), london)
        assertFires("2026-03-29T01:00:00Z", before(30, "2026-03-29", 90), london)
        assertFires("2026-03-29T01:30:00Z", at(wall("2026-03-29T01:30", kolkata), kolkata.id), london)
        assertFires("2026-03-29T01:30:00Z", at(wall("2026-03-29T01:30", london), london.id), london)
        // 02:30 doesn't exist in New York on 8 Mar, so it's 03:30 EDT.
        assertFires("2026-03-08T07:30:00Z", before(0, "2026-03-08", 150, newYork), newYork)
        assertFires("2026-03-08T07:30:00Z", at(wall("2026-03-08T02:30", kolkata), kolkata.id), newYork)
    }

    @Test
    fun onAFallBackDayWallTimesHold() {
        // London, 25 Oct 2026: 02:00 BST becomes 01:00 GMT.
        assertFires("2026-10-24T08:00:00Z", at(wall("2026-10-24T09:00", london), london.id), london)
        assertFires("2026-10-25T09:00:00Z", at(wall("2026-10-25T09:00", london), london.id), london)
        assertFires("2026-10-25T08:30:00Z", before(30, "2026-10-25", 9 * 60), london)
        assertFires("2026-10-25T09:00:00Z", at(wall("2026-10-25T09:00", kolkata), kolkata.id), london)
        // New York, 1 Nov 2026: 02:00 EDT becomes 01:00 EST.
        assertFires("2026-11-01T14:00:00Z", before(0, "2026-11-01", 9 * 60, newYork), newYork)
    }

    @Test
    fun aTimeThatHappensTwiceKeepsItsOwnInstantInItsZone() {
        // Snoozing at 01:25 GMT for 5 minutes must ring in 5 minutes, not an hour ago.
        assertFires("2026-10-25T00:30:00Z", at(utc("2026-10-25T00:30:00Z"), london.id), london)
        assertFires("2026-10-25T01:30:00Z", at(utc("2026-10-25T01:30:00Z"), london.id), london)
        // A zone under another name, with the same rules, counts as the same zone.
        assertFires("2026-10-25T01:30:00Z", at(utc("2026-10-25T01:30:00Z"), "Europe/Jersey"), london)
        // From elsewhere the wall time is ambiguous: the first 01:30.
        assertFires("2026-10-25T00:30:00Z", at(wall("2026-10-25T01:30", kolkata), kolkata.id), london)
        assertFires("2026-10-25T00:30:00Z", before(0, "2026-10-25", 90), london)
    }

    // Zones -------------------------------------------------------------------------------

    @Test
    fun aTimeZoneChangeKeepsTheWallTime() {
        val absolute = at(wall("2026-12-03T09:00", kolkata), kolkata.id)
        assertFires("2026-12-03T03:30:00Z", absolute, kolkata)
        assertFires("2026-12-03T09:00:00Z", absolute, london)
        assertFires("2026-12-03T14:00:00Z", absolute, newYork)

        val offset = before(30, "2026-12-03", 9 * 60 + 30, kolkata)
        assertFires("2026-12-03T03:30:00Z", offset, kolkata)
        assertFires("2026-12-03T09:00:00Z", offset, london)

        val allDay = before(0, "2026-12-03", null, kolkata)
        assertFires("2026-12-03T03:30:00Z", allDay, kolkata)
        assertFires("2026-12-03T09:00:00Z", allDay, london)
    }

    @Test
    fun withoutAUsableZoneAnAbsoluteReminderIsAFixedInstant() {
        for (zone in listOf(null, "", "Mars/Olympus")) {
            assertFires("2026-12-03T09:00:00Z", at(utc("2026-12-03T09:00:00Z"), zone), kolkata)
        }
    }

    // Odd stored values, which a merge or a newer version can leave -------------------------

    @Test
    fun anOffsetFollowsTheDueTimeEvenIfReminderAtDisagrees() {
        assertFires("2026-12-03T08:30:00Z", before(30, "2026-12-03", 9 * 60), london)
        // No due date left to follow: reminder_at stands.
        val orphan = ReminderRow("t", "t", null, null, london.id, utc("2026-12-03T10:00:00Z"), 30)
        assertFires("2026-12-03T10:00:00Z", orphan, london)
        val badDate = ReminderRow("t", "t", "someday", null, london.id, utc("2026-12-03T10:00:00Z"), 30)
        assertFires("2026-12-03T10:00:00Z", badDate, london)
        // A due time out of range reads as all-day.
        assertFires("2026-12-03T09:00:00Z", before(0, "2026-12-03", 5000), london)
    }

    @Test
    fun anUnusableTimeNeverBreaksThePlan() {
        val rows = listOf(
            at(Long.MAX_VALUE, kolkata.id, "max"),
            at(Long.MIN_VALUE, kolkata.id, "min"),
            ReminderRow("far", "far", "+999999999-12-31", null, london.id, 0, 0),
            ReminderRow("huge", "huge", "2026-12-03", null, london.id, 0, Long.MAX_VALUE / 2),
            at(utc("2026-12-03T09:00:00Z"), london.id, "good"),
        )
        val plan = ReminderPlanner.plan(rows, utc("2026-12-03T08:00:00Z"), london, cap = 60)
        assertEquals(listOf("good"), plan.upcoming.map { it.taskId })
    }

    @Test
    fun aSnoozeOnlyDelaysAndIsAFixedInstant() {
        fun fires(snoozedUntil: String, zone: TimeZone) = Instant.fromEpochMilliseconds(
            ReminderPlanner.firesAt(ReminderRow("t", "t", null, null, kolkata.id, wall("2026-12-03T09:00", kolkata), null, utc(snoozedUntil)), zone)!!,
        ).toString()
        assertEquals("2026-12-03T03:40:00Z", fires("2026-12-03T03:40:00Z", kolkata))
        assertEquals("2026-12-03T10:00:00Z", fires("2026-12-03T10:00:00Z", london))
        // Earlier than the reminder: it changes nothing.
        assertEquals("2026-12-03T03:30:00Z", fires("2026-12-03T03:00:00Z", kolkata))
        assertEquals("2026-12-03T09:00:00Z", fires("2026-12-03T03:40:00Z", london))
    }

    // The window and the cap -----------------------------------------------------------------

    @Test
    fun theWindowStartsAfterNowAndEndsFourteenDaysLater() {
        val now = utc("2026-12-01T12:00:00Z")
        val end = now + 14L * 24 * 60 * 60 * 1000
        val rows = listOf(now - 1, now, now + 1, end, end + 1).map { at(it, "UTC", id = "${it - now}") }
        val plan = ReminderPlanner.plan(rows.reversed(), now, TimeZone.UTC, cap = 60)
        assertEquals(listOf(now - 1, now), plan.elapsed.map { it.fireAtMillis })
        assertEquals(listOf(now + 1, end), plan.upcoming.map { it.fireAtMillis })
    }

    @Test
    fun theWindowIsJudgedByTheInstantInTheDevicesZone() {
        // 09:00 in Kolkata has passed at 05:00Z, but 09:00 in London hasn't.
        val row = at(wall("2026-12-03T09:00", kolkata), kolkata.id)
        val now = utc("2026-12-03T05:00:00Z")
        assertEquals(1, ReminderPlanner.plan(listOf(row), now, kolkata, cap = 60).elapsed.size)
        assertEquals(1, ReminderPlanner.plan(listOf(row), now, london, cap = 60).upcoming.size)
    }

    @Test
    fun theCapKeepsTheEarliestAndTiesGoByTaskId() {
        val now = utc("2026-12-01T12:00:00Z")
        val rows = (1..100).map { at(now + (101 - it) * 60_000L, "UTC", id = "t$it") } +
            listOf("b", "c", "a").map { at(now + 30_000, "UTC", id = it) } +
            at(now - 1, "UTC", id = "past")
        val plan = ReminderPlanner.plan(rows, now, TimeZone.UTC, cap = 60)
        assertEquals(listOf("a", "b", "c") + (100 downTo 44).map { "t$it" }, plan.upcoming.map { it.taskId })
        // Elapsed ones don't use up the cap.
        assertEquals(listOf("past"), plan.elapsed.map { it.taskId })
        assertTrue(ReminderPlanner.plan(rows, now, TimeZone.UTC, cap = 0).upcoming.isEmpty())
        assertFailsWith<IllegalArgumentException> { ReminderPlanner.plan(rows, now, TimeZone.UTC, cap = -1) }
    }

    @Test
    fun aReminderCarriesWhatItsNotificationShows() {
        val row = ReminderRow("id-1", "Call bank", "2026-12-03", 17 * 60, "UTC", 0, 30)
        val r = ReminderPlanner.plan(listOf(row), utc("2026-12-03T00:00:00Z"), TimeZone.UTC, cap = 1).upcoming.single()
        assertEquals("reminder:id-1", r.notificationId)
        assertEquals("Call bank", r.title)
        assertEquals("2026-12-03", r.dueDate.toString())
        assertEquals("17:00", r.dueTime.toString())
        assertNull(ReminderPlanner.plan(listOf(at(utc("2026-12-03T01:00:00Z"), "UTC")), utc("2026-12-03T00:00:00Z"), TimeZone.UTC, 1).upcoming.single().dueDate)
    }
}
