package com.backlog.repo

import com.backlog.model.CalendarDay
import com.backlog.model.CalendarEntry
import com.backlog.model.RepeatFrom
import com.backlog.model.TaskSummary
import com.backlog.recur.Recurrence
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * Lays tasks out on the days of the calendar (5.1).
 *
 * Real tasks sit on their due date. Ghosts (D26) come from each series'
 * current instance: its latest open one, so a series whose completion was
 * undone, leaving two open instances, isn't drawn twice. They are the
 * instances that completing each one on its due date would create
 * ([Recurrence.occurrences]), with two refinements:
 * - Ghosts are future occurrences, so none is drawn before today.
 * - An overdue instance that repeats from completion can't be completed on its
 *   due date any more. Completing it today creates the next one, so the
 *   ghosts count from today.
 */
internal object CalendarLayout {
    /**
     * Every day of [first]..[last], in order. [tasks] are what `calendarTasks`
     * returns, in its order, which breaks ties within a day.
     */
    fun days(tasks: List<TaskSummary>, first: LocalDate, last: LocalDate, today: LocalDate): List<CalendarDay> {
        val byDay = HashMap<LocalDate, MutableList<Placed>>()
        fun place(entry: CalendarEntry, rank: Int) {
            byDay.getOrPut(entry.date) { mutableListOf() } += Placed(entry, rank)
        }
        val current = currentInstances(tasks)
        tasks.forEachIndexed { rank, summary ->
            val due = summary.task.dueDate ?: return@forEachIndexed
            if (due in first..last) place(CalendarEntry(summary, due, isGhost = false), rank)
            if (summary.task.id in current) {
                ghostDates(summary, due, first, last, today).forEach { place(CalendarEntry(summary, it, isGhost = true), rank) }
            }
        }
        val out = mutableListOf<CalendarDay>()
        var date = first
        while (date <= last) {
            val placed = byDay[date].orEmpty().sortedWith(dayOrder)
            out += CalendarDay(
                date,
                allDay = placed.filter { it.entry.task.dueTime == null }.map { it.entry },
                timed = placed.filter { it.entry.task.dueTime != null }.map { it.entry },
            )
            date = date.plus(1, DateTimeUnit.DAY)
        }
        return out
    }

    /** The dates of [summary]'s ghosts in [first]..[last], from today on. */
    fun ghostDates(summary: TaskSummary, due: LocalDate, first: LocalDate, last: LocalDate, today: LocalDate): List<LocalDate> {
        val task = summary.task
        if (task.isCompleted || task.isSubtask) return emptyList()
        val rule = task.repeatRule ?: return emptyList()
        val from = maxOf(first, today)
        if (from > last) return emptyList()
        val start = if (task.repeatFrom == RepeatFrom.COMPLETION && due < today) today else due
        return Recurrence.occurrences(rule, start, from, last, task.repeatFrom)
    }

    /**
     * The ids of each series' current instance: the open recurring task with
     * the latest due date (then the highest id) among those that share a
     * `series_id`, or the task alone when it has none.
     */
    private fun currentInstances(tasks: List<TaskSummary>): Set<String> =
        tasks.asSequence()
            .map { it.task }
            .filter { !it.isCompleted && it.rrule != null && it.dueDate != null }
            .groupBy { it.seriesId ?: it.id }
            .values
            .map { series -> series.maxWith(compareBy({ it.dueDate }, { it.id })).id }
            .toSet()

    private class Placed(val entry: CalendarEntry, val rank: Int) {
        /** Open tasks, then ghosts, then completed tasks. */
        val kind: Int = when {
            entry.isGhost -> 1
            entry.task.isCompleted -> 2
            else -> 0
        }
    }

    /** By time (all-day has none), then kind, then the query's order. */
    private val dayOrder: Comparator<Placed> = compareBy(
        { it.entry.task.dueTime },
        { it.kind },
        { it.rank },
    )
}
