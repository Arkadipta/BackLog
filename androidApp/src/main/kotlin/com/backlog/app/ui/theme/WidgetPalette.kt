package com.backlog.app.ui.theme

import androidx.compose.ui.graphics.Color

/** A colour for the phone's light mode and its dark mode, as a widget takes it (D50). */
data class DayNight(val day: Color, val night: Color)

/**
 * The widgets' colours beyond the app's schemes (5.23, D50), which have no
 * role for them: the surfaces of BackLog's own scheme, and the overdue tag.
 */
object WidgetPalette {
    /** Behind everything: the handoff's dark background, and the light scheme's surfaceContainer. */
    val background = DayNight(day = Color(0xFFEDEDF4), night = Color(0xFF16181C))

    /** A grouped row: the handoff's, between the background and a tag; white in light. */
    val row = DayNight(day = Color(0xFFFFFFFF), night = Color(0xFF1F2227))

    /** A neutral tag: the handoff's, and the light scheme's surfaceContainerHigh. */
    val tag = DayNight(day = Color(0xFFE7E8EE), night = Color(0xFF2A2D33))

    /**
     * An overdue tag's container and text: the handoff's dark pair, and the
     * light scheme's errorContainer and error. Error colours don't come from the
     * wallpaper in Material, so both schemes use these.
     */
    val overdueTag = DayNight(day = Color(0xFFFFDAD6), night = Color(0xFF4A1F1C))
    val onOverdueTag = DayNight(day = Color(0xFFBA1A1A), night = Color(0xFFFFB4AB))
}
