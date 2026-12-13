package com.backlog.app.ui.lists

import com.backlog.model.ContextItem
import com.backlog.model.ListContents
import com.backlog.model.TaskStatus
import com.backlog.model.TaskSummary
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus

/*
 * A list screen's filter (5.8, D41): what the filter sheet and the quick
 * status chips set. Options in one group are alternatives, and every group
 * that's on must match. It's kept per list on this phone (AppSettings), and
 * never synced.
 */

/** The sheet's Due group: one at a time. */
enum class DueFilter(val label: String, internal val token: String) {
    /** Due before today, and still open, as the row's red chip says (D10). */
    OVERDUE("Overdue", "overdue"),
    TODAY("Today", "today"),

    /** From today to the last day of the week, which starts on the locale's first weekday (D10). */
    THIS_WEEK("This week", "week"),
    NO_DATE("No date", "none"),
}

/** The dates the Due group counts from: today and the last day of its week. */
data class FilterDays(val today: LocalDate, val weekEnd: LocalDate) {
    companion object {
        fun of(today: LocalDate, firstDayOfWeek: DayOfWeek): FilterDays {
            val sinceStart = (today.dayOfWeek.isoDayNumber - firstDayOfWeek.isoDayNumber + 7) % 7
            return FilterDays(today, today.plus(6 - sinceStart, DateTimeUnit.DAY))
        }
    }
}

data class TaskFilter(
    /** Any of these statuses, by id. TODO and DONE are their fixed ids. */
    val statusIds: Set<String> = emptySet(),
    val due: DueFilter? = null,
    /** Any of these contexts, by id. */
    val contextIds: Set<String> = emptySet(),
) {
    val isOn: Boolean get() = statusIds.isNotEmpty() || due != null || contextIds.isNotEmpty()

    /** How many groups are on: the Filter button says so to TalkBack. */
    val groupsOn: Int get() = listOf(statusIds.isNotEmpty(), due != null, contextIds.isNotEmpty()).count { it }

    fun matches(summary: TaskSummary, days: FilterDays): Boolean {
        if (statusIds.isNotEmpty() && summary.status.id !in statusIds) return false
        if (due != null && !due.matches(summary, days)) return false
        if (contextIds.isNotEmpty() && summary.contexts.none { it.id in contextIds }) return false
        return true
    }

    /**
     * Without statuses the list no longer uses and contexts that are gone, so
     * a filter never hides tasks for a reason the sheet can't show. A group
     * left with nothing is off.
     */
    fun within(statusIds: Collection<String>, contextIds: Collection<String>): TaskFilter =
        copy(statusIds = this.statusIds.intersect(statusIds.toSet()), contextIds = this.contextIds.intersect(contextIds.toSet()))

    /** Whether it asks for a closed status, so completed tasks are what it's for. */
    fun asksForClosed(statuses: List<TaskStatus>): Boolean =
        statuses.any { it.id in statusIds && it.category.isClosed }

    /**
     * A quick chip's tap (D41): [statusId] alone, or every status when it's
     * null (All) or already the only one chosen.
     */
    fun withQuickStatus(statusId: String?): TaskFilter =
        copy(statusIds = if (statusId == null || statusIds == setOf(statusId)) emptySet() else setOf(statusId))

    /** For AppSettings: `s=<ids>;d=<due>;c=<ids>`. Ids are UUIDs, so commas and semicolons never occur in them. */
    fun encode(): String = listOf(
        "s=" + statusIds.sorted().joinToString(","),
        "d=" + (due?.token ?: ""),
        "c=" + contextIds.sorted().joinToString(","),
    ).joinToString(";")

    companion object {
        val NONE = TaskFilter()

        /** What [encode] wrote. Anything it can't read is left off. */
        fun decode(text: String?): TaskFilter {
            if (text.isNullOrBlank()) return NONE
            val parts = text.split(';').mapNotNull { part ->
                val key = part.substringBefore('=', "")
                if (key.isEmpty()) null else key to part.substringAfter('=')
            }.toMap()
            fun ids(key: String) = parts[key].orEmpty().split(',').filter { it.isNotBlank() }.toSet()
            return TaskFilter(ids("s"), DueFilter.entries.firstOrNull { it.token == parts["d"] }, ids("c"))
        }
    }
}

private fun DueFilter.matches(summary: TaskSummary, days: FilterDays): Boolean {
    val date = summary.task.dueDate
    return when (this) {
        DueFilter.OVERDUE -> date != null && date < days.today && !summary.task.isCompleted
        DueFilter.TODAY -> date == days.today
        DueFilter.THIS_WEEK -> date != null && date >= days.today && date <= days.weekEnd
        DueFilter.NO_DATE -> date == null
    }
}

/** The list as [filter] shows it: each group keeps the tasks that match, in its order. */
fun ListContents.filtered(filter: TaskFilter, days: FilterDays): ListContents =
    if (!filter.isOn) {
        this
    } else {
        copy(open = open.filter { filter.matches(it, days) }, completed = completed.filter { filter.matches(it, days) })
    }

/**
 * "Show N tasks": the open tasks [filter] keeps, plus the completed ones when
 * it asks for a closed status, because the list then opens its Completed
 * group. So N is the rows the list shows.
 */
fun ListContents.shownCount(filter: TaskFilter, days: FilterDays): Int {
    val shown = filtered(filter, days)
    return shown.open.size + if (filter.asksForClosed(statuses)) shown.completed.size else 0
}

/** The contexts the sheet offers, and how many more match than it shows. */
data class ContextChoices(val shown: List<ContextItem>, val more: Int)

/**
 * What the sheet's Context group shows. Never every context (D41): the chosen
 * ones, then up to [limit] others. With a [query], those whose name contains
 * it, ignoring case, names that start with it first; without one, the
 * contexts the list's tasks carry ([onList]).
 */
fun contextChoices(
    all: List<ContextItem>,
    chosen: Set<String>,
    query: String,
    onList: Set<String>,
    limit: Int = 8,
): ContextChoices {
    val picked = all.filter { it.id in chosen }
    val text = query.trim().removePrefix("@").trim()
    val others = all.filter { it.id !in chosen }
    val matches = if (text.isEmpty()) {
        others.filter { it.id in onList }
    } else {
        others.filter { it.name.contains(text, ignoreCase = true) }
            .sortedBy { if (it.name.startsWith(text, ignoreCase = true)) 0 else 1 }
    }
    return ContextChoices(picked + matches.take(limit), (matches.size - limit).coerceAtLeast(0))
}

/** "1 of 5 open · 0 of 1 done": a filtered list's counts. */
internal fun filteredCountsLine(open: Int, ofOpen: Int, done: Int, ofDone: Int): String =
    "$open of $ofOpen open · $done of $ofDone done"
