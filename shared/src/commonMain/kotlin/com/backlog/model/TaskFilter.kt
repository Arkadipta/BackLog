package com.backlog.model

import com.backlog.repo.endOfWeek
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

/*
 * A list screen's filter (D41, D43): what Android's filter sheet and the
 * Mac's filter popover set, and the quick status chips by the title. Options
 * in one group are alternatives, and every group that's on must match. Each
 * device keeps it per list, and it's never synced. Built for Android in 5.8;
 * moved here in 5.13, so both apps apply one set of rules.
 */

/** The Due group: one at a time. */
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
        fun of(today: LocalDate, firstDayOfWeek: DayOfWeek): FilterDays = FilterDays(today, endOfWeek(today, firstDayOfWeek))
    }
}

data class TaskFilter(
    /** Any of these statuses, by id. TODO and DONE are their fixed ids. */
    val statusIds: Set<String> = emptySet(),
    val due: DueFilter? = null,
    /** Any of these contexts, by id. */
    val contextIds: Set<String> = emptySet(),
    /**
     * Exactly this priority (D43). Null is Any. [Priority.NONE] isn't
     * offered, but it's kept if a filter has it.
     */
    val priority: Priority? = null,
) {
    val isOn: Boolean get() = groupsOn > 0

    /** How many groups are on: the Filter button says so to TalkBack and VoiceOver. */
    val groupsOn: Int
        get() = listOf(statusIds.isNotEmpty(), priority != null, due != null, contextIds.isNotEmpty()).count { it }

    fun matches(summary: TaskSummary, days: FilterDays): Boolean {
        if (statusIds.isNotEmpty() && summary.status.id !in statusIds) return false
        if (priority != null && summary.task.priority != priority) return false
        if (due != null && !due.matches(summary, days)) return false
        if (contextIds.isNotEmpty() && summary.contexts.none { it.id in contextIds }) return false
        return true
    }

    /**
     * Without statuses the list no longer uses and contexts that are gone, so
     * a filter never hides tasks for a reason the sheet can't show. A group
     * left with nothing is off.
     */
    fun within(statusIds: List<String>, contextIds: List<String>): TaskFilter =
        copy(statusIds = this.statusIds.intersect(statusIds.toSet()), contextIds = this.contextIds.intersect(contextIds.toSet()))

    /** Whether it asks for a closed status, so completed tasks are what it's for. */
    fun asksForClosed(statuses: List<TaskStatus>): Boolean =
        statuses.any { it.id in statusIds && it.category.isClosed }

    /**
     * A quick chip's click (D41): [statusId] alone, or every status when it's
     * null (All) or already the only one chosen.
     */
    fun withQuickStatus(statusId: String?): TaskFilter =
        copy(statusIds = if (statusId == null || statusIds == setOf(statusId)) emptySet() else setOf(statusId))

    /** With one more status chosen, or one less. */
    fun togglingStatus(statusId: String): TaskFilter =
        copy(statusIds = if (statusId in statusIds) statusIds - statusId else statusIds + statusId)

    /** With one more context chosen, or one less. */
    fun togglingContext(contextId: String): TaskFilter =
        copy(contextIds = if (contextId in contextIds) contextIds - contextId else contextIds + contextId)

    /** The same with [due] set: Swift can't call `copy`'s defaults. */
    fun withDue(due: DueFilter?): TaskFilter = copy(due = due)

    /** The same with [priority] set. */
    fun withPriority(priority: Priority?): TaskFilter = copy(priority = priority)

    /** Without one group: a capsule's × on the Mac (D43). */
    fun without(group: FilterGroup): TaskFilter = when (group) {
        FilterGroup.STATUS -> copy(statusIds = emptySet())
        FilterGroup.PRIORITY -> copy(priority = null)
        FilterGroup.DUE -> copy(due = null)
        FilterGroup.CONTEXT -> copy(contextIds = emptySet())
    }

    /** The groups that are on, in the sheet's order. */
    val groups: List<FilterGroup>
        get() = FilterGroup.entries.filter { it in this }

    operator fun contains(group: FilterGroup): Boolean = when (group) {
        FilterGroup.STATUS -> statusIds.isNotEmpty()
        FilterGroup.PRIORITY -> priority != null
        FilterGroup.DUE -> due != null
        FilterGroup.CONTEXT -> contextIds.isNotEmpty()
    }

    /**
     * For the app's settings: `s=<ids>;d=<due>;c=<ids>;p=<priority>`. Ids
     * are UUIDs, so commas and semicolons never occur in them. A filter
     * stored before Priority (5.8) has no `p` and reads as Any.
     */
    fun encode(): String = listOfNotNull(
        "s=" + statusIds.sorted().joinToString(","),
        "d=" + (due?.token ?: ""),
        "c=" + contextIds.sorted().joinToString(","),
        priority?.let { "p=" + it.name.lowercase() },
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
            return TaskFilter(
                statusIds = ids("s"),
                due = DueFilter.entries.firstOrNull { it.token == parts["d"] },
                contextIds = ids("c"),
                priority = Priority.entries.firstOrNull { it.name.lowercase() == parts["p"] },
            )
        }
    }
}

