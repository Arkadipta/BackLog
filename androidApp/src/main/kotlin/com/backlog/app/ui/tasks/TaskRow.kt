package com.backlog.app.ui.tasks

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.backlog.app.R
import com.backlog.app.ui.common.ReorderState
import com.backlog.app.ui.common.SwipeAction
import com.backlog.app.ui.common.SwipeActions
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.dragAfterLongPress
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.contextColor
import com.backlog.app.ui.theme.listIcon
import com.backlog.app.ui.theme.tabular
import com.backlog.app.ui.theme.tint
import com.backlog.model.ContextItem
import com.backlog.model.ListColor
import com.backlog.model.Priority
import com.backlog.model.StatusCategory
import com.backlog.model.TaskItem
import com.backlog.model.TaskList
import com.backlog.model.TaskStatus
import com.backlog.model.TaskSummary
import kotlinx.datetime.LocalDate

private val RowShape = RoundedCornerShape(16.dp)

/** How a row moves by hand, in a screen whose order is the user's own. */
class RowReorder(
    val state: ReorderState,
    /** One place up (-1) or down (1): TalkBack's actions. */
    val moveBy: (Int) -> Unit,
)

/**
 * A task: at least 56 dp high (spec, Visual design), with its details on a
 * second line. A tap opens it. Swipe right to complete, left to reschedule. A
 * long press lifts it to reorder, or without moving opens its menu. TalkBack
 * gets the same as actions.
 *
 * @param showsList Today, Planned and a context say which list each task is in.
 * @param showsDate false shows only the due time: the calendar's agenda,
 *   whose heading gives the day (5.2).
 * @param drag a long press that moves takes the row somewhere else, as the
 *   calendar's does: the gesture it adds calls `menu` for a long press that
 *   never moved. Not with [reorder].
 */
@Composable
fun TaskRow(
    summary: TaskSummary,
    context: RowContext,
    formats: DateFormats,
    actions: TaskActionsViewModel,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    showsList: Boolean = false,
    reorder: RowReorder? = null,
    showsDate: Boolean = true,
    drag: (Modifier.(menu: () -> Unit) -> Modifier)? = null,
) {
    val task = summary.task
    val list = context.listOf(summary)
    val statuses = context.statusesFor(summary)
    val colors = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    val lift by animateDpAsState(if (reorder?.state?.draggedKey == task.id) 6.dp else 0.dp, label = "lift")

    Surface(shape = RowShape, shadowElevation = lift, color = Color.Transparent, modifier = modifier) {
        SwipeActions(
            right = SwipeAction(
                if (task.isCompleted) R.drawable.ic_undo else R.drawable.ic_check_circle,
                if (task.isCompleted) "Not done" else "Complete",
                colors.primary,
                colors.onPrimary,
            ) { actions.toggle(summary) },
            left = if (task.isCompleted) {
                null
            } else {
                SwipeAction(R.drawable.ic_calendar_month, "Reschedule", colors.tertiary, colors.onTertiary) {
                    actions.askReschedule(task)
                }
            },
        ) { swiping ->
            Surface(
                shape = RowShape,
                color = when {
                    lift > 0.dp -> colors.surfaceContainerHigh
                    swiping -> colors.surface
                    else -> Color.Transparent
                },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .semantics { customActions = accessibilityActions(summary, statuses, actions, reorder) }
                        .then(
                            when {
                                reorder != null -> Modifier
                                    .clickable(onClick = onOpen)
                                    .dragAfterLongPress(reorder.state, task.id) { menuOpen = true }
                                drag != null -> Modifier.clickable(onClick = onOpen).drag { menuOpen = true }
                                else -> Modifier.combinedClickable(
                                    onLongClickLabel = "Show actions",
                                    onLongClick = { menuOpen = true },
                                    onClick = onOpen,
                                )
                            },
                        )
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(end = 12.dp),
                ) {
                    TaskCheckbox(task, summary.status.category == StatusCategory.CANCELLED, list?.color) { actions.toggle(summary) }
                    Column(Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            task.title,
                            style = MaterialTheme.typography.bodyLarge,
                            textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
                            color = if (task.isCompleted) colors.onSurfaceVariant else colors.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Details(summary, context.today, formats, list.takeIf { showsList }, showsDate)
                    }
                    // Only for a status the checkbox doesn't already say, as on the Mac (D33).
                    if (!summary.status.isBuiltIn) {
                        StatusChip(summary.status, task.isCompleted) { actions.askStatus(summary) }
                    }
                    PriorityMark(task.priority)
                }
                TaskMenu(menuOpen, summary, hasStatuses = statuses.isNotEmpty(), actions) { menuOpen = false }
            }
        }
    }
}

private fun accessibilityActions(
    summary: TaskSummary,
    statuses: List<TaskStatus>,
    actions: TaskActionsViewModel,
    reorder: RowReorder?,
): List<CustomAccessibilityAction> = buildList {
    val task = summary.task
    fun action(label: String, run: () -> Unit) = add(CustomAccessibilityAction(label) { run(); true })
    if (!task.isCompleted) action("Reschedule") { actions.askReschedule(task) }
    if (statuses.isNotEmpty()) action("Set status") { actions.askStatus(summary) }
    if (reorder != null) {
        action("Move up") { reorder.moveBy(-1) }
        action("Move down") { reorder.moveBy(1) }
    }
    action("Move to list") { actions.askList(task) }
    action("Delete") { actions.delete(task) }
}

