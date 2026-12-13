package com.backlog.app.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import com.backlog.app.R
import com.backlog.model.ListColor
import com.backlog.model.StatusCategory
import com.backlog.model.TaskList

/** A list colour on screen: the accent (icons, checkboxes, calendar dots) and its tonal container (badges). */
@Immutable
data class ListPalette(val accent: Color, val container: Color)

/**
 * The pair for the nearest theme's tone (D41). It belongs to the list, so it
 * doesn't follow the wallpaper. Sync stores the name only.
 */
val ListColor.palette: ListPalette
    @Composable @ReadOnlyComposable
    get() = palette(LocalTone.current)

/** The accent: what a list's colour means on its own. */
val ListColor.color: Color
    @Composable @ReadOnlyComposable
    get() = palette.accent

// The handoff gives sky, mint, rose and amber in dark (its blue, green, pink
// and yellow). The rest are made the same way, as Material tones of each
// colour's hue: accent 78 and container 23 in dark, 45 and 90 in light, and
// in black the dark accent on a container at 16.
fun ListColor.palette(tone: Tone): ListPalette = when (tone) {
    Tone.LIGHT -> when (this) {
        ListColor.SKY -> ListPalette(Color(0xFF006FB3), Color(0xFFD0E4FF))
        ListColor.MINT -> ListPalette(Color(0xFF007A52), Color(0xFFBEEDD1))
        ListColor.AMBER -> ListPalette(Color(0xFF927300), Color(0xFFFAE0A1))
        ListColor.CORAL -> ListPalette(Color(0xFFAF4C32), Color(0xFFFFDBD2))
        ListColor.VIOLET -> ListPalette(Color(0xFF715BBA), Color(0xFFE8DEFF))
        ListColor.SLATE -> ListPalette(Color(0xFF5C6C7F), Color(0xFFDDE3EE))
        ListColor.ROSE -> ListPalette(Color(0xFFAB4971), Color(0xFFFFD9E3))
        ListColor.TEAL -> ListPalette(Color(0xFF00767F), Color(0xFFB7ECF2))
    }
    Tone.DARK -> when (this) {
        ListColor.SKY -> ListPalette(Color(0xFF8CC4FF), Color(0xFF1E3A5C))
        ListColor.MINT -> ListPalette(Color(0xFF6FDDA8), Color(0xFF19412F))
        ListColor.AMBER -> ListPalette(Color(0xFFF5CD5B), Color(0xFF473A12))
        ListColor.CORAL -> ListPalette(Color(0xFFFFAD97), Color(0xFF562B20))
        ListColor.VIOLET -> ListPalette(Color(0xFFC8B7FF), Color(0xFF3A3255))
        ListColor.SLATE -> ListPalette(Color(0xFFB5C2D5), Color(0xFF2F3842))
        ListColor.ROSE -> ListPalette(Color(0xFFFF9EBF), Color(0xFF4A2233))
        ListColor.TEAL -> ListPalette(Color(0xFF52D2DF), Color(0xFF003E43))
    }
    Tone.BLACK -> when (this) {
        ListColor.SKY -> ListPalette(Color(0xFF8CC4FF), Color(0xFF122943))
        ListColor.MINT -> ListPalette(Color(0xFF6FDDA8), Color(0xFF0D2D1F))
        ListColor.AMBER -> ListPalette(Color(0xFFF5CD5B), Color(0xFF312707))
        ListColor.CORAL -> ListPalette(Color(0xFFFFAD97), Color(0xFF401E16))
        ListColor.VIOLET -> ListPalette(Color(0xFFC8B7FF), Color(0xFF2A243F))
        ListColor.SLATE -> ListPalette(Color(0xFFB5C2D5), Color(0xFF212930))
        ListColor.ROSE -> ListPalette(Color(0xFFFF9EBF), Color(0xFF3E1D2B))
        ListColor.TEAL -> ListPalette(Color(0xFF52D2DF), Color(0xFF002D31))
    }
}

