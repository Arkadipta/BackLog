package com.backlog.app.ui.tasks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.backlog.app.ui.common.LocalReducedMotion
import com.backlog.app.ui.common.Motion
import com.backlog.model.StatusCategory
import com.backlog.model.TaskStatus
import com.backlog.model.TaskSummary
import kotlinx.coroutines.delay

/** A task closed from a row: the status it took (null is DONE), and whether its row is fading out ("Remove animations"). */
@Immutable
data class Closing(val status: TaskStatus?, val leaving: Boolean = false)

/**
 * Tasks closed from a row in the last [Motion.LINGER_MILLIS] (spec, Animated
 * moments). Each row stays where it was, shown done, while its checkbox fills
 * and the strike-through sweeps; then it moves to the Completed group, or out
 * of a view of open tasks. The write isn't delayed: only what's shown is.
 */
@Stable
class ClosingTasks {
    private val tasks = mutableStateMapOf<String, Closing>()

    /** By task id. */
    val current: Map<String, Closing> get() = tasks.toMap()

    fun isLeaving(id: String): Boolean = tasks[id]?.leaving == true

    internal fun add(id: String, status: TaskStatus?) {
        tasks[id] = Closing(status)
    }

    /** Reopened, or its time is up: it shows as the data has it. */
    internal fun release(id: String) {
        tasks.remove(id)
    }

    internal fun leave(id: String) {
        tasks[id]?.let { tasks[id] = it.copy(leaving = true) }
    }

    internal val isEmpty: Boolean get() = tasks.isEmpty()

    companion object {
        /** For screens and previews that close nothing. */
        val NONE = ClosingTasks()
    }
}

/** What a screen shows while tasks are closing: [open] rows, with the closing ones still among them, and the [closed] rest. */
@Immutable
internal data class Lingered<T>(val open: List<T>, val closed: List<T>)

/**
 * The rows to show. A closing task stays in [open] where it was last shown
 * (after the row that was above it, in [previous]), drawn closed: as [closed]
 * has it once the write has landed, or made closed by [closedAs] until then.
 * It leaves [closed] meanwhile, so no row is shown twice. [id] is a row's
 * task id.
 */
internal fun <T> lingering(
    open: List<T>,
    closed: List<T>,
    previous: List<T>,
    closing: Map<String, Closing>,
    id: (T) -> String,
    closedAs: (T, Closing) -> T,
): Lingered<T> {
    if (closing.isEmpty()) return Lingered(open, closed)
    val closedById = closed.associateBy(id)
    fun shownClosed(row: T, how: Closing) = closedById[id(row)] ?: closedAs(row, how)

    val rows = open.mapTo(mutableListOf()) { row -> closing[id(row)]?.let { shownClosed(row, it) } ?: row }
    for ((closingId, how) in closing) {
        if (rows.any { id(it) == closingId }) continue
        val was = previous.indexOfFirst { id(it) == closingId }
        if (was < 0) continue
        val above = previous.subList(0, was).lastOrNull { prior -> rows.any { id(it) == id(prior) } }
        val at = if (above == null) 0 else rows.indexOfFirst { id(it) == id(above) } + 1
        rows.add(at, shownClosed(previous[was], how))
    }
    val inOpen = rows.mapTo(HashSet(), id)
    return Lingered(rows, closed.filterNot { id(it) in inOpen })
}

/** [lingering] for task rows. */
internal fun lingering(
    open: List<TaskSummary>,
    closed: List<TaskSummary>,
    previous: List<TaskSummary>,
    closing: Map<String, Closing>,
): Lingered<TaskSummary> = lingering(open, closed, previous, closing, { it.task.id }) { row, how -> row.closedAs(how.status) }

/** As the write will leave it: completed, with [status] or DONE. */
internal fun TaskSummary.closedAs(status: TaskStatus?): TaskSummary {
    if (task.isCompleted) return this
    return copy(
        task = task.copy(completedAt = CLOSING),
        status = status?.takeIf { it.category.isClosed } ?: TaskStatus(TaskStatus.DONE_ID, "DONE", StatusCategory.DONE, ""),
    )
}

/** Stands in for the completion time until the write lands; rows only ask whether there is one. */
private const val CLOSING = 1L

/**
 * [lingering] for a screen, with each closing row's time kept. With "Remove
 * animations" on, a row fades out before it moves and fades in after
 * ([ClosingTasks.isLeaving]), which [TaskRow] draws.
 *
 * @param onCleared the last open row here was closed from its row: the
 *   moment for the "all clear" (spec, Animated moments).
 */
@Composable
internal fun <T> rememberLingering(
    open: List<T>,
    closed: List<T>,
    closing: ClosingTasks,
    id: (T) -> String,
    closedAs: (T, Closing) -> T,
    onCleared: () -> Unit = {},
): Lingered<T> {
    val reduced = LocalReducedMotion.current
    val now = closing.current
    val previous = remember { ShownRows<T>() }
    val shown = lingering(open, closed, previous.rows, now, id, closedAs)
    SideEffect { previous.rows = shown.open }
    val latestOpen by rememberUpdatedState(open)
    val cleared by rememberUpdatedState(onCleared)
    for (closingId in now.keys) {
        key(closingId) {
            LaunchedEffect(Unit) {
                if (reduced) {
                    delay(Motion.LINGER_MILLIS - Motion.CROSSFADE_MILLIS)
                    closing.leave(closingId)
                    delay(Motion.CROSSFADE_MILLIS.toLong())
                } else {
                    delay(Motion.LINGER_MILLIS)
                }
                closing.release(closingId)
                if (closing.isEmpty && latestOpen.isEmpty()) cleared()
            }
        }
    }
    return shown
}

/** [rememberLingering] for task rows. */
@Composable
internal fun rememberLingering(
    open: List<TaskSummary>,
    closed: List<TaskSummary>,
    closing: ClosingTasks,
    onCleared: () -> Unit = {},
): Lingered<TaskSummary> = rememberLingering(open, closed, closing, { it.task.id }, { row, how -> row.closedAs(how.status) }, onCleared)

/** The open rows last shown, to put a closing one back where it was. Not state: nothing redraws when it changes. */
private class ShownRows<T> {
    var rows: List<T> = emptyList()
}
