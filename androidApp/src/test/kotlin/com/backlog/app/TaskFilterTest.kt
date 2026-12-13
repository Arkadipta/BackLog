package com.backlog.app

import androidx.compose.ui.unit.dp
import com.backlog.app.ui.lists.DueFilter
import com.backlog.app.ui.lists.FilterDays
import com.backlog.app.ui.lists.TaskFilter
import com.backlog.app.ui.lists.contextChoices
import com.backlog.app.ui.lists.filtered
import com.backlog.app.ui.lists.packLines
import com.backlog.app.ui.lists.shownCount
import com.backlog.app.ui.lists.taskMove
import com.backlog.model.ContextItem
import com.backlog.model.ListColor
import com.backlog.model.ListContents
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.StatusCategory
import com.backlog.model.TaskItem
import com.backlog.model.TaskList
import com.backlog.model.TaskStatus
import com.backlog.model.TaskSummary
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list filter's rules (5.8, D41). */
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
    ) = TaskSummary(
        TaskItem(
            id, "list", null, id, null, Priority.NONE, due, null, null, null, RepeatFrom.DUE, null,
            if (status.category.isClosed) 1L else null, id,
        ),
        progress = null,
        contexts = contexts,
        status = status,
    )

    private fun days(today: LocalDate, first: DayOfWeek = DayOfWeek.MONDAY) = FilterDays.of(today, first)

    @Test fun optionsInAGroupAreAlternatives() {
        val filter = TaskFilter(statusIds = setOf("ongoing", "waiting"))
        assertTrue(filter.matches(task("a", ongoing), days(sunday)))
        assertTrue(filter.matches(task("b", waiting), days(sunday)))
        assertFalse(filter.matches(task("c", todo), days(sunday)))

        val contexts = TaskFilter(contextIds = setOf("home", "phone"))
        assertTrue(contexts.matches(task("d", contexts = listOf(phone)), days(sunday)))
        assertTrue(contexts.matches(task("e", contexts = listOf(home, phone)), days(sunday)))
        assertFalse(contexts.matches(task("f"), days(sunday)))
    }

    @Test fun everyGroupThatIsOnMustMatch() {
        val filter = TaskFilter(setOf("ongoing"), DueFilter.TODAY, setOf("home"))
        assertTrue(filter.matches(task("all three", ongoing, sunday, listOf(home)), days(sunday)))
        assertFalse("wrong status", filter.matches(task("a", todo, sunday, listOf(home)), days(sunday)))
        assertFalse("wrong day", filter.matches(task("b", ongoing, monday, listOf(home)), days(sunday)))
        assertFalse("no context", filter.matches(task("c", ongoing, sunday), days(sunday)))
        assertTrue("an empty filter matches everything", TaskFilter.NONE.matches(task("d"), days(sunday)))
        assertEquals(3, filter.groupsOn)
        assertFalse(TaskFilter.NONE.isOn)
    }

    @Test fun dueDatesMoveOnAtMidnight() {
        val sundays = task("due Sunday", due = sunday)
        val mondays = task("due Monday", due = monday)
        // Sunday, the last day of a week that starts on Monday.
        assertTrue(TaskFilter(due = DueFilter.TODAY).matches(sundays, days(sunday)))
        assertFalse(TaskFilter(due = DueFilter.OVERDUE).matches(sundays, days(sunday)))
        assertTrue(TaskFilter(due = DueFilter.THIS_WEEK).matches(sundays, days(sunday)))
        assertFalse("next week already", TaskFilter(due = DueFilter.THIS_WEEK).matches(mondays, days(sunday)))
        // A moment later, on Monday.
        assertFalse(TaskFilter(due = DueFilter.TODAY).matches(sundays, days(monday)))
        assertTrue(TaskFilter(due = DueFilter.OVERDUE).matches(sundays, days(monday)))
        assertFalse("overdue isn't this week", TaskFilter(due = DueFilter.THIS_WEEK).matches(sundays, days(monday)))
        assertTrue(TaskFilter(due = DueFilter.TODAY).matches(mondays, days(monday)))
        assertTrue(TaskFilter(due = DueFilter.THIS_WEEK).matches(mondays, days(monday)))

        val undated = task("no date")
        assertTrue(TaskFilter(due = DueFilter.NO_DATE).matches(undated, days(sunday)))
        for (due in listOf(DueFilter.OVERDUE, DueFilter.TODAY, DueFilter.THIS_WEEK)) {
            assertFalse(due.name, TaskFilter(due = due).matches(undated, days(sunday)))
        }
        assertFalse(TaskFilter(due = DueFilter.NO_DATE).matches(sundays, days(sunday)))
    }

    @Test fun theWeekEndsWhereTheLocaleSays() {
        assertEquals(sunday, days(LocalDate(2026, 12, 7)).weekEnd)
        assertEquals("a Monday starts a week", LocalDate(2026, 12, 20), days(monday).weekEnd)
        assertEquals("a Sunday ends one", sunday, days(sunday).weekEnd)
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

    @Test fun closedStatusesAreForCompletedTasks() {
        val doneOnly = TaskFilter(statusIds = setOf(TaskStatus.DONE_ID))
        val shown = contents.filtered(doneOnly, days(sunday))
        assertEquals(emptyList<String>(), shown.open.map { it.task.id })
        assertEquals(listOf("x"), shown.completed.map { it.task.id })
        assertTrue(doneOnly.asksForClosed(contents.statuses))
        assertEquals("the Completed group opens, so its tasks count", 1, contents.shownCount(doneOnly, days(sunday)))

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

    @Test fun theQuickChipsSetTheStatusPart() {
        val base = TaskFilter(statusIds = setOf("ongoing", "waiting"), due = DueFilter.TODAY)
        assertEquals(setOf("waiting"), base.withQuickStatus("waiting").statusIds)
        assertEquals("the rest of the filter stays", DueFilter.TODAY, base.withQuickStatus("waiting").due)
        assertEquals("tapped again, it goes back to All", emptySet<String>(), base.withQuickStatus("waiting").withQuickStatus("waiting").statusIds)
        assertEquals(emptySet<String>(), base.withQuickStatus(null).statusIds)
    }

    @Test fun goneStatusesAndContextsDropOut() {
        val filter = TaskFilter(setOf("ongoing", "gone"), DueFilter.NO_DATE, setOf("deleted"))
        val within = filter.within(contents.statuses.map { it.id }, listOf("home"))
        assertEquals(TaskFilter(setOf("ongoing"), DueFilter.NO_DATE, emptySet()), within)
        assertFalse("nothing left is off", TaskFilter(statusIds = setOf("gone")).within(emptyList(), emptyList()).isOn)
    }

    @Test fun itIsKeptAsText() {
        val filter = TaskFilter(setOf("b-id", "a-id"), DueFilter.THIS_WEEK, setOf("c-id"))
        assertEquals("s=a-id,b-id;d=week;c=c-id", filter.encode())
        assertEquals(filter, TaskFilter.decode(filter.encode()))
        assertEquals(TaskFilter.NONE, TaskFilter.decode(TaskFilter.NONE.encode()))
        assertEquals(TaskFilter.NONE, TaskFilter.decode(null))
        assertEquals(TaskFilter.NONE, TaskFilter.decode("nonsense"))
        assertEquals("an unknown due option is left off", TaskFilter(statusIds = setOf("x")), TaskFilter.decode("s=x;d=fortnight;q=1"))
    }

    @Test fun theSheetNeverOffersEveryContext() {
        val all = listOf("calls", "deep-work", "errands", "home", "phone", "school", "weekend").map { ContextItem(it, it) }
        // No query: the contexts the list's tasks carry, after the chosen ones.
        val idle = contextChoices(all, chosen = setOf("weekend"), query = "", onList = setOf("home", "phone"))
        assertEquals(listOf("weekend", "home", "phone"), idle.shown.map { it.name })
        // A query: names that contain it, those that start with it first, up to the limit.
        val typed = contextChoices(all, chosen = emptySet(), query = "e", onList = emptySet(), limit = 3)
        assertEquals(listOf("errands", "deep-work", "home"), typed.shown.map { it.name })
        assertEquals("phone and weekend", 2, typed.more)
        assertEquals("an @ is ignored", listOf("phone"), contextChoices(all, emptySet(), "@PH", emptySet()).shown.map { it.name })
        assertEquals(emptyList<String>(), contextChoices(all, emptySet(), "zzz", emptySet()).shown)
    }

    @Test fun aFilteredDropKeepsHiddenTasksInPlace() {
        val list = ListContents(
            contents.list,
            open = listOf("a", "b", "c", "d").map { task(it) },
            completed = emptyList(),
            statuses = emptyList(),
        )
        // b is hidden. d dropped between a and c goes after a.
        val after = taskMove(list, "d", listOf("a", "d", "c"))!!
        assertEquals("a", after.afterId)
        assertEquals(listOf("a", "d", "b", "c"), after.shown.open.map { it.task.id })
        // Dropped above every shown row, it goes just before the one below it, after the hidden b.
        val top = taskMove(list, "d", listOf("d", "c"))!!
        assertEquals("b", top.afterId)
        assertEquals(listOf("a", "b", "d", "c"), top.shown.open.map { it.task.id })
        val first = taskMove(list, "c", listOf("c", "a"))!!
        assertNull(first.afterId)
        assertEquals(listOf("c", "a", "b", "d"), first.shown.open.map { it.task.id })
        assertNull("a lone shown row can't move", taskMove(list, "a", listOf("a")))
        assertNull("nothing changed", taskMove(list, "c", listOf("a", "c", "d")))
    }

    @Test fun statusButtonsWrapIntoLines() {
        assertEquals(listOf(listOf(0, 1, 2, 3)), packLines(listOf(80.dp, 80.dp, 80.dp, 80.dp), 330.dp, 2.dp))
        assertEquals("spread evenly", listOf(listOf(0, 1), listOf(2, 3)), packLines(listOf(100.dp, 100.dp, 100.dp, 100.dp), 310.dp, 2.dp))
        assertEquals(
            "greedily when the even spread doesn't fit",
            listOf(listOf(0, 1, 2), listOf(3)),
            packLines(listOf(10.dp, 10.dp, 150.dp, 200.dp), 310.dp, 2.dp),
        )
        assertEquals("a button wider than the row has a line to itself", listOf(listOf(0), listOf(1)), packLines(listOf(400.dp, 50.dp), 300.dp, 2.dp))
        assertEquals(emptyList<List<Int>>(), packLines(emptyList(), 300.dp, 2.dp))
    }
}
