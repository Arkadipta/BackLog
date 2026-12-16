package com.backlog.app.ui.lists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.tasks.RowContext
import com.backlog.app.ui.tasks.rowContext
import com.backlog.model.ContextItem
import com.backlog.model.FilterDays
import com.backlog.model.ListContents
import com.backlog.model.TaskFilter
import com.backlog.model.TaskSort
import com.backlog.model.filtered
import com.backlog.model.groupOf
import com.backlog.model.sorted
import com.backlog.model.taskMove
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
 * deleted; [shown] is what the screen shows: what [filter] keeps (5.8), in
 * [sort]'s order (5.21).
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
    /** The list's sort; anything but Manual turns dragging off (D46). */
    val sort: TaskSort = TaskSort.MANUAL,
) {
    val shown: ListContents? = contents?.filtered(filter, days)?.sorted(sort)
}

class ListViewModel(private val graph: AppGraph, private val listId: String) : ViewModel() {
    /** An order shown before the database confirms it, or put back when saving it failed (as on Home). */
    private val shownFirst = MutableSharedFlow<ListContents?>(extraBufferCapacity = 4)

    private val filter = graph.settings.listFilters.map { TaskFilter.decode(it[listId]) }.distinctUntilChanged()
    private val sort = graph.settings.listSorts.map { TaskSort.decode(it[listId]) }.distinctUntilChanged()
    private val filterAndSort = combine(filter, sort, ::Pair)

    /** Null until everything has been read once. */
    val state: StateFlow<ListState?> = combine(
        merge(graph.data.tasks.listContents(listId), shownFirst),
        graph.data.rowContext(),
        filterAndSort,
        graph.data.dates.firstDayOfWeek,
        graph.data.contexts.contexts(),
    ) { contents, context, (filter, sort), firstDayOfWeek, contexts ->
        val live = contexts.map { it.context }
        ListState(
            contents,
            context,
            if (contents == null) filter else filter.within(contents.statuses.map { it.id }, live.map { it.id }),
            FilterDays.of(context.today, firstDayOfWeek),
            live,
            sort,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Kept for this list on this phone; [TaskFilter.NONE] takes it off. */
    fun setFilter(filter: TaskFilter) = graph.settings.setListFilter(listId, filter.takeIf { it.isOn }?.encode())

    /** Kept for this list on this phone; [TaskSort.MANUAL] puts it back in its own order. */
    fun setSort(sort: TaskSort) = graph.settings.setListSort(listId, sort.takeUnless { it.isManual }?.encode())

    /**
     * A task was dropped at its place in [order], which holds at least the
     * shown part of its group, open or completed. With a filter on, the rows
     * it hides keep their places.
     */
    fun moveTask(id: String, order: List<String>) {
        val current = state.value ?: return
        // Under a sort the rows aren't in the list's own order, so a drop there can't say where the task goes (D46).
        if (!current.sort.allowsDrag) return
        val before = current.contents ?: return
        val move = before.taskMove(id, order) ?: return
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
