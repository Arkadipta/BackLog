package com.backlog.app.data

import android.content.Context
import com.backlog.LocalData
import com.backlog.app.events.DeviceEvents
import com.backlog.app.events.EventSource
import com.backlog.app.events.NoEventSource
import com.backlog.app.remind.PendingReminders
import com.backlog.app.remind.ReminderEvent
import com.backlog.app.remind.ReminderScheduler
import com.backlog.app.remind.ReminderSystem
import com.backlog.app.sync.SyncController
import com.backlog.app.sync.SyncRecord
import com.backlog.app.sync.SyncSystem
import com.backlog.app.ui.Route
import com.backlog.app.widget.ListWidgets
import com.backlog.app.widget.WidgetSystem
import com.backlog.repo.UndoSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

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
 *
 * @param reminderSystem null schedules no reminders, for tests.
 * @param syncSystem null can't sync, for tests.
 * @param widgetSystem null has no list widgets to keep current, for tests.
 * @param eventSource the phone's calendars (D51); tests pass a fake.
 */
class AppContainer(
    context: Context,
    val settings: AppSettings = AppSettings(context),
    private val reminderSystem: ReminderSystem? = null,
    pendingReminders: PendingReminders = PendingReminders(context),
    private val syncSystem: SyncSystem? = null,
    private val syncRecord: SyncRecord = SyncRecord(context),
    private val syncTiming: SyncController.Timing = SyncController.Timing(),
    private val widgetSystem: WidgetSystem? = null,
    private val eventSource: EventSource = NoEventSource,
    private val openData: suspend () -> LocalData,
) {
    private val appContext = context.applicationContext

    /** Outlives every screen: for writes, which must finish once started. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<DataState>(DataState.Opening)
    val state: StateFlow<DataState> = _state.asStateFlow()

    private val scheduler = reminderSystem?.let { ReminderScheduler(it, pendingReminders) }

    /** A reminder or a widget was tapped: the screen it opens, until the UI has shown it. */
    val toOpen = MutableStateFlow<Route?>(null)

    private var opening: Job? = null

    /** Whether the screen that asked for the database shows its data. */
    private val drawn = MutableStateFlow(false)

    /**
     * The activity's first screen shows its data, so what [open] held back for
     * it can start. Activities pass this on from their `fullyDrawnReporter`.
     */
    fun screenDrawn() {
        drawn.value = true
    }

    /**
     * Opens the database if it isn't open or opening. After a failure, tries again. Main thread.
     *
     * @param forScreen a screen is waiting for its data, so the sweep, the
     *   reminders' plan and the widgets wait for [screenDrawn], or
     *   [DRAWN_TIMEOUT]: they read the same database and slowed it down (8.5).
     *   Work with no UI doesn't wait, since its process may stop soon.
     */
    fun open(forScreen: Boolean = false) {
        if (opening?.isActive == true || _state.value is DataState.Ready) return
        _state.value = DataState.Opening
        opening = scope.launch {
            _state.value = try {
                val data = openData()
                val sync = syncSystem?.let {
                    // A pull can bring a list's setting or an old completion (5.22).
                    SyncController(data, it, syncRecord, scope, syncTiming, afterCycle = { data.sweepCompleted() })
                }
                val widgets = widgetSystem?.let { system ->
                    // The process may stop soon after a widget's tick is written.
                    ListWidgets(data, system, scope, wallpaperColors = settings.wallpaperColors) { scheduler?.replan(data.reminders) }
                }
                val events = DeviceEvents(eventSource, settings, data.dates, data::nowMillis)
                val graph = AppGraph(data, settings, scope, reminderSystem, scheduler, sync, widgets, events)
                forwardTimeChanges(appContext) {
                    data.dates.timeChanged()
                    events.timeChanged()
                }
                launch {
                    if (forScreen) withTimeoutOrNull(DRAWN_TIMEOUT) { drawn.first { it } }
                    // Now, and at each midnight: the date emits when collected, then on each new day (5.22).
                    launch { graph.data.dates.currentDate.collect { graph.data.sweepCompleted() } }
                    scheduler?.let { launch { it.follow(graph.data.reminders) } }
                    widgets?.start()
                }
                // Before anyone gets the graph, so it sees their first change.
                sync?.start()
                DataState.Ready(graph)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DataState.Failed(e.message ?: e.toString())
            }
        }
    }

    /**
     * The graph, once the database is open: for work with no UI, such as a
     * receiver's. Main thread.
     *
     * @throws IllegalStateException if the database couldn't be opened.
     */
    suspend fun graph(): AppGraph {
        open()
        return when (val state = state.first { it != DataState.Opening }) {
            is DataState.Ready -> state.graph
            is DataState.Failed -> error("the database didn't open: ${state.message}")
            DataState.Opening -> error("still opening")
        }
    }

    /** Does what `ReminderReceiver` was woken for, and returns once the alarms match. Main thread. */
    suspend fun handle(event: ReminderEvent) {
        val scheduler = scheduler ?: return
        if (event is ReminderEvent.Ring) scheduler.ring(event.reminder)
        val data = graph().data
        when (event) {
            // Once a day, though the process may not be running at midnight (5.22).
            ReminderEvent.Daily -> data.sweepCompleted()
            // Complete leaves sub-tasks open, since a notification can't ask. Neither
            // has an Undo: there may be no UI to show it. A notification can be out of
            // date; then they do nothing (1.9), and it goes.
            is ReminderEvent.Complete -> {
                data.reminders.complete(event.taskId)
                scheduler.dismiss(event.taskId)
            }
            is ReminderEvent.Snooze -> {
                data.reminders.snooze(event.taskId, event.minutes)
                scheduler.dismiss(event.taskId)
            }
            ReminderEvent.TimeChanged -> {
                data.dates.timeChanged()
                graph().events.timeChanged()
            }
            // Every one plans again below, which also brings in what has come within 14 days.
            is ReminderEvent.Ring, ReminderEvent.AlarmsLost -> Unit
        }
        scheduler.replan(data.reminders, afresh = event == ReminderEvent.AlarmsLost)
        // Complete and Snooze changed a task; a new day or zone moved Today; the daily sweep deleted some.
        graph().widgets?.refresh()
    }

    /** Does what `SyncWorker` was started for, and returns whether trying again soon may help. Main thread. */
    suspend fun syncInBackground(): Boolean {
        val graph = graph()
        // The cycle sweeps old completed tasks after it (5.22).
        val again = graph.sync?.syncInBackground() ?: return false
        // What follows the database would get to it too, but the process may
        // stop as soon as this returns.
        graph.reminders?.replan(graph.data.reminders)
        graph.widgets?.refresh()
        return again
    }

    private companion object {
        /** The longest [open] holds work back for a screen, in case it never says it's drawn. */
        val DRAWN_TIMEOUT = 2.seconds
    }
}

/** What screens use once the database is open: the shared repositories, the settings, and the way to write. */
class AppGraph(
    val data: LocalData,
    val settings: AppSettings,
    val scope: CoroutineScope,
    /** Null where reminders aren't scheduled, as in most tests. */
    val reminderSystem: ReminderSystem? = null,
    val reminders: ReminderScheduler? = null,
    /** Null where nothing can sync, as in most tests. */
    val sync: SyncController? = null,
    /** Null where there are no list widgets to keep current, as in most tests. */
    val widgets: ListWidgets? = null,
    /** The phone's calendar events (D51); none unless a source is given. */
    val events: DeviceEvents = DeviceEvents(NoEventSource, settings, data.dates, data::nowMillis),
) {
    val messages = Messages()
    val writes = Writes(scope, messages::show)

    /** Rows whose sub-tasks show, per screen (5.18). */
    val expanded = ExpandedTasks()

    /** The snackbar's Undo (D15). */
    fun undo(message: Message) {
        val set = message.undo ?: return
        writes.launch {
            data.undo.undo(set)
            UndoSet.EMPTY
        }
    }
}
