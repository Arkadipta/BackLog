package com.backlog.model

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The list filter's rules (5.8, D41), shared since 5.13 (D43). */
class TaskFilterTest {
    private val todo = TaskStatus(TaskStatus.TODO_ID, "TODO", StatusCategory.OPEN, "a")
    private val ongoing = TaskStatus("ongoing", "ONGOING", StatusCategory.ACTIVE, "b")
    private val waiting = TaskStatus("waiting", "WAITING", StatusCategory.STALLED, "c")
    private val done = TaskStatus(TaskStatus.DONE_ID, "DONE", StatusCategory.DONE, "d")
    private val cancelled = TaskStatus("cancelled", "CANCELLED", StatusCategory.CANCELLED, "e")
    private val home = ContextItem("home", "home")
    private val phone = ContextItem("phone", "phone")

    /** Sunday 13 Dec 2026; 12 Dec was a Saturday. */
    private val sunday = LocalDate(2026, 12, 13)
    private val monday = LocalDate(2026, 12, 14)

    private fun task(
        id: String,
        status: TaskStatus = todo,
        due: LocalDate? = null,
        contexts: List<ContextItem> = emptyList(),
        priority: Priority = Priority.NONE,
    ) = TaskSummary(
        TaskItem(
            id, "list", null, id, null, priority, due, null, null, null, RepeatFrom.DUE, null,
            if (status.category.isClosed) 1L else null, id,
        ),
        progress = null,
        contexts = contexts,
        status = status,
    )

    private fun days(today: LocalDate, first: DayOfWeek = DayOfWeek.MONDAY) = FilterDays.of(today, first)

    @Test
    fun optionsInAGroupAreAlternatives() {
        val filter = TaskFilter(statusIds = setOf("ongoing", "waiting"))
        assertTrue(filter.matches(task("a", ongoing), days(sunday)))
        assertTrue(filter.matches(task("b", waiting), days(sunday)))
        assertFalse(filter.matches(task("c", todo), days(sunday)))

        val contexts = TaskFilter(contextIds = setOf("home", "phone"))
        assertTrue(contexts.matches(task("d", contexts = listOf(phone)), days(sunday)))
        assertTrue(contexts.matches(task("e", contexts = listOf(home, phone)), days(sunday)))
        assertFalse(contexts.matches(task("f"), days(sunday)))
    }

    @Test
    fun everyGroupThatIsOnMustMatch() {
        val filter = TaskFilter(setOf("ongoing"), DueFilter.TODAY, setOf("home"))
        assertTrue(filter.matches(task("all three", ongoing, sunday, listOf(home)), days(sunday)))
        assertFalse(filter.matches(task("a", todo, sunday, listOf(home)), days(sunday)), "wrong status")
        assertFalse(filter.matches(task("b", ongoing, monday, listOf(home)), days(sunday)), "wrong day")
        assertFalse(filter.matches(task("c", ongoing, sunday), days(sunday)), "no context")
        assertTrue(TaskFilter.NONE.matches(task("d"), days(sunday)), "an empty filter matches everything")
        assertEquals(3, filter.groupsOn)
        assertFalse(TaskFilter.NONE.isOn)
    }

    @Test
    fun dueDatesMoveOnAtMidnight() {
        val sundays = task("due Sunday", due = sunday)
        val mondays = task("due Monday", due = monday)
        // Sunday, the last day of a week that starts on Monday.
        assertTrue(TaskFilter(due = DueFilter.TODAY).matches(sundays, days(sunday)))
        assertFalse(TaskFilter(due = DueFilter.OVERDUE).matches(sundays, days(sunday)))
        assertTrue(TaskFilter(due = DueFilter.THIS_WEEK).matches(sundays, days(sunday)))
        assertFalse(TaskFilter(due = DueFilter.THIS_WEEK).matches(mondays, days(sunday)), "next week already")
        // A moment later, on Monday.
        assertFalse(TaskFilter(due = DueFilter.TODAY).matches(sundays, days(monday)))
        assertTrue(TaskFilter(due = DueFilter.OVERDUE).matches(sundays, days(monday)))
        assertFalse(TaskFilter(due = DueFilter.THIS_WEEK).matches(sundays, days(monday)), "overdue isn't this week")
        assertTrue(TaskFilter(due = DueFilter.TODAY).matches(mondays, days(monday)))
        assertTrue(TaskFilter(due = DueFilter.THIS_WEEK).matches(mondays, days(monday)))

        val undated = task("no date")
        assertTrue(TaskFilter(due = DueFilter.NO_DATE).matches(undated, days(sunday)))
        for (due in listOf(DueFilter.OVERDUE, DueFilter.TODAY, DueFilter.THIS_WEEK)) {
            assertFalse(TaskFilter(due = due).matches(undated, days(sunday)), due.name)
        }
        assertFalse(TaskFilter(due = DueFilter.NO_DATE).matches(sundays, days(sunday)))
    }