@Composable
private fun TaskMenu(
    open: Boolean,
    summary: TaskSummary,
    hasStatuses: Boolean,
    actions: TaskActionsViewModel,
    close: () -> Unit,
) {
    val task = summary.task
    DropdownMenu(open, onDismissRequest = close) {
        @Composable
        fun item(label: String, icon: Int, run: () -> Unit) = DropdownMenuItem(
            text = { Text(label) },
            leadingIcon = { SymbolIcon(icon, label = null) },
            onClick = {
                close()
                run()
            },
        )
        if (!task.isCompleted) item("Reschedule", R.drawable.ic_calendar_month) { actions.askReschedule(task) }
        if (hasStatuses) item("Set status", R.drawable.ic_contrast) { actions.askStatus(summary) }
        item("Move to list", R.drawable.ic_drive_file_move) { actions.askList(task) }
        item("Delete", R.drawable.ic_delete) { actions.delete(task) }
    }
}

/** A circle in the list's colour, filled when done, with a cross if a Cancelled status closed it. */
@Composable
internal fun TaskCheckbox(task: TaskItem, cancelled: Boolean, color: ListColor?, onToggle: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .toggleable(task.isCompleted, role = Role.Checkbox) {
                if (it) haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                onToggle()
            }
            .semantics {
                contentDescription = if (task.isCompleted) "Mark “${task.title}” as not done" else "Complete “${task.title}”"
                stateDescription = if (!task.isCompleted) "Not done" else if (cancelled) "Cancelled" else "Done"
            },
    ) {
        SymbolIcon(
            when {
                !task.isCompleted -> R.drawable.ic_circle
                cancelled -> R.drawable.ic_cancel_fill
                else -> R.drawable.ic_check_circle_fill
            },
            label = null,
            tint = color?.color ?: MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The second line; nothing at all for a task with only a title. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Details(summary: TaskSummary, today: LocalDate, formats: DateFormats, list: TaskList?, showsDate: Boolean) {
    val task = summary.task
    val repeats = remember(task.rrule) { task.repeatRule != null }
    val due = task.dueDate.takeIf { showsDate || task.dueTime != null }
    if (list == null && due == null && summary.progress == null && !repeats && summary.contexts.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (due != null) DueChip(task, due, today, formats, showsDate)
        if (repeats) {
            SymbolIcon(R.drawable.ic_repeat, "Repeats", Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        }
        summary.progress?.let { progress ->
            Detail(
                "${progress.done}/${progress.total}",
                R.drawable.ic_checklist,
                Modifier.semantics(mergeDescendants = true) {
                    contentDescription = "${progress.done} of ${progress.total} sub-tasks done"
                },
            )
        }
        if (list != null) Detail(list.name, list.listIcon.drawable)
        RowContexts(summary.contexts)
    }
}

@Composable
internal fun Detail(text: String, icon: Int, modifier: Modifier = Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = modifier) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        SymbolIcon(icon, label = null, Modifier.size(16.dp), color)
        Text(
            text,
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 140.dp),
        )
    }
}

@Composable
internal fun DueChip(task: TaskItem, date: LocalDate, today: LocalDate, formats: DateFormats, showsDate: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val overdue = date < today && !task.isCompleted
    val time = task.dueTime
    val text = if (showsDate || time == null) formats.due(date, time, today) else formats.time(time)
    Chip(
        text,
        when {
            overdue -> colors.error
            date == today && !task.isCompleted -> colors.primary
            else -> colors.onSurfaceVariant
        },
        Modifier.semantics { contentDescription = if (overdue) "Overdue, $text" else "Due $text" },
    )
}

/** At most two, and a count of the rest, as on the Mac. */
@Composable
private fun RowContexts(contexts: List<ContextItem>) {
    for (context in contexts.take(SHOWN_CONTEXTS)) {
        Chip("@${context.name}", contextColor, Modifier.widthIn(max = 120.dp))
    }
    if (contexts.size > SHOWN_CONTEXTS) {
        val rest = contexts.drop(SHOWN_CONTEXTS)
        Text(
            "+${rest.size}",
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { contentDescription = rest.joinToString { "@${it.name}" } },
        )
    }
}

private const val SHOWN_CONTEXTS = 2

@Composable
internal fun Chip(text: String, tint: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium.tabular(),
        color = tint,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.background(tint.copy(alpha = 0.12f), CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** Tinted by category. A tap picks another; the touch target is 48 dp high. */
@Composable
private fun StatusChip(status: TaskStatus, closed: Boolean, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RowShape)
            .clickable(onClickLabel = "Set status", role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp)
            .semantics { contentDescription = "Status: ${status.name}" },
    ) {
        Chip(
            status.name,
            if (closed) MaterialTheme.colorScheme.onSurfaceVariant else status.category.tint,
            Modifier.widthIn(max = 112.dp),
        )
    }
}

/** `!`, `!!` or `!!!`, as quick-add writes them. */
@Composable
private fun PriorityMark(priority: Priority) {
    val (color, label) = when (priority) {
        Priority.NONE -> return
        Priority.LOW -> ListColor.SKY.color to "Low priority"
        Priority.MEDIUM -> ListColor.AMBER.color to "Medium priority"
        Priority.HIGH -> MaterialTheme.colorScheme.error to "High priority"
    }
    Text(
        "!".repeat(priority.level),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = color,
        modifier = Modifier.padding(start = 4.dp).semantics { contentDescription = label },
    )
}
