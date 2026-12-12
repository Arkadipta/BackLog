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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

/** The dot in Home's top bar, once the phone is paired. It opens Settings › Sync. */
@Composable
fun SyncDotButton(onClick: () -> Unit) {
    val sync = LocalGraph.current.sync ?: return
    val status = sync.status.collectAsStateWithLifecycle().value ?: return
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = "Sync: ${status.title}" }) {
        SyncDot(status)
    }
}

/** Idle, pulsing while syncing, or amber after a failure (spec, Visual design). No spinners in the content. */
@Composable
fun SyncDot(status: SyncStatus, modifier: Modifier = Modifier) {
    val color = when (status) {
        is SyncStatus.Idle -> if (status.lastSuccessAt == null) MaterialTheme.colorScheme.outline else ListColor.MINT.color
        is SyncStatus.Syncing -> MaterialTheme.colorScheme.primary
        is SyncStatus.Failed -> ListColor.AMBER.color
    }
    Box(modifier.size(10.dp).then(if (status is SyncStatus.Syncing) Modifier.pulse() else Modifier).background(color, CircleShape))
}

@Composable
private fun Modifier.pulse(): Modifier {
    val alpha by rememberInfiniteTransition(label = "sync")
        .animateFloat(1f, 0.35f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "pulse")
    return graphicsLayer { this.alpha = alpha }
}