/** The list widget's accents, which it gives Glance as a day and night pair (it has no Compose theme to ask). */
internal val ListColor.light: Color get() = palette(Tone.LIGHT).accent
internal val ListColor.dark: Color get() = palette(Tone.DARK).accent

/** A context on screen: the handoff's purple (D41; the Mac keeps indigo). [onContainer] is a chip's text. */
@Immutable
data class ContextPalette(val accent: Color, val onContainer: Color, val container: Color)

val contextPalette: ContextPalette
    @Composable @ReadOnlyComposable
    get() = when (LocalTone.current) {
        Tone.LIGHT -> ContextPalette(Color(0xFF725DB2), Color(0xFF4C3C7C), Color(0xFFE8DDFF))
        Tone.DARK -> ContextPalette(Color(0xFFC4B0FF), Color(0xFFD4C4FF), Color(0xFF362B5C))
        Tone.BLACK -> ContextPalette(Color(0xFFC4B0FF), Color(0xFFD4C4FF), Color(0xFF2A2249))
    }

/** A context's colour on its own: icons and text. */
val contextColor: Color
    @Composable @ReadOnlyComposable
    get() = contextPalette.accent

/** Quick-add's `key:value` chips (D32): a warm brown, apart from the list colours. */
val fieldColor: Color
    @Composable @ReadOnlyComposable
    get() = if (LocalTone.current == Tone.LIGHT) Color(0xFF8A5A2B) else Color(0xFFD7B08C)

/** For TalkBack. */
val ListColor.label: String get() = token.replaceFirstChar(Char::uppercase)

/**
 * The icons a list can have. `list.icon` holds the Mac's SF Symbol name
 * (`ListIcons.all` in ListStyle.swift) on both platforms, and this maps each
 * to a Material Symbol, so an icon picked on either device shows on both.
 * Add an entry here and there together, and never rename one.
 */
enum class ListIcon(val symbol: String, @param:DrawableRes val drawable: Int, val label: String) {
    BULLETS("list.bullet", R.drawable.ic_format_list_bulleted, "List"),
    TRAY("tray", R.drawable.ic_inbox, "Tray"),
    STAR("star", R.drawable.ic_star, "Star"),
    HEART("heart", R.drawable.ic_favorite, "Heart"),
    FLAG("flag", R.drawable.ic_flag, "Flag"),
    BOOKMARK("bookmark", R.drawable.ic_bookmark, "Bookmark"),
    TAG("tag", R.drawable.ic_sell, "Tag"),
    PIN("pin", R.drawable.ic_push_pin, "Pin"),
    HOUSE("house", R.drawable.ic_home, "House"),
    BUILDING("building.2", R.drawable.ic_apartment, "Buildings"),
    BRIEFCASE("briefcase", R.drawable.ic_work, "Briefcase"),
    GRADUATION("graduationcap", R.drawable.ic_school, "Graduation cap"),
    BOOK("book", R.drawable.ic_menu_book, "Book"),
    PENCIL("pencil", R.drawable.ic_edit, "Pencil"),
    DOCUMENT("doc.text", R.drawable.ic_description, "Document"),
    FOLDER("folder", R.drawable.ic_folder, "Folder"),
    CART("cart", R.drawable.ic_shopping_cart, "Shopping cart"),
    BAG("bag", R.drawable.ic_shopping_bag, "Shopping bag"),
    CARD("creditcard", R.drawable.ic_credit_card, "Credit card"),
    BANKNOTE("banknote", R.drawable.ic_payments, "Banknote"),
    GIFT("gift", R.drawable.ic_redeem, "Gift"),
    CUTLERY("fork.knife", R.drawable.ic_restaurant, "Fork and knife"),
    CUP("cup.and.saucer", R.drawable.ic_local_cafe, "Cup"),
    LEAF("leaf", R.drawable.ic_eco, "Leaf"),
    AIRPLANE("airplane", R.drawable.ic_flight, "Aeroplane"),
    CAR("car", R.drawable.ic_directions_car, "Car"),
    BICYCLE("bicycle", R.drawable.ic_directions_bike, "Bicycle"),
    MAP("map", R.drawable.ic_map, "Map"),
    RUN("figure.run", R.drawable.ic_directions_run, "Runner"),
    DUMBBELL("dumbbell", R.drawable.ic_fitness_center, "Dumbbell"),
    MEDICAL("cross.case", R.drawable.ic_medical_services, "First-aid kit"),
    PAW("pawprint", R.drawable.ic_pets, "Paw print"),
    PERSON("person", R.drawable.ic_person, "Person"),
    PEOPLE("person.2", R.drawable.ic_group, "People"),
    PHONE("phone", R.drawable.ic_call, "Phone"),
    ENVELOPE("envelope", R.drawable.ic_mail, "Envelope"),
    BUBBLE("bubble.left", R.drawable.ic_chat_bubble, "Speech bubble"),
    BULB("lightbulb", R.drawable.ic_lightbulb, "Light bulb"),
    TOOLS("wrench.and.screwdriver", R.drawable.ic_build, "Tools"),
    HAMMER("hammer", R.drawable.ic_hardware, "Hammer"),
    LAPTOP("laptopcomputer", R.drawable.ic_laptop_mac, "Laptop"),
    GAMES("gamecontroller", R.drawable.ic_sports_esports, "Game controller"),
    MUSIC("music.note", R.drawable.ic_music_note, "Music note"),
    FILM("film", R.drawable.ic_movie, "Film"),
    CAMERA("camera", R.drawable.ic_photo_camera, "Camera"),
    BRUSH("paintbrush", R.drawable.ic_brush, "Paintbrush"),
    SPARKLES("sparkles", R.drawable.ic_auto_awesome, "Sparkles"),
    MOON("moon", R.drawable.ic_bedtime, "Moon"),
    ;

