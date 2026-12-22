package com.backlog.app.capture

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.ReportDrawn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.data.AppContainer
import com.backlog.app.data.AppGraph
import com.backlog.app.data.DataState
import com.backlog.app.data.Writes
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.LocalReducedMotion
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.animatePanelEntrance
import com.backlog.app.ui.common.panelEntrance
import com.backlog.app.ui.quickadd.QuickAddDefaults
import com.backlog.app.ui.quickadd.QuickAddEditor
import com.backlog.app.ui.quickadd.QuickAddModel
import com.backlog.app.ui.theme.BackLogTheme
import kotlinx.coroutines.launch

/**
 * What [QuickAddActivity] shows: a dimmed screen with the quick-add editor in
 * a card at the bottom, over the keyboard. A tap on the dim closes it.
 *
 * @param onReady the model, once the database is open and the editor shows.
 * @param onSaved a task was saved: close.
 * @param onClose closed without saving.
 */
@Composable
internal fun QuickAddWindow(
    container: AppContainer,
    defaults: QuickAddDefaults,
    canListen: Boolean,
    onReady: (QuickAddModel) -> Unit,
    onListen: () -> Unit,
    onSaved: () -> Unit,
    onClose: () -> Unit,
) {
    val wallpaperColors by container.settings.wallpaperColors.collectAsStateWithLifecycle()
    val blackBackground by container.settings.blackBackground.collectAsStateWithLifecycle()
    val state by container.state.collectAsStateWithLifecycle()
    // The activity has asked already, as early as it can; this covers a retry's window too.
    LaunchedEffect(container) { container.open() }
    BackLogTheme(wallpaperColors, blackBackground) {
        Box(
            contentAlignment = Alignment.BottomCenter,
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose)
                .safeDrawingPadding()
                .imePadding()
                .padding(8.dp),
        ) {
            // Scale 0.96 to 1 and a fade, 120 ms (spec, Animated moments). The field is focused from the first frame.
            val shown by animatePanelEntrance()
            val reduced = LocalReducedMotion.current
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 2.dp,
                modifier = Modifier
                    .panelEntrance({ shown }, reduced)
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .heightIn(min = 120.dp)
                    // Taps on the card stay on it.
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .semantics { paneTitle = "New task" },
            ) {
                when (val s = state) {
                    // The card shows at once; the field joins it as soon as the database is open.
                    DataState.Opening -> Unit
                    is DataState.Failed -> OpenFailed(s.message, onRetry = container::open)
                    is DataState.Ready -> CompositionLocalProvider(LocalGraph provides s.graph) {
                        Editor(s.graph, defaults, canListen, onReady, onListen, onSaved, onClose)
                    }
                }
            }
        }
    }
}

@Composable
private fun Editor(
    graph: AppGraph,
    defaults: QuickAddDefaults,
    canListen: Boolean,
    onReady: (QuickAddModel) -> Unit,
    onListen: () -> Unit,
    onSaved: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val model = remember(graph, defaults) { WindowModels.model(graph, defaults, context) }
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    // The window has started once there's a field to type in (8.5 measures it).
    ReportDrawn()
    LaunchedEffect(model) {
        onReady(model)
        focus.requestFocus()
    }
    QuickAddEditor(
        model,
        focus,
        Modifier.padding(start = 24.dp, end = 16.dp, top = 20.dp, bottom = 12.dp),
        actions = {
            if (canListen) IconButton(onClick = onListen) { SymbolIcon(R.drawable.ic_mic, "Speak") }
        },
    ) {
        // Enter in an empty field just closes, as in the sheet.
        if (model.value.text.isBlank()) {
            onClose()
        } else {
            // With "saved" from the activity, for measuring (4.6's Notes).
            Log.i("QuickAdd", "submit")
            scope.launch { if (model.save()) onSaved() }
        }
    }
}

@Composable
private fun OpenFailed(message: String, onRetry: () -> Unit) {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("BackLog couldn’t open its database.", style = MaterialTheme.typography.titleMedium)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onRetry) { Text("Try again") }
    }
}

/**
 * The window's models, one per [QuickAddDefaults], kept for the process so
 * text left without saving is still there if the window opens again within a
 * minute. Each window is a new activity, so a `ViewModel` wouldn't keep it.
 * Main thread only.
 */
internal object WindowModels {
    private var graph: AppGraph? = null
    private val models = mutableMapOf<QuickAddDefaults, QuickAddModel>()

    fun model(graph: AppGraph, defaults: QuickAddDefaults, context: Context): QuickAddModel {
        if (graph !== this.graph) {
            this.graph = graph
            models.clear()
        }
        return models.getOrPut(defaults) {
            // The window closes as it saves, so a toast says where the task went. It has no Undo.
            val writes = Writes(graph.scope) { Toast.makeText(context, it.text, Toast.LENGTH_SHORT).show() }
            QuickAddModel(graph, defaults, writes = writes)
        }
    }
}
