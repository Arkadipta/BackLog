package com.backlog.app.ui.tasks

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.backlog.app.data.AppGraph
import com.backlog.model.StatusCategory
import com.backlog.model.TaskItem
import com.backlog.model.TaskList
import com.backlog.model.TaskStatus
import com.backlog.model.TaskSummary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/** The question or picker that's open over a task list. */
sealed interface TaskPrompt {
    /** Closing a task that has open sub-tasks: close those too? [status] null is DONE. */
    data class OpenSubtasks(val summary: TaskSummary, val status: TaskStatus?) : TaskPrompt {
        val openCount: Int get() = summary.openSubtasks
    }

    /** Tomorrow, Next week, or Pick. */
    data class Reschedule(val task: TaskItem) : TaskPrompt

    data class PickDate(val task: TaskItem) : TaskPrompt

    data class PickStatus(val summary: TaskSummary) : TaskPrompt

    data class PickList(val task: TaskItem, val lists: List<TaskList>) : TaskPrompt
}

internal val TaskSummary.openSubtasks: Int get() = progress?.let { it.total - it.done } ?: 0

/**
 * What a task row can do, for every screen that shows tasks. Completing,
 * rescheduling, moving and deleting show a snackbar with Undo (D15).
 */
class TaskActionsViewModel(private val graph: AppGraph) : ViewModel(), TaskRowActions {
    private val tasks = graph.data.tasks

    var prompt by mutableStateOf<TaskPrompt?>(null)
        private set

    override val closing = ClosingTasks()

    fun dismiss() {
        prompt = null
    }

    /** The checkbox, and a swipe to the right. */
    override fun toggle(summary: TaskSummary) {
        if (summary.task.isCompleted) {
            // Unticked while it's still in place: it stays there, open again.
            closing.release(summary.task.id)
            graph.writes.launch { tasks.uncomplete(summary.task.id) }
        } else {
            close(summary, status = null)
        }
    }

    /** A status in a closed category completes the task, as ticking it does, and one in an open category reopens it (D33). */
    override fun setStatus(summary: TaskSummary, status: TaskStatus) {
        prompt = null
        if (status.category.isClosed && !summary.task.isCompleted) {
            close(summary, status)
        } else {
            graph.writes.launch { tasks.setStatus(summary.task.id, status.id).undo }
        }
    }

    /**
     * Open sub-tasks stay open unless the user says otherwise (spec,
     * Integrity rules). It asks before writing anything, so the answer is one
     * write with one Undo, and Back changes nothing.
     */
    private fun close(summary: TaskSummary, status: TaskStatus?) {
        if (summary.openSubtasks > 0) {
            prompt = TaskPrompt.OpenSubtasks(summary, status)
        } else {
            close(summary.task, status, includeSubtasks = false)
        }
    }

    fun answer(question: TaskPrompt.OpenSubtasks, includeSubtasks: Boolean) {
        // Two quick taps are one answer.
        if (prompt != question) return
        prompt = null
        close(question.summary.task, question.status, includeSubtasks)
    }

    private fun close(task: TaskItem, status: TaskStatus?, includeSubtasks: Boolean) {
        val verb = if (status?.category == StatusCategory.CANCELLED) "Cancelled" else "Completed"
        closing.add(task.id, status)
        graph.writes.launch(done = "$verb ${quoted(task.title)}") {
            if (status == null) return@launch tasks.complete(task.id, includeSubtasks).undo
            val closed = tasks.setStatus(task.id, status.id).undo
            // The task is closed by now, so this completes only its sub-tasks.
            if (includeSubtasks) tasks.complete(task.id, includeSubtasks = true).undo.then(closed) else closed
        }
    }

    override fun askReschedule(task: TaskItem) {
        prompt = TaskPrompt.Reschedule(task)
    }

    fun askDate(task: TaskItem) {
        prompt = TaskPrompt.PickDate(task)
    }

    /** Keeps the due time. [label] is the date as the snackbar says it. */
    fun reschedule(task: TaskItem, date: LocalDate, label: String) {
        prompt = null
        graph.writes.launch(done = "${quoted(task.title)} is due $label") { tasks.setDue(task.id, date, task.dueTime) }
    }

    override fun askStatus(summary: TaskSummary) {
        prompt = TaskPrompt.PickStatus(summary)
    }

    override fun askList(task: TaskItem) {
        viewModelScope.launch {
            prompt = TaskPrompt.PickList(task, graph.data.lists.lists().first().map { it.list })
        }
    }

    fun move(task: TaskItem, list: TaskList) {
        prompt = null
        graph.writes.launch(done = "Moved ${quoted(task.title)} to ${list.name}") { tasks.move(task.id, list.id) }
    }

    /** The task and its sub-tasks. It doesn't ask, because the snackbar undoes it. */
    override fun delete(task: TaskItem) {
        graph.writes.launch(done = "Deleted ${quoted(task.title)}") { tasks.delete(task.id) }
    }
}

/** A title in a snackbar, cut short so Undo stays beside it. */
internal fun quoted(title: String): String {
    val short = if (title.length <= MAX_TITLE) title else title.take(MAX_TITLE - 1).dropLastWhile { it.isHighSurrogate() }.trimEnd() + "…"
    return "“$short”"
}

private const val MAX_TITLE = 40
