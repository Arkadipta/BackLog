package com.backlog.app.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.ui.CalendarRoute
import com.backlog.app.ui.ContextRoute
import com.backlog.app.ui.ListRoute
import com.backlog.app.ui.PlannedRoute
import com.backlog.app.ui.Route
import com.backlog.app.ui.SearchRoute
import com.backlog.app.ui.SettingsRoute
import com.backlog.app.ui.SyncSettingsRoute
import com.backlog.app.ui.TodayRoute
import com.backlog.app.ui.common.BUTTON_SPACE
import com.backlog.app.ui.common.BackLogScaffold
import com.backlog.app.ui.common.ReorderState
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.SyncDotButton
import com.backlog.app.ui.common.dragAfterLongPress
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.inOrder
import com.backlog.app.ui.common.rememberReorderState
import com.backlog.app.ui.common.reorderable
import com.backlog.app.ui.lists.ListActionsHost
import com.backlog.app.ui.lists.ListActionsViewModel
import com.backlog.app.ui.quickadd.QuickAddButton
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.contextColor
import com.backlog.app.ui.theme.listIcon
import com.backlog.app.ui.theme.tabular
import com.backlog.model.ListSummary

/** Today and Planned, the lists, then the contexts. */
@Composable
fun HomeScreen(open: (Route) -> Unit) {
    val home = graphViewModel { HomeViewModel(it) }
    val actions = graphViewModel { ListActionsViewModel(it) }
    val state by home.state.collectAsStateWithLifecycle()
    BackLogScaffold(
        title = { Text("BackLog") },
        onBack = null,
        button = { if (state != null) QuickAddButton() },
        actions = {
            SyncDotButton(onClick = { open(SyncSettingsRoute) })
            IconButton(onClick = { open(CalendarRoute) }) { SymbolIcon(R.drawable.ic_calendar_month, "Calendar") }
            IconButton(onClick = { open(SearchRoute) }) { SymbolIcon(R.drawable.ic_search, "Search") }
            IconButton(onClick = { open(SettingsRoute) }) { SymbolIcon(R.drawable.ic_settings, "Settings") }
        },
    ) { padding ->
        state?.let { HomeContent(it, home, actions, open, padding) }
    }
    ListActionsHost(actions, onCreated = { open(ListRoute(it)) })
}

@Composable
private fun HomeContent(
    state: HomeState,
    home: HomeViewModel,
    actions: ListActionsViewModel,
    open: (Route) -> Unit,
    padding: PaddingValues,
) {
    val column = rememberLazyListState()
    val reorder = rememberReorderState(column, state.lists.map { it.list.id }) { id, order -> home.moveList(id, order) }
    val direction = LocalLayoutDirection.current
    LazyColumn(
        state = column,
        contentPadding = PaddingValues(
            start = padding.calculateStartPadding(direction) + 16.dp,
            end = padding.calculateEndPadding(direction) + 16.dp,
            top = padding.calculateTopPadding() + 8.dp,
            bottom = padding.calculateBottomPadding() + BUTTON_SPACE,
        ),
        modifier = Modifier.fillMaxSize(),
    ) {
        item("cards") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DateCard("Today", R.drawable.ic_sunny, state.todayCount, Modifier.weight(1f)) { open(TodayRoute) }
                DateCard("Planned", R.drawable.ic_calendar_clock, state.plannedCount, Modifier.weight(1f)) { open(PlannedRoute) }
            }
        }
        item("lists") { SectionHeader("Lists") }
        items(state.lists.inOrder(reorder.order) { it.list.id }, key = { it.list.id }) { summary ->
            ListRow(
                summary,
                reorder,
                home,
                actions,
                onOpen = { open(ListRoute(summary.list.id)) },
                modifier = Modifier.reorderable(this, reorder, summary.list.id),
            )
        }
        item("new-list") {
            HomeRow(
                R.drawable.ic_add,
                MaterialTheme.colorScheme.primary,
                "New list",
                count = 0,
                titleColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.animateItem().rowShape().clickable(onClick = actions::startCreating),
            )
        }
        // By name, with no manual order (D31). Settings renames and deletes them.
        if (state.contexts.isNotEmpty()) {
            item("contexts") { SectionHeader("Contexts", Modifier.animateItem()) }
            items(state.contexts, key = { it.context.id }) { summary ->
                HomeRow(
                    R.drawable.ic_alternate_email,
                    contextColor,
                    summary.context.name,
                    summary.openCount,
                    modifier = Modifier.animateItem().rowShape().clickable { open(ContextRoute(summary.context.id)) },
                )
            }
        }
    }
}

@Composable
private fun DateCard(title: String, @DrawableRes icon: Int, count: Int, modifier: Modifier, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = "$title, ${taskCount(count)}" },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                SymbolIcon(icon, label = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.weight(1f))
                Text("$count", style = MaterialTheme.typography.headlineSmall.tabular())
            }
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun SectionHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 12.dp, top = 24.dp, bottom = 8.dp).semantics { heading() },
    )
}

/**
 * A tap opens the list. A long press lifts it to reorder, or without moving
 * opens its menu. TalkBack gets the same as actions.
 */
@Composable
private fun ListRow(
    summary: ListSummary,
    reorder: ReorderState,
    home: HomeViewModel,
    actions: ListActionsViewModel,
    onOpen: () -> Unit,
    modifier: Modifier,
) {
    val list = summary.list
    var menuOpen by remember { mutableStateOf(false) }
    val lift by animateDpAsState(if (reorder.draggedKey == list.id) 6.dp else 0.dp, label = "lift")
    Surface(
        shape = RowShape,
        shadowElevation = lift,
        color = if (lift > 0.dp) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
        modifier = modifier,
    ) {
        Box {
            HomeRow(
                list.listIcon.drawable,
                list.color.color,
                list.name,
                summary.openCount,
                modifier = Modifier
                    .semantics {
                        customActions = buildList {
                            add(CustomAccessibilityAction("Move up") { home.moveList(list.id, -1); true })
                            add(CustomAccessibilityAction("Move down") { home.moveList(list.id, 1); true })
                            add(CustomAccessibilityAction("Edit list") { actions.startEditing(list); true })
                            if (!list.isInbox) {
                                add(CustomAccessibilityAction("Delete list") { actions.requestDeletion(list.id); true })
                            }
                        }
                    }
                    .clickable(onClick = onOpen)
                    .dragAfterLongPress(reorder, list.id) { menuOpen = true },
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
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
    }
}

private val RowShape = RoundedCornerShape(16.dp)

private fun Modifier.rowShape() = clip(RowShape)

/** 56 dp high (spec, Visual design). A count of 0 isn't shown. */
@Composable
private fun HomeRow(
    @DrawableRes icon: Int,
    tint: Color,
    title: String,
    count: Int,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp),
    ) {
        SymbolIcon(icon, label = null, tint = tint)
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (count > 0) {
            Text(
                "$count",
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { contentDescription = taskCount(count) },
            )
        }
    }
}

internal fun taskCount(count: Int): String = if (count == 1) "1 task" else "$count tasks"
