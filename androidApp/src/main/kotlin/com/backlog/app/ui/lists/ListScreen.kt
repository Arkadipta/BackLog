package com.backlog.app.ui.lists

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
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
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.PreviewSurface
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.inOrder
import com.backlog.app.ui.common.rememberReorderState
import com.backlog.app.ui.common.reorderable
import com.backlog.app.ui.common.segmentedItems
import com.backlog.app.ui.quickadd.NewTaskButton
import com.backlog.app.ui.quickadd.QuickAddButton
import com.backlog.app.ui.quickadd.QuickAddDefaults
import com.backlog.app.ui.quickadd.QuickAddScreen
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.Expansions
import com.backlog.app.ui.tasks.GroupRow
import com.backlog.app.ui.tasks.PreviewTasks
import com.backlog.app.ui.tasks.RowContext
import com.backlog.app.ui.tasks.RowReorder
import com.backlog.app.ui.tasks.SubtaskRow
import com.backlog.app.ui.tasks.TaskActionsViewModel
import com.backlog.app.ui.tasks.TaskPrompts
import com.backlog.app.ui.tasks.TaskRow
import com.backlog.app.ui.tasks.TaskRowActions
import com.backlog.app.ui.tasks.contentType
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.tasks.rememberLingering
import com.backlog.app.ui.tasks.withSubtasks
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.Tone
import com.backlog.app.ui.theme.drawable
import com.backlog.app.ui.theme.listIcon
import com.backlog.app.ui.theme.palette
import com.backlog.model.ClearCompleted
import com.backlog.model.DueFilter
import com.backlog.model.ListContents
import com.backlog.model.SortBy
import com.backlog.model.TaskFilter
import com.backlog.model.TaskList
import com.backlog.model.TaskSort
import com.backlog.model.TaskSummary
import com.backlog.model.filtered
import com.backlog.model.sorted
import kotlinx.datetime.LocalDate

/**
 * A list: its open tasks, then the Completed group, folded until it's opened.
 * The Filter button and the quick status chips narrow both (5.8), and the
 * Sort button orders both (5.21). It closes if the list is deleted, here or
 * on another device.
 */
@Composable
fun ListScreen(listId: String, open: (Route) -> Unit, onBack: () -> Unit) {
    val model = graphViewModel { ListViewModel(it, listId) }
    val listActions = graphViewModel { ListActionsViewModel(it) }
    val actions = graphViewModel { TaskActionsViewModel(it, "list:$listId") }
    val state by model.state.collectAsStateWithLifecycle()
    val expansions by actions.expansions.collectAsStateWithLifecycle()
    val contents = state?.contents
    val deleted = state != null && contents == null
    LaunchedEffect(deleted) { if (deleted) onBack() }

    val formats = rememberDateFormats()
    val list = contents?.list
    val filter = state?.filter ?: TaskFilter.NONE
    val sort = state?.sort ?: TaskSort.MANUAL
    val settings = LocalGraph.current.settings
    var filtering by rememberSaveable { mutableStateOf(false) }
    ListPage(
        state?.shown, state?.context, formats, actions,
        moveTask = { id, order -> model.moveTask(id, order) },
        moveTaskBy = { id, by -> model.moveTask(id, by) },
        openTask = { open(TaskRoute(it)) },
        onBack = onBack,
        menu = {
            if (list != null) {
                FilterButton(filter) { filtering = true }
                SortButton(sort, model::setSort)
                ListMenu(list, listActions)
            }
        },
        button = { if (list != null) QuickAddButton(QuickAddScreen.OfList(listId), QuickAddDefaults(listId = listId), medium = true) },
        filter = filter,
        unfiltered = contents,
        setFilter = model::setFilter,
        sort = sort,
        setSort = model::setSort,
        claimAllClear = { today -> settings.claimAllClear("list:$listId", today) },
        expansions = expansions,
    )
    val current = state
    if (filtering && current?.contents != null) {
        FilterSheet(current.contents, current.filter, current.days, current.contexts, onApply = model::setFilter, onDismiss = { filtering = false })
    }
    TaskPrompts(actions, state?.context, formats)
    ListActionsHost(listActions)
}

