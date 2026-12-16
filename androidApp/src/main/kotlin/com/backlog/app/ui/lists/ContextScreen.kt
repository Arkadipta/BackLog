package com.backlog.app.ui.lists

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.backlog.app.R
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.Route
import com.backlog.app.ui.TaskRoute
import com.backlog.app.ui.common.ContextIconBadge
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.segmentedItems
import com.backlog.app.ui.quickadd.QuickAddButton
import com.backlog.app.ui.quickadd.QuickAddDefaults
import com.backlog.app.ui.quickadd.QuickAddScreen
import com.backlog.app.ui.tasks.GroupRow
import com.backlog.app.ui.tasks.RowContext
import com.backlog.app.ui.tasks.SubtaskRow
import com.backlog.app.ui.tasks.TaskActionsViewModel
import com.backlog.app.ui.tasks.TaskPrompts
import com.backlog.app.ui.tasks.TaskRow
import com.backlog.app.ui.tasks.contentType
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.tasks.rememberLingering
import com.backlog.app.ui.tasks.rowContext
import com.backlog.app.ui.tasks.withSubtasks
import com.backlog.app.ui.theme.contextColor
import com.backlog.app.ui.theme.contextPalette
import com.backlog.model.ContextContents
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** [contents] is null once the context is deleted. */
data class ContextState(val contents: ContextContents?, val context: RowContext)

class ContextViewModel(graph: AppGraph, contextId: String) : ViewModel() {
    val state: StateFlow<ContextState?> =
        combine(graph.data.contexts.contents(contextId), graph.data.rowContext(), ::ContextState)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/**
 * A context's open tasks across every list, in the lists' order (D31). It
 * closes if the context is deleted, or merged into another.
 */
@Composable
fun ContextScreen(contextId: String, open: (Route) -> Unit, onBack: () -> Unit) {
    val model = graphViewModel { ContextViewModel(it, contextId) }
    val actions = graphViewModel { TaskActionsViewModel(it, "context:$contextId") }
    val state by model.state.collectAsStateWithLifecycle()
    val expansions by actions.expansions.collectAsStateWithLifecycle()
    val contents = state?.contents
    val deleted = state != null && contents == null
    LaunchedEffect(deleted) { if (deleted) onBack() }
    val formats = rememberDateFormats()
    val name = contents?.context?.name.orEmpty()
    val tint = contextColor
    val settings = LocalGraph.current.settings
    var allClear by remember { mutableStateOf(false) }
    // A task closed from its row stays a moment, shown done, then leaves (5.4).
    val tasks = rememberLingering(contents?.tasks.orEmpty(), emptyList(), actions.closing) {
        val today = state?.context?.today
        if (today != null && settings.claimAllClear("context:$contextId", today)) allClear = true
    }.open
    LaunchedEffect(tasks.isEmpty()) { if (tasks.isNotEmpty()) allClear = false }
    val header = contents?.let {
        TitleBlock(name, "${countsLine(tasks.size)} · across all lists") { size -> ContextIconBadge(size = size) }
    }
    TaskScreen(
        header, onBack,
        button = { if (contents != null) QuickAddButton(QuickAddScreen.OfContext, QuickAddDefaults(contextId = contextId), medium = true) },
    ) {
        val context = state?.context
        if (contents == null || context == null) return@TaskScreen
        if (tasks.isEmpty() && allClear) {
            item("all-clear") { AllClear(tint, contextPalette.container, Modifier.animateItem()) }
        } else if (tasks.isEmpty()) {
            item("none") {
                NoTasks(
                    R.drawable.ic_alternate_email, tint, "No open tasks",
                    Modifier.animateItem(), "Tasks with @$name appear here, from every list.",
                )
            }
        }
        segmentedItems(tasks.withSubtasks(expansions), key = { it.key }, contentType = { it.contentType }) { row, position ->
            when (row) {
                is GroupRow.Task -> TaskRow(
                    row.item, context, formats, actions,
                    onOpen = { open(TaskRoute(row.item.task.id)) },
                    Modifier.animateItem(),
                    position = position,
                    showsList = true,
                    expanded = expansions.isExpanded(row.item.task.id),
                )
                is GroupRow.Subtask -> SubtaskRow(row, context, actions, Modifier.animateItem(), position) { open(TaskRoute(it)) }
            }
        }
    }
    TaskPrompts(actions, state?.context, formats)
}