    @Test
    fun theWeekEndsWhereTheLocaleSays() {
        assertEquals(sunday, days(LocalDate(2026, 12, 7)).weekEnd)
        assertEquals(LocalDate(2026, 12, 20), days(monday).weekEnd, "a Monday starts a week")
        assertEquals(sunday, days(sunday).weekEnd, "a Sunday ends one")
        // Where weeks start on Sunday, Saturday the 12th ends one and Sunday the 13th starts the next.
        assertEquals(LocalDate(2026, 12, 12), days(LocalDate(2026, 12, 12), DayOfWeek.SUNDAY).weekEnd)
        assertEquals(LocalDate(2026, 12, 19), days(sunday, DayOfWeek.SUNDAY).weekEnd)
        val saturday19 = task("due Saturday", due = LocalDate(2026, 12, 19))
        assertTrue(TaskFilter(due = DueFilter.THIS_WEEK).matches(saturday19, days(sunday, DayOfWeek.SUNDAY)))
        assertFalse(TaskFilter(due = DueFilter.THIS_WEEK).matches(saturday19, days(sunday, DayOfWeek.MONDAY)))
        // Saturday-first weeks (some locales): Friday the 18th is the last day.
        assertEquals(LocalDate(2026, 12, 18), days(sunday, DayOfWeek.SATURDAY).weekEnd)
    }

    private val contents = ListContents(
        TaskList("list", "List", ListColor.SKY, null, "a", isInbox = false),
        open = listOf(
            task("a", todo, LocalDate(2026, 12, 10)),
            task("b", ongoing, sunday, listOf(home)),
            task("c", waiting),
            task("d", ongoing),
        ),
        completed = listOf(
            task("x", done, LocalDate(2026, 12, 10), listOf(home)),
            task("y", cancelled, sunday),
        ),
        statuses = listOf(todo, ongoing, waiting, done, cancelled),
    )

    @Test
    fun closedStatusesAreForCompletedTasks() {
        val doneOnly = TaskFilter(statusIds = setOf(TaskStatus.DONE_ID))
        val shown = contents.filtered(doneOnly, days(sunday))
        assertEquals(emptyList<String>(), shown.open.map { it.task.id })
        assertEquals(listOf("x"), shown.completed.map { it.task.id })
        assertTrue(doneOnly.asksForClosed(contents.statuses))
        assertEquals(1, contents.shownCount(doneOnly, days(sunday)), "the Completed group opens, so its tasks count")

        val closed = TaskFilter(statusIds = setOf(TaskStatus.DONE_ID, "cancelled"))
        assertEquals(2, contents.shownCount(closed, days(sunday)))
        val mixed = TaskFilter(statusIds = setOf("ongoing", "cancelled"))
        assertEquals(listOf("b", "d"), contents.filtered(mixed, days(sunday)).open.map { it.task.id })
        assertEquals(3, contents.shownCount(mixed, days(sunday)))

        // Without a closed status the Completed group stays folded and isn't counted, though it's filtered too.
        val homeOnly = TaskFilter(contextIds = setOf("home"))
        assertFalse(homeOnly.asksForClosed(contents.statuses))
        assertEquals(listOf("x"), contents.filtered(homeOnly, days(sunday)).completed.map { it.task.id })
        assertEquals(1, contents.shownCount(homeOnly, days(sunday)))

        // A completed task is never overdue, as its row's chip isn't red.
        val overdue = TaskFilter(due = DueFilter.OVERDUE)
        assertEquals(listOf("a"), contents.filtered(overdue, days(sunday)).open.map { it.task.id })
        assertEquals(emptyList<String>(), contents.filtered(overdue, days(sunday)).completed.map { it.task.id })
        // But Today goes by the date alone.
        assertEquals(listOf("y"), contents.filtered(TaskFilter(due = DueFilter.TODAY), days(sunday)).completed.map { it.task.id })
    }

