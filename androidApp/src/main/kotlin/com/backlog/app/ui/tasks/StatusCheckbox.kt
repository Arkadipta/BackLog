package com.backlog.app.ui.tasks

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
import com.backlog.app.ui.common.LocalReducedMotion
import com.backlog.app.ui.common.Motion
import com.backlog.app.ui.common.PreviewTones
import com.backlog.app.ui.common.motionSpeed
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.title
import com.backlog.model.ListColor
import com.backlog.model.StatusCategory
import com.backlog.model.TaskItem
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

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
    val glyph = rememberGlyphMotion(category)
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
                                // A light tick for completing (spec, Animated moments), a softer one for reopening.
                                haptics.performHapticFeedback(if (closed) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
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
        Canvas(
            Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = glyph.bump.value
                    scaleY = glyph.bump.value
                },
        ) { drawGlyph(glyph.from, glyph.to, glyph.progress.value, glyph.reduced, color, mark) }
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

/**
 * The glyph on screen and where it's going (5.4). Closing fills the ring in
 * the list's colour, then draws the tick (or cross), with a small bump;
 * reopening runs that back. Other changes crossfade, as every change does
 * with "Remove animations" on.
 */
@Stable
private class GlyphMotion(initial: StatusCategory) {
    var from by mutableStateOf(initial)
    var to by mutableStateOf(initial)
    var reduced by mutableStateOf(false)
    val progress = Animatable(1f)
    val bump = Animatable(1f)
}

@Composable
private fun rememberGlyphMotion(category: StatusCategory): GlyphMotion {
    val reduced = LocalReducedMotion.current
    val motion = remember { GlyphMotion(category) }
    LaunchedEffect(category) {
        if (category == motion.to) return@LaunchedEffect
        // Halfway through a change, the glyph on screen is closer to where it was going.
        motion.from = if (motion.progress.value >= 0.5f) motion.to else motion.from
        motion.to = category
        motion.reduced = reduced
        motion.progress.snapTo(0f)
        val closing = category.isClosed && !motion.from.isClosed
        val opening = !category.isClosed && motion.from.isClosed
        val spec: AnimationSpec<Float> = when {
            reduced -> Motion.crossfade()
            closing -> tween(Motion.CHECK_MILLIS, easing = LinearEasing)
            opening -> tween(Motion.UNCHECK_MILLIS, easing = LinearEasing)
            else -> Motion.fade(Motion.CROSSFADE_MILLIS + 50)
        }
        motionSpeed(reduced) {
            coroutineScope {
                launch { motion.progress.animateTo(1f, spec) }
                if (closing && !reduced) {
                    launch {
                        motion.bump.animateTo(0.84f, tween(70))
                        motion.bump.animateTo(1f, Motion.pop())
                    }
                }
            }
        }
    }
    return motion
}

private fun DrawScope.drawGlyph(from: StatusCategory, to: StatusCategory, progress: Float, reduced: Boolean, color: Color, mark: Color) {
    val glyph = Glyph(this)
    when {
        progress >= 1f || from == to -> glyph.draw(to, color, mark)
        reduced -> {
            glyph.draw(from, color, mark, alpha = 1f - progress)
            glyph.draw(to, color, mark, alpha = progress)
        }
        to.isClosed && !from.isClosed -> glyph.close(from, to, progress, color, mark)
        from.isClosed && !to.isClosed -> glyph.close(to, from, 1f - progress, color, mark)
        to.isClosed -> {
            // Done and Cancelled: the disc stays, the marks crossfade.
            glyph.disc(color)
            glyph.mark(from, mark, alpha = 1f - progress)
            glyph.mark(to, mark, alpha = progress)
        }
        else -> {
            // Open, Active and Stalled share the ring; what's inside it crossfades.
            glyph.ring(color)
            glyph.inside(from, color, alpha = 1f - progress)
            glyph.inside(to, color, alpha = progress)
        }
    }
}

