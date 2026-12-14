package com.backlog.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.CheckBox
import androidx.glance.appwidget.CheckboxDefaults
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.ToggleableStateKey
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.backlog.app.R
import com.backlog.app.appContainer
import com.backlog.app.capture.QuickAddActivity
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.theme.ListIcon
import com.backlog.app.ui.theme.dark
import com.backlog.app.ui.theme.light
import com.backlog.app.ui.theme.listIcon
import com.backlog.model.ListColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * The list widget (spec, Android app › Widgets): one list's open tasks, or
 * Today's, each with a checkbox that ticks it in place. The title opens the
 * list in the app, a task opens the task, and `+` opens the quick-add window
 * filing into the list (or due today).
 *
 * What it shows comes from Glance state ([TARGET]), which the configuration
 * screen sets. Colours are the wallpaper's, as the quick-add widgets' are,
 * with the list's own colour for its icon and ticks.
 */
class ListWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val graph = withContext(Dispatchers.Main) {
            try {
                context.appContainer.graph()
            } catch (e: IllegalStateException) {
                Log.e(TAG, "No database for the widget", e)
                null
            }
        }
        val locale = context.resources.configuration.locales[0]
        val formats = DateFormats.of(locale, DateFormat.is24HourFormat(context)) { DateFormat.getBestDateTimePattern(locale, it) }
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val ticked = graph?.widgets?.ticked ?: flowOf(emptySet())
        val stored = WidgetTarget.parse(getAppWidgetState(context, PreferencesGlanceStateDefinition, id)[TARGET])
        // Read before the first frame, so a widget never draws an empty one on the way.
        val first = if (graph != null && stored != null) graph.data.widgetData(stored, ticked).first() else null
        provideContent {
            GlanceTheme {
                val target = WidgetTarget.parse(currentState<Preferences>()[TARGET])
                when {
                    graph == null -> Notice("BackLog couldn’t open its data. Tap to open the app.", openApp(LocalContext.current))
                    target == null -> Notice("Tap to choose a list", ListWidgetConfigureActivity.intent(LocalContext.current, appWidgetId))
                    else -> Following(graph, target, first, formats, appWidgetId)
                }
            }
        }
    }

    companion object {
        private const val TAG = "Widgets"

        /** What the widget shows, as `WidgetTarget.encode` gives it. */
        val TARGET = stringPreferencesKey("target")
    }
}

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
}

/** Starts the app as the launcher does. */
private fun openApp(context: Context): Intent =
    context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent()

@Composable
private fun Following(graph: AppGraph, target: WidgetTarget, first: WidgetData?, formats: DateFormats, appWidgetId: Int) {
    val ticked = graph.widgets?.ticked ?: flowOf(emptySet())
    val flow = remember(target) { graph.data.widgetData(target, ticked) }
    val data by flow.collectAsState(first?.takeIf { it.target == target })
    val shown = data ?: return Frame {}
    Content(WidgetView.of(shown, formats), shown.target, appWidgetId)
}

@Composable
private fun Frame(content: @Composable () -> Unit) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .cornerRadius(android.R.dimen.system_app_widget_background_radius)
            .background(GlanceTheme.colors.widgetBackground)
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
    ) { content() }
}

@Composable
private fun Notice(text: String, intent: Intent) {
    Frame {
        Box(
            contentAlignment = Alignment.Center,
            modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity(intent)),
        ) {
            Text(text, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp))
        }
    }
}