/** The filter's groups, in the order the sheet and the popover show them (D43). */
enum class FilterGroup { STATUS, PRIORITY, DUE, CONTEXT }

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

/** The contexts the filter offers, and how many more match than it shows. */
data class ContextChoices(val shown: List<ContextItem>, val more: Int)

/**
 * What the Context group shows. Never every context (D41): the chosen ones,
 * then up to [limit] others. With a [query], those whose name contains it,
 * ignoring case, names that start with it first; without one, the contexts
 * the list's tasks carry ([onList]).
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

/** The contexts a list's tasks carry, open and completed: the Context group's choices before any typing. */
val ListContents.contextIds: Set<String>
    get() = (open + completed).flatMap { it.contexts }.map { it.id }.toSet()

/** A drop: the task goes just after [afterId], or first when that's null. [shown] is the list with the new order. */
class TaskMove(val afterId: String?, val shown: ListContents)

/** The open tasks, or the completed ones: whichever [id] is among. */
fun ListContents.groupOf(id: String): List<TaskSummary>? =
    listOf(open, completed).firstOrNull { group -> group.any { it.task.id == id } }

/**
 * Task [id] was dropped at its place in [order], which holds at least the
 * shown part of its group (D41's 5.8 refinement). Null when the drop changes
 * nothing. Tasks of the other group in [order] don't count, and tasks of the
 * group that [order] lacks (a filter hides them) keep their places: the task
 * goes just after the row shown above it, or, dropped above every shown row,
 * just before the one shown below it.
 */
fun ListContents.taskMove(id: String, order: List<String>): TaskMove? {
    val group = groupOf(id) ?: return null
    val ids = group.map { it.task.id }
    val inGroup = ids.toSet()
    val shownOrder = order.filter { it in inGroup }
    val at = shownOrder.indexOf(id)
    // The shown rows in the order they were: nothing moved, so the hidden ones mustn't either.
    if (at < 0 || shownOrder == ids.filter { it in shownOrder.toSet() }) return null
    val others = ids - id
    val afterId = if (at > 0) {
        shownOrder[at - 1]
    } else {
        val below = shownOrder.getOrNull(1) ?: return null
        others.getOrNull(others.indexOf(below) - 1)
    }
    val movedIds = others.toMutableList().apply { add(if (afterId == null) 0 else indexOf(afterId) + 1, id) }
    if (movedIds == ids) return null
    val byId = group.associateBy { it.task.id }
    val moved = movedIds.map { byId.getValue(it) }
    return TaskMove(
        afterId = afterId,
        shown = if (group === open) copy(open = moved) else copy(completed = moved),
    )
}
