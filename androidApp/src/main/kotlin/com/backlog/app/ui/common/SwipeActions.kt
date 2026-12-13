package com.backlog.app.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** What a swipe does. [color] fills the space behind the row once letting go would do it. */
class SwipeAction(
    @param:DrawableRes val icon: Int,
    val label: String,
    val color: Color,
    val contentColor: Color,
    val run: () -> Unit,
)

/**
 * A row that can be swiped to the right or the left; null has nothing on that
 * side. Past a set distance the phone ticks and the action is armed, and
 * letting go runs it. Either way the row springs back, and if the action
 * removes it, the list animates that. (Material's `SwipeToDismissBox` leaves
 * the row off-screen, so an undone row would come back still swiped away.)
 *
 * [shape] clips what shows behind the row to the row's own corners.
 * [content] must be opaque while it's swiped. Swipes aren't reachable with
 * TalkBack, so offer the same actions there.
 */
@Composable
fun SwipeActions(
    right: SwipeAction?,
    left: SwipeAction?,
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    content: @Composable (swiping: Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val armingDistance = with(LocalDensity.current) { 88.dp.toPx() }
    val actionRight by rememberUpdatedState(right)
    val actionLeft by rememberUpdatedState(left)
    var offset by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf<Job?>(null) }

    val drag = rememberDraggableState { delta ->
        val from = if (actionLeft == null) 0f else Float.NEGATIVE_INFINITY
        val to = if (actionRight == null) 0f else Float.POSITIVE_INFINITY
        offset = (offset + delta).coerceIn(from, to)
        val past = abs(offset) >= armingDistance
        if (past && !armed) haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
        armed = past
    }
    Box(
        modifier
            .clip(shape)
            .draggable(
                state = drag,
                orientation = Orientation.Horizontal,
                onDragStarted = { settling?.cancel() },
                onDragStopped = {
                    val action = if (offset > 0) actionRight else actionLeft
                    if (armed) action?.run()
                    armed = false
                    settling = scope.launch {
                        animate(offset, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { value, _ ->
                            offset = value
                        }
                    }
                },
            ),
    ) {
        // Read as booleans, so dragging doesn't recompose the row for every pixel.
        val side = remember { derivedStateOf { offset.compareTo(0f) } }.value
        val action = if (side > 0) right else if (side < 0) left else null
        if (action != null) Behind(action, armed, toTheRight = side > 0, Modifier.matchParentSize())
        Box(Modifier.graphicsLayer { translationX = offset }) { content(side != 0) }
    }
}

@Composable
private fun Behind(action: SwipeAction, armed: Boolean, toTheRight: Boolean, modifier: Modifier) {
    val color by animateColorAsState(
        if (armed) action.color else MaterialTheme.colorScheme.surfaceContainerHighest, label = "swipe",
    )
    val contentColor = if (armed) action.contentColor else MaterialTheme.colorScheme.onSurfaceVariant
    // Physical sides: "right" is right in every layout direction.
    Box(
        contentAlignment = if (toTheRight) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight,
        modifier = modifier.background(color).padding(horizontal = 20.dp).clearAndSetSemantics { },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SymbolIcon(action.icon, label = null, tint = contentColor)
            Text(action.label, color = contentColor, style = MaterialTheme.typography.labelLarge)
        }
    }
}
