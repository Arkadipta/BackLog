package com.backlog.app.data

import android.app.UiModeManager
import android.content.Context
import androidx.core.content.edit
import com.backlog.app.remind.FullScreenChoices
import com.backlog.model.TaskList
import com.backlog.parse.DateOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.LocalDate

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * This phone's settings. They don't sync. SharedPreferences, not DataStore:
 * the theme must be known before the first frame, and these are a handful of
 * values written by hand.
 */
class AppSettings(context: Context, name: String = "settings") {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val uiMode = context.getSystemService(UiModeManager::class.java)

    private val _dateOrder = MutableStateFlow(
        if (prefs.getString(DATE_ORDER, null) == MONTH_DAY) DateOrder.MONTH_DAY else DateOrder.DAY_MONTH,
    )

    /** How quick-add reads `5/12`. */
    val dateOrder: StateFlow<DateOrder> = _dateOrder.asStateFlow()

    private val _defaultListId = MutableStateFlow(prefs.getString(DEFAULT_LIST, null))

    /** Where quick-add puts a task with no `+list`; null is the Inbox. Read it through [defaultList]. */
    val defaultListId: StateFlow<String?> = _defaultListId.asStateFlow()

    private val _theme = MutableStateFlow(
        ThemeMode.entries.firstOrNull { it.name == prefs.getString(THEME, null) } ?: ThemeMode.SYSTEM,
    )
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    private val _wallpaperColors = MutableStateFlow(prefs.getBoolean(WALLPAPER_COLORS, true))

    /** Material You colours from the wallpaper; off uses BackLog's own scheme (D41). */
    val wallpaperColors: StateFlow<Boolean> = _wallpaperColors.asStateFlow()

    private val _blackBackground = MutableStateFlow(prefs.getBoolean(BLACK_BACKGROUND, false))

    /** A pure black background while the theme is dark, for OLED screens (D41). */
    val blackBackground: StateFlow<Boolean> = _blackBackground.asStateFlow()

    private val _calendarShowsCompleted = MutableStateFlow(prefs.getBoolean(CALENDAR_SHOWS_COMPLETED, false))

    /** Whether the calendar shows completed tasks (5.2), as the Mac keeps `calendarShowsCompleted`. */
    val calendarShowsCompleted: StateFlow<Boolean> = _calendarShowsCompleted.asStateFlow()

    fun setCalendarShowsCompleted(on: Boolean) {
        _calendarShowsCompleted.value = on
        prefs.edit { putBoolean(CALENDAR_SHOWS_COMPLETED, on) }
    }

    private val _showsEvents = MutableStateFlow(prefs.getBoolean(SHOWS_EVENTS, false))

    /** D51's "Show calendar events": the phone's own events in the calendar and Today, read-only. Off by default. */
    val showsEvents: StateFlow<Boolean> = _showsEvents.asStateFlow()

    fun setShowsEvents(on: Boolean) {
        _showsEvents.value = on
        prefs.edit { putBoolean(SHOWS_EVENTS, on) }
    }

    private val _hidesEndedEvents = MutableStateFlow(prefs.getBoolean(HIDES_ENDED_EVENTS, false))

    /** Today's Schedule strip drops a timed event once it ends, instead of fading it (D51). */
    val hidesEndedEvents: StateFlow<Boolean> = _hidesEndedEvents.asStateFlow()

    fun setHidesEndedEvents(on: Boolean) {
        _hidesEndedEvents.value = on
        prefs.edit { putBoolean(HIDES_ENDED_EVENTS, on) }
    }

    private val _hidesDeclinedEvents = MutableStateFlow(prefs.getBoolean(HIDES_DECLINED_EVENTS, false))

    /** Events you've declined are left out everywhere events show (D51). */
    val hidesDeclinedEvents: StateFlow<Boolean> = _hidesDeclinedEvents.asStateFlow()

    fun setHidesDeclinedEvents(on: Boolean) {
        _hidesDeclinedEvents.value = on
        prefs.edit { putBoolean(HIDES_DECLINED_EVENTS, on) }
    }

