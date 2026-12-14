package com.backlog.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * Drag to reorder in a LazyColumn (4.1: lists on Home, statuses in Settings;
 * 4.2: tasks). Only the rows whose keys were passed to `rememberReorderState`
 * move, so headers and other sections can sit in the same column.
 */

/** [keys] with [key] moved to just after [target]. */
internal fun placeAfter(keys: List<String>, key: String, target: String): List<String> =
    place(keys, key, target, offset = 1)

/** [keys] with [key] moved to just before [target]. */
internal fun placeBefore(keys: List<String>, key: String, target: String): List<String> =
    place(keys, key, target, offset = 0)

private fun place(keys: List<String>, key: String, target: String, offset: Int): List<String> {
    if (key == target) return keys
    val others = keys.filter { it != key }
    val index = others.indexOf(target)
    if (index < 0 || others.size == keys.size) return keys
    return others.toMutableList().apply { add(index + offset, key) }
}

/** These items in the order of [keys]; any that [keys] lacks keep their order at the end. */
internal fun <T> List<T>.inOrder(keys: List<String>?, key: (T) -> String): List<T> {
    if (keys == null) return this
    val place = keys.withIndex().associate { (i, k) -> k to i }
    return sortedBy { place[key(it)] ?: Int.MAX_VALUE }
}

@Stable
class ReorderState internal constructor(
    private val listState: LazyListState,
    private val scope: CoroutineScope,
    private val haptics: HapticFeedback,
    private val edgePx: Float,
    private val slopPx: Float,
) {
    internal var keys: List<String> = emptyList()
    internal var group: (String) -> Any = { }
    internal var onMove: (key: String, order: List<String>) -> Unit = { _, _ -> }

    /** The order to show, while it differs from the data's: during a drag, and until the drop has been saved. */
    var order by mutableStateOf<List<String>?>(null)
        private set

    /** The lifted row, which draws above the others. */
    var draggedKey by mutableStateOf<String?>(null)
        private set
    private var settlingKey by mutableStateOf<String?>(null)
    private val settle = Animatable(0f)

    /** Where the lifted row's top is, in the column's coordinates. */
    private var top by mutableFloatStateOf(0f)
    private var travelled = 0f
    private var scrolling: Job? = null

    internal fun isLifted(key: String) = key == draggedKey || key == settlingKey

    internal fun translationOf(key: String): Float = when (key) {
        draggedKey -> item(key)?.let { top - it.offset } ?: 0f
        settlingKey -> settle.value
        else -> 0f
    }

    internal fun dataChanged() {
        if (draggedKey == null) order = null
    }

    internal fun start(key: String) {
        val item = item(key) ?: return
        top = item.offset.toFloat()
        travelled = 0f
        settlingKey = null
        order = keys
        draggedKey = key
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        scrolling = scope.launch { scrollAtEdges() }
    }

    internal fun dragBy(dy: Float) {
        if (draggedKey == null) return
        top += dy
        travelled += abs(dy)
        makeWay()
    }

    /** The finger lifted. Returns false if it never really moved, so the gesture was a plain long press. */
    internal fun drop(): Boolean {
        val key = draggedKey ?: return true
        val translation = translationOf(key)
        val moved = travelled > slopPx
        val final = order
        scrolling?.cancel()
        settlingKey = key
        draggedKey = null
        scope.launch {
            settle.snapTo(translation)
            settle.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
            if (settlingKey == key) settlingKey = null
        }
        // The order stays until the data catches up (dataChanged).
        if (final != null && final != keys) onMove(key, final) else order = null
        // The row settling into its place (5.4); a long press that never moved opens a menu instead.
        if (moved) haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
        return moved
    }

    /**
     * Moves the lifted row past any neighbour it covers by half. Placing is
     * relative to that neighbour, so running again before the next layout
     * changes nothing.
     */
    private fun makeWay() {
        val key = draggedKey ?: return
        val current = order ?: return
        val dragged = item(key) ?: return
        val peers = listState.layoutInfo.visibleItemsInfo.filter {
            it.key != key && it.key in current && group(it.key as String) == group(key)
        }
        val bottom = top + dragged.size
        val below = peers.lastOrNull { it.offset > dragged.offset && bottom > it.offset + it.size / 2f }
        val above = peers.firstOrNull { it.offset < dragged.offset && top < it.offset + it.size / 2f }
        val next = when {
            below != null -> placeAfter(current, key, below.key as String)
            above != null -> placeBefore(current, key, above.key as String)
            else -> current
        }
        if (next == current) return
        // The column keeps its first visible row in place by key. If that row
        // is moving, hold the position instead, or the column would follow it.
        val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key
        if (first == key || first == (below ?: above)?.key) {
            listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }
        order = next
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }

    /** Scrolls while the lifted row is held at the column's top or bottom edge and it has further to go. */
    private suspend fun scrollAtEdges() {
        while (true) {
            withFrameNanos { }
            val key = draggedKey ?: return
            val size = item(key)?.size ?: continue
            val peers = order.orEmpty().filter { group(it) == group(key) }
            val info = listState.layoutInfo
            val overTop = info.viewportStartOffset + info.beforeContentPadding + edgePx - top
            val overBottom = top + size - (info.viewportEndOffset - info.afterContentPadding - edgePx)
            val delta = when {
                overTop > 0 && peers.firstOrNull() != key -> -overTop
                overBottom > 0 && peers.lastOrNull() != key -> overBottom
                else -> continue
            }
            listState.scrollBy((delta / 6).coerceIn(-edgePx / 2, edgePx / 2))
            makeWay()
        }
    }

    private fun item(key: String): LazyListItemInfo? =
        listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
}