/**
 * The list screen without its view models, so previews can show it (D41):
 * the title block, the quick status chips, the open tasks in a segmented
 * group, and the Completed pill with its own group under it. Nothing shows
 * under the bar until [contents] and [context] are read.
 *
 * [contents] is what [filter] shows of [unfiltered], the list as read, in
 * [sort]'s order. Rows can be dragged only in manual order (D46); under a
 * sort, a long press opens a row's menu. The tasks in [expansions] show their
 * sub-tasks under them (D47), except while a drag lifts one.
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
    filter: TaskFilter = TaskFilter.NONE,
    unfiltered: ListContents? = contents,
    setFilter: (TaskFilter) -> Unit = {},
    sort: TaskSort = TaskSort.MANUAL,
    setSort: (TaskSort) -> Unit = {},
    claimAllClear: (today: LocalDate) -> Boolean = { false },
    expansions: Expansions = Expansions.NONE,
) {
    var showsCompleted by rememberSaveable { mutableStateOf(completedOpenAtFirst) }
    // Shown for the rest of this visit once the last open task is closed from its row, if it's this list's first today.
    var allClear by remember { mutableStateOf(false) }
    val lingered = rememberLingering(contents?.open.orEmpty(), contents?.completed.orEmpty(), actions.closing) {
        if (!filter.isOn && context != null && claimAllClear(context.today)) allClear = true
    }
    // A task closed from its row stays here a moment, shown done, then moves to Completed (5.4).
    val openTasks = lingered.open
    val completed = lingered.closed
    LaunchedEffect(openTasks.isEmpty()) { if (openTasks.isNotEmpty()) allClear = false }
    // A filter for a closed status is for completed tasks, so it opens their group (which can still be folded).
    val asksForClosed = contents != null && filter.asksForClosed(contents.statuses)
    LaunchedEffect(asksForClosed) { if (asksForClosed) showsCompleted = true }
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
        val counts = if (filter.isOn && unfiltered != null) {
            filteredCountsLine(openTasks.size, unfiltered.open.size, completed.size, unfiltered.completed.size)
        } else {
            countsLine(openTasks.size, completed.size)
        }
        TitleBlock(list.name, counts) { size -> ListIconBadge(list.color, list.listIcon, size = size) }
    }
    TaskScreen(header, onBack, menu, button, column) {
        if (list == null || context == null) return@TaskScreen
        // Open and completed tasks are each a segmented group, in the order on screen, so a drag reshapes the corners as it goes.
        val draggable = sort.allowsDrag
        fun rows(tasks: List<TaskSummary>) = segmentedItems(
            (if (draggable) tasks.inOrder(reorder.order) { it.task.id } else tasks).withSubtasks(expansions, hidden = reorder.draggedKey),
            key = { it.key },
            contentType = { it.contentType },
        ) { row, position ->
            when (row) {
                is GroupRow.Task -> {
                    val summary = row.item
                    val id = summary.task.id
                    TaskRow(
                        summary, context, formats, actions,
                        onOpen = { openTask(id) },
                        modifier = if (draggable) Modifier.reorderable(this, reorder, id) else Modifier.animateItem(),
                        position = position,
                        reorder = if (draggable) RowReorder(reorder) { by -> moveTaskBy(id, by) } else null,
                        expanded = expansions.isExpanded(id),
                    )
                }
                is GroupRow.Subtask -> SubtaskRow(row, context, actions, Modifier.animateItem(), position) { openTask(it) }
            }
        }
        if (contents.statuses.any { !it.isBuiltIn }) {
            item("quick", contentType = "quick") {
                QuickStatusChips(contents.statuses, filter, Modifier.padding(bottom = if (sort.isManual) 16.dp else 8.dp), onChange = setFilter)
            }
        }
        if (!sort.isManual) {
            item("sort", contentType = "sort") {
                SortChip(sort, Modifier.animateItem().padding(start = 4.dp, bottom = 16.dp)) { setSort(TaskSort.MANUAL) }
            }
        }
        if (openTasks.isEmpty() && filter.isOn) {
            // Asked for closed statuses, completed tasks are the answer, so there's nothing to say about open ones.
            if (!(asksForClosed && completed.isNotEmpty())) {
                item("none") {
                    NoTasks(
                        R.drawable.ic_filter_alt_off, MaterialTheme.colorScheme.onSurfaceVariant,
                        if (completed.isEmpty()) "No tasks match the filter" else "No open tasks match the filter",
                        Modifier.animateItem(),
                        action = { TextButton(onClick = { setFilter(TaskFilter.NONE) }) { Text("Clear filter") } },
                    )
                }
            }
        } else if (openTasks.isEmpty() && allClear) {
            item("all-clear") { AllClear(list.color.palette.accent, list.color.palette.container, Modifier.animateItem()) }
        } else if (openTasks.isEmpty()) {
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

/** The top bar's More menu. "Delete completed tasks" turns it into the setting's choices (D49). */
@Composable
private fun ListMenu(list: TaskList, actions: ListActionsViewModel) {
    var open by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val choices by LocalGraph.current.settings.fullScreen.collectAsStateWithLifecycle()
    val fullScreen = list.id in choices.listIds
    IconButton(onClick = {
        choosing = false
        open = true
    }) { SymbolIcon(R.drawable.ic_more_vert, "More") }
    DropdownMenu(open, onDismissRequest = { open = false }) {
        if (choosing) {
            ClearCompletedChoices(list.clearCompleted, onBack = { choosing = false }) { period ->
                open = false
                actions.chooseClearCompleted(list, period)
            }
            return@DropdownMenu
        }
        DropdownMenuItem(
            text = { Text("Edit list") },
            leadingIcon = { SymbolIcon(R.drawable.ic_edit, label = null) },
            onClick = {
                open = false
                actions.startEditing(list)
            },
        )
        DropdownMenuItem(
            text = {
                Column {
                    Text("Delete completed tasks")
                    Text(
                        clearCompletedLabel(list.clearCompleted),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            leadingIcon = { SymbolIcon(R.drawable.ic_auto_delete, label = null) },
            trailingIcon = { SymbolIcon(R.drawable.ic_chevron_right, label = null) },
            onClick = { choosing = true },
        )
        DropdownMenuItem(
            text = { Text("Full-screen reminders") },
            leadingIcon = { SymbolIcon(R.drawable.ic_notifications, label = null) },
            trailingIcon = { if (fullScreen) SymbolIcon(R.drawable.ic_check, label = null) },
            onClick = {
                open = false
                actions.setFullScreen(list.id, !fullScreen)
            },
            modifier = Modifier.semantics {
                role = Role.Checkbox
                toggleableState = ToggleableState(fullScreen)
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

/** Never, After a day, …, with a check on [current]; the first row goes back to the menu. */
@Composable
private fun ClearCompletedChoices(current: ClearCompleted?, onBack: () -> Unit, onPick: (ClearCompleted?) -> Unit) {
    DropdownMenuItem(
        text = { Text("Delete completed tasks", style = MaterialTheme.typography.titleSmall) },
        leadingIcon = { SymbolIcon(R.drawable.ic_arrow_back, "Back") },
        onClick = onBack,
    )
    HorizontalDivider()
    for (period in clearCompletedChoices) {
        val isCurrent = period == current
        DropdownMenuItem(
            text = { Text(clearCompletedLabel(period)) },
            trailingIcon = { if (isCurrent) SymbolIcon(R.drawable.ic_check, label = null) },
            onClick = { onPick(period) },
            modifier = Modifier.semantics {
                role = Role.RadioButton
                selected = isCurrent
            },
        )
    }
}

/** A list for the previews: the handoff's Inbox, or [count] numbered tasks, or none. */
private fun previewContents(count: Int? = null, empty: Boolean = false, rows: List<TaskSummary> = PreviewTasks.rows): ListContents {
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
private fun ListPreview(
    contents: ListContents,
    tone: Tone = Tone.DARK,
    fontScale: Float = 1f,
    completedOpen: Boolean = false,
    filter: TaskFilter = TaskFilter.NONE,
    sort: TaskSort = TaskSort.MANUAL,
    expansions: Expansions = Expansions.NONE,
) =
    PreviewSurface(tone) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            ListPage(
                contents.filtered(filter, PreviewFilters.days).sorted(sort), PreviewTasks.context, rememberDateFormats(), PreviewTasks.actions,
                moveTask = { _, _ -> }, moveTaskBy = { _, _ -> }, openTask = {}, onBack = {},
                menu = {
                    FilterButton(filter) {}
                    SortButton(sort) {}
                    IconButton(onClick = {}) { SymbolIcon(R.drawable.ic_more_vert, "More") }
                },
                button = { NewTaskButton(medium = true) {} },
                completedOpenAtFirst = completedOpen,
                filter = filter,
                unfiltered = contents,
                sort = sort,
                expansions = expansions,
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

@Preview(name = "List, ONGOING chosen", widthDp = 390, heightDp = 700)
@Composable
internal fun ListFiltered() = ListPreview(previewContents(), filter = PreviewFilters.ongoing)

@Preview(name = "List, a filter that matches nothing", widthDp = 390, heightDp = 700)
@Composable
internal fun ListFilteredToNothing() = ListPreview(previewContents(), filter = TaskFilter(due = DueFilter.OVERDUE, contextIds = setOf("home")))

@Preview(name = "List, by title A–Z, Completed open", widthDp = 390, heightDp = 1100)
@Composable
internal fun ListSorted() = ListPreview(previewContents(), completedOpen = true, sort = TaskSort.of(SortBy.TITLE))

@Preview(name = "List, ONGOING chosen, by due date, light", widthDp = 390, heightDp = 700)
@Composable
internal fun ListFilteredAndSorted() =
    ListPreview(previewContents(), Tone.LIGHT, filter = PreviewFilters.ongoing, sort = TaskSort.of(SortBy.DUE_DATE))

@Preview(name = "List, a task expanded, dark", widthDp = 390, heightDp = 1100)
@Composable
internal fun ListExpanded() = ListPreview(previewContents(rows = PreviewTasks.expanded.first), expansions = PreviewTasks.expanded.second)

@Preview(name = "List, a task expanded, light", widthDp = 390, heightDp = 1100)
@Composable
internal fun ListExpandedLight() =
    ListPreview(previewContents(rows = PreviewTasks.expanded.first), Tone.LIGHT, expansions = PreviewTasks.expanded.second)

/** "1 of 5 open · 0 of 1 done": a filtered list's counts. */
internal fun filteredCountsLine(open: Int, ofOpen: Int, done: Int, ofDone: Int): String =
    "$open of $ofOpen open · $done of $ofDone done"