    private val _scheduleCollapsed = MutableStateFlow(prefs.getBoolean(SCHEDULE_COLLAPSED, false))

    /** Today's Schedule shows its label row alone (D53): Hide and Show, kept on this phone. */
    val scheduleCollapsed: StateFlow<Boolean> = _scheduleCollapsed.asStateFlow()

    fun setScheduleCollapsed(collapsed: Boolean) {
        _scheduleCollapsed.value = collapsed
        prefs.edit { putBoolean(SCHEDULE_COLLAPSED, collapsed) }
    }

    private val _hiddenCalendarIds = MutableStateFlow(strings(HIDDEN_CALENDARS))

    /** The calendars whose events don't show, by the provider's id, so a calendar added later shows until it's turned off (D51). */
    val hiddenCalendarIds: StateFlow<Set<String>> = _hiddenCalendarIds.asStateFlow()

    fun setCalendarShown(id: String, shown: Boolean) {
        val hidden = if (shown) _hiddenCalendarIds.value - id else _hiddenCalendarIds.value + id
        _hiddenCalendarIds.value = hidden
        prefs.edit { putStringSet(HIDDEN_CALENDARS, hidden) }
    }

    private val _fullScreen = MutableStateFlow(FullScreenChoices(strings(FULL_SCREEN_LISTS), strings(FULL_SCREEN_TASKS)))

    /**
     * The lists and tasks whose reminders open over the lock screen while the
     * phone is locked or asleep (8.9, D56). None by default. One that's been
     * deleted stays here, in case an Undo or a sync brings it back.
     */
    val fullScreen: StateFlow<FullScreenChoices> = _fullScreen.asStateFlow()

    fun setListFullScreen(listId: String, on: Boolean) {
        _fullScreen.value = _fullScreen.value.withList(listId, on)
        prefs.edit { putStringSet(FULL_SCREEN_LISTS, _fullScreen.value.listIds) }
    }

    /** [seriesKey] is the task's `TaskItem.seriesKey`, so the choice covers its whole repeat series. */
    fun setTaskFullScreen(seriesKey: String, on: Boolean) {
        _fullScreen.value = _fullScreen.value.withTask(seriesKey, on)
        prefs.edit { putStringSet(FULL_SCREEN_TASKS, _fullScreen.value.seriesKeys) }
    }

    private val _listFilters = MutableStateFlow(byList(LIST_FILTER))

    /** Each list's filter (5.8, D41), by list id, as `TaskFilter.encode` wrote it. A list without one isn't here. */
    val listFilters: StateFlow<Map<String, String>> = _listFilters.asStateFlow()

    /** [encoded] null takes the list's filter off. */
    fun setListFilter(listId: String, encoded: String?) {
        _listFilters.value = if (encoded == null) _listFilters.value - listId else _listFilters.value + (listId to encoded)
        prefs.edit { if (encoded == null) remove(LIST_FILTER + listId) else putString(LIST_FILTER + listId, encoded) }
    }

    private val _listSorts = MutableStateFlow(byList(LIST_SORT))

    /** Each list's sort (5.21, D46), by list id, as `TaskSort.encode` wrote it. A list in manual order isn't here. */
    val listSorts: StateFlow<Map<String, String>> = _listSorts.asStateFlow()

    /** [encoded] null puts the list back in manual order. */
    fun setListSort(listId: String, encoded: String?) {
        _listSorts.value = if (encoded == null) _listSorts.value - listId else _listSorts.value + (listId to encoded)
        prefs.edit { if (encoded == null) remove(LIST_SORT + listId) else putString(LIST_SORT + listId, encoded) }
    }

    /** A copy, because the set that preferences hand out mustn't be kept. */
    private fun strings(key: String): Set<String> = prefs.getStringSet(key, null).orEmpty().toSet()

    /** The string preferences named [prefix] + a list id, by list id. */
    private fun byList(prefix: String): Map<String, String> =
        prefs.all.mapNotNull { (key, value) -> if (key.startsWith(prefix) && value is String) key.removePrefix(prefix) to value else null }.toMap()

