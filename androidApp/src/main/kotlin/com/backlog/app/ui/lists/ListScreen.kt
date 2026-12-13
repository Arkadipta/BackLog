package com.backlog.app.ui.lists

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.ui.Route
import com.backlog.app.ui.TaskRoute
import com.backlog.app.ui.common.CountBadge
import com.backlog.app.ui.common.ListIconBadge
import com.backlog.app.ui.common.PreviewSurface
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.inOrder
import com.backlog.app.ui.common.rememberReorderState
import com.backlog.app.ui.common.reorderable
import com.backlog.app.ui.common.segmentedItems
import com.backlog.app.ui.quickadd.QuickAddButton
import com.backlog.app.ui.quickadd.QuickAddDefaults
import com.backlog.app.ui.quickadd.NewTaskButton
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.PreviewTasks
import com.backlog.app.ui.tasks.RowContext
import com.backlog.app.ui.tasks.RowReorder
import com.backlog.app.ui.tasks.TaskActionsViewModel
import com.backlog.app.ui.tasks.TaskPrompts
import com.backlog.app.ui.tasks.TaskRow
import com.backlog.app.ui.tasks.TaskRowActions
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.Tone
import com.backlog.app.ui.theme.drawable
import com.backlog.app.ui.theme.listIcon
import com.backlog.app.ui.theme.palette
import com.backlog.model.ListContents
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
    val list = contents?.list
    ListPage(
        contents, state?.context, formats, actions,
        moveTask = { id, order -> model.moveTask(id, order) },
        moveTaskBy = { id, by -> model.moveTask(id, by) },
        openTask = { open(TaskRoute(it)) },
        onBack = onBack,
        menu = { if (list != null) ListMenu(list, listActions) },
        button = { if (list != null) QuickAddButton(QuickAddDefaults(listId = listId), medium = true) },
    )
    TaskPrompts(actions, state?.context, formats)
    ListActionsHost(listActions)
}

/**
 * The list screen without its view models, so previews can show it (D41):
 * the title block, the open tasks in a segmented group, and the Completed
 * pill with its own group under it. Nothing shows under the bar until
 * [contents] and [context] are read.
 */
@Composable
internal fun ListPage(
    contents: ListContents?,
    context: RowContext?,
    formats: DateFormats,
    actions: TaskRowActions,
    moveTask: (id: String, order: List<String>) -> Unit,
    moveTaskBy: (id: String, by: Int) -> Unit,
    openTask: (String) -> Unit,
    onBack: () -> Unit,
    menu: @Composable () -> Unit = {},
    button: @Composable () -> Unit = {},
    completedOpenAtFirst: Boolean = false,
) {
    var showsCompleted by rememberSaveable { mutableStateOf(completedOpenAtFirst) }
    val openTasks = contents?.open.orEmpty()
    val completed = contents?.completed.orEmpty()
    val openIds = remember(openTasks) { openTasks.map { it.task.id } }
    val movable = remember(openTasks, completed, showsCompleted) {
        if (showsCompleted) openIds + completed.map { it.task.id } else openIds
    }
    val column = rememberLazyListState()
    val reorder = rememberReorderState(column, movable, group = { it in openIds }, onMove = moveTask)

    val list = contents?.list
    val header = if (list == null || context == null) {
        null
    } else {
        TitleBlock(list.name, countsLine(openTasks.size, completed.size)) { size -> ListIconBadge(list.color, list.listIcon, size = size) }
    }
    TaskScreen(header, onBack, menu, button, column) {
        if (list == null || context == null) return@TaskScreen
        // Open and completed tasks are each a segmented group, in the order on screen, so a drag reshapes the corners as it goes.
        fun rows(tasks: List<TaskSummary>) = segmentedItems(
            tasks.inOrder(reorder.order) { it.task.id }, key = { it.task.id }, contentType = { "task" },
        ) { summary, position ->
            val id = summary.task.id
            TaskRow(
                summary, context, formats, actions,
                onOpen = { openTask(id) },
                modifier = Modifier.reorderable(this, reorder, id),
                position = position,
                reorder = RowReorder(reorder) { by -> moveTaskBy(id, by) },
            )
        }
        if (openTasks.isEmpty()) {
            item("none") {
                NoTasks(
                    list.listIcon.drawable, list.color.palette.accent, "No open tasks", Modifier.animateItem(),
                    "Tap + to add one.",
                )
            }
        }
        rows(openTasks)
        if (completed.isNotEmpty()) {
            item("completed", contentType = "completed") {
                CompletedPill(completed.size, showsCompleted, Modifier.animateItem()) { showsCompleted = !showsCompleted }
            }
            if (showsCompleted) rows(completed)
        }
    }
}