    companion object {
        /** The icon for a stored name; one this version doesn't know shows as the default, as on the Mac. */
        fun of(symbol: String?, isInbox: Boolean): ListIcon =
            entries.firstOrNull { it.symbol == symbol } ?: if (isInbox) TRAY else BULLETS
    }
}

val TaskList.listIcon: ListIcon get() = ListIcon.of(icon, isInbox)

val StatusCategory.title: String
    get() = when (this) {
        StatusCategory.OPEN -> "Open"
        StatusCategory.ACTIVE -> "Active"
        StatusCategory.STALLED -> "Stalled"
        StatusCategory.DONE -> "Done"
        StatusCategory.CANCELLED -> "Cancelled"
    }

/** What Settings says each category does. */
val StatusCategory.explanation: String
    get() = when (this) {
        StatusCategory.OPEN -> "Not started."
        StatusCategory.ACTIVE -> "Under way."
        StatusCategory.STALLED -> "Held up."
        StatusCategory.DONE -> "Closes the task, as ticking it does."
        StatusCategory.CANCELLED -> "Closes the task without doing it. A repeating task still gets its next one."
    }

@get:DrawableRes
val StatusCategory.drawable: Int
    get() = when (this) {
        StatusCategory.OPEN -> R.drawable.ic_circle
        StatusCategory.ACTIVE -> R.drawable.ic_contrast
        StatusCategory.STALLED -> R.drawable.ic_pause_circle
        StatusCategory.DONE -> R.drawable.ic_check_circle
        StatusCategory.CANCELLED -> R.drawable.ic_cancel
    }

val StatusCategory.tint: Color
    @Composable @ReadOnlyComposable
    get() = when (this) {
        StatusCategory.OPEN, StatusCategory.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
        StatusCategory.ACTIVE -> ListColor.SKY.color
        StatusCategory.STALLED -> ListColor.AMBER.color
        StatusCategory.DONE -> ListColor.MINT.color
    }

/** The list widget's unticked boxes, as Material's default checkbox draws them (Glance refuses theme colours there, 4.7). */
internal object WidgetUnticked {
    val light = Color(0xFF49454F)
    val dark = Color(0xFFCAC4D0)
}
