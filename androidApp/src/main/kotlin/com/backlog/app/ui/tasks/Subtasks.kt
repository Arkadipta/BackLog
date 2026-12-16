package com.backlog.app.ui.tasks

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.backlog.app.ui.common.LocalReducedMotion
import com.backlog.app.ui.common.Motion
import com.backlog.app.ui.common.SegmentPosition
import com.backlog.app.ui.common.animateMotionColor
import com.backlog.app.ui.common.animateSwitch
import com.backlog.app.ui.common.animatedShape
import com.backlog.app.ui.common.motionSpeed
import com.backlog.app.ui.common.segmentGap
import com.backlog.model.Checklist
import com.backlog.model.ListColor
import com.backlog.model.TaskItem
import com.backlog.model.TaskSummary

/**
 * The tasks a screen shows expanded, and the sub-tasks of each once read
 * (D47). A task stays expanded while it has no sub-tasks, so it opens again
 * if it gets some, as on the Mac.
 */
@Immutable
data class Expansions(
    val ids: Set<String> = emptySet(),
    val checklists: Map<String, Checklist> = emptyMap(),
    /** Expanded tasks whose sub-tasks are fading out before they fold ("Remove animations"). */
    val folding: Set<String> = emptySet(),
) {
    /** What the chip says: a task that's folding already says it's collapsed. */
    fun isExpanded(taskId: String): Boolean = taskId in ids && taskId !in folding

    /** Empty until they've been read. */
    fun subtasksOf(taskId: String): List<TaskItem> =
        if (taskId in ids) checklists[taskId]?.items.orEmpty() else emptyList()

    companion object {
        val NONE = Expansions()
    }
}

/** One row of a task group: a task, or a sub-task under its expanded task (D47). */
sealed interface GroupRow<out T> {
    val key: Any

    data class Task<T>(val item: T, override val key: Any) : GroupRow<T>

    /** [leaving]: fading out before its task folds. */
    data class Subtask(val parent: TaskSummary, val item: TaskItem, val leaving: Boolean = false) : GroupRow<Nothing> {
        override val key: Any get() = "subtask:${item.id}"
    }
}

/**
 * These rows, each expanded task followed by its sub-tasks in their order.
 * [summary] is null for a row that can't expand, such as a calendar ghost;
 * [hidden] is a task whose sub-tasks stay out, as the row lifted by a drag.
 */
fun <T> List<T>.withSubtasks(
    expansions: Expansions,
    key: (T) -> String,
    summary: (T) -> TaskSummary?,
    hidden: String? = null,
): List<GroupRow<T>> {
    if (expansions.ids.isEmpty()) return map { GroupRow.Task(it, key(it)) }
    return flatMap { item ->
        val task = summary(item)
        val subtasks = if (task == null || task.progress == null || task.task.id == hidden) emptyList() else expansions.subtasksOf(task.task.id)
        val leaving = task != null && task.task.id in expansions.folding
        listOf(GroupRow.Task(item, key(item))) + subtasks.map { GroupRow.Subtask(task!!, it, leaving) }
    }
}

/** For a lazy column's `contentType`. */
val GroupRow<*>.contentType: String get() = if (this is GroupRow.Subtask) "subtask" else "task"

/** For screens whose rows are task summaries. */
fun List<TaskSummary>.withSubtasks(expansions: Expansions, hidden: String? = null): List<GroupRow<TaskSummary>> =
    withSubtasks(expansions, { it.task.id }, { it }, hidden)

/**
 * A sub-task under its expanded task (D47), in the task's group: indented so
 * its checkbox sits under the task's title, then its title. The tick writes
 * at once, as in the task's details; a tap opens the parent's details. It
 * can't be swiped or dragged here.
 *
 * Give it `animateItem()`, which slides it in and out. With "Remove
 * animations" on, that's instant, so it fades in itself, and fades out while
 * [leaving] (D42).
 */
@Composable
fun SubtaskRow(
    item: TaskItem,
    parent: TaskItem,
    color: ListColor?,
    onToggle: () -> Unit,
    onOpenParent: () -> Unit,
    modifier: Modifier = Modifier,
    position: SegmentPosition = SegmentPosition.MIDDLE,
    leaving: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val reduced = LocalReducedMotion.current
    val shown = remember { Animatable(if (reduced) 0f else 1f) }
    LaunchedEffect(leaving, reduced) {
        motionSpeed(reduced) { shown.animateTo(if (leaving) 0f else 1f, Motion.crossfade()) }
    }
    val struck by animateSwitch(
        item.isCompleted,
        enter = Motion.fade(Motion.STRIKE_MILLIS, Motion.STRIKE_DELAY_MILLIS),
        exit = Motion.fade(Motion.UNCHECK_MILLIS),
    )
    val titleColor = animateMotionColor(if (item.isCompleted) colors.onSurfaceVariant else colors.onSurface)
    var titleLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val style = MaterialTheme.typography.bodyMedium
    Surface(
        shape = position.animatedShape(),
        color = colors.surfaceContainer,
        modifier = modifier.segmentGap(position).graphicsLayer { alpha = shown.value },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clickable(onClickLabel = "Open “${parent.title}”", onClick = onOpenParent)
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(start = SUBTASK_INDENT, end = 16.dp),
        ) {
            StatusCheckbox(item, item.plainCategory, color, onToggle = onToggle, size = 20.dp)
            Text(
                item.title,
                style = style,
                color = titleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { titleLayout = it },
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 2.dp, top = 12.dp, bottom = 12.dp)
                    .strikeThrough({ titleLayout }, { struck }, reduced, { titleColor }, style.fontSize),
            )
        }
    }
}

/** [row] in its parent's list colour; [open] opens a task's details by id. */
@Composable
fun SubtaskRow(
    row: GroupRow.Subtask,
    context: RowContext,
    actions: TaskRowActions,
    modifier: Modifier,
    position: SegmentPosition,
    open: (String) -> Unit,
) = SubtaskRow(
    row.item,
    row.parent.task,
    context.listOf(row.parent)?.color,
    onToggle = { actions.toggleSubtask(row.item) },
    onOpenParent = { open(row.parent.task.id) },
    modifier = modifier,
    position = position,
    leaving = row.leaving,
)

/**
 * A task row's title starts 58 dp in: 4 dp of padding, the 48 dp checkbox and
 * 6 dp. A sub-task's 20 dp glyph is centred in its own 48 dp target, so this
 * puts the glyph's left edge under the title's.
 */
private val SUBTASK_INDENT = 44.dp
