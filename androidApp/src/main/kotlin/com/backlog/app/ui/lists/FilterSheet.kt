package com.backlog.app.ui.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.backlog.app.R
import com.backlog.app.ui.common.PreviewSurface
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.tasks.PreviewTasks
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.Tone
import com.backlog.app.ui.theme.contextPalette
import com.backlog.model.ContextItem
import com.backlog.model.DueFilter
import com.backlog.model.FilterDays
import com.backlog.model.ListContents
import com.backlog.model.Priority
import com.backlog.model.TaskFilter
import com.backlog.model.TaskStatus
import com.backlog.model.contextChoices
import com.backlog.model.contextIds
import com.backlog.model.shownCount
import kotlinx.coroutines.launch

/** The sheet's test tag, so tests can tell its "ONGOING" from the quick chip behind it. */
internal const val FILTER_SHEET_TAG = "filterSheet"

/**
 * The list's Filter button in the top bar (D41). While a filter is on it's
 * filled with `secondaryContainer`, and TalkBack says how many groups are on.
 */
@Composable
internal fun FilterButton(filter: TaskFilter, onClick: () -> Unit) {
    val colors = if (filter.isOn) IconButtonDefaults.filledTonalIconButtonColors() else IconButtonDefaults.iconButtonColors()
    IconButton(
        onClick = onClick,
        colors = colors,
        modifier = Modifier.semantics {
            stateDescription = when (filter.groupsOn) {
                0 -> "Off"
                1 -> "1 group on"
                else -> "${filter.groupsOn} groups on"
            }
        },
    ) { SymbolIcon(R.drawable.ic_filter_alt, "Filter") }
}

private val FilterSaver = Saver<TaskFilter, String>(save = { it.encode() }, restore = { TaskFilter.decode(it) })

/**
 * The filter sheet (D41) over [contents], the list as read. It edits a copy
 * of [current]: "Show N tasks" applies it and closes, and dismissing the
 * sheet leaves the list's filter as it was.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilterSheet(
    contents: ListContents,
    current: TaskFilter,
    days: FilterDays,
    contexts: List<ContextItem>,
    onApply: (TaskFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable(stateSaver = FilterSaver) { mutableStateOf(current) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        FilterSheetContent(
            contents, draft, days, contexts,
            onChange = { draft = it },
            onShow = {
                onApply(draft)
                scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() }
            },
        )
    }
}

/** What the sheet holds, without the sheet, so previews can show it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilterSheetContent(
    contents: ListContents,
    draft: TaskFilter,
    days: FilterDays,
    contexts: List<ContextItem>,
    onChange: (TaskFilter) -> Unit,
    onShow: () -> Unit,
    query: TextFieldState = rememberTextFieldState(),
) {
    val colors = MaterialTheme.colorScheme
    val count = remember(contents, draft, days) { contents.shownCount(draft, days) }
    Column(
        Modifier
            .testTag(FILTER_SHEET_TAG)
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) {
            Text(
                "Filter ${contents.list.name}",
                style = MaterialTheme.typography.titleLargeEmphasized,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            TextButton(onClick = { onChange(TaskFilter.NONE) }, enabled = draft.isOn) {
                Text("Reset", style = MaterialTheme.typography.labelLargeEmphasized)
            }
        }

        // D33: a list with only TODO and DONE shows no status UI.
        if (contents.statuses.any { !it.isBuiltIn }) {
            SheetLabel("Status", top = 14.dp)
            StatusButtons(contents.statuses, draft.statusIds) { id, on ->
                onChange(draft.copy(statusIds = if (on) draft.statusIds + id else draft.statusIds - id))
            }
        }

        // D43: Any is no option chosen, as in Due.
        SheetLabel("Priority", top = 18.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (priority in FILTER_PRIORITIES) {
                FilterOption(priority.label, selected = draft.priority == priority) {
                    onChange(draft.copy(priority = if (draft.priority == priority) null else priority))
                }
            }
        }

        SheetLabel("Due", top = 18.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (due in DueFilter.entries) {
                FilterOption(due.label, selected = draft.due == due) {
                    onChange(draft.copy(due = if (draft.due == due) null else due))
                }
            }
        }

        SheetLabel("Context", top = 18.dp)
        if (contexts.isEmpty()) {
            Text(
                "No contexts yet. Type @ in quick add to tag a task with one.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        } else {
            ContextSearch(query)
            val onList = remember(contents) { contents.contextIds }
            val text = query.text.toString()
            val choices = remember(contexts, draft.contextIds, text, onList) { contextChoices(contexts, draft.contextIds, text, onList) }
            if (choices.shown.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp),
                ) {
                    for (context in choices.shown) {
                        val chosen = context.id in draft.contextIds
                        ContextOption(context.name, chosen) {
                            onChange(draft.copy(contextIds = if (chosen) draft.contextIds - context.id else draft.contextIds + context.id))
                        }
                    }
                }
            }
            val note = when {
                choices.more > 0 -> "${choices.more} more. Keep typing to narrow them down."
                text.isNotBlank() && choices.shown.size == draft.contextIds.size -> "No context matches “${text.trim()}”."
                else -> null
            }
            if (note != null) {
                Text(note, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp, top = 8.dp))
            }
        }

        Button(
            onClick = onShow,
            shape = BackLogShapes.Pill,
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
            modifier = Modifier.padding(top = 22.dp).fillMaxWidth().heightIn(min = 56.dp),
        ) {
            Text(if (count == 1) "Show 1 task" else "Show $count tasks", style = MaterialTheme.typography.titleMediumEmphasized)
        }
    }
}

/** The Priority group's options (D43), lowest first, as the Mac's segments. */
private val FILTER_PRIORITIES = listOf(Priority.LOW, Priority.MEDIUM, Priority.HIGH)