    @Test
    fun theQuickChipsSetTheStatusPart() {
        val base = TaskFilter(statusIds = setOf("ongoing", "waiting"), due = DueFilter.TODAY)
        assertEquals(setOf("waiting"), base.withQuickStatus("waiting").statusIds)
        assertEquals(DueFilter.TODAY, base.withQuickStatus("waiting").due, "the rest of the filter stays")
        assertEquals(emptySet<String>(), base.withQuickStatus("waiting").withQuickStatus("waiting").statusIds, "tapped again, it goes back to All")
        assertEquals(emptySet<String>(), base.withQuickStatus(null).statusIds)
    }

    @Test
    fun goneStatusesAndContextsDropOut() {
        val filter = TaskFilter(setOf("ongoing", "gone"), DueFilter.NO_DATE, setOf("deleted"))
        val within = filter.within(contents.statuses.map { it.id }, listOf("home"))
        assertEquals(TaskFilter(setOf("ongoing"), DueFilter.NO_DATE, emptySet()), within)
        assertFalse(TaskFilter(statusIds = setOf("gone")).within(emptyList(), emptyList()).isOn, "nothing left is off")
    }

    @Test
    fun itIsKeptAsText() {
        val filter = TaskFilter(setOf("b-id", "a-id"), DueFilter.THIS_WEEK, setOf("c-id"))
        assertEquals("s=a-id,b-id;d=week;c=c-id", filter.encode())
        assertEquals(filter, TaskFilter.decode(filter.encode()))
        assertEquals(TaskFilter.NONE, TaskFilter.decode(TaskFilter.NONE.encode()))
        assertEquals(TaskFilter.NONE, TaskFilter.decode(null))
        assertEquals(TaskFilter.NONE, TaskFilter.decode("nonsense"))
        assertEquals(TaskFilter(statusIds = setOf("x")), TaskFilter.decode("s=x;d=fortnight;q=1"), "an unknown due option is left off")

        val withPriority = TaskFilter(statusIds = setOf("x"), priority = Priority.HIGH)
        assertEquals("s=x;d=;c=;p=high", withPriority.encode())
        assertEquals(withPriority, TaskFilter.decode(withPriority.encode()))
        assertEquals(TaskFilter(statusIds = setOf("x")), TaskFilter.decode("s=x;d=;c="), "stored before Priority, it reads as Any")
        assertEquals(TaskFilter(statusIds = setOf("x")), TaskFilter.decode("s=x;p=urgent"), "an unknown priority is left off")
    }

    @Test
    fun priorityMatchesExactly() {
        val high = task("high", priority = Priority.HIGH)
        val medium = task("medium", priority = Priority.MEDIUM)
        val low = task("low", priority = Priority.LOW)
        val none = task("none")
        val filter = TaskFilter(priority = Priority.HIGH)
        assertTrue(filter.matches(high, days(sunday)))
        assertFalse(filter.matches(medium, days(sunday)), "High isn't High or above")
        assertFalse(filter.matches(none, days(sunday)))
        assertTrue(TaskFilter(priority = Priority.LOW).matches(low, days(sunday)))
        assertFalse(TaskFilter(priority = Priority.LOW).matches(none, days(sunday)), "Low isn't unset")
        assertTrue(TaskFilter.NONE.matches(none, days(sunday)), "Any")
        assertEquals(1, filter.groupsOn)
        assertTrue(filter.isOn)

        // With the other groups: every one must match.
        val both = TaskFilter(statusIds = setOf("ongoing"), priority = Priority.HIGH)
        assertTrue(both.matches(task("a", ongoing, priority = Priority.HIGH), days(sunday)))
        assertFalse(both.matches(task("b", todo, priority = Priority.HIGH), days(sunday)))
        assertFalse(both.matches(task("c", ongoing, priority = Priority.LOW), days(sunday)))
        assertEquals(listOf(FilterGroup.STATUS, FilterGroup.PRIORITY), both.groups)
        assertEquals(2, both.groupsOn)

        // A filtered list and its count.
        val list = ListContents(
            contents.list,
            open = listOf(high, medium, low, none),
            completed = listOf(task("done high", done, priority = Priority.HIGH)),
            statuses = contents.statuses,
        )
        assertEquals(listOf("high"), list.filtered(filter, days(sunday)).open.map { it.task.id })
        assertEquals(listOf("done high"), list.filtered(filter, days(sunday)).completed.map { it.task.id })
        assertEquals(1, list.shownCount(filter, days(sunday)), "the folded Completed group isn't counted")
    }

