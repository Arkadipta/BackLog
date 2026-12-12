package com.backlog.app.ui.lists

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.ui.common.BackLogScaffold
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.home.taskCount
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.contextColor
import com.backlog.app.ui.theme.listIcon
import kotlinx.coroutines.flow.map

/*
 * The list, Today, Planned and context screens, with everything but their
 * tasks. 4.2 builds the rows and replaces this file; a list's menu stays.
 */

private sealed interface Loaded<out T> {
    data object Not : Loaded<Nothing>

    data class Value<T>(val value: T) : Loaded<T>
}

/** A list. It closes if the list is deleted, here or on another device. */
@Composable
fun ListScreen(listId: String, onBack: () -> Unit) {
    val graph = LocalGraph.current
    val actions = graphViewModel { ListActionsViewModel(it) }
    val loaded by remember(listId) { graph.data.tasks.listContents(listId).map { Loaded.Value(it) } }
        .collectAsStateWithLifecycle(Loaded.Not)
    val contents = (loaded as? Loaded.Value)?.value
    LaunchedEffect(loaded) { if (loaded is Loaded.Value && contents == null) onBack() }
    val list = contents?.list
    var menuOpen by remember { mutableStateOf(false) }
    Placeholder(
        icon = list?.listIcon?.drawable,
        tint = list?.color?.color ?: Color.Unspecified,
        title = list?.name.orEmpty(),
        openCount = contents?.open?.size,
        onBack = onBack,
        menu = {
            if (list != null) {
                IconButton(onClick = { menuOpen = true }) { SymbolIcon(R.drawable.ic_more_vert, "More") }
                DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Edit list") },
                        leadingIcon = { SymbolIcon(R.drawable.ic_edit, label = null) },
                        onClick = {
                            menuOpen = false
                            actions.startEditing(list)
                        },
                    )
                    if (!list.isInbox) {
                        DropdownMenuItem(
                            text = { Text("Delete list") },
                            leadingIcon = { SymbolIcon(R.drawable.ic_delete, label = null) },
                            onClick = {
                                menuOpen = false
                                actions.requestDeletion(list.id)
                            },
                        )
                    }
                }
            }
        },
    )
    ListActionsHost(actions)
}

@Composable
fun DateScreen(planned: Boolean, onBack: () -> Unit) {
    val dates = LocalGraph.current.data.dates
    val groups by remember(planned) { if (planned) dates.planned() else dates.today() }.collectAsStateWithLifecycle(null)
    Placeholder(
        icon = if (planned) R.drawable.ic_calendar_clock else R.drawable.ic_sunny,
        tint = MaterialTheme.colorScheme.primary,
        title = if (planned) "Planned" else "Today",
        openCount = groups?.sumOf { it.tasks.size },
        onBack = onBack,
    )
}

@Composable
fun ContextScreen(contextId: String, onBack: () -> Unit) {
    val contexts = LocalGraph.current.data.contexts
    val loaded by remember(contextId) { contexts.contents(contextId).map { Loaded.Value(it) } }
        .collectAsStateWithLifecycle(Loaded.Not)
    val contents = (loaded as? Loaded.Value)?.value
    LaunchedEffect(loaded) { if (loaded is Loaded.Value && contents == null) onBack() }
    Placeholder(
        icon = R.drawable.ic_alternate_email,
        tint = contextColor,
        title = contents?.context?.name.orEmpty(),
        openCount = contents?.tasks?.size,
        onBack = onBack,
    )
}

@Composable
private fun Placeholder(
    @DrawableRes icon: Int?,
    tint: Color,
    title: String,
    openCount: Int?,
    onBack: () -> Unit,
    menu: @Composable () -> Unit = {},
) {
    BackLogScaffold(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (icon != null) SymbolIcon(icon, label = null, tint = tint)
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        onBack = onBack,
        actions = { menu() },
    ) { padding ->
        if (openCount != null) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxSize().padding(padding).padding(32.dp),
            ) {
                if (icon != null) SymbolIcon(icon, label = null, Modifier.size(48.dp), tint = tint)
                Text(
                    if (openCount == 0) "No open tasks" else "${taskCount(openCount)} open",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "The task list comes in the next version.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