/** Drawn on a 24-unit grid, as Material Symbols are, so every size matches. */
private class Glyph(private val scope: DrawScope) {
    private val unit = scope.size.minDimension / 24f
    private val stroke = 2.5f * unit
    private val center = Offset(scope.size.width / 2, scope.size.height / 2)
    private val ringRadius = (scope.size.minDimension - stroke) / 2
    private val outer = scope.size.minDimension / 2

    fun draw(category: StatusCategory, color: Color, mark: Color, alpha: Float = 1f) {
        if (category.isClosed) {
            disc(color, alpha = alpha)
            mark(category, mark, alpha = alpha)
        } else {
            ring(color, alpha)
            inside(category, color, alpha)
        }
    }

    /**
     * Part way from [open]'s glyph to [closed]'s: [progress] 0 is the ring,
     * which fills by 0.5, and the mark draws itself from 0.4 to 1.
     */
    fun close(open: StatusCategory, closed: StatusCategory, progress: Float, color: Color, mark: Color) {
        val fill = FastOutSlowInEasing.transform((progress / 0.5f).coerceIn(0f, 1f))
        val drawn = FastOutSlowInEasing.transform(((progress - 0.4f) / 0.6f).coerceIn(0f, 1f))
        ring(color)
        inside(open, color, alpha = 1f - fill)
        disc(color, radius = outer * fill)
        mark(closed, mark, fraction = drawn)
    }

    fun ring(color: Color, alpha: Float = 1f) = scope.drawCircle(color, ringRadius, center, alpha = alpha, style = Stroke(stroke))

    fun disc(color: Color, radius: Float = outer, alpha: Float = 1f) {
        if (radius > 0f) scope.drawCircle(color, radius, center, alpha = alpha)
    }

    fun inside(category: StatusCategory, color: Color, alpha: Float) {
        if (alpha <= 0f) return
        when (category) {
            StatusCategory.ACTIVE -> scope.drawArc(
                color, -90f, 180f, useCenter = true, alpha = alpha,
                topLeft = center - Offset(ringRadius, ringRadius), size = Size(ringRadius * 2, ringRadius * 2),
            )
            StatusCategory.STALLED -> {
                val half = 3.75f * unit
                for (x in listOf(-2.6f * unit, 2.6f * unit)) {
                    scope.drawLine(color, center + Offset(x, -half), center + Offset(x, half), strokeWidth = 2.4f * unit, cap = StrokeCap.Round, alpha = alpha)
                }
            }
            else -> Unit
        }
    }

    /** The tick or the cross, drawn up to [fraction] of its length. */
    fun mark(category: StatusCategory, color: Color, alpha: Float = 1f, fraction: Float = 1f) {
        if (alpha <= 0f || fraction <= 0f) return
        val strokes = if (category == StatusCategory.CANCELLED) CROSS else TICK
        val origin = center - Offset(12 * unit, 12 * unit)
        val points = strokes.map { line -> line.map { origin + it * unit } }
        var left = fraction * points.sumOf { line -> line.zipWithNext { a, b -> (b - a).getDistance().toDouble() }.sum() }.toFloat()
        for (line in points) {
            for ((a, b) in line.zipWithNext()) {
                if (left <= 0f) return
                val length = (b - a).getDistance()
                val end = if (left >= length) b else a + (b - a) * (left / length)
                scope.drawLine(color, a, end, strokeWidth = 2.4f * unit, cap = StrokeCap.Round, alpha = alpha)
                left -= length
            }
        }
    }

    private companion object {
        val TICK = listOf(listOf(Offset(7f, 12.5f), Offset(10.5f, 16f), Offset(17f, 8.5f)))
        val CROSS = listOf(listOf(Offset(8.5f, 8.5f), Offset(15.5f, 15.5f)), listOf(Offset(15.5f, 8.5f), Offset(8.5f, 15.5f)))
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
