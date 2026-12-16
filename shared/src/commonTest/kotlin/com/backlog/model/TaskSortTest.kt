package com.backlog.model

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The list sort's rules (D46, 1.13), on hand-made rows and times. */
class TaskSortTest {
    private val todo = TaskStatus(TaskStatus.TODO_ID, "TODO", StatusCategory.OPEN, "a")
    private val done = TaskStatus(TaskStatus.DONE_ID, "DONE", StatusCategory.DONE, "d")
    private val list = TaskList("list", "List", ListColor.SKY, null, "a0", isInbox = false)

    private fun task(
        id: String,
        sortKey: String,
        title: String = id,
        due: LocalDate? = null,
        time: LocalTime? = null,
        completed: Boolean = false,
    ) = TaskSummary(
        TaskItem(
            id, "list", null, title, null, Priority.NONE, due, time, null, null, RepeatFrom.DUE, null,
            if (completed) 1L else null, sortKey,
        ),
        progress = null,
        status = if (completed) done else todo,
    )

    private fun contents(open: List<TaskSummary>, completed: List<TaskSummary> = emptyList(), times: Map<String, TaskTimes> = emptyMap()) =
        ListContents(list, open, completed, listOf(todo, done), times)

    private fun ListContents.openIds() = open.map { it.task.id }

    private fun ListContents.completedIds() = completed.map { it.task.id }

    private fun times(created: Long, modified: Long = created, status: Long = created) = TaskTimes(created, modified, status)

    // Manual order is a, b, c, d (sort_key); each date sort ranks them differently.
    private val a = task("a", "a1")
    private val b = task("b", "a2")
    private val c = task("c", "a3")
    private val d = task("d", "a4")
    private val dated = contents(
        listOf(a, b, c, d),
        times = mapOf(
            "a" to times(created = 300, modified = 100, status = 200),
            "b" to times(created = 100, modified = 400, status = 300),
            "c" to times(created = 400, modified = 200, status = 100),
            "d" to times(created = 200, modified = 300, status = 400),
        ),
    )

    @Test
    fun manualKeepsTheListsOrderAndIsTheDefault() {
        assertEquals(TaskSort.MANUAL, TaskSort())
        assertTrue(TaskSort.MANUAL.isManual)
        assertTrue(TaskSort.MANUAL.allowsDrag)
        assertSame(dated, dated.sorted(TaskSort.MANUAL))
        assertNull(TaskSort.MANUAL.directionLabel)
        assertEquals(TaskSort.MANUAL, TaskSort.MANUAL.reversed())
    }

    @Test
    fun eachDateSortGoesBothWaysAndDefaultsToNewestFirst() {
        val expected = mapOf(
            SortBy.CREATED to listOf("c", "a", "d", "b"),
            SortBy.MODIFIED to listOf("b", "d", "c", "a"),
            SortBy.STATUS_CHANGED to listOf("d", "b", "a", "c"),
        )
        for ((by, newestFirst) in expected) {
            val sort = TaskSort.of(by)
            assertFalse(sort.ascending, "$by defaults to newest first")
            assertFalse(sort.allowsDrag, "$by doesn't allow dragging")
            assertEquals("Newest first", sort.directionLabel)
            assertEquals(newestFirst, dated.sorted(sort).openIds(), "$by, newest first")
            assertEquals("Oldest first", sort.reversed().directionLabel)
            assertEquals(newestFirst.reversed(), dated.sorted(sort.reversed()).openIds(), "$by, oldest first")
        }
    }

    @Test
    fun tiesGoByTheListsOrderInEitherDirection() {
        // b and d share every time; c and a share every time; b, d are newer.
        val tied = contents(
            listOf(a, b, c, d),
            times = mapOf("a" to times(100), "b" to times(200), "c" to times(100), "d" to times(200)),
        )
        for (by in listOf(SortBy.CREATED, SortBy.MODIFIED, SortBy.STATUS_CHANGED)) {
            assertEquals(listOf("b", "d", "a", "c"), tied.sorted(TaskSort(by, ascending = false)).openIds(), "$by, newest first")
            assertEquals(listOf("a", "c", "b", "d"), tied.sorted(TaskSort(by, ascending = true)).openIds(), "$by, oldest first")
        }

        // Equal sort keys (two devices inserting at the same spot) fall to the id (D8).
        val x = task("x", "a5")
        val y = task("y", "a5")
        val sameKey = contents(listOf(y, x), times = mapOf("x" to times(1), "y" to times(1)))
        assertEquals(listOf("x", "y"), sameKey.sorted(TaskSort.of(SortBy.CREATED)).openIds())
        assertEquals(listOf("x", "y"), sameKey.sorted(TaskSort(SortBy.CREATED, ascending = true)).openIds())
    }

    @Test
    fun titleIgnoresCaseAndAccentsAndTiesGoByTheListsOrder() {
        val rows = listOf(
            task("1", "a1", "zebra"),
            task("2", "a2", "Éclair"),
            task("3", "a3", "apple"),
            task("4", "a4", "eclair"),
            task("5", "a5", "Apple"),
            task("6", "a6", "Øresund"),
            task("7", "a7", "Straße"),
            task("8", "a8", "strasse"),
            task("9", "a9", "Ecole"),
        )
        val sort = TaskSort.of(SortBy.TITLE)
        assertTrue(sort.ascending, "Title defaults to A–Z")
        assertEquals("A–Z", sort.directionLabel)
        assertEquals("Z–A", sort.reversed().directionLabel)
        // apple = Apple, éclair = eclair, Straße = strasse: each pair stays in manual order.
        assertEquals(listOf("3", "5", "2", "4", "9", "6", "7", "8", "1"), contents(rows).sorted(sort).openIds())
        assertEquals(listOf("1", "7", "8", "6", "9", "2", "4", "3", "5"), contents(rows).sorted(sort.reversed()).openIds())
    }

