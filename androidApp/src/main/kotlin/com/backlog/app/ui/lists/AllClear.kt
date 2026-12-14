package com.backlog.app.ui.lists

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.backlog.app.ui.common.LocalReducedMotion
import com.backlog.app.ui.common.Motion
import com.backlog.app.ui.common.PreviewTones
import com.backlog.app.ui.common.motionSpeed
import com.backlog.app.ui.theme.palette
import com.backlog.model.ListColor
import kotlin.math.cos
import kotlin.math.sin

/**
 * The "all clear" (spec, Animated moments): shown in place of the empty state
 * when the last open task here was closed from its row, once a day for each
 * screen (`AppSettings.claimAllClear`). A disc pops up in the screen's
 * colour, a tick draws itself on it and a few rays burst out and fade, then
 * it stays as the empty state until the screen is left. With "Remove
 * animations" on, the finished drawing fades in.
 *
 * @param animate false draws it finished: previews, and a screen coming back.
 */
@Composable
internal fun AllClear(accent: Color, container: Color, modifier: Modifier = Modifier, animate: Boolean = true) {
    val reduced = LocalReducedMotion.current
    val haptics = LocalHapticFeedback.current
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (progress.value >= 1f) return@LaunchedEffect
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        motionSpeed(reduced) {
            progress.animateTo(1f, if (reduced) Motion.crossfade() else tween(Motion.ALL_CLEAR_MILLIS, easing = LinearEasing))
        }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 40.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        Canvas(
            Modifier
                .size(112.dp)
                .graphicsLayer { alpha = if (reduced) progress.value else 1f },
        ) { drawAllClear(if (reduced) 1f else progress.value, accent, container) }
        Text("All clear", style = MaterialTheme.typography.titleMedium)
        Text(
            "Everything here is done.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** A spring-like overshoot for the disc, as one curve so the whole drawing is one timeline. */
private val Overshoot = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

/** [t] from 0 to 1: the disc (0 to 0.4), the tick (0.3 to 0.75), the rays (0.5 to 1). */
private fun DrawScope.drawAllClear(t: Float, accent: Color, container: Color) {
    fun phase(start: Float, end: Float) = ((t - start) / (end - start)).coerceIn(0f, 1f)
    val center = Offset(size.width / 2, size.height / 2)
    val radius = size.minDimension * 0.34f

    val disc = Overshoot.transform(phase(0f, 0.4f))
    if (disc > 0f) drawCircle(container, radius * disc, center)

    // The tick, on a 24-unit grid centred on the disc.
    val tick = FastOutSlowInEasing.transform(phase(0.3f, 0.75f))
    if (tick > 0f) {
        val unit = radius / 9f
        val points = listOf(Offset(-5f, 0.5f), Offset(-1.5f, 4f), Offset(5.5f, -3.5f)).map { center + it * unit }
        val lengths = points.zipWithNext { a, b -> (b - a).getDistance() }
        var left = lengths.sum() * tick
        for ((i, length) in lengths.withIndex()) {
            if (left <= 0f) break
            val a = points[i]
            val b = points[i + 1]
            drawLine(accent, a, if (left >= length) b else a + (b - a) * (left / length), strokeWidth = unit * 2.2f, cap = StrokeCap.Round)
            left -= length
        }
    }

    // Eight short rays that fly out from the disc and fade.
    val burst = phase(0.5f, 1f)
    if (burst > 0f && burst < 1f) {
        val eased = FastOutSlowInEasing.transform(burst)
        val from = radius * (1.15f + 0.3f * eased)
        val length = radius * 0.28f * (1f - eased)
        for (k in 0 until 8) {
            val angle = Math.toRadians(22.5 + k * 45.0)
            val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
            drawLine(
                accent,
                center + direction * from,
                center + direction * (from + length),
                strokeWidth = radius * 0.09f,
                cap = StrokeCap.Round,
                alpha = 1f - burst,
            )
        }
    }
}

@Preview(name = "All clear", widthDp = 390)
@Composable
internal fun AllClearPreview() = PreviewTones {
    val palette = ListColor.MINT.palette
    AllClear(palette.accent, palette.container, animate = false)
}
