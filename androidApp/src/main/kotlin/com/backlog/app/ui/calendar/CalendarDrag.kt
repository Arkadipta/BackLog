package com.backlog.app.ui.calendar

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.backlog.model.CalendarEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlin.math.abs

/**
 * A task lifted out of the agenda by a long press, on its way to a day in the
 * grid (spec: long-press drag a task onto another day). A copy of the task
 * follows the finger, the day under it glows, and letting go there
 * reschedules it. Held over the month's arrows, the grid turns the page.
 *
 * Positions are in the root's coordinates, so the row, the grid and the copy
 * can sit anywhere in the screen.
 */
@Stable
class CalendarDrag internal constructor(
    private val haptics: HapticFeedback,
    private val scope: CoroutineScope,
    private val slopPx: Float,
) {
    /** What's lifted. */
    var entry by mutableStateOf<CalendarEntry?>(null)
        private set

    /** The finger. */
    var pointer by mutableStateOf(Offset.Zero)
        private set

    /** The day under the finger, if it's over the grid. */
    var target by mutableStateOf<LocalDate?>(null)
        private set

    /** The settled page's grid and the days it shows, in rows of seven. */
    private var grid: LayoutCoordinates? = null
    private var gridDays: List<LocalDate> = emptyList()

    /** The month's ‹ and ›, and how to turn the page. */
    internal var previousArrow: LayoutCoordinates? = null
    internal var nextArrow: LayoutCoordinates? = null
    internal var turnPage: (Int) -> Unit = {}

    /** Where a drop goes: the agenda's view model. */
    internal var onDrop: (CalendarEntry, LocalDate) -> Unit = { _, _ -> }

    /** Every drag's end, with the day it was dropped on, if any. */
    internal var onEnd: (LocalDate?) -> Unit = {}

    private var travelled = 0f
    private var paging: Job? = null
    private var pagingBy = 0

    internal fun start(entry: CalendarEntry, row: LayoutCoordinates, touch: Offset) {
        this.entry = entry
        pointer = row.localToRoot(touch)
        travelled = 0f
        target = null
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    internal fun dragBy(delta: Offset) {
        if (entry == null) return
        pointer += delta
        travelled += abs(delta.x) + abs(delta.y)
        aim()
    }

    /** The day under the finger, and the arrows. */
    private fun aim() {
        val day = dayAt(pointer)
        if (day != target) {
            target = day
            if (day != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
        val by = when {
            previousArrow.holds(pointer) -> -1
            nextArrow.holds(pointer) -> 1
            else -> 0
        }
        if (by == pagingBy) return
        pagingBy = by
        paging?.cancel()
        if (by != 0) {
            paging = scope.launch {
                delay(PAGE_HOLD_MILLIS)
                while (true) {
                    turnPage(by)
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    delay(PAGE_REPEAT_MILLIS)
                }
            }
        }
    }

    /** A page settled: drags aim at its days now, even under a finger that hasn't moved. */
    internal fun showGrid(coordinates: LayoutCoordinates, days: List<LocalDate>) {
        grid = coordinates
        gridDays = days
        if (entry != null) target = dayAt(pointer)
    }

    private fun LayoutCoordinates?.holds(point: Offset): Boolean = this != null && isAttached && boundsInRoot().contains(point)

    private fun dayAt(point: Offset): LocalDate? {
        val coordinates = grid?.takeIf { it.isAttached } ?: return null
        val grid = coordinates.boundsInRoot()
        if (!grid.contains(point) || gridDays.size != CalendarMonths.DAYS) return null
        val column = ((point.x - grid.left) / grid.width * 7).toInt().coerceIn(0, 6)
        val row = ((point.y - grid.top) / grid.height * CalendarMonths.WEEKS).toInt().coerceIn(0, CalendarMonths.WEEKS - 1)
        return gridDays[row * 7 + column]
    }

    /** The finger lifted. Returns false if it never really moved, so the gesture was a plain long press. */
    internal fun drop(): Boolean {
        val entry = entry ?: return true
        val moved = travelled > slopPx
        val day = target?.takeIf { moved }
        reset()
        if (day != null && day != entry.date) {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            onDrop(entry, day)
        }
        onEnd(day)
        return moved
    }

    /** The gesture was cancelled, or the row under the finger went away (a sync removed it). */
    internal fun cancel(entryId: String? = entry?.id) {
        if (entry == null || entry?.id != entryId) return
        reset()
        onEnd(null)
    }

    private fun reset() {
        paging?.cancel()
        paging = null
        pagingBy = 0
        entry = null
        target = null
    }

    private companion object {
        const val PAGE_HOLD_MILLIS = 600L
        const val PAGE_REPEAT_MILLIS = 900L
    }
}

@Composable
fun rememberCalendarDrag(): CalendarDrag {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    return remember(haptics, scope, density) { CalendarDrag(haptics, scope, with(density) { 8.dp.toPx() }) }
}

/** Where an agenda row is, and what it shows now. Remember one per row. */
class RowAnchor {
    internal var coordinates: LayoutCoordinates? = null
    internal var entry: CalendarEntry? = null
}

/**
 * A long press that moves lifts the row's task into [drag]; one that doesn't
 * calls [menu]. Put it after `clickable`, so a long press isn't also a tap.
 */
internal fun Modifier.liftsInto(drag: CalendarDrag, anchor: RowAnchor, menu: () -> Unit): Modifier =
    onGloballyPositioned { anchor.coordinates = it }
        .pointerInput(drag, anchor) {
            try {
                detectDragGesturesAfterLongPress(
                    onDragStart = { touch ->
                        val row = anchor.coordinates
                        val entry = anchor.entry
                        if (row != null && row.isAttached && entry != null) drag.start(entry, row, touch)
                    },
                    onDragEnd = { if (!drag.drop()) menu() },
                    onDragCancel = { drag.cancel() },
                ) { change, amount ->
                    change.consume()
                    drag.dragBy(amount)
                }
            } finally {
                // The row left the screen mid-drag: no lift of the finger will reach it.
                drag.cancel(anchor.entry?.id)
            }
        }