    @Test
    fun aGroupComesOffAlone() {
        val filter = TaskFilter(setOf("ongoing"), DueFilter.TODAY, setOf("home"), Priority.LOW)
        assertEquals(4, filter.groupsOn)
        assertEquals(TaskFilter(setOf("ongoing"), DueFilter.TODAY, setOf("home")), filter.without(FilterGroup.PRIORITY))
        assertEquals(TaskFilter(emptySet(), DueFilter.TODAY, setOf("home"), Priority.LOW), filter.without(FilterGroup.STATUS))
        assertEquals(TaskFilter(setOf("ongoing"), null, setOf("home"), Priority.LOW), filter.without(FilterGroup.DUE))
        assertEquals(TaskFilter(setOf("ongoing"), DueFilter.TODAY, emptySet(), Priority.LOW), filter.without(FilterGroup.CONTEXT))
        assertEquals(setOf("ongoing", "waiting"), filter.togglingStatus("waiting").statusIds)
        assertEquals(emptySet<String>(), filter.togglingStatus("ongoing").statusIds)
        assertEquals(setOf("home", "phone"), filter.togglingContext("phone").contextIds)
        assertEquals(DueFilter.NO_DATE, filter.withDue(DueFilter.NO_DATE).due)
        assertNull(filter.withPriority(null).priority)
        assertEquals(setOf("home"), contents.contextIds)
    }

    @Test
    fun theSheetNeverOffersEveryContext() {
        val all = listOf("calls", "deep-work", "errands", "home", "phone", "school", "weekend").map { ContextItem(it, it) }
        // No query: the contexts the list's tasks carry, after the chosen ones.
        val idle = contextChoices(all, chosen = setOf("weekend"), query = "", onList = setOf("home", "phone"))
        assertEquals(listOf("weekend", "home", "phone"), idle.shown.map { it.name })
        // A query: names that contain it, those that start with it first, up to the limit.
        val typed = contextChoices(all, chosen = emptySet(), query = "e", onList = emptySet(), limit = 3)
        assertEquals(listOf("errands", "deep-work", "home"), typed.shown.map { it.name })
        assertEquals(2, typed.more, "phone and weekend")
        assertEquals(listOf("phone"), contextChoices(all, emptySet(), "@PH", emptySet()).shown.map { it.name }, "an @ is ignored")
        assertEquals(emptyList<ContextItem>(), contextChoices(all, emptySet(), "zzz", emptySet()).shown)
    }

    @Test
    fun aFilteredDropKeepsHiddenTasksInPlace() {
        val list = ListContents(
            contents.list,
            open = listOf("a", "b", "c", "d").map { task(it) },
            completed = emptyList(),
            statuses = emptyList(),
        )
        // b is hidden. d dropped between a and c goes after a.
        val after = list.taskMove("d", listOf("a", "d", "c"))!!
        assertEquals("a", after.afterId)
        assertEquals(listOf("a", "d", "b", "c"), after.shown.open.map { it.task.id })
        // Dropped above every shown row, it goes just before the one below it, after the hidden b.
        val top = list.taskMove("d", listOf("d", "c"))!!
        assertEquals("b", top.afterId)
        assertEquals(listOf("a", "b", "d", "c"), top.shown.open.map { it.task.id })
        val first = list.taskMove("c", listOf("c", "a"))!!
        assertNull(first.afterId)
        assertEquals(listOf("c", "a", "b", "d"), first.shown.open.map { it.task.id })
        assertNull(list.taskMove("a", listOf("a")), "a lone shown row can't move")
        assertNull(list.taskMove("c", listOf("a", "c", "d")), "nothing changed")
    }
}
