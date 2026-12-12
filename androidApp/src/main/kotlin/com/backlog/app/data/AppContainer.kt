package com.backlog.app.data

import android.content.Context
import com.backlog.LocalData
import com.backlog.repo.UndoSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Whether the database is open. */
sealed interface DataState {
    data object Opening : DataState

    data class Ready(val graph: AppGraph) : DataState

    data class Failed(val message: String) : DataState
}

/**
 * Dependency injection by hand (4.1): one per process, made in
 * `BackLogApplication`. Everything the app needs hangs off one [LocalData],
 * and opening that is a suspend function that can fail and be retried, so the
 * container holds its state and the UI shows it.
 *
 * The database opens on the first [open], not when the process starts.
 */
class AppContainer(
    context: Context,
    val settings: AppSettings = AppSettings(context),
    private val openData: suspend () -> LocalData,
) {
    private val appContext = context.applicationContext

    /** Outlives every screen: for writes, which must finish once started. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<DataState>(DataState.Opening)
    val state: StateFlow<DataState> = _state.asStateFlow()

    private var opening: Job? = null

    /** Opens the database if it isn't open or opening. After a failure, tries again. Main thread. */
    fun open() {
        if (opening?.isActive == true || _state.value is DataState.Ready) return
        _state.value = DataState.Opening
        opening = scope.launch {
            _state.value = try {
                val graph = AppGraph(openData(), settings, scope)
                forwardTimeChanges(appContext, graph.data.dates)
                DataState.Ready(graph)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DataState.Failed(e.message ?: e.toString())
            }
        }
    }
}

/** What screens use once the database is open: the shared repositories, the settings, and the way to write. */
class AppGraph(val data: LocalData, val settings: AppSettings, val scope: CoroutineScope) {
    val messages = Messages()
    val writes = Writes(scope, messages)

    /** The snackbar's Undo (D15). */
    fun undo(message: Message) {
        val set = message.undo ?: return
        writes.launch {
            data.undo.undo(set)
            UndoSet.EMPTY
        }
    }
}
