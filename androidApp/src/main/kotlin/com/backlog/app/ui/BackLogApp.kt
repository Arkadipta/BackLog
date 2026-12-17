package com.backlog.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.data.AppContainer
import com.backlog.app.data.AppGraph
import com.backlog.app.data.DataState
import com.backlog.app.ui.common.AskToNotify
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.LocalSnackbars
import com.backlog.app.ui.theme.BackLogTheme
import kotlinx.coroutines.flow.collectLatest

/** The whole UI: the app once the database is open, or why it isn't. */
@Composable
fun BackLogApp(container: AppContainer) {
    val wallpaperColors by container.settings.wallpaperColors.collectAsStateWithLifecycle()
    val blackBackground by container.settings.blackBackground.collectAsStateWithLifecycle()
    val state by container.state.collectAsStateWithLifecycle()
    LaunchedEffect(container) { container.open() }
    BackLogTheme(wallpaperColors, blackBackground) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when (val s = state) {
                // Opening takes a moment, so nothing is better than a flash of a spinner.
                DataState.Opening -> Unit
                is DataState.Failed -> OpenFailed(s.message, onRetry = container::open)
                is DataState.Ready -> CompositionLocalProvider(
                    LocalGraph provides s.graph,
                    LocalSnackbars provides remember { SnackbarHostState() },
                ) {
                    ShowMessages(s.graph)
                    // Calendar access can be granted or taken away in the phone's settings meanwhile (D51).
                    LifecycleResumeEffect(s.graph) {
                        s.graph.events.checkAccess()
                        onPauseOrDispose { }
                    }
                    AskToNotify(s.graph)
                    BackLogNavHost(container.toOpen)
                }
            }
        }
    }
}

/** Shows each message as a snackbar; a new one replaces the one that's up. */
@Composable
private fun ShowMessages(graph: AppGraph) {
    val host = LocalSnackbars.current
    LaunchedEffect(graph, host) {
        graph.messages.flow.collectLatest { message ->
            val result = host.showSnackbar(
                message.text,
                actionLabel = if (message.undo != null) "Undo" else null,
                duration = if (message.undo != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) graph.undo(message)
        }
    }
}

@Composable
private fun OpenFailed(message: String, onRetry: () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
    ) {
        Text("Your tasks couldn’t be opened", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Button(onClick = onRetry) { Text("Try again") }
    }
}
