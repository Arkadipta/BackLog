package com.backlog.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import com.backlog.app.ui.common.LocalReducedMotion
import com.backlog.app.ui.common.rememberReducedMotion

/** Which of the three looks is showing. List colours have a pair for each (D41). */
enum class Tone { LIGHT, DARK, BLACK }

/** The tone the nearest [BackLogTheme] chose. */
val LocalTone = staticCompositionLocalOf { Tone.LIGHT }

/**
 * Material 3 Expressive (D41), with the wallpaper's colours, or BackLog's own
 * when [wallpaperColors] is off. Light or dark follows the app's night mode,
 * which `AppSettings.applyTheme` sets. [blackBackground] makes a dark theme's
 * background pure black for OLED screens, with either scheme; it does nothing
 * while the theme is light. [reducedMotion] is the system's "Remove
 * animations", which turns every animated moment into a crossfade (5.4).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BackLogTheme(
    wallpaperColors: Boolean = true,
    blackBackground: Boolean = false,
    dark: Boolean = isSystemInDarkTheme(),
    reducedMotion: Boolean = rememberReducedMotion(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val tone = when {
        !dark -> Tone.LIGHT
        blackBackground -> Tone.BLACK
        else -> Tone.DARK
    }
    val scheme = when {
        wallpaperColors && dark -> dynamicDarkColorScheme(context)
        wallpaperColors -> dynamicLightColorScheme(context)
        dark -> DarkPalette
        else -> LightPalette
    }
    CompositionLocalProvider(LocalTone provides tone, LocalReducedMotion provides reducedMotion) {
        MaterialExpressiveTheme(
            colorScheme = if (tone == Tone.BLACK) scheme.blackened() else scheme,
            motionScheme = MotionScheme.expressive(),
            typography = BackLogTypography,
            content = content,
        )
    }
}

/** Digits of equal width, for counts and dates, so they don't jitter (spec, Visual design). Roboto Flex's are already. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/**
 * The black background (D41): pure black behind everything, and the surface
 * containers a step or so darker, so cards still stand out from it. Works on
 * the wallpaper's scheme as well as BackLog's, so it can't name tones.
 */
internal fun ColorScheme.blackened(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = lerp(Color.Black, surfaceContainerLow, 0.6f),
    surfaceContainer = lerp(Color.Black, surfaceContainer, 0.7f),
    surfaceContainerHigh = lerp(Color.Black, surfaceContainerHigh, 0.8f),
    surfaceContainerHighest = lerp(Color.Black, surfaceContainerHighest, 0.85f),
    surfaceVariant = lerp(Color.Black, surfaceVariant, 0.85f),
)

// The handoff's dark scheme, and a light one from the same seed (D41): a
// Material tonal-spot scheme from a blue of hue 261, chroma 36, so primary,
// secondary and tertiary come from the same tonal palettes in both.
internal val LightPalette = lightColorScheme(
    primary = Color(0xFF3F5F90),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E3FF),
    onPrimaryContainer = Color(0xFF254777),
    inversePrimary = Color(0xFFA8C8FF),
    secondary = Color(0xFF555F71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD9E3F8),
    onSecondaryContainer = Color(0xFF3E4759),
    tertiary = Color(0xFF6F5675),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFAD8FD),
    onTertiaryContainer = Color(0xFF573E5C),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFF9F9FF),
    onBackground = Color(0xFF191C20),
    surface = Color(0xFFF9F9FF),
    onSurface = Color(0xFF191C20),
    surfaceVariant = Color(0xFFE0E2EC),
    onSurfaceVariant = Color(0xFF44474F),
    surfaceTint = Color(0xFF3F5F90),
    inverseSurface = Color(0xFF2E3035),
    inverseOnSurface = Color(0xFFF0F0F7),
    outline = Color(0xFF74777F),
    outlineVariant = Color(0xFFC4C6D0),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFF9F9FF),
    surfaceDim = Color(0xFFD9D9E0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F3FA),
    surfaceContainer = Color(0xFFEDEDF4),
    surfaceContainerHigh = Color(0xFFE7E8EE),
    surfaceContainerHighest = Color(0xFFE2E2E9),
)

internal val DarkPalette = darkColorScheme(
    primary = Color(0xFFA8C8FF),
    onPrimary = Color(0xFF07305F),
    primaryContainer = Color(0xFF254777),
    onPrimaryContainer = Color(0xFFD6E3FF),
    inversePrimary = Color(0xFF3F5F90),
    secondary = Color(0xFFBDC7DC),
    onSecondary = Color(0xFF273141),
    secondaryContainer = Color(0xFF3E4759),
    onSecondaryContainer = Color(0xFFD9E3F8),
    tertiary = Color(0xFFDDBCE0),
    onTertiary = Color(0xFF3F2844),
    tertiaryContainer = Color(0xFF573E5C),
    onTertiaryContainer = Color(0xFFFAD8FD),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE2E2E9),
    surface = Color(0xFF111318),
    onSurface = Color(0xFFE2E2E9),
    surfaceVariant = Color(0xFF44474F),
    onSurfaceVariant = Color(0xFFC4C6D0),
    surfaceTint = Color(0xFFA8C8FF),
    inverseSurface = Color(0xFFE2E2E9),
    inverseOnSurface = Color(0xFF2E3035),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF44474F),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF37393E),
    surfaceDim = Color(0xFF111318),
    surfaceContainerLowest = Color(0xFF0C0E13),
    surfaceContainerLow = Color(0xFF191C20),
    surfaceContainer = Color(0xFF1D2024),
    surfaceContainerHigh = Color(0xFF282A2F),
    surfaceContainerHighest = Color(0xFF33353A),
)
