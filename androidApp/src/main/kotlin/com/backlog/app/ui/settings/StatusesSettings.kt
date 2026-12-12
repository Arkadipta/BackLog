package com.backlog.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.backlog.app.R
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.common.BackLogScaffold
import com.backlog.app.ui.common.ConfirmDialog
import com.backlog.app.ui.common.NameDialog
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.dragHandle
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.inOrder
import com.backlog.app.ui.common.rememberReorderState
import com.backlog.app.ui.common.reorderable
import com.backlog.app.ui.theme.drawable
import com.backlog.app.ui.theme.explanation
import com.backlog.app.ui.theme.tint
import com.backlog.app.ui.theme.title
import com.backlog.model.StatusCategory
import com.backlog.model.TaskStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A status waiting for "Delete status", and how many tasks fall back with it. */
data class StatusDeletion(val status: TaskStatus, val taskCount: Int)

class StatusesSettingsViewModel(private val graph: AppGraph) : ViewModel() {
    private val repository = graph.data.statuses
    private val shownFirst = MutableSharedFlow<List<TaskStatus>>(extraBufferCapacity = 4)

    /** In the global order. Null until read. */
    val statuses: StateFlow<List<TaskStatus>?> =
        merge(repository.statuses(), shownFirst).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var adding by mutableStateOf(false)
    var renaming by mutableStateOf<TaskStatus?>(null)
    var pendingDeletion by mutableStateOf<StatusDeletion?>(null)

    fun create(name: String, category: StatusCategory) {
        adding = false
        graph.writes.launch { repository.create(name, category).undo }
    }

    fun rename(status: TaskStatus, name: String) {
        renaming = null
        if (name != status.name) graph.writes.launch { repository.rename(status.id, name) }
    }

    /** A status was dropped at its place in [order], which groups the statuses by category. */
    fun move(id: String, order: List<String>) {
        val before = statuses.value ?: return
        val move = statusMove(before, id, order) ?: return
        shownFirst.tryEmit(move.shown)
        val saved = graph.writes.launch { repository.reorder(id, move.afterId) }
        viewModelScope.launch { if (!saved.await()) shownFirst.emit(before) }
    }

    /** One place up or down within its category: TalkBack's actions. */
    fun move(status: TaskStatus, by: Int) {
        val group = statuses.value.orEmpty().filter { it.category == status.category }.map { it.id }
        val index = group.indexOf(status.id)
        val target = index + by
        if (index < 0 || target !in group.indices) return
        move(status.id, group.toMutableList().apply { add(target, removeAt(index)) })
    }

    /** Counts the tasks that would fall back, then asks. TODO and DONE can't be deleted. */
    fun requestDeletion(status: TaskStatus) {
        if (status.isBuiltIn) return
        viewModelScope.launch { pendingDeletion = StatusDeletion(status, repository.tasksUsing(status.id)) }
    }

    fun confirmDeletion() {
        val status = pendingDeletion?.status ?: return
        pendingDeletion = null
        graph.writes.launch(done = "Deleted “${status.name}”") { repository.delete(status.id) }
    }
}

/** Where a moved status goes in the global order, and that order with it there. */
internal data class StatusMove(val afterId: String?, val shown: List<TaskStatus>)

/**
 * [id] goes after the status before it in its category in [order]; if it's
 * now first there, after whatever comes before that category's first. So the
 * groups stay together, as on the Mac (2.10). Null if nothing changes.
 */
internal fun statusMove(statuses: List<TaskStatus>, id: String, order: List<String>): StatusMove? {
    val moved = statuses.firstOrNull { it.id == id } ?: return null
    val others = statuses.filter { it.id != id }
    val category = { key: String -> statuses.firstOrNull { it.id == key }?.category }
    val group = order.filter { category(it) == moved.category }
    val place = group.indexOf(id)
    if (place < 0) return null
    val index = if (place > 0) {
        others.indexOfFirst { it.id == group[place - 1] } + 1
    } else {
        others.indexOfFirst { it.category == moved.category }.coerceAtLeast(0)
    }
    val shown = others.toMutableList().apply { add(index, moved) }
    if (shown == statuses) return null
    return StatusMove(others.getOrNull(index - 1)?.id, shown)
}

internal fun statusDeletionMessage(taskCount: Int): String = when (taskCount) {
    0 -> "No task has it. Lists that use it stop using it."
    1 -> "One task has it. It becomes TODO if it’s open, or DONE if it’s closed."
    else -> "$taskCount tasks have it. Open ones become TODO and closed ones DONE."
}