@Composable
private fun Content(view: WidgetView, target: WidgetTarget, appWidgetId: Int) {
    val context = LocalContext.current
    Frame {
        Header(view, target)
        when {
            view.missing -> Message(
                "This list was deleted. Tap to choose another.",
                GlanceModifier.clickable(actionStartActivity(ListWidgetConfigureActivity.intent(context, appWidgetId))),
            )
            view.rows.isEmpty() -> Message(view.empty, GlanceModifier.clickable(actionStartActivity(WidgetIntents.openTarget(context, target))))
            else -> LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                items(view.rows, itemId = { it.itemId }) { row -> TaskRow(row) }
                if (view.more > 0) {
                    item(itemId = MORE_ID) {
                        Text(
                            "${view.more} more",
                            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .padding(start = 48.dp, top = 8.dp, bottom = 12.dp)
                                .clickable(actionStartActivity(WidgetIntents.openTarget(context, target))),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String, modifier: GlanceModifier) {
    Box(contentAlignment = Alignment.Center, modifier = modifier.fillMaxSize().padding(bottom = 8.dp)) {
        Text(text, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp))
    }
}

@Composable
private fun Header(view: WidgetView, target: WidgetTarget) {
    val context = LocalContext.current
    // A badge, as the app's: the list's icon in its accent on its container, or Today's sun as on Home's tile.
    // Small (26 dp), because the widget can be as narrow as 110 dp and the name needs the room.
    val tint = view.color?.accent ?: GlanceTheme.colors.primary
    val badge = view.color?.container ?: GlanceTheme.colors.primaryContainer
    Row(verticalAlignment = Alignment.CenterVertically, modifier = GlanceModifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = GlanceModifier
                .defaultWeight()
                .semantics { contentDescription = "${view.title}, ${view.count} open. Opens in BackLog" }
                .clickable(actionStartActivity(WidgetIntents.openTarget(context, target))),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = GlanceModifier
                    .size(26.dp)
                    // A rounded square for a list, a circle for Today (D41).
                    .cornerRadius(if (view.color == null) 13.dp else 8.dp)
                    .background(badge),
            ) {
                Image(
                    ImageProvider(view.list?.listIcon?.drawable ?: if (view.missing) ListIcon.BULLETS.drawable else R.drawable.ic_sunny),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(tint),
                    modifier = GlanceModifier.size(16.dp),
                )
            }
            Spacer(GlanceModifier.width(8.dp))
            Text(
                view.title,
                maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium),
                modifier = GlanceModifier.defaultWeight(),
            )
            if (!view.missing && view.count > 0) {
                Text(
                    view.count.toString(),
                    style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp),
                    modifier = GlanceModifier.padding(horizontal = 8.dp),
                )
            }
        }
        if (!view.missing) {
            val add = when (target) {
                WidgetTarget.Today -> QuickAddActivity.intent(context, dueToday = true)
                is WidgetTarget.OneList -> QuickAddActivity.intent(context, listId = target.listId)
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = GlanceModifier
                    .size(40.dp)
                    .cornerRadius(20.dp)
                    .background(GlanceTheme.colors.primaryContainer)
                    .semantics { contentDescription = "New task in ${view.title}" }
                    .clickable(actionStartActivity(add)),
            ) {
                Image(
                    ImageProvider(R.drawable.ic_add),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimaryContainer),
                    modifier = GlanceModifier.size(24.dp),
                )
            }
        }
    }
}

@Composable
private fun TaskRow(row: WidgetRow) {
    val context = LocalContext.current
    val colors = GlanceTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = GlanceModifier.fillMaxWidth()) {
        CheckBox(
            checked = row.ticked,
            onCheckedChange = actionRunCallback<TickAction>(actionParametersOf(TickAction.TASK_ID to row.id)),
            // The list's accent, ticked or not, as the app's rings (5.4).
            colors = CheckboxDefaults.colors(checkedColor = row.color.accent, uncheckedColor = row.color.accent),
            modifier = GlanceModifier.semantics { contentDescription = row.title },
        )
        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .padding(start = 2.dp, top = 6.dp, bottom = 6.dp, end = 4.dp)
                .clickable(actionStartActivity(WidgetIntents.openTask(context, row.id))),
        ) {
            Text(
                row.title,
                maxLines = 2,
                style = TextStyle(
                    color = if (row.ticked) colors.onSurfaceVariant else colors.onSurface,
                    fontSize = 14.sp,
                    textDecoration = if (row.ticked) TextDecoration.LineThrough else TextDecoration.None,
                ),
            )
            row.detail?.let { detail ->
                Text(
                    detail,
                    maxLines = 1,
                    style = TextStyle(color = if (row.overdue && !row.ticked) colors.error else colors.onSurfaceVariant, fontSize = 12.sp),
                )
            }
        }
    }
}

/**
 * A list colour as Glance takes it. A checkbox's colours can't come from the
 * wallpaper's theme (Glance refuses resource-backed ones), so these are fixed pairs.
 */
private val ListColor.accent: ColorProvider get() = ColorProvider(day = light.accent, night = dark.accent)
private val ListColor.container: ColorProvider get() = ColorProvider(day = light.container, night = dark.container)

/** Stable across redraws. UUIDs give 63 random-enough bits; any other id falls back to its hash. */
private val WidgetRow.itemId: Long
    get() = try {
        UUID.fromString(id).leastSignificantBits and Long.MAX_VALUE
    } catch (_: IllegalArgumentException) {
        id.hashCode().toLong() and Long.MAX_VALUE
    }

private const val MORE_ID = 0L
