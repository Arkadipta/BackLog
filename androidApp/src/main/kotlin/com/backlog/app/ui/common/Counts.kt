package com.backlog.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit

/**
 * One line of text whose numbers roll to their new values (spec, Animated
 * moments: progress counts up): each number slides up out of view and the new
 * one in from below, or the other way for a smaller one. The words around
 * them stay put. With "Remove animations" on, a number crossfades. The digits
 * are tabular (Roboto Flex's are), so a count doesn't jitter.
 *
 * TalkBack and tests get [text] as it is now, never the one rolling away.
 */
@Composable
fun RollingText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    fontSize: TextUnit = TextUnit.Unspecified,
) {
    val parts = remember(text) { numberRuns(text) }
    Row(modifier.clearAndSetSemantics { this.text = AnnotatedString(text) }, verticalAlignment = Alignment.CenterVertically) {
        parts.forEachIndexed { index, part ->
            // By place, so the number in the same place rolls from its old value.
            key(index) {
                if (part.firstOrNull()?.isDigit() == true) {
                    RollingNumber(part, style, color, fontWeight, fontSize)
                } else {
                    Text(part, style = style, color = color, fontWeight = fontWeight, fontSize = fontSize, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/** [text] cut into runs of digits and runs of anything else: "1 of 3" is "1", " of ", "3". */
internal fun numberRuns(text: String): List<String> {
    if (text.isEmpty()) return listOf(text)
    val runs = mutableListOf<String>()
    var start = 0
    for (i in 1..text.length) {
        if (i == text.length || text[i].isDigit() != text[start].isDigit()) {
            runs += text.substring(start, i)
            start = i
        }
    }
    return runs
}

@Composable
private fun RollingNumber(number: String, style: TextStyle, color: Color, fontWeight: FontWeight?, fontSize: TextUnit) {
    val reduced = LocalReducedMotion.current
    var shown by remember { mutableStateOf(number) }
    var leaving by remember { mutableStateOf<String?>(null) }
    var up by remember { mutableStateOf(true) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(number) {
        if (number == shown) return@LaunchedEffect
        up = (number.toLongOrNull() ?: 0) >= (shown.toLongOrNull() ?: 0)
        leaving = shown
        shown = number
        progress.snapTo(0f)
        motionSpeed(reduced) { progress.animateTo(1f, if (reduced) Motion.crossfade() else Motion.fade(Motion.COUNT_MILLIS)) }
        leaving = null
    }
    @Composable
    fun Part(value: String, entering: Boolean) = Text(
        value,
        style = style,
        color = color,
        fontWeight = fontWeight,
        fontSize = fontSize,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.graphicsLayer {
            val p = progress.value
            alpha = if (entering) p else 1f - p
            if (!reduced) {
                // Up for a bigger number: the old one leaves upwards and the new one comes from below.
                val travel = size.height * 0.7f * (if (up) 1f else -1f)
                translationY = if (entering) travel * (1f - p) else -travel * p
            }
        },
    )
    Box(Modifier.clipToBounds()) {
        leaving?.let { Part(it, entering = false) }
        Part(shown, entering = true)
    }
}
