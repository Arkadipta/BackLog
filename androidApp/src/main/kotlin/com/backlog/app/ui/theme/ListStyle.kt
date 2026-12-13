package com.backlog.app.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import com.backlog.app.R
import com.backlog.model.ListColor
import com.backlog.model.StatusCategory
import com.backlog.model.TaskList

/** The light and dark values of the Mac's asset catalog. Sync stores the name only. */
val ListColor.color: Color
    @Composable @ReadOnlyComposable
    get() = if (isSystemInDarkTheme()) dark else light

/** Also the list widget's, which has no Compose theme to ask. */
internal val ListColor.light: Color
    get() = when (this) {
        ListColor.SKY -> Color(0xFF0A84D6)
        ListColor.MINT -> Color(0xFF1FA971)
        ListColor.AMBER -> Color(0xFFC98A00)
        ListColor.CORAL -> Color(0xFFE5603D)
        ListColor.VIOLET -> Color(0xFF7A5AE0)
        ListColor.SLATE -> Color(0xFF5B6B7F)
        ListColor.ROSE -> Color(0xFFD9487D)
        ListColor.TEAL -> Color(0xFF0E8C96)
    }

internal val ListColor.dark: Color
    get() = when (this) {
        ListColor.SKY -> Color(0xFF4FB3F6)
        ListColor.MINT -> Color(0xFF4ED69A)
        ListColor.AMBER -> Color(0xFFF5BE3D)
        ListColor.CORAL -> Color(0xFFFF8A69)
        ListColor.VIOLET -> Color(0xFFA78BFA)
        ListColor.SLATE -> Color(0xFF94A3B8)
        ListColor.ROSE -> Color(0xFFF77FA8)
        ListColor.TEAL -> Color(0xFF45C4CF)
    }

/** Contexts are indigo, as on the Mac. */
val contextColor: Color
    @Composable @ReadOnlyComposable
    get() = if (isSystemInDarkTheme()) Color(0xFF9B99FF) else Color(0xFF5856D6)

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
