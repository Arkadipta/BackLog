package com.backlog.app.ui.tasks

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.TextUnit
import kotlin.math.min

/**
 * A strike-through drawn over a `Text`, which sweeps left to right as
 * [progress] goes from 0 to 1, a line at a time (spec, Animated moments:
 * complete). With [fades] ("Remove animations") it's whole at once, and
 * [progress] is its alpha. Read in the draw phase, so the sweep only redraws.
 *
 * @param layout the text's latest layout, from `onTextLayout`.
 * @param fontSize the text's size, which places the line (as the platform's
 *   strike-through: a quarter of the size above the baseline) and thickens it.
 */
internal fun Modifier.strikeThrough(
    layout: () -> TextLayoutResult?,
    progress: () -> Float,
    fades: Boolean,
    color: () -> Color,
    fontSize: TextUnit,
): Modifier = drawWithContent {
    drawContent()
    val shown = progress()
    if (shown <= 0f) return@drawWithContent
    val text = layout() ?: return@drawWithContent
    val size = fontSize.toPx()
    val lines = (0 until text.lineCount).map { text.getLineLeft(it) to text.getLineRight(it) }
    var left = lines.sumOf { (start, end) -> (end - start).toDouble() }.toFloat() * (if (fades) 1f else shown)
    for ((index, line) in lines.withIndex()) {
        if (left <= 0f) break
        val (start, end) = line
        val y = text.getLineBaseline(index) - size * 0.27f
        drawLine(
            color(),
            Offset(start, y),
            Offset(start + min(end - start, left), y),
            strokeWidth = size / 16f,
            alpha = if (fades) shown else 1f,
        )
        left -= end - start
    }
}
