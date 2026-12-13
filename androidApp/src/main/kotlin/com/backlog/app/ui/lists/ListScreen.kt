package com.backlog.app.ui.lists

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.ui.Route
import com.backlog.app.ui.TaskRoute
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.inOrder
import com.backlog.app.ui.common.rememberReorderState
import com.backlog.app.ui.common.reorderable
import com.backlog.app.ui.common.segmentedItems
import com.backlog.app.ui.quickadd.QuickAddButton
import com.backlog.app.ui.quickadd.QuickAddDefaults
import com.backlog.app.ui.tasks.RowReorder
import com.backlog.app.ui.tasks.TaskActionsViewModel
import com.backlog.app.ui.tasks.TaskPrompts
import com.backlog.app.ui.tasks.TaskRow
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.listIcon
import com.backlog.app.ui.theme.tabular
import com.backlog.model.TaskList
import com.backlog.model.TaskSummary

/** A list: its open tasks, then the Completed group, folded until it's opened. It closes if the list is deleted, here or on another device. */
@Composable
fun ListScreen(listId: String, open: (Route) -> Unit, onBack: () -> Unit) {
    val model = graphViewModel { ListViewModel(it, listId) }
    val listActions = graphViewModel { ListActionsViewModel(it) }
    val actions = graphViewModel { TaskActionsViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    val contents = state?.contents
    val deleted = state != null && contents == null
    LaunchedEffect(deleted) { if (deleted) onBack() }

    val formats = rememberDateFormats()
    var showsCompleted by rememberSaveable { mutableStateOf(false) }
    val openTasks = contents?.open.orEmpty()
    val completed = contents?.completed.orEmpty()
    val openIds = remember(openTasks) { openTasks.map { it.task.id } }
    val movable = remember(openTasks, completed, showsCompleted) {
        if (showsCompleted) openIds + completed.map { it.task.id } else openIds
    }
    val column = rememberLazyListState()
    val reorder = rememberReorderState(column, movable, group = { it in openIds }) { id, order -> model.moveTask(id, order) }

    val list = contents?.list
    TaskScreen(
        icon = list?.listIcon?.drawable,
        tint = list?.color?.color ?: Color.Unspecified,
        title = list?.name.orEmpty(),
        onBack = onBack,
        menu = { if (list != null) ListMenu(list, listActions) },
        button = { if (list != null) QuickAddButton(QuickAddDefaults(listId = listId)) },
        column = column,
    ) {
        val context = state?.context
        if (list == null || context == null) return@TaskScreen
        // Open and completed tasks are each a segmented group, in the order on screen, so a drag reshapes the corners as it goes.
        fun rows(tasks: List<TaskSummary>) = segmentedItems(
            tasks.inOrder(reorder.order) { it.task.id }, key = { it.task.id }, contentType = { "task" },
        ) { summary, position ->
            val id = summary.task.id
            TaskRow(
                summary, context, formats, actions,
                onOpen = { open(TaskRoute(id)) },
                modifier = Modifier.reorderable(this, reorder, id),
                position = position,
                reorder = RowReorder(reorder) { by -> model.moveTask(id, by) },
            )
        }
        if (openTasks.isEmpty()) {
            item("none") { NoTasks(list.listIcon.drawable, list.color.color, "No open tasks", Modifier.animateItem()) }
        }
        rows(openTasks)
        if (completed.isNotEmpty()) {
            item("completed") {
                CompletedHeader(completed.size, showsCompleted, Modifier.animateItem()) { showsCompleted = !showsCompleted }
            }
            if (showsCompleted) rows(completed)
        }
    }
    TaskPrompts(actions, state?.context, formats)
    ListActionsHost(listActions)
}

@Composable
private fun CompletedHeader(count: Int, expanded: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val turn by animateFloatAsState(if (expanded) 0f else -90f, label = "chevron")
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics {
                heading()
                stateDescription = if (expanded) "Expanded" else "Collapsed"
            }
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp),
    ) {
        SymbolIcon(R.drawable.ic_keyboard_arrow_down, label = null, Modifier.rotate(turn), tint = color)
        Text("Completed", style = MaterialTheme.typography.titleSmall, color = color)
        Text("$count", style = MaterialTheme.typography.bodyMedium.tabular(), color = color)
    }
}

@Composable
private fun ListMenu(list: TaskList, actions: ListActionsViewModel) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }) { SymbolIcon(R.drawable.ic_more_vert, "More") }
    DropdownMenu(open, onDismissRequest = { open = false }) {
        DropdownMenuItem(
            text = { Text("Edit list") },
            leadingIcon = { SymbolIcon(R.drawable.ic_edit, label = null) },
            onClick = {
                open = false
                actions.startEditing(list)
            },
        )
        if (!list.isInbox) {
            DropdownMenuItem(
                text = { Text("Delete list") },
                leadingIcon = { SymbolIcon(R.drawable.ic_delete, label = null) },
                onClick = {
                    open = false
                    actions.requestDeletion(list.id)
                },
            )
        }
    }
}
