package com.backlog.app.widget

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.ImageProvider
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.color.ColorProviders
import androidx.glance.color.DynamicThemeColorProviders
import androidx.glance.color.colorProviders
import androidx.glance.unit.ColorProvider
import com.backlog.app.R
import com.backlog.app.ui.theme.DarkPalette
import com.backlog.app.ui.theme.DayNight
import com.backlog.app.ui.theme.LightPalette
import com.backlog.app.ui.theme.WidgetPalette
import com.backlog.app.ui.theme.dark
import com.backlog.app.ui.theme.light
import com.backlog.model.ListColor

/**
 * A surface Glance has no role for. The wallpaper's are colour resources, which
 * the launcher resolves when it shows the widget, so they follow the phone's
 * dark mode and wallpaper without a redraw. Glance keeps a ColorProvider made
 * from a resource to itself (RestrictTo), so a surface is drawn with
 * [background]: a resource through `background(@ColorRes)`, or as a shape's
 * own fill; BackLog's are day and night pairs.
 */
sealed interface WidgetSurface {
    data class Resource(@ColorRes val id: Int) : WidgetSurface
    data class Fixed(val color: ColorProvider) : WidgetSurface
}

/** Fills the element with [surface]. */
fun GlanceModifier.background(surface: WidgetSurface): GlanceModifier = when (surface) {
    is WidgetSurface.Resource -> background(surface.id)
    is WidgetSurface.Fixed -> background(surface.color)
}

/**
 * Fills the element with [shape], a white drawable whose fill is
 * [WidgetSurface.Resource]'s colour, so it's drawn as it is for that and tinted
 * for a fixed colour. The grouped rows' shapes are filled with
 * `widget_wallpaper_row`.
 */
fun GlanceModifier.background(@DrawableRes shape: Int, surface: WidgetSurface): GlanceModifier = when (surface) {
    is WidgetSurface.Resource -> background(ImageProvider(shape))
    is WidgetSurface.Fixed -> background(ImageProvider(shape), colorFilter = ColorFilter.tint(surface.color))
}

/**
 * The colours the widgets use beyond Glance's roles, which have no surface
 * containers (D50).
 */
class WidgetColors(
    /** Behind everything: the handoff's surfaceContainerLowest. */
    val background: WidgetSurface,
    /** A grouped row, between the background and a tag. Its shapes are filled with `widget_wallpaper_row`. */
    val row: WidgetSurface,
    /** A neutral tag: a later date, or sub-task progress. */
    val tag: WidgetSurface,
    /** An overdue tag's container and its text. Error colours don't come from the wallpaper, so these are fixed. */
    val overdueTag: ColorProvider,
    val onOverdueTag: ColorProvider,
)

/** One of the two schemes the widgets can take: Glance's roles and ours. */
class WidgetScheme(val glance: ColorProviders, val extra: WidgetColors)

/**
 * The widgets' theme (D50): the wallpaper's scheme while the app's Wallpaper
 * colours setting is on, BackLog's light and dark schemes (D41) while it's off.
 * Light or dark follows the phone, not the app's Theme setting, and the Black
 * background doesn't apply: a widget sits on the wallpaper.
 */
object WidgetSchemes {
    private val DayNight.provider: ColorProvider get() = ColorProvider(day = day, night = night)

    val wallpaper = WidgetScheme(
        glance = DynamicThemeColorProviders,
        extra = WidgetColors(
            background = WidgetSurface.Resource(R.color.widget_wallpaper_background),
            row = WidgetSurface.Resource(R.color.widget_wallpaper_row),
            tag = WidgetSurface.Resource(R.color.widget_wallpaper_tag),
            overdueTag = WidgetPalette.overdueTag.provider,
            onOverdueTag = WidgetPalette.onOverdueTag.provider,
        ),
    )

    val backLog = WidgetScheme(
        glance = schemeOf(LightPalette, DarkPalette, WidgetPalette.background.provider),
        extra = WidgetColors(
            background = WidgetSurface.Fixed(WidgetPalette.background.provider),
            row = WidgetSurface.Fixed(WidgetPalette.row.provider),
            tag = WidgetSurface.Fixed(WidgetPalette.tag.provider),
            overdueTag = WidgetPalette.overdueTag.provider,
            onOverdueTag = WidgetPalette.onOverdueTag.provider,
        ),
    )

    fun of(wallpaperColors: Boolean): WidgetScheme = if (wallpaperColors) wallpaper else backLog

    private fun schemeOf(day: ColorScheme, night: ColorScheme, widgetBackground: ColorProvider): ColorProviders {
        fun pair(role: (ColorScheme) -> Color) = ColorProvider(day = role(day), night = role(night))
        return colorProviders(
            primary = pair { it.primary },
            onPrimary = pair { it.onPrimary },
            primaryContainer = pair { it.primaryContainer },
            onPrimaryContainer = pair { it.onPrimaryContainer },
            secondary = pair { it.secondary },
            onSecondary = pair { it.onSecondary },
            secondaryContainer = pair { it.secondaryContainer },
            onSecondaryContainer = pair { it.onSecondaryContainer },
            tertiary = pair { it.tertiary },
            onTertiary = pair { it.onTertiary },
            tertiaryContainer = pair { it.tertiaryContainer },
            onTertiaryContainer = pair { it.onTertiaryContainer },
            error = pair { it.error },
            errorContainer = pair { it.errorContainer },
            onError = pair { it.onError },
            onErrorContainer = pair { it.onErrorContainer },
            background = pair { it.background },
            onBackground = pair { it.onBackground },
            surface = pair { it.surface },
            onSurface = pair { it.onSurface },
            surfaceVariant = pair { it.surfaceVariant },
            onSurfaceVariant = pair { it.onSurfaceVariant },
            outline = pair { it.outline },
            inverseOnSurface = pair { it.inverseOnSurface },
            inverseSurface = pair { it.inverseSurface },
            inversePrimary = pair { it.inversePrimary },
            widgetBackground = widgetBackground,
        )
    }
}

private val LocalWidgetColors = staticCompositionLocalOf { WidgetSchemes.wallpaper.extra }

/** The nearest [WidgetTheme]'s colours beyond Glance's roles. */
val WidgetTheme.colors: WidgetColors
    @Composable get() = LocalWidgetColors.current

object WidgetTheme

/** Every widget draws inside this (D50). */
@Composable
fun WidgetTheme(wallpaperColors: Boolean, content: @Composable () -> Unit) {
    val scheme = WidgetSchemes.of(wallpaperColors)
    CompositionLocalProvider(LocalWidgetColors provides scheme.extra) {
        GlanceTheme(colors = scheme.glance, content = content)
    }
}

/**
 * A list's accent and container (D41), which belong to the list and so don't
 * follow the wallpaper (D50). Day and night pairs, as Glance takes them.
 */
val ListColor.widgetAccent: ColorProvider get() = ColorProvider(day = light.accent, night = dark.accent)
val ListColor.widgetContainer: ColorProvider get() = ColorProvider(day = light.container, night = dark.container)
