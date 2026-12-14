package com.backlog.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.common.inOrder
import com.backlog.model.ContextSummary
import com.backlog.model.ListSummary
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeState(
    val todayCount: Int,
    val plannedCount: Int,
    /** In sidebar order, the Inbox included. */
    val lists: List<ListSummary>,
    /** By name (D31). */
    val contexts: List<ContextSummary>,
)

class HomeViewModel(private val graph: AppGraph) : ViewModel() {
    /** An order shown before the database confirms it, or put back when saving it failed. */
    private val shownFirst = MutableSharedFlow<List<ListSummary>>(extraBufferCapacity = 4)

    /** Null until everything has been read once. */
    val state: StateFlow<HomeState?> = combine(
        graph.data.dates.todayCount(),
        graph.data.dates.planned().map { groups -> groups.sumOf { it.tasks.size } }.distinctUntilChanged(),
        merge(graph.data.lists.lists(), shownFirst),
        graph.data.contexts.contexts(),
        ::HomeState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** A list was dropped at its place in [order]. */
    fun moveList(id: String, order: List<String>) {
        val before = state.value?.lists ?: return
        val index = order.indexOf(id)
        if (index < 0 || order == before.map { it.list.id }) return
        shownFirst.tryEmit(before.inOrder(order) { it.list.id })
        val saved = graph.writes.launch { graph.data.lists.reorder(id, order.getOrNull(index - 1)) }
        viewModelScope.launch { if (!saved.await()) shownFirst.emit(before) }
    }

    /** One place up or down: TalkBack's actions, for those who can't drag. */
    fun moveList(id: String, by: Int) {
        val order = state.value?.lists?.map { it.list.id } ?: return
        val index = order.indexOf(id)
        val target = index + by
        if (index < 0 || target !in order.indices) return
        moveList(id, order.toMutableList().apply { add(target, removeAt(index)) })
    }

    /**
     * Makes a context called [name] (a leading `@` dropped) and passes its id
     * to [onReady], to open it. A name a context already has, ignoring case,
     * opens that one instead (D31: names are unique).
     */
    fun createContext(name: String, onReady: (String) -> Unit) {
        val clean = name.trim().removePrefix("@").trim()
        if (clean.isEmpty()) return
        val existing = state.value?.contexts?.firstOrNull { it.context.name.equals(clean, ignoreCase = true) }
        if (existing != null) return onReady(existing.context.id)
        var created: String? = null
        val saved = graph.writes.launch { graph.data.contexts.create(clean).also { created = it.id }.undo }
        viewModelScope.launch { if (saved.await()) created?.let(onReady) }
    }
}