    @Test
    fun theFoldIsCaseAndAccentFree() {
        assertEquals("ecole", foldForSort("ÉCOLE"))
        assertEquals("creme brulee", foldForSort("Crème Brûlée"))
        assertEquals("strasse", foldForSort("Straße"))
        assertEquals("oresund", foldForSort("Øresund"))
        assertEquals("aeroskobing", foldForSort("Ærøskøbing"))
        assertEquals("lodz", foldForSort("Łódź"))
        assertEquals("pho", foldForSort("Phở"))
        assertEquals("i", foldForSort("İ"), "Turkish dotted capital I: lower case adds a combining dot, which goes")
        assertEquals("ecole", foldForSort("école"), "already decomposed")
        assertEquals("αθηνα", foldForSort("Αθήνα"))
        assertEquals("еж", foldForSort("Ёж"))
        assertEquals("buy milk 🥛", foldForSort("Buy milk 🥛"))
    }

    @Test
    fun dueDateGoesByDayThenAllDayThenTimeWithUndatedTasksLastEitherWay() {
        val mon = LocalDate(2026, 12, 14)
        val tue = LocalDate(2026, 12, 15)
        val rows = listOf(
            task("undated1", "a1"),
            task("tue-9", "a2", due = tue, time = LocalTime(9, 0)),
            task("mon-17", "a3", due = mon, time = LocalTime(17, 0)),
            task("tue-allday", "a4", due = tue),
            task("undated2", "a5"),
            task("mon-8", "a6", due = mon, time = LocalTime(8, 0)),
            task("mon-allday", "a7", due = mon),
            task("mon-allday2", "a8", due = mon),
        )
        val sort = TaskSort.of(SortBy.DUE_DATE)
        assertTrue(sort.ascending, "Due date defaults to soonest first")
        assertEquals("Soonest first", sort.directionLabel)
        assertEquals(
            listOf("mon-allday", "mon-allday2", "mon-8", "mon-17", "tue-allday", "tue-9", "undated1", "undated2"),
            contents(rows).sorted(sort).openIds(),
        )
        assertEquals("Latest first", sort.reversed().directionLabel)
        assertEquals(
            listOf("tue-9", "tue-allday", "mon-17", "mon-8", "mon-allday", "mon-allday2", "undated1", "undated2"),
            contents(rows).sorted(sort.reversed()).openIds(),
        )
    }

    @Test
    fun theCompletedGroupIsSortedTooAndTheGroupsStayApart() {
        val oldDone = task("old-done", "a1", completed = true)
        val newDone = task("new-done", "a2", completed = true)
        val open = task("open", "a3")
        val shown = contents(
            listOf(open),
            listOf(oldDone, newDone),
            mapOf("old-done" to times(100), "new-done" to times(300), "open" to times(200)),
        )
        val sorted = shown.sorted(TaskSort.of(SortBy.CREATED))
        assertEquals(listOf("open"), sorted.openIds())
        assertEquals(listOf("new-done", "old-done"), sorted.completedIds())
        assertEquals(listOf("old-done", "new-done"), shown.sorted(TaskSort(SortBy.CREATED, ascending = true)).completedIds())
    }

    @Test
    fun theSortOrdersWhatTheFilterKept() {
        val today = LocalDate(2026, 12, 14)
        val shown = contents(
            listOf(task("a", "a1", due = today), task("b", "a2"), task("c", "a3", due = today)),
            times = mapOf("a" to times(1), "b" to times(3), "c" to times(2)),
        )
        val days = FilterDays.of(today, DayOfWeek.MONDAY)
        val result = shown.filtered(TaskFilter(due = DueFilter.TODAY), days).sorted(TaskSort.of(SortBy.CREATED))
        assertEquals(listOf("c", "a"), result.openIds())
    }

    @Test
    fun aRowWithoutTimesFallsBackToItsUuidV7() {
        val v7 = "017f22e2-79b0-7cc3-98c4-dc0c0c07398f" // RFC 9562's example: 1645557742000 ms
        assertEquals(TaskTimes(1_645_557_742_000, 1_645_557_742_000, 1_645_557_742_000), contents(emptyList()).timesOf(v7))
        assertEquals(TaskTimes(0, 0, 0), contents(emptyList()).timesOf("not-a-uuid"))
    }

    @Test
    fun encodeAndDecodeRoundTrip() {
        val all = SortBy.entries.flatMap { listOf(TaskSort(it, true), TaskSort(it, false)) }.map { if (it.isManual) TaskSort.MANUAL else it }
        for (sort in all) assertEquals(sort, TaskSort.decode(sort.encode()), sort.encode())
        assertEquals("manual", TaskSort.MANUAL.encode())
        assertEquals("created:desc", TaskSort.of(SortBy.CREATED).encode())
        assertEquals("title:asc", TaskSort.of(SortBy.TITLE).encode())
        assertEquals(TaskSort.MANUAL, TaskSort.decode(null))
        assertEquals(TaskSort.MANUAL, TaskSort.decode(""))
        assertEquals(TaskSort.MANUAL, TaskSort.decode("priority:asc"), "unknown sorts are Manual")
        assertEquals(TaskSort.MANUAL, TaskSort.decode("manual:desc"))
        assertEquals(TaskSort.of(SortBy.DUE_DATE), TaskSort.decode("due"), "no direction is the default")
        assertEquals(TaskSort.of(SortBy.MODIFIED), TaskSort.decode("modified:sideways"))
    }
}