    /**
     * Whether the "all clear" may show on [screen] (a list's, Today's, …) on
     * [today], which it may once a day for each screen (5.4). True records it.
     * Only today's are kept.
     */
    fun claimAllClear(screen: String, today: LocalDate): Boolean {
        val record = allClearClaimed(prefs.getString(ALL_CLEAR, null), screen, today) ?: return false
        prefs.edit { putString(ALL_CLEAR, record) }
        return true
    }

    /** Whether this phone has asked to show notifications. It asks once; Settings has the way back. */
    var askedToNotify: Boolean
        get() = prefs.getBoolean(ASKED_TO_NOTIFY, false)
        set(value) = prefs.edit { putBoolean(ASKED_TO_NOTIFY, value) }

    fun setDateOrder(order: DateOrder) {
        _dateOrder.value = order
        prefs.edit { putString(DATE_ORDER, if (order == DateOrder.MONTH_DAY) MONTH_DAY else DAY_MONTH) }
    }

    /** The Inbox is stored as null, so it stays the default whatever its name. */
    fun setDefaultList(list: TaskList) {
        val id = if (list.isInbox) null else list.id
        _defaultListId.value = id
        prefs.edit { putString(DEFAULT_LIST, id) }
    }

    fun setTheme(mode: ThemeMode) {
        _theme.value = mode
        prefs.edit { putString(THEME, mode.name) }
        applyTheme()
    }

    fun setWallpaperColors(on: Boolean) {
        _wallpaperColors.value = on
        prefs.edit { putBoolean(WALLPAPER_COLORS, on) }
    }

    fun setBlackBackground(on: Boolean) {
        _blackBackground.value = on
        prefs.edit { putBoolean(BLACK_BACKGROUND, on) }
    }

    /**
     * Tells the system the app's night mode, so the splash screen, resources
     * and `isSystemInDarkTheme()` all follow [theme]. It recreates the
     * activity when that changes the mode, and does nothing otherwise.
     */
    fun applyTheme() {
        uiMode?.setApplicationNightMode(
            when (_theme.value) {
                ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
            },
        )
    }

    companion object {
        private const val DATE_ORDER = "dateOrder"
        private const val DEFAULT_LIST = "defaultListId"
        private const val THEME = "theme"
        private const val WALLPAPER_COLORS = "wallpaperColors"
        private const val BLACK_BACKGROUND = "blackBackground"
        private const val ASKED_TO_NOTIFY = "askedToNotify"
        private const val CALENDAR_SHOWS_COMPLETED = "calendarShowsCompleted"
        private const val SHOWS_EVENTS = "showsEvents"
        private const val HIDES_ENDED_EVENTS = "hidesEndedEvents"
        private const val HIDES_DECLINED_EVENTS = "hidesDeclinedEvents"
        private const val HIDDEN_CALENDARS = "hiddenCalendarIds"
        private const val SCHEDULE_COLLAPSED = "scheduleCollapsed"
        private const val FULL_SCREEN_LISTS = "fullScreenListIds"
        private const val FULL_SCREEN_TASKS = "fullScreenSeriesKeys"
        private const val LIST_FILTER = "listFilter."
        private const val LIST_SORT = "listSort."
        private const val ALL_CLEAR = "allClear"
        private const val DAY_MONTH = "dayMonth"
        private const val MONTH_DAY = "monthDay"

        /**
         * The record of today's "all clear"s once [screen]'s is added to
         * [stored] ("2026-12-14|list:a,today"), or null if it's there already.
         * A record from another day is dropped.
         */
        internal fun allClearClaimed(stored: String?, screen: String, today: LocalDate): String? {
            val day = "$today|"
            val shown = stored?.takeIf { it.startsWith(day) }?.removePrefix(day)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
            return if (screen in shown) null else day + (shown + screen).joinToString(",")
        }

        /** The default list, or the Inbox if it was deleted. */
        fun defaultList(id: String?, lists: List<TaskList>): TaskList? =
            lists.firstOrNull { it.id == id } ?: lists.firstOrNull { it.isInbox }
    }
}
