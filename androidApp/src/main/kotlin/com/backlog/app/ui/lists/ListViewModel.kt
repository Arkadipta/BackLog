package com.backlog.app.ui.lists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.common.inOrder
import com.backlog.app.ui.tasks.RowContext
import com.backlog.app.ui.tasks.rowContext
import com.backlog.model.ListContents
import com.backlog.model.TaskSummary
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** [contents] is null once the list is deleted. */
data class ListState(val contents: ListContents?, val context: RowContext)

class ListViewModel(private val graph: AppGraph, listId: String) : ViewModel() {
    /** An order shown before the database confirms it, or put back when saving it failed (as on Home). */
    private val shownFirst = MutableSharedFlow<ListContents?>(extraBufferCapacity = 4)

    /** Null until everything has been read once. */
    val state: StateFlow<ListState?> = combine(
        merge(graph.data.tasks.listContents(listId), shownFirst),
        graph.data.rowContext(),
        ::ListState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** A task was dropped at its place in [order], which holds at least its whole group, open or completed. */
    fun moveTask(id: String, order: List<String>) {
        val before = state.value?.contents ?: return
        val move = taskMove(before, id, order) ?: return
        shownFirst.tryEmit(move.shown)
        val saved = graph.writes.launch { graph.data.tasks.reorder(id, move.afterId) }
        viewModelScope.launch { if (!saved.await()) shownFirst.emit(before) }
    }

    /** One place up or down in its group: TalkBack's actions, for those who can't drag. */
    fun moveTask(id: String, by: Int) {
        val order = state.value?.contents?.groupOf(id)?.map { it.task.id } ?: return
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

/** Null when the drop changes nothing. Tasks of the other group in [order] don't count. */
internal fun taskMove(contents: ListContents, id: String, order: List<String>): TaskMove? {
    val group = contents.groupOf(id) ?: return null
    val ids = group.map { it.task.id }
    val moved = group.inOrder(order) { it.task.id }
    val movedIds = moved.map { it.task.id }
    if (movedIds == ids) return null
    return TaskMove(
        afterId = movedIds.getOrNull(movedIds.indexOf(id) - 1),
        shown = if (group === contents.open) contents.copy(open = moved) else contents.copy(completed = moved),
    )
}
