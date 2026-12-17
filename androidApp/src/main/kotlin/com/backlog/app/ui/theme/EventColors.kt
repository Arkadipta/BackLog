package com.backlog.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import java.util.concurrent.ConcurrentHashMap

/** An event's tonal pair (D53): its badge and time tag are [container], with [content] on them. */
@Immutable
data class EventPair(val container: Color, val content: Color)

/**
 * The pair for an event, from its colour as the OS gives it (D51) and the
 * scheme's `surfaceContainer`, which the rows sit on (D53):
 * - the container is the colour at 22 % over `surfaceContainer`;
 * - the content starts from the colour and moves toward white on a dark
 *   container, or toward black on a light one, until it reads at
 *   [TARGET_CONTRAST] on the container.
 *
 * The target is above WCAG's 4.5:1, which every pair still meets: stopping
 * at 4.5:1 left a bright green all but unchanged on the dark scheme, where
 * the handoff's example (#6FDDA8 on #19412F) has 6.8:1.
 *
 * Nothing here is a constant colour: the pair is worked out at run time
 * from the OS's colour and the theme, and kept by both. The maths is
 * WCAG's relative luminance, through Compose's [luminance], so it runs in
 * plain unit tests, where `ColorUtils` can't (it calls `android.graphics.Color`).
 */
object EventColors {
    /** How much of the event's colour the container takes. */
    const val CONTAINER_ALPHA = 0.22f

    /** What the content aims for on its container. */
    const val TARGET_CONTRAST = 6.5

    /** WCAG AA for text: what every pair must reach. */
    const val MIN_CONTRAST = 4.5

    private val cache = ConcurrentHashMap<Long, EventPair>()

    /** The pair for [argb] (opaque or not) on [surfaceContainer]. */
    fun of(argb: Int, surfaceContainer: Color): EventPair {
        val key = (argb.toLong() shl 32) or (surfaceContainer.toArgb().toLong() and 0xFFFFFFFFL)
        return cache.getOrPut(key) { compute(Color(argb).copy(alpha = 1f), surfaceContainer) }
    }

    private fun compute(color: Color, surface: Color): EventPair {
        val container = color.copy(alpha = CONTAINER_ALPHA).compositeOver(surface)
        val dark = container.luminance() < 0.5f
        val toward = if (dark) Color.White else Color.Black
        var content = color
        // In 1 % steps: a dark colour on a dark container gets less legible before it gets more, so no bisection.
        for (step in 0..100) {
            content = mix(color, toward, step / 100f)
            val lighter = content.luminance() > container.luminance()
            if (lighter == dark && contrast(content, container) >= TARGET_CONTRAST) break
        }
        return EventPair(container, content)
    }

    /** [a] moved [t] of the way to [b], channel by channel in sRGB, as `ColorUtils.blendARGB` does. */
    private fun mix(a: Color, b: Color, t: Float) = Color(
        red = a.red + (b.red - a.red) * t,
        green = a.green + (b.green - a.green) * t,
        blue = a.blue + (b.blue - a.blue) * t,
    )

    /** WCAG's contrast ratio of two opaque colours, 1 to 21. */
    fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }
}

/** [argb]'s pair in the current theme. */
@Composable
fun eventColors(argb: Int): EventPair {
    val surface = MaterialTheme.colorScheme.surfaceContainer
    return remember(argb, surface) { EventColors.of(argb, surface) }
}