/**
 * "Completed N": a 52 dp pill under the open tasks that folds and unfolds
 * the completed ones. TalkBack reads it as a heading with its state.
 */
@Composable
private fun CompletedPill(count: Int, expanded: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val turn by animateFloatAsState(if (expanded) 0f else -90f, label = "chevron")
    val colors = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().padding(top = 12.dp, bottom = if (expanded) 12.dp else 0.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .clip(BackLogShapes.Pill)
                .background(colors.surfaceContainerLow)
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics(mergeDescendants = true) {
                    heading()
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                }
                .heightIn(min = 52.dp)
                .padding(start = 14.dp, end = 14.dp),
        ) {
            SymbolIcon(R.drawable.ic_keyboard_arrow_down, label = null, Modifier.size(20.dp).rotate(turn), tint = colors.onSurfaceVariant)
            Text("Completed", style = MaterialTheme.typography.titleSmall, fontSize = 15.sp, color = colors.onSurfaceVariant)
            CountBadge(count, height = 24.dp, content = colors.onSurfaceVariant)
        }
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

/** A list for the previews: the handoff's Inbox, or [count] numbered tasks, or none. */
private fun previewContents(count: Int? = null, empty: Boolean = false): ListContents {
    val rows = PreviewTasks.rows
    val open = when {
        empty -> emptyList()
        count != null -> (1..count).map { n ->
            val base = rows[n % (rows.size - 1)]
            base.copy(task = base.task.copy(id = "task-$n", title = "Task $n: ${base.task.title}"))
        }
        else -> rows.filterNot { it.task.isCompleted }
    }
    val completed = if (empty) emptyList() else rows.filter { it.task.isCompleted }
    return ListContents(PreviewTasks.inbox, open, completed, PreviewTasks.context.statuses.getValue(PreviewTasks.inbox.id))
}

@Composable
private fun ListPreview(contents: ListContents, tone: Tone = Tone.DARK, fontScale: Float = 1f, completedOpen: Boolean = false) =
    PreviewSurface(tone) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            ListPage(
                contents, PreviewTasks.context, rememberDateFormats(), PreviewTasks.actions,
                moveTask = { _, _ -> }, moveTaskBy = { _, _ -> }, openTask = {}, onBack = {},
                menu = { IconButton(onClick = {}) { SymbolIcon(R.drawable.ic_more_vert, "More") } },
                button = { NewTaskButton(medium = true) {} },
                completedOpenAtFirst = completedOpen,
            )
        }
    }

@Preview(name = "List, dark", widthDp = 390, heightDp = 1000)
@Composable
internal fun ListDark() = ListPreview(previewContents())

@Preview(name = "List, light, Completed open", widthDp = 390, heightDp = 1100)
@Composable
internal fun ListLight() = ListPreview(previewContents(), Tone.LIGHT, completedOpen = true)

@Preview(name = "List, black", widthDp = 390, heightDp = 1000)
@Composable
internal fun ListBlack() = ListPreview(previewContents(), Tone.BLACK)

@Preview(name = "List, 1.3× text", widthDp = 390, heightDp = 1300)
@Composable
internal fun ListLargeText() = ListPreview(previewContents(), fontScale = 1.3f)

@Preview(name = "List, empty", widthDp = 390, heightDp = 600)
@Composable
internal fun ListEmpty() = ListPreview(previewContents(empty = true))

@Preview(name = "List, 300 tasks", widthDp = 390, heightDp = 800)
@Composable
internal fun ListThreeHundred() = ListPreview(previewContents(count = 300))
