package com.backlog.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.home.taskCount
import com.backlog.app.ui.theme.contextColor
import com.backlog.model.ContextItem
import com.backlog.model.ContextSummary
import com.backlog.repo.ContextRenameResult
import com.backlog.repo.UndoSet
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/** Renaming [context] to [name] would make it one with [existing] (D31). */
data class ContextMerge(val context: ContextItem, val name: String, val existing: ContextItem)

class ContextsSettingsViewModel(private val graph: AppGraph) : ViewModel() {
    private val contexts = graph.data.contexts

    /** Null until read. */
    val summaries: StateFlow<List<ContextSummary>?> =
        contexts.contexts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var renaming by mutableStateOf<ContextItem?>(null)
    var pendingMerge by mutableStateOf<ContextMerge?>(null)
    var pendingDeletion by mutableStateOf<ContextSummary?>(null)

    /** Onto another context's name, it asks first. */
    fun rename(context: ContextItem, name: String) {
        renaming = null
        if (name == context.name) return
        graph.writes.launch {
            when (val result = contexts.rename(context.id, name, merge = false)) {
                is ContextRenameResult.Renamed -> result.undo
                is ContextRenameResult.NameTaken -> {
                    pendingMerge = ContextMerge(context, name, result.existing)
                    UndoSet.EMPTY
                }
            }
        }
    }

    fun confirmMerge() {
        val merge = pendingMerge ?: return
        pendingMerge = null
        graph.writes.launch(done = "Merged into “${merge.name}”") {
            when (val result = contexts.rename(merge.context.id, merge.name, merge = true)) {
                is ContextRenameResult.Renamed -> result.undo
                is ContextRenameResult.NameTaken -> UndoSet.EMPTY
            }
        }
    }

    fun confirmDeletion() {
        val context = pendingDeletion?.context ?: return
        pendingDeletion = null
        graph.writes.launch(done = "Deleted “${context.name}”") { contexts.delete(context.id) }
    }
}

/** Settings › Contexts: tap to rename, or delete. They're made by typing `@name` in quick-add. */
@Composable
fun ContextsSettingsScreen(onBack: () -> Unit) {
    val model = graphViewModel { ContextsSettingsViewModel(it) }
    val summaries by model.summaries.collectAsStateWithLifecycle()
    BackLogScaffold(title = { Text("Contexts") }, onBack = onBack) { padding ->
        if (summaries?.isEmpty() == true) {
            Text(
                "No contexts yet. Type @ and a name in quick-add to make one.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(padding).padding(16.dp),
            )
        }
        LazyColumn(contentPadding = padding, modifier = Modifier.fillMaxSize()) {
            items(summaries.orEmpty(), key = { it.context.id }) { summary ->
                val context = summary.context
                ListItem(
                    supportingContent = { Text(taskCount(summary.taskCount)) },
                    leadingContent = { SymbolIcon(R.drawable.ic_alternate_email, label = null, tint = contextColor) },
                    trailingContent = {
                        IconButton(onClick = { model.pendingDeletion = summary }) {
                            SymbolIcon(R.drawable.ic_delete, "Delete ${context.name}")
                        }
                    },
                    colors = rowColors(),
                    modifier = Modifier.animateItem().clickable(onClickLabel = "Rename") { model.renaming = context },
                ) { Text(context.name) }
            }
        }
    }
    model.renaming?.let { context ->
        NameDialog(
            title = "Rename context",
            confirm = "Rename",
            initial = context.name,
            capitalization = KeyboardCapitalization.None,
            onConfirm = { model.rename(context, it) },
            onDismiss = { model.renaming = null },
        )
    }
    model.pendingMerge?.let { merge ->
        ConfirmDialog(
            title = "Merge “${merge.context.name}” into “${merge.existing.name}”?",
            text = "A context called “${merge.existing.name}” exists. Merging gives its tasks and those of " +
                "“${merge.context.name}” one context, called “${merge.name}”.",
            confirm = "Merge",
            destructive = false,
            onConfirm = model::confirmMerge,
            onDismiss = { model.pendingMerge = null },
        )
    }
    model.pendingDeletion?.let { summary ->
        ConfirmDialog(
            title = "Delete “${summary.context.name}”?",
            text = contextDeletionMessage(summary.taskCount),
            confirm = "Delete context",
            onConfirm = model::confirmDeletion,
            onDismiss = { model.pendingDeletion = null },
        )
    }
}

internal fun contextDeletionMessage(taskCount: Int): String = when (taskCount) {
    0 -> "No task has it."
    1 -> "One task loses it. The task stays."
    else -> "$taskCount tasks lose it. The tasks stay."
}