/**
 * @param keys the movable rows' keys, in the data's order.
 * @param group rows move only among rows of the same group.
 * @param onMove a row was dropped somewhere new; `order` is every key in its
 *   new order. Save it, and emit the new order, or the old one if saving fails.
 */
@Composable
fun rememberReorderState(
    listState: LazyListState,
    keys: List<String>,
    group: (String) -> Any = { },
    onMove: (key: String, order: List<String>) -> Unit,
): ReorderState {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val state = remember(listState, density) {
        with(density) { ReorderState(listState, scope, haptics, edgePx = 48.dp.toPx(), slopPx = 8.dp.toPx()) }
    }
    SideEffect {
        state.keys = keys
        state.group = group
        state.onMove = onMove
    }
    LaunchedEffect(state, keys) { state.dataChanged() }
    return state
}

/** For the row itself: it follows the finger while lifted, and slides out of the way otherwise. */
fun Modifier.reorderable(scope: LazyItemScope, state: ReorderState, key: String): Modifier =
    if (state.isLifted(key)) {
        zIndex(1f).graphicsLayer { translationY = state.translationOf(key) }
    } else {
        with(scope) { animateItem() }
    }

/**
 * Lifts the row after a long press. A long press that doesn't move calls
 * [onLongPress] instead. Put it after `clickable`, so a long press isn't also a tap.
 */
fun Modifier.dragAfterLongPress(state: ReorderState, key: String, onLongPress: () -> Unit): Modifier =
    pointerInput(state, key) {
        detectDragGesturesAfterLongPress(
            onDragStart = { state.start(key) },
            onDragEnd = { if (!state.drop()) onLongPress() },
            onDragCancel = { state.drop() },
        ) { change, amount ->
            change.consume()
            state.dragBy(amount.y)
        }
    }

/** For a drag handle: lifts the row at once. */
fun Modifier.dragHandle(state: ReorderState, key: String): Modifier =
    pointerInput(state, key) {
        detectDragGestures(
            onDragStart = { state.start(key) },
            onDragEnd = { state.drop() },
            onDragCancel = { state.drop() },
        ) { change, amount ->
            change.consume()
            state.dragBy(amount.y)
        }
    }
