package com.backlog.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.app.ui.theme.BackLogTheme
import com.backlog.app.ui.theme.LocalTone
import com.backlog.app.ui.theme.RobotoFlex
import com.backlog.app.ui.theme.RobotoFlexWide
import com.backlog.app.ui.theme.Tone
import com.backlog.app.ui.theme.blackened
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The redesign's theme (5.5, D41). */
class ThemeTest {
    @get:Rule val compose = createComposeRule()

    /** A font that failed to load falls back to the system's, silently; then every width measures the same. */
    @Test fun robotoFlexLoadsWithItsWidths() {
        val widths = mutableMapOf<String, Float>()
        compose.setContent {
            val measurer = rememberTextMeasurer()
            fun width(family: FontFamily, weight: Int) =
                measurer.measure("BackLog Inbox 0123", TextStyle(fontFamily = family, fontWeight = FontWeight(weight), fontSize = 32.sp)).size.width.toFloat()
            widths["system"] = width(FontFamily.SansSerif, 700)
            widths["flex"] = width(RobotoFlex, 700)
            widths["wide"] = width(RobotoFlexWide, 700)
            widths["flexLight"] = width(RobotoFlex, 300)
        }
        compose.waitForIdle()
        val (system, flex, wide, light) = listOf("system", "flex", "wide", "flexLight").map(widths::getValue)
        // The font's own advances make this text 3.6 % wider at 115 % width.
        assertTrue("115 % is wider than 100 %: $wide vs $flex", wide > flex * 1.025f)
        assertTrue("the weight axis works: $light vs $flex", light < flex)
        assertNotEquals("not the system font", system, flex)
    }

    @Test fun theBlackBackgroundAppliesOnlyWhileDark() {
        val tones = mutableListOf<Pair<Tone, Color>>()
        compose.setContent {
            for ((dark, black) in listOf(false to true, true to false, true to true)) {
                BackLogTheme(wallpaperColors = false, blackBackground = black, dark = dark) {
                    tones += LocalTone.current to MaterialTheme.colorScheme.background
                }
            }
        }
        compose.waitForIdle()
        assertEquals(Tone.LIGHT, tones[0].first)
        assertEquals(Tone.DARK, tones[1].first)
        assertEquals(Tone.BLACK to Color.Black, tones[2])
    }

    /** The wallpaper's scheme too (D41): cards still stand out from the black, and chips from the cards. */
    @Test fun blackenedKeepsTheSurfaceSteps() {
        val scheme = dynamicDarkColorScheme(InstrumentationRegistry.getInstrumentation().targetContext).blackened()
        assertEquals(Color.Black, scheme.background)
        assertEquals(Color.Black, scheme.surface)
        val steps = listOf(scheme.surface, scheme.surfaceContainerLow, scheme.surfaceContainer, scheme.surfaceContainerHigh, scheme.surfaceContainerHighest)
        val lightness = steps.map { it.red + it.green + it.blue }
        assertEquals("each step lighter than the one below", lightness.sorted(), lightness)
        assertEquals(steps.size, steps.toSet().size)
    }
}
