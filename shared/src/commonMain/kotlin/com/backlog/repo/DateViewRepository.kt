package com.backlog.repo

import com.backlog.model.DueGroup
import com.backlog.model.DueSection
import com.backlog.model.TaskSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate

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
