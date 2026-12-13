package com.backlog.repo

import com.backlog.model.CalendarDay
import com.backlog.model.DueGroup
import com.backlog.model.DueSection
import com.backlog.model.TaskSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * The views built from due dates: Today, Planned (D10), and the date they're
 * computed for. They're queries, not stored lists. They show open, dated,
 * top-level tasks; sub-tasks are a checklist and never appear here.
 *
 * Every view follows [currentDate], so they roll over at local midnight
 * without a relaunch. Call [timeChanged] when the platform reports a change
 * that can move the date or the week:
 * - Mac: `NSSystemTimeZoneDidChange` (after `NSTimeZone.resetSystemTimeZone()`),
 *   `NSSystemClockDidChange`, `NSCalendarDayChanged`, `NSCurrentLocaleDidChange`
 *   and `NSWorkspace.didWakeNotification`.
 * - Android: `ACTION_TIMEZONE_CHANGED`, `ACTION_TIME_CHANGED`,
 *   `ACTION_DATE_CHANGED` and `ACTION_LOCALE_CHANGED`.
 *
 * Without a signal the date is still re-checked every 5 minutes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DateViewRepository internal constructor(private val store: Store) {
    private val views get() = store.db.queries.viewQueries

    /** Today in the device's current zone. Emits when collected, then on every change. */
    val currentDate: Flow<LocalDate> = store.days.days.map { it.date }.distinctUntilChanged()

    /**
     * The first day of the week, from the device's locale, as [planned]'s
     * "This week" uses it (D10). A calendar starts its weeks here (5.2).
     * Emits when collected, then on every change.
     */
    val firstDayOfWeek: Flow<DayOfWeek> = store.days.days.map { it.firstDayOfWeek }.distinctUntilChanged()

    /** Re-reads the clock, zone and first weekday now. Safe from any thread. */
    fun timeChanged() = store.days.nudge()

    /** [DueGroup.OVERDUE], then [DueGroup.TODAY]; empty groups are left out. */
    fun today(): Flow<List<DueSection>> = store.days.days.flatMapLatest { day ->
        store.observe(*Tables.ROWS) { dated(day.date.toString()) }
            .map { sections(it, day.date, day.firstDayOfWeek) }
    }.distinctUntilChanged()

    /** How many tasks [today] shows, for the menu bar and widgets. */
    fun todayCount(): Flow<Int> = today().map { groups -> groups.sumOf { it.tasks.size } }.distinctUntilChanged()

    /** Every open dated task in the five D10 groups, in order; empty groups are left out. */
    fun planned(): Flow<List<DueSection>> =
        combine(store.days.days, store.observe(*Tables.ROWS) { dated(NO_UPPER_BOUND) }) { day, tasks ->
            sections(tasks, day.date, day.firstDayOfWeek)
        }.distinctUntilChanged()

    /**
     * The calendar (5.1): every day of [from]..[to], each with its all-day and
     * timed tasks, completed ones only when [showCompleted], and the ghost
     * occurrences of recurring tasks (D26), which [CalendarLayout] explains.
     * Top-level tasks only, as in Today and Planned (D10). It follows
     * [currentDate], because ghosts start at today.
     *
     * @throws IllegalArgumentException when [to] is before [from].
     */
    fun calendarRange(from: LocalDate, to: LocalDate, showCompleted: Boolean): Flow<List<CalendarDay>> {
        require(from <= to) { "the range ends before it starts: $from..$to" }
        return currentDate.flatMapLatest { today ->
            store.observe(*Tables.ROWS) { calendar(from, to, showCompleted, today) }
        }.distinctUntilChanged()
    }

    /**
     * [days] days of the calendar from today, as [calendarRange] gives them,
     * moving on at midnight. For the Mac's menu bar window (5.1).
     */
    fun upcoming(days: Int, showCompleted: Boolean): Flow<List<CalendarDay>> {
        require(days >= 1) { "at least one day: $days" }
        return currentDate.flatMapLatest { today ->
            calendarRange(today, today.plus(days - 1, DateTimeUnit.DAY), showCompleted)
        }.distinctUntilChanged()
    }

    private fun calendar(from: LocalDate, to: LocalDate, showCompleted: Boolean, today: LocalDate): List<CalendarDay> {
        val first = from.toString()
        val last = to.toString()
        val shown = if (showCompleted) 1L else 0L
        val rows = views.calendarTasks(first, last, shown).executeAsList()
        val tasks = if (rows.isEmpty()) {
            emptyList()
        } else {
            val progress = progressMap(
                views.progressOfCalendar(first, last, shown).executeAsList().map { Triple(it.parent_id, it.total, it.done) },
            )
            val tags = Tags.of(views.tagsOfCalendar(first, last, shown, ::TagRow).executeAsList())
            rows.summaries(progress, tags, StatusBook.load(store.db.queries.statusQueries))
        }
        return CalendarLayout.days(tasks, from, to, today)
    }

    /** Open dated tasks due on or before [lastDay] (`YYYY-MM-DD`), in display order. */
    private fun dated(lastDay: String): List<TaskSummary> {
        val rows = views.openDatedThrough(lastDay).executeAsList()
        if (rows.isEmpty()) return emptyList()
        val progress = progressMap(
            views.progressOfDatedThrough(lastDay).executeAsList().map { Triple(it.parent_id, it.total, it.done) },
        )
        val tags = Tags.of(views.tagsOfDatedThrough(lastDay, ::TagRow).executeAsList())
        return rows.summaries(progress, tags, StatusBook.load(store.db.queries.statusQueries))
    }

    private companion object {
        /** Sorts after every `YYYY-MM-DD`. */
        const val NO_UPPER_BOUND = "9"
    }
}
