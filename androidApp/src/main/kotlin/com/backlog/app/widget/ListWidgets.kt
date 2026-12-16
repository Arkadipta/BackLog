package com.backlog.app.widget

import android.util.Log
import com.backlog.LocalData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What [ListWidgets] needs from Android. The tests use a fake. */
interface WidgetSystem {
    /** What the list widgets on the home screen show. One not set up yet isn't there. */
    suspend fun targets(): Set<WidgetTarget>

    /** Draws every list widget again, from the database. */
    suspend fun redraw()

    /** Whether a smart-lists widget is on the home screen (D50). */
    suspend fun smartListsPlaced(): Boolean = false

    /** Draws every smart-lists widget again, from the database. */
    suspend fun redrawSmartLists() = Unit

    /**
     * Wakes the app, but not the phone, just after local midnight, so a
     * widget's dates and counts roll over even when BackLog isn't running then. False
     * cancels it.
     */
    fun refreshAtMidnight(on: Boolean)

    /** Draws every widget again, list widgets or not, after the app's Wallpaper colours setting changed (D50). */
    suspend fun restyle() = redraw()

    /** Gives the widget picker the previews drawn in [wallpaperColors]'s scheme, where Android takes them. */
    suspend fun publishPreviews(wallpaperColors: Boolean) = Unit
}

/**
 * Keeps the widgets that show data (spec, Android app › Widgets; D50) showing
 * what the database has: the list widgets and the smart-lists widget's counts,
 * after an edit in the app, a sync, a reminder's button, or a new day. It also
 * draws every widget again when the Wallpaper colours setting changes (D50).
 * One per process, made when the database opens.
 *
 * It follows what each placed widget shows and redraws the list widgets when
 * any list widget's data changes, and the smart-lists widgets when the counts
 * do. A widget also follows the database itself while Glance keeps its
 * session, but that ends soon after it was last drawn, so this is what keeps a
 * widget current for as long as the process lives. Work that may be the
 * process's last calls [refresh]. Glance draws in a WorkManager job, which
 * Android runs even if the process stops first.
 */
class ListWidgets(
    private val data: LocalData,
    private val system: WidgetSystem,
    private val scope: CoroutineScope,
    /** How long a ticked task waits before it's completed, so a second tap can take it back. */
    private val tickDelay: Duration = TICK_DELAY,
    /** The app's Wallpaper colours setting, which picks the widgets' scheme (D50). */
    private val wallpaperColors: Flow<Boolean> = emptyFlow(),
    /** After a tick is written: what a background write must do before the process may stop, such as re-planning reminders. */
    private val afterWrite: suspend () -> Unit = {},
) {
    /** Ticked task ids, each with the tick it came from, so an old tick can't complete a newer one. */
    private val ticks = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val tickCount = AtomicLong()

    /** Tasks ticked in a widget and not yet written. */
    val ticked: Flow<Set<String>> = ticks.map { it.keys }.distinctUntilChanged()

    /** Null until read once. */
    private val placed = MutableStateFlow<Placed?>(null)

    private val drawing = Mutex()

    /** What the widgets were last drawn from. */
    private var drawn: Snapshot? = null

    /** What's on the home screen: the list widgets' targets, and whether a smart-lists widget is there. */
    private data class Placed(val targets: Set<WidgetTarget>, val smartLists: Boolean)

    /** Everything the placed widgets draw. [counts] is null with no smart-lists widget. */
    private data class Snapshot(val lists: List<WidgetData>, val counts: SmartCounts?)

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    fun start() {
        scope.launch { targetsChanged() }
        // One write can move several of the flows a snapshot is made of, one after another.
        scope.launch { placed.filterNotNull().flatMapLatest(::snapshots).debounce(SETTLE).collect(::draw) }
        // A widget whose session is running follows the setting itself; the rest are drawn again.
        scope.launch {
            var first = true
            wallpaperColors.distinctUntilChanged().collect { on ->
                if (!first) system.restyle()
                first = false
                try {
                    system.publishPreviews(on)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn’t set the widget picker's previews", e)
                }
            }
        }
    }

    /** A widget was set up, placed, or set to show something else. */
    suspend fun targetsChanged() {
        placed.value = placedNow()
    }

    /** Asks for every widget to be drawn again if what it shows has changed. Main thread. */
    suspend fun refresh() {
        val now = placedNow()
        placed.value = now
        draw(snapshots(now).first())
    }

    private suspend fun placedNow() = Placed(system.targets(), system.smartListsPlaced())

    /**
     * The widget's checkbox. A tick shows the task done at once, but completes
     * it only after [tickDelay], so a second tap (an unticking) takes it back
     * with nothing written and nothing to undo. Like the notification's
     * Complete, it leaves open sub-tasks open, since a widget can't ask.
     *
     * Returns once the tick shows. The wait runs in the app's scope, not the
     * caller's: Android hands a receiver one broadcast at a time, so a tap's
     * callback that waited would hold the second tap back until too late.
     * Glance's session job keeps the process alive meanwhile; if it died
     * anyway, nothing was written and the task shows open again.
     *
     * @return the wait and the write, for tests; null for an unticking.
     */
    suspend fun tick(taskId: String, checked: Boolean): Job? {
        if (!checked) {
            ticks.update { it - taskId }
            refresh()
            return null
        }
        val tick = tickCount.incrementAndGet()
        ticks.update { it + (taskId to tick) }
        refresh()
        return scope.launch {
            delay(tickDelay)
            if (ticks.value[taskId] != tick) return@launch
            try {
                data.tasks.complete(taskId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Deleted on another device since, say. The widget shows it as it is.
                Log.w(TAG, "Couldn’t complete $taskId from a widget", e)
            } finally {
                ticks.update { if (it[taskId] == tick) it - taskId else it }
            }
            refresh()
            afterWrite()
        }
    }

    private fun snapshots(placed: Placed): Flow<Snapshot> {
        val lists = if (placed.targets.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(placed.targets.map { data.widgetData(it, ticked) }) { it.toList() }
        }
        val counts = if (placed.smartLists) data.smartCounts() else flowOf(null)
        return combine(lists, counts, ::Snapshot)
    }

    private suspend fun draw(snapshot: Snapshot) = drawing.withLock {
        val before = drawn
        if (snapshot == before) return@withLock
        drawn = snapshot
        system.refreshAtMidnight(snapshot.lists.isNotEmpty() || snapshot.counts != null)
        // The first time, both: a new process can't know what was drawn before it.
        if (before == null || snapshot.lists != before.lists) system.redraw()
        if (snapshot.counts != null && (before == null || snapshot.counts != before.counts)) system.redrawSmartLists()
    }

    companion object {
        private const val TAG = "Widgets"
        val TICK_DELAY = 3.seconds

        /** How long the database must stay still before the widgets are drawn again. */
        private val SETTLE = 100.milliseconds
    }
}
