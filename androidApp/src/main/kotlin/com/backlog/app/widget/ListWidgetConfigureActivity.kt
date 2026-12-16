package com.backlog.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.backlog.app.R
import com.backlog.app.appContainer
import com.backlog.app.data.DataState
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.theme.BackLogTheme
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.listIcon
import com.backlog.model.ListSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * What a list widget shows: Today, Planned or one list (D50). The launcher opens it when the
 * widget is placed, and again from the widget's settings (it's
 * reconfigurable), and the widget opens it when its list is deleted.
 *
 * Exported, as the launcher needs, so it only acts on a widget of ours.
 */
class ListWidgetConfigureActivity : ComponentActivity() {
    private val appWidgetId by lazy {
        intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
    }

    /** What the widget shows now, if it's set up; null until read. */
    private val current = mutableStateOf<WidgetTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Backing out of the first setup leaves no widget behind.
        setResult(Activity.RESULT_CANCELED, result())
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)
        if (info?.provider != ComponentName(this, ListWidgetReceiver::class.java)) return finish()
        enableEdgeToEdge()
        val container = appContainer
        container.open()
        val glanceId = GlanceAppWidgetManager(this).getGlanceIdBy(appWidgetId)
        lifecycleScope.launch {
            current.value = WidgetTarget.parse(getAppWidgetState(this@ListWidgetConfigureActivity, PreferencesGlanceStateDefinition, glanceId)[ListWidget.TARGET])
        }
        setContent {
            val wallpaperColors by container.settings.wallpaperColors.collectAsStateWithLifecycle()
            val blackBackground by container.settings.blackBackground.collectAsStateWithLifecycle()
            val state by container.state.collectAsStateWithLifecycle()
            BackLogTheme(wallpaperColors, blackBackground) {
                val graph = (state as? DataState.Ready)?.graph
                val lists: Flow<List<ListSummary>?> = remember(graph) { graph?.data?.lists?.lists() ?: flowOf(null) }
                val todayCount: Flow<Int> = remember(graph) { graph?.data?.dates?.todayCount() ?: flowOf(0) }
                // Home's Planned tile counts the same.
                val plannedCount: Flow<Int> = remember(graph) {
                    graph?.data?.dates?.planned()?.map { sections -> sections.sumOf { it.tasks.size } } ?: flowOf(0)
                }
                ChooseTarget(
                    lists = lists.collectAsState(null).value,
                    todayCount = todayCount.collectAsState(0).value,
                    plannedCount = plannedCount.collectAsState(0).value,
                    failed = (state as? DataState.Failed)?.message,
                    current = current.value,
                    onChoose = { target -> choose(target) },
                    onClose = ::finish,
                )
            }
        }
    }

    private fun choose(target: WidgetTarget) {
        val context = this
        lifecycleScope.launch {
            val glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
            updateAppWidgetState(context, glanceId) { it[ListWidget.TARGET] = target.encode() }
            ListWidget().update(context, glanceId)
            appContainer.graph().widgets?.targetsChanged()
            setResult(Activity.RESULT_OK, result())
            finish()
        }
    }

    private fun result() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)

    companion object {
        /** For the widget itself: choose again. */
        fun intent(context: Context, appWidgetId: Int): Intent =
            Intent(context, ListWidgetConfigureActivity::class.java)
                .setAction(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                // Its own PendingIntent per widget.
                .setData(android.net.Uri.fromParts("backlog-widget", "configure", appWidgetId.toString()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChooseTarget(
    lists: List<ListSummary>?,
    todayCount: Int,
    plannedCount: Int,
    failed: String?,
    current: WidgetTarget?,
    onChoose: (WidgetTarget) -> Unit,
    onClose: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Show in the widget") },
                navigationIcon = { IconButton(onClick = onClose) { SymbolIcon(R.drawable.ic_close, "Close") } },
            )
        },
    ) { padding ->
        when {
            failed != null -> Box(Modifier.fillMaxSize().padding(padding).padding(24.dp)) {
                Text("BackLog couldn’t open its data: $failed", color = MaterialTheme.colorScheme.error)
            }
            lists == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            else -> LazyColumn(contentPadding = padding, modifier = Modifier.fillMaxSize()) {
                item("today") {
                    Choice(R.drawable.ic_sunny, MaterialTheme.colorScheme.primary, "Today", todayCount, current == WidgetTarget.Today) {
                        onChoose(WidgetTarget.Today)
                    }
                }
                item("planned") {
                    Choice(R.drawable.ic_calendar_clock, MaterialTheme.colorScheme.tertiary, "Planned", plannedCount, current == WidgetTarget.Planned) {
                        onChoose(WidgetTarget.Planned)
                    }
                }
                items(lists, key = { it.list.id }) { summary ->
                    val list = summary.list
                    val target = WidgetTarget.OneList(list.id)
                    Choice(list.listIcon.drawable, list.color.color, list.name, summary.openCount, current == target) {
                        onChoose(target)
                    }
                }
            }
        }
    }
}

/** A row like Home's, 56 dp high. */
@Composable
private fun Choice(@DrawableRes icon: Int, tint: Color, title: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 24.dp),
    ) {
        SymbolIcon(icon, label = null, tint = tint)
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (selected) {
            SymbolIcon(R.drawable.ic_check_circle_fill, label = "Shown now", tint = MaterialTheme.colorScheme.primary)
        } else if (count > 0) {
            Text("$count", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
