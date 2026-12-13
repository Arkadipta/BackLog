package com.backlog.app.ui.detail

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.backlog.app.R
import com.backlog.app.ui.common.AddField
import com.backlog.app.ui.common.InlineField
import com.backlog.app.ui.common.ReorderState
import com.backlog.app.ui.common.SegmentPosition
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.dragHandle
import com.backlog.app.ui.common.reorderable
import com.backlog.app.ui.common.segmentGap
import com.backlog.app.ui.tasks.StatusCheckbox
import com.backlog.app.ui.tasks.plainCategory
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.contextPalette
import com.backlog.app.ui.theme.fieldColor
import com.backlog.app.ui.theme.tabular
import com.backlog.model.Checklist
import com.backlog.model.ContextItem
import com.backlog.model.ListColor
import com.backlog.model.TaskField
import com.backlog.model.TaskItem

/** A dashed outline of [shape], inside the bounds: an add chip, or a sub-task still to be written. */
internal fun Modifier.dashedBorder(width: Dp, color: Color, shape: Shape): Modifier = drawWithCache {
    val stroke = width.toPx()
    val outline = shape.createOutline(size.copy(size.width - stroke, size.height - stroke), layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    val style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
    onDrawBehind { translate(stroke / 2, stroke / 2) { drawPath(path, color, style = style) } }
}

/** Where a slice of a card that spans several lazy items sits: the card's corners go on the first and last. */
internal enum class CardSlice { TOP, MIDDLE, BOTTOM, WHOLE }

/**
 * Draws this item's slice of a card on `surfaceContainerLow` (28 dp corners,
 * 12 dp from the screen's sides, 8 dp inside), so a card can hold lazy rows
 * that reorder.
 */
@Composable
internal fun Modifier.cardSlice(slice: CardSlice): Modifier {
    val corner = 28.dp
    val shape = when (slice) {
        CardSlice.TOP -> RoundedCornerShape(topStart = corner, topEnd = corner)
        CardSlice.MIDDLE -> RoundedCornerShape(0.dp)
        CardSlice.BOTTOM -> RoundedCornerShape(bottomStart = corner, bottomEnd = corner)
        CardSlice.WHOLE -> BackLogShapes.Tile
    }
    return padding(horizontal = 12.dp)
        .background(MaterialTheme.colorScheme.surfaceContainerLow, shape)
        .padding(
            start = 8.dp,
            end = 8.dp,
            top = if (slice == CardSlice.TOP || slice == CardSlice.WHOLE) 8.dp else 0.dp,
            bottom = if (slice == CardSlice.BOTTOM || slice == CardSlice.WHOLE) 8.dp else 0.dp,
        )
}

/** A card's title, and what's on its right. */
@Composable
internal fun CardHeader(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 12.dp, end = 4.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        trailing()
    }
}

// Contexts and fields ------------------------------------------------------------------

/**
 * A top-level task's contexts and fields (D31, D32), each row ending in a
 * dashed add chip. A tap on a context takes it off; a tap on a field edits it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagsCard(contexts: List<ContextItem>, fields: List<TaskField>, edits: TaskDetailEdits, modifier: Modifier = Modifier) {
    Column(modifier.cardSlice(CardSlice.WHOLE).padding(horizontal = 8.dp, vertical = 4.dp)) {
        TagRow("Contexts") {
            val palette = contextPalette
            for (context in contexts) {
                Chip(
                    BackLogShapes.Pill,
                    palette.container,
                    onClickLabel = "Remove",
                    onClick = { edits.removeContext(context.id) },
                ) {
                    Text("@${context.name}", color = palette.onContainer, style = chipText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
                    SymbolIcon(R.drawable.ic_close, label = null, Modifier.padding(start = 4.dp).size(16.dp), palette.onContainer)
                }
            }
            AddChip("@context", "Add a context", BackLogShapes.Pill) { edits.prompt = DetailPrompt.AddContext }
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh)
        TagRow("Fields") {
            val key = fieldColor
            for (field in fields) {
                Chip(FieldShape, MaterialTheme.colorScheme.surfaceContainerHigh, onClickLabel = "Edit", onClick = { edits.prompt = DetailPrompt.EditField(field) }) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = key, fontWeight = FontWeight.SemiBold)) { append(field.key) }
                            append(":")
                            append(field.value)
                        },
                        style = chipText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 220.dp),
                    )
                }
            }
            AddChip("key:value", "Add a field", FieldShape, monospace = true) { edits.prompt = DetailPrompt.EditField(null) }
        }
    }
}

private val FieldShape = RoundedCornerShape(10.dp)

private val chipText @Composable get() = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp)

/** A label, then chips that wrap under each other. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagRow(label: String, chips: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.widthIn(min = 76.dp).heightIn(min = 48.dp).padding(end = 8.dp), contentAlignment = Alignment.CenterStart) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
    }
}

/** A 36 dp chip in a 48 dp touch target. */
@Composable
private fun Chip(
    shape: Shape,
    color: Color,
    onClickLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier.minimumInteractiveComponentSize(), contentAlignment = Alignment.Center) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .heightIn(min = 36.dp)
                .clip(shape)
                .background(color)
                .clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) { content() }
    }
}

/** "+ @context" or "+ key:value", outlined with dashes. TalkBack says what it adds. */
@Composable
private fun AddChip(text: String, description: String, shape: Shape, monospace: Boolean = false, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.minimumInteractiveComponentSize(), contentAlignment = Alignment.Center) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .heightIn(min = 36.dp)
                .clip(shape)
                .dashedBorder(1.5.dp, MaterialTheme.colorScheme.outline, shape)
                .clickable(role = Role.Button, onClick = onClick)
                .clearAndSetSemantics {
                    contentDescription = description
                    role = Role.Button
                }
                .padding(start = 10.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
        ) {
            SymbolIcon(R.drawable.ic_add, label = null, Modifier.size(16.dp), color)
            Text(text, style = if (monospace) chipText.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp) else chipText, color = color)
        }
    }
}