private val Priority.label: String
    get() = when (this) {
        Priority.NONE -> "None"
        Priority.LOW -> "Low"
        Priority.MEDIUM -> "Medium"
        Priority.HIGH -> "High"
    }

/** A group's label: 13 sp semibold, on the sheet's 8 dp inset. */
@Composable
private fun SheetLabel(text: String, top: Dp) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 18.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = top, bottom = 8.dp).semantics { heading() },
    )
}

/**
 * The Status group: the list's statuses as connected toggle buttons,
 * multi-select, chosen ones on `primary` with a tick (D41). Nine statuses
 * don't fit one row at 390 dp, so the buttons wrap into lines by their
 * measured widths, each line a connected group of its own that fills the
 * width. The tick's room is always counted, so choosing never reflows.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StatusButtons(statuses: List<TaskStatus>, chosen: Set<String>, onToggle: (id: String, on: Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val toggleColors = ToggleButtonDefaults.colors(
        containerColor = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
        checkedContainerColor = colors.primary,
        checkedContentColor = colors.onPrimary,
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = ButtonGroupDefaults.ConnectedSpaceBetween
        val widths = remember(statuses, style, density) {
            statuses.map { status ->
                with(density) { measurer.measure(status.name, style, maxLines = 1).size.width.toDp() } + BUTTON_CHROME
            }
        }
        val lines = remember(widths, maxWidth) { packLines(widths, maxWidth, gap) }
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            for (line in lines) {
                Row(horizontalArrangement = Arrangement.spacedBy(gap), modifier = Modifier.fillMaxWidth()) {
                    for ((place, index) in line.withIndex()) {
                        val status = statuses[index]
                        val checked = status.id in chosen
                        ToggleButton(
                            checked = checked,
                            onCheckedChange = { onToggle(status.id, it) },
                            shapes = when {
                                line.size == 1 -> ToggleButtonShapes(CircleShape, RoundedCornerShape(12.dp), CircleShape)
                                place == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                place == line.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            },
                            colors = toggleColors,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(widths[index].value).heightIn(min = 48.dp),
                        ) {
                            if (checked) {
                                SymbolIcon(R.drawable.ic_check, label = null, Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                            }
                            Text(
                                status.name,
                                style = if (checked) MaterialTheme.typography.labelLargeEmphasized else style,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * A status button's padding (8 dp each side) and its tick's room (16 dp and a
 * 6 dp gap), around its text. Four of the seeds in capitals (TODO, ONGOING,
 * WAITING, DONE) then fit one 358 dp line, as the handoff's four do.
 */
private val BUTTON_CHROME = 38.dp

/**
 * Indexes of [widths] in lines no wider than [max], every line with at least
 * one. As few lines as packing them greedily takes, with the buttons spread
 * evenly over them when that fits, so a wrapped group is two lines of two
 * rather than three and one.
 */
internal fun packLines(widths: List<Dp>, max: Dp, gap: Dp): List<List<Int>> {
    val greedy = mutableListOf<MutableList<Int>>()
    var used = 0.dp
    for ((index, width) in widths.withIndex()) {
        val line = greedy.lastOrNull()
        if (line != null && used + gap + width <= max) {
            line += index
            used += gap + width
        } else {
            greedy += mutableListOf(index)
            used = width
        }
    }
    if (greedy.size < 2) return greedy
    val even = widths.indices.chunked((widths.size + greedy.size - 1) / greedy.size)
    val fits = even.size == greedy.size && even.all { line -> line.sumOf { widths[it].value.toDouble() } + gap.value * (line.size - 1) <= max.value }
    return if (fits) even else greedy
}

/**
 * A 36 dp filter chip, as the handoff draws them: outlined with 10 dp
 * corners, and a pill on `secondaryContainer` with a tick once chosen. The
 * quick status chips and the sheet's Due group.
 */
@Composable
internal fun FilterOption(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = if (selected) MaterialTheme.typography.labelLargeEmphasized else MaterialTheme.typography.labelLarge, maxLines = 1) },
        leadingIcon = if (selected) {
            { SymbolIcon(R.drawable.ic_check, label = null, Modifier.size(FilterChipDefaults.IconSize)) }
        } else {
            null
        },
        shape = if (selected) BackLogShapes.Pill else BackLogShapes.FilterChip,
        colors = FilterChipDefaults.filterChipColors(
            labelColor = colors.onSurfaceVariant,
            selectedContainerColor = colors.secondaryContainer,
            selectedLabelColor = colors.onSecondaryContainer,
            selectedLeadingIconColor = colors.onSecondaryContainer,
        ),
        border = FilterChipDefaults.filterChipBorder(enabled = true, selected = selected, borderColor = colors.outlineVariant),
        modifier = modifier.heightIn(min = 36.dp),
    )
}

