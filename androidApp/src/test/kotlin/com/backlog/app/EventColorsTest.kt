package com.backlog.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.backlog.app.events.PreviewEvents
import com.backlog.app.ui.theme.DarkPalette
import com.backlog.app.ui.theme.EventColors
import com.backlog.app.ui.theme.LightPalette
import com.backlog.app.ui.theme.blackened
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** An event's colours (D53): readable for every calendar, in every scheme. */
class EventColorsTest {
    private val schemes = mapOf(
        "light" to LightPalette.surfaceContainer,
        "dark" to DarkPalette.surfaceContainer,
        "black" to DarkPalette.blackened().surfaceContainer,
    )

    private val calendars = mapOf(
        "light yellow" to PreviewEvents.lightYellow.color,
        "dark blue" to PreviewEvents.darkBlue.color,
        "the handoff's green" to PreviewEvents.handoffCalendar.color,
    )

    @Test fun everyCalendarReadsAtLeast4AndAHalfToOneInEveryScheme() {
        for ((scheme, surface) in schemes) {
            for ((name, argb) in calendars) {
                val pair = EventColors.of(argb, surface)
                val contrast = EventColors.contrast(pair.content, pair.container)
                assertTrue("$name in $scheme: $contrast", contrast >= EventColors.MIN_CONTRAST)
                // Lighter than its container on a dark one, darker on a light one.
                val lighter = pair.content.luminance() > pair.container.luminance()
                assertTrue("$name in $scheme goes the right way", lighter == (scheme != "light"))
            }
        }
    }

    @Test fun theContainerIsTheColourAt22PercentOverSurfaceContainer() {
        val surface = schemes.getValue("dark")
        val green = Color(PreviewEvents.handoffCalendar.color)
        val pair = EventColors.of(PreviewEvents.handoffCalendar.color, surface)
        assertClose(Color(red = mix(green.red, surface.red), green = mix(green.green, surface.green), blue = mix(green.blue, surface.blue)), pair.container, 1)
    }

    /** The handoff's example, in dark: container #19412F, content #6FDDA8. */
    @Test fun theGreenComesCloseToTheHandoffsInDark() {
        val pair = EventColors.of(PreviewEvents.handoffCalendar.color, schemes.getValue("dark"))
        assertClose(Color(0xFF19412F), pair.container, 3)
        assertClose(Color(0xFF6FDDA8), pair.content, 16)
    }

    @Test fun aColourThatAlreadyReadsIsKept() {
        // Light yellow on the dark container already has 7:1.
        val pair = EventColors.of(PreviewEvents.lightYellow.color, schemes.getValue("dark"))
        assertClose(Color(PreviewEvents.lightYellow.color), pair.content, 0)
    }

    @Test fun pairsAreKept() {
        val surface = schemes.getValue("light")
        assertSame(EventColors.of(PreviewEvents.darkBlue.color, surface), EventColors.of(PreviewEvents.darkBlue.color, surface))
    }

    private fun mix(color: Float, surface: Float) = color * EventColors.CONTAINER_ALPHA + surface * (1 - EventColors.CONTAINER_ALPHA)

    /** Each channel within [steps] of 255. */
    private fun assertClose(expected: Color, actual: Color, steps: Int) {
        val channels = listOf(expected.red to actual.red, expected.green to actual.green, expected.blue to actual.blue)
        assertTrue("expected $expected, got $actual", channels.all { (e, a) -> abs(e - a) * 255 <= steps + 0.5f })
    }
}
