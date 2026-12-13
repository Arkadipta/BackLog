package com.backlog.app.ui.lists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.tasks.RowContext
import com.backlog.app.ui.tasks.rowContext
import com.backlog.model.ContextItem
import com.backlog.model.ListContents
import com.backlog.model.TaskSummary
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * A list screen's state. [contents] is the list as read, and null once it's
 * deleted; [shown] is what the screen shows, through [filter] (5.8).
 */
data class ListState(
    val contents: ListContents?,
    val context: RowContext,
    /** The list's filter, without statuses it no longer uses or contexts that are gone. */
    val filter: TaskFilter,
    /** Today and the end of its week, for the filter's Due group. */
    val days: FilterDays,
    /** Every live context, by name: what the filter sheet searches. */
    val contexts: List<ContextItem>,
) {
    val shown: ListContents? = contents?.filtered(filter, days)
}

class ListViewModel(private val graph: AppGraph, private val listId: String) : ViewModel() {
    /** An order shown before the database confirms it, or put back when saving it failed (as on Home). */
    private val shownFirst = MutableSharedFlow<ListContents?>(extraBufferCapacity = 4)

    private val filter = graph.settings.listFilters.map { TaskFilter.decode(it[listId]) }.distinctUntilChanged()

    /** Null until everything has been read once. */
    val state: StateFlow<ListState?> = combine(
        merge(graph.data.tasks.listContents(listId), shownFirst),
        graph.data.rowContext(),
        filter,
        graph.data.dates.firstDayOfWeek,
        graph.data.contexts.contexts(),
    ) { contents, context, filter, firstDayOfWeek, contexts ->
        val live = contexts.map { it.context }
        ListState(
            contents,
            context,
            if (contents == null) filter else filter.within(contents.statuses.map { it.id }, live.map { it.id }),
            FilterDays.of(context.today, firstDayOfWeek),
            live,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Kept for this list on this phone; [TaskFilter.NONE] takes it off. */
    fun setFilter(filter: TaskFilter) = graph.settings.setListFilter(listId, filter.takeIf { it.isOn }?.encode())

    /**
     * A task was dropped at its place in [order], which holds at least the
     * shown part of its group, open or completed. With a filter on, the rows
     * it hides keep their places.
     */
    fun moveTask(id: String, order: List<String>) {
        val before = state.value?.contents ?: return
        val move = taskMove(before, id, order) ?: return
        shownFirst.tryEmit(move.shown)
        val saved = graph.writes.launch { graph.data.tasks.reorder(id, move.afterId) }
        viewModelScope.launch { if (!saved.await()) shownFirst.emit(before) }
    }

    /** One place up or down among the group's shown rows: TalkBack's actions, for those who can't drag. */
    fun moveTask(id: String, by: Int) {
        val order = state.value?.shown?.groupOf(id)?.map { it.task.id } ?: return
        val index = order.indexOf(id)
        val target = index + by
        if (target !in order.indices) return
        moveTask(id, order.toMutableList().apply { add(target, removeAt(index)) })
    }
}

/** A drop: the task goes just after [afterId], or first when that's null. */
internal class TaskMove(val afterId: String?, val shown: ListContents)

/** The open tasks, or the completed ones: whichever [id] is among. */
private fun ListContents.groupOf(id: String): List<TaskSummary>? =
    listOf(open, completed).firstOrNull { group -> group.any { it.task.id == id } }

/**
 * Null when the drop changes nothing. Tasks of the other group in [order]
 * don't count, and tasks of the group that [order] lacks (a filter hides
 * them) keep their places: the task goes just after the row shown above it,
 * or, dropped above every shown row, just before the one shown below it.
 */
internal fun taskMove(contents: ListContents, id: String, order: List<String>): TaskMove? {
    val group = contents.groupOf(id) ?: return null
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
        shown = if (group === contents.open) contents.copy(open = moved) else contents.copy(completed = moved),
    )
}
