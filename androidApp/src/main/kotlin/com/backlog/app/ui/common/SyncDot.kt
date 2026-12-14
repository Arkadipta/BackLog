package com.backlog.app.ui.common

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.backlog.app.ui.theme.color
import com.backlog.model.ListColor
import com.backlog.sync.SyncStatus

/** The status in a few words; null is a phone that isn't paired. The Mac's wording. */
internal val SyncStatus?.title: String
    get() = when (this) {
        null -> "Not set up"
        is SyncStatus.Idle -> if (lastSuccessAt == null) "Waiting to sync" else "Up to date"
        is SyncStatus.Syncing -> "Syncing…"
        is SyncStatus.Failed -> "Sync paused"
    }

/**
 * Idle, pulsing while syncing, or amber after a failure (spec, Visual design).
 * No spinners in the content. The colour crossfades between states; with
 * "Remove animations" on the dot doesn't pulse, and syncing is its colour alone.
 */
@Composable
fun SyncDot(status: SyncStatus, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    val color = animateMotionColor(
        when (status) {
            is SyncStatus.Idle -> if (status.lastSuccessAt == null) MaterialTheme.colorScheme.outline else ListColor.MINT.color
            is SyncStatus.Syncing -> MaterialTheme.colorScheme.primary
            is SyncStatus.Failed -> ListColor.AMBER.color
        },
    )
    val pulses = status is SyncStatus.Syncing && !LocalReducedMotion.current
    Box(modifier.size(size).then(if (pulses) Modifier.pulse() else Modifier).background(color, CircleShape))
}

/** Breathes in and out: fades to a third and shrinks a little, then back. */
@Composable
private fun Modifier.pulse(): Modifier {
    val breath by rememberInfiniteTransition(label = "sync")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(Motion.PULSE_MILLIS, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse")
    return graphicsLayer {
        alpha = 1f - 0.65f * breath
        scaleX = 1f - 0.2f * breath
        scaleY = 1f - 0.2f * breath
    }
}