// Sub-tasks ---------------------------------------------------------------------------

/** "none yet", or how many are done: "1 of 3". */
@Composable
internal fun SubtasksHeader(checklist: Checklist, modifier: Modifier = Modifier) {
    CardHeader("Sub-tasks", modifier) {
        val progress = checklist.progress
        Text(
            if (progress == null) "none yet" else "${progress.done} of ${progress.total}",
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier
                .padding(end = 8.dp)
                .semantics { if (progress != null) contentDescription = "${progress.done} of ${progress.total} sub-tasks done" },
        )
    }
}

/** A row's corners in the sub-tasks' group: 20 dp outside, to sit inside the card's 28 dp, and 6 dp between rows. */
private val SegmentPosition.inCard: Shape
    get() {
        val outer = 20.dp
        val inner = BackLogShapes.GroupInner
        return when (this) {
            SegmentPosition.SINGLE -> RoundedCornerShape(outer)
            SegmentPosition.FIRST -> RoundedCornerShape(outer, outer, inner, inner)
            SegmentPosition.MIDDLE -> RoundedCornerShape(inner)
            SegmentPosition.LAST -> RoundedCornerShape(inner, inner, outer, outer)
        }
    }

/** Ticked, renamed in place and dragged by its handle. The delete button shows while it's being edited. */
@Composable
internal fun LazyItemScope.SubtaskRow(
    item: TaskItem,
    color: ListColor?,
    position: SegmentPosition,
    reorder: ReorderState,
    edits: TaskDetailEdits,
) {
    var editing by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val lift by animateDpAsState(if (reorder.draggedKey == item.id) 6.dp else 0.dp, label = "lift")
    Box(Modifier.reorderable(this, reorder, item.id).cardSlice(CardSlice.MIDDLE).segmentGap(position)) {
        Surface(
            shape = position.inCard,
            shadowElevation = lift,
            color = if (lift > 0.dp) colors.surfaceContainerHigh else colors.surfaceContainer,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 2.dp)) {
                StatusCheckbox(item, item.plainCategory, color, onToggle = { edits.toggleSubtask(item) })
                InlineField(
                    item.title,
                    "Sub-task",
                    MaterialTheme.typography.bodyLarge.copy(
                        color = if (item.isCompleted) colors.onSurfaceVariant else colors.onSurface,
                        textDecoration = if (item.isCompleted) TextDecoration.LineThrough else null,
                    ),
                    Modifier
                        .weight(1f)
                        .padding(start = 4.dp, top = 14.dp, bottom = 14.dp)
                        .semantics {
                            customActions = listOf(
                                CustomAccessibilityAction("Move up") { edits.moveSubtask(item.id, -1); true },
                                CustomAccessibilityAction("Move down") { edits.moveSubtask(item.id, 1); true },
                                CustomAccessibilityAction("Delete") { edits.deleteSubtask(item); true },
                            )
                        },
                    onFocus = { editing = it },
                ) { edits.rename(item.id, it) }
                if (editing) {
                    IconButton(onClick = { edits.deleteSubtask(item) }) {
                        SymbolIcon(R.drawable.ic_close, "Delete “${item.title}”", Modifier.size(20.dp), colors.onSurfaceVariant)
                    }
                }
                SymbolIcon(
                    R.drawable.ic_drag_handle,
                    label = "Drag “${item.title}”",
                    Modifier.dragHandle(reorder, item.id).padding(12.dp),
                    colors.onSurfaceVariant,
                )
            }
        }
    }
}

/** The line that adds a sub-task, after a dashed ring where its checkbox will be. Sub-tasks are one level deep. */
@Composable
internal fun AddSubtaskRow(position: SegmentPosition, edits: TaskDetailEdits, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.cardSlice(CardSlice.BOTTOM).segmentGap(position)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .background(colors.surfaceContainer, position.inCard)
                .padding(start = 2.dp, end = 16.dp),
        ) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(22.dp).dashedBorder(2.dp, colors.outline, BackLogShapes.RoundContainer))
            }
            AddField(
                edits.newSubtask,
                "Add a sub-task",
                MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                Modifier.weight(1f).padding(start = 4.dp, top = 14.dp, bottom = 14.dp),
                onAdd = edits::addSubtask,
            )
        }
    }
}

// Shared ------------------------------------------------------------------------------

/** The chip under the title: the task's list, or a sub-task's parent after [prefix] ("Sub-task of"). */
@Composable
internal fun TitleChip(
    @DrawableRes icon: Int,
    text: String,
    onClickLabel: String,
    modifier: Modifier = Modifier,
    prefix: String? = null,
    iconTint: Color? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.minimumInteractiveComponentSize(), contentAlignment = Alignment.CenterStart) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .heightIn(min = 32.dp)
                .clip(BackLogShapes.MetaChip)
                .background(colors.surfaceContainer)
                .border(1.dp, colors.outlineVariant, BackLogShapes.MetaChip)
                .clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
                .padding(start = 8.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        ) {
            SymbolIcon(icon, label = null, Modifier.size(18.dp), iconTint ?: colors.onSurfaceVariant)
            if (prefix != null) Text(prefix, style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp), color = colors.outline, maxLines = 1)
            Text(
                text,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
