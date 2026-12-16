package com.backlog.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import android.util.Log
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.core.content.edit
import androidx.glance.GlanceId
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.ToggleableStateKey
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.currentState
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.backlog.app.appContainer
import com.backlog.app.capture.QuickAddBarWidget
import com.backlog.app.capture.QuickAddBarWidgetReceiver
import com.backlog.app.capture.QuickAddIconWidget
import com.backlog.app.capture.QuickAddIconWidgetReceiver
import com.backlog.app.ui.tasks.DateFormats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/**
 * The list widget (spec, Android app › Widgets; D40, D50): one list's open
 * tasks, Today's or Planned's, each with its status glyph, which ticks it in
 * place. The badge and name open the target in the app, a row opens its task,
 * and `+` opens the quick-add window filing into the list (or due today).
 *
 * It has three layouts, chosen by size (`ListWidgetLayout`), and the theme
 * the app's Wallpaper colours setting picks (`WidgetTheme`). What it shows
 * comes from Glance state ([TARGET]), which the configuration screen sets.
 */
class ListWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Responsive(ListWidgetLayout.sizes)

    override val previewSizeMode = SizeMode.Responsive(ListWidgetLayout.previewSizes)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = context.appContainer
        val graph = withContext(Dispatchers.Main) {
            try {
                container.graph()
            } catch (e: IllegalStateException) {
                Log.e(TAG, "No database for the widget", e)
                null
            }
        }
        val formats = dateFormats(context)
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val ticked = graph?.widgets?.ticked ?: flowOf(emptySet())
        val stored = WidgetTarget.parse(getAppWidgetState(context, PreferencesGlanceStateDefinition, id)[TARGET])
        // Read before the first frame, so a widget never draws an empty one on the way.
        val first = if (graph != null && stored != null) graph.data.widgetData(stored, ticked).first() else null
        provideContent {
            val wallpaperColors by container.settings.wallpaperColors.collectAsState()
            WidgetTheme(wallpaperColors) {
                val target = WidgetTarget.parse(currentState<Preferences>()[TARGET])
                val context = LocalContext.current
                when {
                    graph == null -> WidgetNotice("BackLog couldn’t open its data. Tap to open the app.", openApp(context))
                    target == null -> WidgetNotice("Tap to choose a list", ListWidgetConfigureActivity.intent(context, appWidgetId))
                    else -> FollowingWidget(graph, target, first, formats, appWidgetId)
                }
            }
        }
    }

    /** The widget picker's preview on Android 15 and later; earlier ones show `widget_preview_list.xml`. */
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val wallpaperColors = context.appContainer.settings.wallpaperColors.value
        provideContent {
            WidgetTheme(wallpaperColors) { ListWidgetContent(ListWidgetSamples.inbox, appWidgetId = 0) }
        }
    }

    companion object {
        private const val TAG = "Widgets"

        /** What the widget shows, as `WidgetTarget.encode` gives it. */
        val TARGET = stringPreferencesKey("target")

        fun dateFormats(context: Context): DateFormats {
            val locale = context.resources.configuration.locales[0]
            return DateFormats.of(locale, DateFormat.is24HourFormat(context)) { DateFormat.getBestDateTimePattern(locale, it) }
        }
    }
}

/** Starts the app as the launcher does. */
internal fun openApp(context: Context): Intent =
    context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent()

class ListWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ListWidget()

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != MIDNIGHT) return super.onReceive(context, intent)
        val container = context.appContainer
        val result = goAsync()
        container.scope.launch {
            try {
                container.graph().widgets?.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Widgets", "Couldn’t refresh the widgets at midnight", e)
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        const val MIDNIGHT = "com.backlog.app.action.WIDGETS_MIDNIGHT"
    }
}

/** A widget's checkbox. */
class TickAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val taskId = parameters[TASK_ID] ?: return
        val checked = parameters[ToggleableStateKey] ?: return
        withContext(Dispatchers.Main) { context.appContainer.graph().widgets?.tick(taskId, checked) }
    }

    companion object {
        val TASK_ID = ActionParameters.Key<String>("taskId")
    }
}

/** The real [WidgetSystem]. */
class AndroidWidgetSystem(context: Context) : WidgetSystem {
    private val context = context.applicationContext
    private val alarms = context.getSystemService(AlarmManager::class.java)

    override suspend fun targets(): Set<WidgetTarget> {
        val manager = GlanceAppWidgetManager(context)
        return manager.getGlanceIds(ListWidget::class.java).mapNotNull { id ->
            WidgetTarget.parse(getAppWidgetState(context, PreferencesGlanceStateDefinition, id)[ListWidget.TARGET])
        }.toSet()
    }

    override suspend fun redraw() = ListWidget().updateAll(context)

    override suspend fun smartListsPlaced(): Boolean =
        GlanceAppWidgetManager(context).getGlanceIds(SmartListsWidget::class.java).isNotEmpty()

    override suspend fun redrawSmartLists() = SmartListsWidget().updateAll(context)

    override suspend fun restyle() {
        ListWidget().updateAll(context)
        SmartListsWidget().updateAll(context)
        QuickAddIconWidget().updateAll(context)
        QuickAddBarWidget().updateAll(context)
    }

    /**
     * Android 15 and later show a preview that the app draws (`providePreview`)
     * in the widget picker. It's kept until it's set again or the app is
     * updated, and setting it is rate-limited, so each widget's is set only
     * when the app was installed again or the scheme has changed since it was
     * last set. An update drops them even with the same version code, as each
     * debug build has, so the key is the install's time (5.24).
     */
    override suspend fun publishPreviews(wallpaperColors: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        val wanted = "$installed:$wallpaperColors"
        val manager = GlanceAppWidgetManager(context)
        for ((key, receiver) in RECEIVERS) {
            if (prefs.getString(key, null) == wanted) continue
            val result = manager.setWidgetPreviews(receiver, androidx.collection.intSetOf(AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN))
            if (result == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS) {
                prefs.edit { putString(key, wanted) }
            } else {
                Log.w("Widgets", "The widget picker's preview for $key wasn’t set ($result); it will be tried again next time")
            }
        }
    }

    override fun refreshAtMidnight(on: Boolean) {
        val intent = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, ListWidgetReceiver::class.java).setAction(ListWidgetReceiver.MIDNIGHT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (!on) return alarms.cancel(intent)
        val zone = ZoneId.systemDefault()
        // RTC, not RTC_WAKEUP: it waits until the phone is awake anyway, and only then can anyone see a widget.
        val next = LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + 1_000
        alarms.set(AlarmManager.RTC, next, intent)
    }

    private companion object {
        const val PREFS = "widgets"

        /** Each receiver with the key of what its preview was last set for. The list widget's key is 5.23's. */
        val RECEIVERS = listOf(
            "previews_published" to ListWidgetReceiver::class,
            "previews_published_smart_lists" to SmartListsWidgetReceiver::class,
            "previews_published_quick_add_bar" to QuickAddBarWidgetReceiver::class,
            "previews_published_quick_add_icon" to QuickAddIconWidgetReceiver::class,
        )
    }
}

