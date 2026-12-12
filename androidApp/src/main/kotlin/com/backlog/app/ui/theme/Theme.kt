package com.backlog.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle

/**
 * Material 3, with the wallpaper's colours, or BackLog's own when
 * [wallpaperColors] is off (every phone since Android 12 has dynamic colour,
 * so the spec's fallback is a setting). Light or dark follows the app's night
 * mode, which `AppSettings.applyTheme` sets.
 */
@Composable
fun BackLogTheme(wallpaperColors: Boolean = true, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        wallpaperColors && dark -> dynamicDarkColorScheme(context)
        wallpaperColors -> dynamicLightColorScheme(context)
        dark -> DarkPalette
        else -> LightPalette
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Digits of equal width, for counts and dates, so they don't jitter (spec, Visual design). */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

// The list palette's sky as primary, slate as secondary and violet as
// tertiary, in Material's tonal steps.
private val LightPalette = lightColorScheme(
    primary = Color(0xFF00629F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD0E4FF),
    onPrimaryContainer = Color(0xFF001D34),
    inversePrimary = Color(0xFF9BCBFF),
    secondary = Color(0xFF526070),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD5E4F7),
    onSecondaryContainer = Color(0xFF0E1D2A),
    tertiary = Color(0xFF6346C6),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE7DEFF),
    onTertiaryContainer = Color(0xFF1D0061),
    background = Color(0xFFF8F9FF),
    onBackground = Color(0xFF191C20),
    surface = Color(0xFFF8F9FF),
    onSurface = Color(0xFF191C20),
    surfaceVariant = Color(0xFFDEE3EB),
    onSurfaceVariant = Color(0xFF42474E),
    surfaceTint = Color(0xFF00629F),
    inverseSurface = Color(0xFF2E3135),
    inverseOnSurface = Color(0xFFEFF0F7),
    outline = Color(0xFF72777F),
    outlineVariant = Color(0xFFC2C7CF),
    surfaceBright = Color(0xFFF8F9FF),
    surfaceDim = Color(0xFFD8DAE0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F3FA),
    surfaceContainer = Color(0xFFECEEF4),
    surfaceContainerHigh = Color(0xFFE6E8EE),
    surfaceContainerHighest = Color(0xFFE1E2E8),
)

private val DarkPalette = darkColorScheme(
    primary = Color(0xFF9BCBFF),
    onPrimary = Color(0xFF003256),
    primaryContainer = Color(0xFF00497A),
    onPrimaryContainer = Color(0xFFD0E4FF),
    inversePrimary = Color(0xFF00629F),
    secondary = Color(0xFFB9C8DA),
    onSecondary = Color(0xFF243240),
    secondaryContainer = Color(0xFF3A4857),
    onSecondaryContainer = Color(0xFFD5E4F7),
    tertiary = Color(0xFFCBBEFF),
    onTertiary = Color(0xFF330897),
    tertiaryContainer = Color(0xFF4B2BAD),
    onTertiaryContainer = Color(0xFFE7DEFF),
    background = Color(0xFF111418),
    onBackground = Color(0xFFE1E2E8),
    surface = Color(0xFF111418),
    onSurface = Color(0xFFE1E2E8),
    surfaceVariant = Color(0xFF42474E),
    onSurfaceVariant = Color(0xFFC2C7CF),
    surfaceTint = Color(0xFF9BCBFF),
    inverseSurface = Color(0xFFE1E2E8),
    inverseOnSurface = Color(0xFF2E3135),
    outline = Color(0xFF8C9199),
    outlineVariant = Color(0xFF42474E),
    surfaceBright = Color(0xFF37393E),
    surfaceDim = Color(0xFF111418),
    surfaceContainerLowest = Color(0xFF0B0E13),
    surfaceContainerLow = Color(0xFF191C20),
    surfaceContainer = Color(0xFF1D2024),
    surfaceContainerHigh = Color(0xFF272A2F),
    surfaceContainerHighest = Color(0xFF32353A),
)
