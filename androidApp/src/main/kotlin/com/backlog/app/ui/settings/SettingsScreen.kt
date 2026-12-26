package com.backlog.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.data.AppSettings
import com.backlog.app.data.ThemeMode
import com.backlog.app.ui.ContextsSettingsRoute
import com.backlog.app.ui.LicencesRoute
import com.backlog.app.ui.Route
import com.backlog.app.ui.StatusesSettingsRoute
import com.backlog.app.ui.SyncSettingsRoute
import com.backlog.app.ui.common.BackLogScaffold
import com.backlog.app.ui.common.ChoiceDialog
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.title
import com.backlog.parse.DateOrder
import kotlinx.coroutines.flow.map

private enum class Choosing { DATE_ORDER, DEFAULT_LIST }

@Composable
fun SettingsScreen(open: (Route) -> Unit, onBack: () -> Unit) {
    val graph = LocalGraph.current
    val settings = graph.settings
    val dateOrder by settings.dateOrder.collectAsStateWithLifecycle()
    val defaultListId by settings.defaultListId.collectAsStateWithLifecycle()
    val lists by remember { graph.data.lists.lists().map { all -> all.map { it.list } } }
        .collectAsStateWithLifecycle(emptyList())
    val defaultList = AppSettings.defaultList(defaultListId, lists)
    var choosing by rememberSaveable { mutableStateOf<Choosing?>(null) }

    val scroll = rememberScrollState()

    BackLogScaffold(title = { Text("Settings") }, onBack = onBack) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding).padding(bottom = 24.dp)) {
            SettingsHeader("Quick add")
            SettingsRow("Read 5/12 as", dateOrder.label) { choosing = Choosing.DATE_ORDER }
            SettingsRow("Default list", defaultList?.name.orEmpty()) { if (lists.isNotEmpty()) choosing = Choosing.DEFAULT_LIST }

            SettingsHeader("Appearance")
            Appearance(settings)

            graph.sync?.let { sync ->
                val status by sync.status.collectAsStateWithLifecycle()
                SettingsHeader("Sync")
                SettingsRow("Sync with your Mac", status.title, chevron = true) { open(SyncSettingsRoute) }
            }

            SettingsHeader("Reminders and background")
            RemindersSettings(settings)

            SettingsHeader("Organise")
            SettingsRow("Contexts", "Rename, merge and delete", chevron = true) { open(ContextsSettingsRoute) }
            SettingsRow("Statuses", "Add, rename, reorder and delete", chevron = true) { open(StatusesSettingsRoute) }

            SettingsHeader("Calendar events")
            EventsSettings(graph)

            SettingsHeader("Data")
            Data(scroll)

            SettingsHeader("About")
            SettingsRow("Open-source licences", "The code BackLog is built with", chevron = true) { open(LicencesRoute) }
        }
    }

    when (choosing) {
        Choosing.DATE_ORDER -> ChoiceDialog(
            title = "Read 5/12 as",
            options = DateOrder.entries,
            selected = dateOrder,
            label = { it.label },
            onPick = {
                settings.setDateOrder(it)
                choosing = null
            },
            onDismiss = { choosing = null },
        )
        Choosing.DEFAULT_LIST -> ChoiceDialog(
            title = "Default list",
            options = lists,
            selected = defaultList,
            label = { it.name },
            onPick = {
                settings.setDefaultList(it)
                choosing = null
            },
            onDismiss = { choosing = null },
        )
        null -> Unit
    }
}

@Composable
private fun Appearance(settings: AppSettings) {
    val theme by settings.theme.collectAsStateWithLifecycle()
    val wallpaperColors by settings.wallpaperColors.collectAsStateWithLifecycle()
    val blackBackground by settings.blackBackground.collectAsStateWithLifecycle()
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        ThemeMode.entries.forEachIndexed { index, mode ->
            SegmentedButton(
                selected = mode == theme,
                onClick = { settings.setTheme(mode) },
                shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                label = { Text(mode.label) },
            )
        }
    }
    ListItem(
        supportingContent = { Text("Off uses BackLog’s own colours") },
        trailingContent = { Switch(wallpaperColors, onCheckedChange = null) },
        colors = rowColors(),
        modifier = Modifier.toggleable(wallpaperColors, role = Role.Switch, onValueChange = settings::setWallpaperColors),
    ) { Text("Wallpaper colours") }
    // A light theme has no dark background to make black.
    val canBeBlack = theme != ThemeMode.LIGHT
    ListItem(
        supportingContent = { Text("Pure black in dark mode, for OLED screens") },
        trailingContent = { Switch(blackBackground, onCheckedChange = null, enabled = canBeBlack) },
        colors = rowColors(),
        modifier = Modifier.toggleable(blackBackground, enabled = canBeBlack, role = Role.Switch, onValueChange = settings::setBlackBackground),
    ) { Text("Black background") }
}

/** Export and import (D20). */
@Composable
private fun Data(scroll: ScrollState) {
    val files = LocalContext.current.applicationContext.contentResolver
    val backup = graphViewModel { BackupViewModel(it, files) }
    val outcome by backup.outcome.collectAsStateWithLifecycle()
    val working by backup.working.collectAsStateWithLifecycle()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) backup.exportTo(uri)
    }
    // Any type: file providers label .json files in different ways, and an import refuses anything else.
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) backup.importFrom(uri)
    }
    SettingsRow("Export all tasks", "Every list and task, completed and deleted ones too, in one JSON file", enabled = !working) {
        export.launch(exportFileName())
    }
    SettingsRow("Import an export", "Merges the file into your tasks. A newer edit here is never overwritten", enabled = !working) {
        import.launch(arrayOf("*/*"))
    }
    outcome?.let {
        // It's near the end of the screen, so it would appear below the fold.
        LaunchedEffect(it) {
            withFrameNanos { } // laid out, so maxValue counts it
            scroll.animateScrollTo(scroll.maxValue)
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            val color = if (it.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            SymbolIcon(if (it.ok) R.drawable.ic_check_circle else R.drawable.ic_warning, label = null, tint = color)
            Text(it.text, color = color, modifier = Modifier.padding(start = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

@Composable
internal fun SettingsHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
internal fun SettingsRow(title: String, detail: String, chevron: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    ListItem(
        supportingContent = { Text(detail) },
        trailingContent = if (chevron) {
            { SymbolIcon(R.drawable.ic_chevron_right, label = null) }
        } else {
            null
        },
        colors = rowColors(),
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
    ) { Text(title) }
}

@Composable
internal fun rowColors() = ListItemDefaults.colors(containerColor = Color.Transparent)

private val DateOrder.label: String
    get() = when (this) {
        DateOrder.DAY_MONTH -> "5 December (day/month)"
        DateOrder.MONTH_DAY -> "May 12 (month/day)"
    }

private val ThemeMode.label: String
    get() = when (this) {
        ThemeMode.SYSTEM -> "System"
        ThemeMode.LIGHT -> "Light"
        ThemeMode.DARK -> "Dark"
    }