/** A context to filter by: the purple pill (D41), filled with the accent and ticked once chosen. */
@Composable
private fun ContextOption(name: String, selected: Boolean, onClick: () -> Unit) {
    val palette = contextPalette
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text("@$name", style = MaterialTheme.typography.labelLargeEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = if (selected) {
            { SymbolIcon(R.drawable.ic_check, label = null, Modifier.size(FilterChipDefaults.IconSize)) }
        } else {
            null
        },
        shape = BackLogShapes.Pill,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = palette.container,
            labelColor = palette.onContainer,
            selectedContainerColor = palette.accent,
            selectedLabelColor = palette.container,
            selectedLeadingIconColor = palette.container,
        ),
        border = null,
        modifier = Modifier.heightIn(min = 36.dp),
    )
}

/** The 48 dp search pill over every context. */
@Composable
private fun ContextSearch(query: TextFieldState) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(colors.surfaceContainerHigh, BackLogShapes.Pill)
            .padding(horizontal = 16.dp),
    ) {
        SymbolIcon(R.drawable.ic_search, label = null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
        BasicTextField(
            state = query,
            textStyle = style,
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
            decorator = { field ->
                Box(Modifier.padding(vertical = 12.dp)) {
                    if (query.text.isEmpty()) Text("Search contexts", style = style, color = colors.onSurfaceVariant)
                    field()
                }
            },
            modifier = Modifier.weight(1f).semantics { contentDescription = "Search contexts" },
        )
    }
}

/**
 * The quick status chips under the title (D41): All, then the list's
 * statuses other than TODO and DONE. They show and set the filter's status
 * part. Only lists with such statuses have them.
 */
@Composable
internal fun QuickStatusChips(statuses: List<TaskStatus>, filter: TaskFilter, modifier: Modifier = Modifier, onChange: (TaskFilter) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
    ) {
        FilterOption("All", selected = filter.statusIds.isEmpty()) { onChange(filter.withQuickStatus(null)) }
        for (status in statuses.filterNot { it.isBuiltIn }) {
            FilterOption(status.name, selected = status.id in filter.statusIds) { onChange(filter.withQuickStatus(status.id)) }
        }
    }
}

/** The handoff's sheet: the Inbox with ONGOING chosen and @home on its tasks. */
@Composable
private fun FilterSheetPreview(tone: Tone, draft: TaskFilter, contexts: List<ContextItem>, query: String = "", fontScale: Float = 1f) =
    PreviewSurface(tone) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            Box(Modifier.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).padding(top = 22.dp)) {
                FilterSheetContent(
                    PreviewFilters.contents, draft, PreviewFilters.days, contexts,
                    onChange = {}, onShow = {}, query = rememberTextFieldState(query),
                )
            }
        }
    }

internal object PreviewFilters {
    val contents: ListContents = PreviewTasks.rows.let { rows ->
        ListContents(
            PreviewTasks.inbox,
            rows.filter { !it.task.isCompleted && it.task.listId == PreviewTasks.inbox.id },
            rows.filter { it.task.isCompleted },
            PreviewTasks.context.statuses.getValue(PreviewTasks.inbox.id),
        )
    }
    val days = FilterDays.of(PreviewTasks.today, kotlinx.datetime.DayOfWeek.MONDAY)
    val ongoing = TaskFilter(statusIds = setOf("ongoing"))
    val few = listOf(ContextItem("home", "home"), ContextItem("phone", "phone"), ContextItem("work", "work"))
    /** Fifteen, so a search for "e" finds more than the sheet shows. */
    val many = few + listOf("errands", "deep-work", "laptop", "weekend", "garden", "kids", "car", "calls", "reading", "health", "finance", "travel")
        .mapIndexed { n, name -> ContextItem("c$n", name) }
}

@Preview(name = "Filter sheet, dark", widthDp = 390)
@Composable
internal fun FilterSheetDark() = FilterSheetPreview(Tone.DARK, PreviewFilters.ongoing, PreviewFilters.few)

@Preview(name = "Filter sheet, light, everything on", widthDp = 390)
@Composable
internal fun FilterSheetLight() = FilterSheetPreview(
    Tone.LIGHT,
    TaskFilter(setOf("ongoing", "waiting"), DueFilter.THIS_WEEK, setOf("home"), Priority.HIGH),
    PreviewFilters.few,
)

@Preview(name = "Filter sheet, black, searching many contexts", widthDp = 390)
@Composable
internal fun FilterSheetBlack() = FilterSheetPreview(Tone.BLACK, TaskFilter(contextIds = setOf("c4")), PreviewFilters.many, query = "e")

@Preview(name = "Filter sheet, 1.3× text", widthDp = 390)
@Composable
internal fun FilterSheetLargeText() = FilterSheetPreview(Tone.DARK, PreviewFilters.ongoing, PreviewFilters.few, fontScale = 1.3f)
