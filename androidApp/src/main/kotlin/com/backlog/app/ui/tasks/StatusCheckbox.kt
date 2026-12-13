package com.backlog.app.ui.tasks

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.backlog.app.ui.common.PreviewTones
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.title
import com.backlog.model.ListColor
import com.backlog.model.StatusCategory
import com.backlog.model.TaskItem

/**
 * A task's checkbox, which shows its status's category (D41): Open is a
 * ring, Active a half-filled ring, Stalled a ring with a pause, Done a filled
 * tick and Cancelled a filled cross. A dashed ring is a ghost (D26), never this.
 *
 * A tap completes the task, or reopens a closed one. [onLongPress], when
 * given, picks a status; [onToggle] null draws the glyph alone, for a row
 * that only shows it.
 *
 * @param color the list's accent: the ring, and the fill once closed.
 * @param size the glyph. A tappable one's touch target is at least 48 dp.
 * @param mark the tick's or cross's colour, cut out of the fill.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StatusCheckbox(
    category: StatusCategory,
    color: Color,
    onToggle: (() -> Unit)?,
    modifier: Modifier = Modifier,
    description: String? = null,
    onLongPress: (() -> Unit)? = null,
    onLongPressLabel: String? = null,
    size: Dp = 24.dp,
    mark: Color = MaterialTheme.colorScheme.surface,
) {
    val haptics = LocalHapticFeedback.current
    val closed = category.isClosed
    // A glyph alone takes only its own room; one that can be tapped takes 48 dp at least.
    val target = if (onToggle == null) size else maxOf(size, 48.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(target)
            .then(
                if (onToggle == null) {
                    Modifier
                } else {
                    Modifier
                        .clip(CircleShape)
                        .combinedClickable(
                            role = Role.Checkbox,
                            onLongClickLabel = onLongPressLabel,
                            onLongClick = onLongPress?.let { press ->
                                {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    press()
                                }
                            },
                            onClick = {
                                if (!closed) haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onToggle()
                            },
                        )
                        .semantics {
                            toggleableState = ToggleableState(closed)
                            stateDescription = when (category) {
                                StatusCategory.DONE -> "Done"
                                StatusCategory.CANCELLED -> "Cancelled"
                                else -> "Not done"
                            }
                            if (description != null) contentDescription = description
                        }
                },
            ),
    ) {
        Canvas(Modifier.size(size)) { drawStatus(category, color, mark) }
    }
}

/** The checkbox for a task: what it says to TalkBack follows from its title and state. */
@Composable
fun StatusCheckbox(
    task: TaskItem,
    category: StatusCategory,
    color: ListColor?,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onLongPress: (() -> Unit)? = null,
    size: Dp = 24.dp,
) = StatusCheckbox(
    category = category,
    color = color?.color ?: MaterialTheme.colorScheme.onSurfaceVariant,
    onToggle = onToggle,
    modifier = modifier,
    description = if (task.isCompleted) "Mark “${task.title}” as not done" else "Complete “${task.title}”",
    onLongPress = onLongPress,
    onLongPressLabel = "Set status",
    size = size,
)

/** A sub-task has no status of its own (D33): TODO or DONE, from its tick. */
val TaskItem.plainCategory: StatusCategory get() = if (isCompleted) StatusCategory.DONE else StatusCategory.OPEN

// Drawn on a 24-unit grid, as Material Symbols are, so every size matches.
private fun DrawScope.drawStatus(category: StatusCategory, color: Color, mark: Color) {
    val unit = size.minDimension / 24f
    val stroke = 2.5f * unit
    val center = Offset(size.width / 2, size.height / 2)
    val ring = (size.minDimension - stroke) / 2
    when (category) {
        StatusCategory.OPEN -> drawCircle(color, ring, center, style = Stroke(stroke))
        StatusCategory.ACTIVE -> {
            drawCircle(color, ring, center, style = Stroke(stroke))
            drawArc(color, -90f, 180f, useCenter = true, topLeft = center - Offset(ring, ring), size = Size(ring * 2, ring * 2))
        }
        StatusCategory.STALLED -> {
            drawCircle(color, ring, center, style = Stroke(stroke))
            val bar = 2.4f * unit
            val half = 3.75f * unit
            for (x in listOf(-2.6f * unit, 2.6f * unit)) {
                drawLine(color, center + Offset(x, -half), center + Offset(x, half), strokeWidth = bar, cap = StrokeCap.Round)
            }
        }
        StatusCategory.DONE, StatusCategory.CANCELLED -> {
            drawCircle(color, size.minDimension / 2, center)
            val path = Path().apply {
                fun at(x: Float, y: Float) = Offset(x * unit, y * unit) + (center - Offset(12 * unit, 12 * unit))
                if (category == StatusCategory.DONE) {
                    moveTo(at(7f, 12.5f).x, at(7f, 12.5f).y)
                    lineTo(at(10.5f, 16f).x, at(10.5f, 16f).y)
                    lineTo(at(17f, 8.5f).x, at(17f, 8.5f).y)
                } else {
                    moveTo(at(8.5f, 8.5f).x, at(8.5f, 8.5f).y)
                    lineTo(at(15.5f, 15.5f).x, at(15.5f, 15.5f).y)
                    moveTo(at(15.5f, 8.5f).x, at(15.5f, 8.5f).y)
                    lineTo(at(8.5f, 15.5f).x, at(8.5f, 15.5f).y)
                }
            }
            drawPath(path, mark, style = Stroke(2.4f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Preview(name = "Status checkbox: the five categories", widthDp = 390)
@Composable
internal fun StatusCheckboxPreview() = PreviewTones {
    Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
        for (size in listOf(24.dp, 44.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (category in StatusCategory.entries) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        StatusCheckbox(category, ListColor.SKY.color, onToggle = {}, size = size, description = category.title)
                        if (size == 24.dp) Text(category.title, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
