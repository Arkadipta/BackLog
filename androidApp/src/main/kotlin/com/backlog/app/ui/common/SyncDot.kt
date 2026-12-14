package com.backlog.app.ui.common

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

/** Idle, pulsing while syncing, or amber after a failure (spec, Visual design). No spinners in the content. */
@Composable
fun SyncDot(status: SyncStatus, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    val color = when (status) {
        is SyncStatus.Idle -> if (status.lastSuccessAt == null) MaterialTheme.colorScheme.outline else ListColor.MINT.color
        is SyncStatus.Syncing -> MaterialTheme.colorScheme.primary
        is SyncStatus.Failed -> ListColor.AMBER.color
    }
    Box(modifier.size(size).then(if (status is SyncStatus.Syncing) Modifier.pulse() else Modifier).background(color, CircleShape))
}

@Composable
private fun Modifier.pulse(): Modifier {
    val alpha by rememberInfiniteTransition(label = "sync")
        .animateFloat(1f, 0.35f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "pulse")
    return graphicsLayer { this.alpha = alpha }
}