/** Settings › Statuses, grouped by category (D33): tap to rename, drag within a group, add, delete. */
@Composable
fun StatusesSettingsScreen(onBack: () -> Unit) {
    val model = graphViewModel { StatusesSettingsViewModel(it) }
    val loaded by model.statuses.collectAsStateWithLifecycle()
    val statuses = loaded.orEmpty()
    val grouped = StatusCategory.entries.flatMap { category -> statuses.filter { it.category == category } }
    val column = rememberLazyListState()
    val categories = statuses.associate { it.id to it.category }
    val reorder = rememberReorderState(
        column,
        grouped.map { it.id },
        group = { categories[it] ?: "" },
        onMove = { id, order -> model.move(id, order) },
    )
    BackLogScaffold(
        title = { Text("Statuses") },
        onBack = onBack,
        actions = { IconButton(onClick = { model.adding = true }) { SymbolIcon(R.drawable.ic_add, "New status") } },
    ) { padding ->
        LazyColumn(state = column, contentPadding = padding, modifier = Modifier.fillMaxSize()) {
            for ((category, members) in grouped.inOrder(reorder.order) { it.id }.groupBy { it.category }) {
                item("category:${category.token}") { CategoryHeader(category) }
                items(members, key = { it.id }) { status ->
                    val lifted = reorder.draggedKey == status.id
                    ListItem(
                        leadingContent = { SymbolIcon(category.drawable, label = null, tint = category.tint) },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (status.isBuiltIn) {
                                    SymbolIcon(
                                        R.drawable.ic_lock,
                                        "On every list, so it can’t be deleted",
                                        Modifier.padding(8.dp),
                                        tint = MaterialTheme.colorScheme.outline,
                                    )
                                } else {
                                    IconButton(onClick = { model.requestDeletion(status) }) {
                                        SymbolIcon(R.drawable.ic_delete, "Delete ${status.name}")
                                    }
                                }
                                SymbolIcon(
                                    R.drawable.ic_drag_handle,
                                    label = null,
                                    Modifier.dragHandle(reorder, status.id).padding(12.dp),
                                )
                            }
                        },
                        colors = if (lifted) {
                            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                        } else {
                            rowColors()
                        },
                        modifier = Modifier.reorderable(this, reorder, status.id)
                            .semantics {
                                customActions = listOf(
                                    CustomAccessibilityAction("Move up") { model.move(status, -1); true },
                                    CustomAccessibilityAction("Move down") { model.move(status, 1); true },
                                )
                            }
                            .clickable(onClickLabel = "Rename") { model.renaming = status },
                    ) { Text(status.name) }
                }
            }
            if (loaded != null) {
                item("footer") {
                    Text(
                        "Each list picks its statuses when you edit it. TODO and DONE are on every list.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
    if (model.adding) NewStatusDialog(onCreate = model::create, onDismiss = { model.adding = false })
    model.renaming?.let { status ->
        NameDialog(
            title = "Rename status",
            confirm = "Rename",
            initial = status.name,
            capitalization = KeyboardCapitalization.Characters,
            onConfirm = { model.rename(status, it) },
            onDismiss = { model.renaming = null },
        )
    }
    model.pendingDeletion?.let { pending ->
        ConfirmDialog(
            title = "Delete “${pending.status.name}”?",
            text = statusDeletionMessage(pending.taskCount),
            confirm = "Delete status",
            onConfirm = model::confirmDeletion,
            onDismiss = { model.pendingDeletion = null },
        )
    }
}

@Composable
private fun CategoryHeader(category: StatusCategory) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, end = 16.dp, bottom = 4.dp),
    ) {
        Text(
            category.title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/** The category can't change afterwards, so the dialog says what each one does. */
@Composable
private fun NewStatusDialog(onCreate: (String, StatusCategory) -> Unit, onDismiss: () -> Unit) {
    var category by rememberSaveable { mutableStateOf(StatusCategory.OPEN) }
    NameDialog(
        title = "New status",
        confirm = "Add",
        capitalization = KeyboardCapitalization.Characters,
        extra = {
            Column(Modifier.selectableGroup()) {
                for (option in StatusCategory.entries) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(option == category, role = Role.RadioButton) { category = option },
                    ) {
                        RadioButton(selected = option == category, onClick = null)
                        SymbolIcon(option.drawable, label = null, Modifier.padding(start = 12.dp).size(20.dp), tint = option.tint)
                        Text(option.title, modifier = Modifier.padding(start = 8.dp))
                    }
                }
                Text(
                    "${category.explanation} You can’t change the category later.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        onConfirm = { onCreate(it, category) },
        onDismiss = onDismiss,
    )
}
