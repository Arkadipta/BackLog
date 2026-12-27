package com.backlog.app.ui.detail

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.common.inOrder
import com.backlog.app.ui.common.lacksFullScreenPermission
import com.backlog.app.ui.tasks.RowContext
import com.backlog.app.ui.tasks.quoted
import com.backlog.app.ui.tasks.rowContext
import com.backlog.model.Checklist
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.TaskDetail
import com.backlog.model.TaskField
import com.backlog.model.TaskItem
import com.backlog.model.TaskSummary
import com.backlog.recur.RepeatRule
import com.backlog.repo.ReminderSpec
import com.backlog.repo.UndoSet
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/** [detail] is null once the task is deleted. */
data class DetailState(val detail: TaskDetail?, val context: RowContext)

/** The detail screen's own pickers. The ones it shares with the task rows are [com.backlog.app.ui.tasks.TaskPrompt]s. */
sealed interface DetailPrompt {
    data object PickPriority : DetailPrompt

    data object PickDueDate : DetailPrompt

    /** The due time on [date], which the date picker has just picked or the task has. */
    data class PickDueTime(val date: LocalDate) : DetailPrompt

    data object PickReminder : DetailPrompt

    data object PickReminderDate : DetailPrompt

    data class PickReminderTime(val date: LocalDate, val initial: LocalTime) : DetailPrompt

    data object PickRepeat : DetailPrompt

    data class BuildRepeat(val draft: RepeatDraft) : DetailPrompt

    data object AddContext : DetailPrompt

    /** [field] null adds one. */
    data class EditField(val field: TaskField?) : DetailPrompt
}

/**
 * What the details screen changes and keeps, apart from what it shares with
 * the task rows ([com.backlog.app.ui.tasks.TaskRowActions]).
 * [TaskDetailViewModel] does it; previews keep it in memory and save nothing.
 */
interface TaskDetailEdits {
    var prompt: DetailPrompt?

    /** The notes as typed. */
    val notes: String

    /** The new sub-task's line. */
    val newSubtask: TextFieldState

    fun rename(id: String, title: String)
    fun setPriority(priority: Priority)
    fun setDue(date: LocalDate?, time: LocalTime?)
    fun pickReminder(choice: ReminderChoice)
    fun setRepeat(task: TaskItem, rule: RepeatRule?, from: RepeatFrom, today: LocalDate)
    fun removeContext(id: String)
    fun addSubtask()
    fun toggleSubtask(item: TaskItem)
    fun deleteSubtask(item: TaskItem)
    fun moveSubtask(id: String, order: List<String>)
    fun moveSubtask(id: String, by: Int)
    fun editNotes(text: String)
    fun saveNotes()
}

/** The detail as a row shows it, which is what the shared task actions take. */
internal val TaskDetail.summary: TaskSummary
    get() = TaskSummary(task, checklist.progress, contexts, fields, status)

/**
 * One task's every field (spec, Android app › Screens › Task detail). Each
 * change is saved as it's made. Typed notes are saved when typing pauses, and
 * on leaving the field, the screen or the app.
 */
class TaskDetailViewModel(private val graph: AppGraph, private val taskId: String) : ViewModel(), TaskDetailEdits {
    private val tasks = graph.data.tasks

    /** A sub-task order shown before the database confirms it, or put back when saving it failed (as in a list). */
    private val shownFirst = MutableSharedFlow<TaskDetail?>(extraBufferCapacity = 4)

    /** Null until everything has been read once. */
    val state: StateFlow<DetailState?> = combine(
        merge(tasks.detail(taskId), shownFirst),
        graph.data.rowContext(),
        ::DetailState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Every context's name, for suggestions. */
    val contextNames: StateFlow<List<String>> =
        graph.data.contexts.names().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    override var prompt by mutableStateOf<DetailPrompt?>(null)

    /** The new sub-task's line. Text left in it is added on leaving the screen. */
    override val newSubtask = TextFieldState()

    override var notes by mutableStateOf("")
        private set

    /** The stored notes as last read or written. [notes] differs from it while there's typing to save. */
    private var storedNotes = ""

    /** What saves since the last read replaced. A read that began before a save can still bring one of these. */
    private val replacedNotes = mutableSetOf<String>()
    private var notesPause: Job? = null

    /** False once the task is deleted, here or on another device. Saving a field then would only fail. */
    private var isLive = false

    init {
        viewModelScope.launch {
            tasks.detail(taskId).collect { detail ->
                isLive = detail != null
                if (detail != null) readNotes(detail.task.notesMd.orEmpty())
            }
        }
    }

    private fun write(done: String? = null, block: suspend () -> UndoSet) {
        if (isLive) graph.writes.launch(done, block = block)
    }

    fun dismiss() {
        prompt = null
    }

    // Single fields ---------------------------------------------------------------

    override fun rename(id: String, title: String) = write { tasks.setTitle(id, title) }

    override fun setPriority(priority: Priority) {
        dismiss()
        write { tasks.setPriority(taskId, priority) }
    }

    /** A null [date] clears the time too, and an offset reminder, which has nothing left to count from (D7). */
    override fun setDue(date: LocalDate?, time: LocalTime?) {
        dismiss()
        write { tasks.setDue(taskId, date, time) }
    }

    // Reminder --------------------------------------------------------------------

    override fun pickReminder(choice: ReminderChoice) {
        prompt = if (choice == ReminderChoice.At) DetailPrompt.PickReminderDate else null
        when (choice) {
            ReminderChoice.None -> write { tasks.setReminder(taskId, null) }
            is ReminderChoice.Before -> write { tasks.setReminder(taskId, ReminderSpec.BeforeDue(choice.minutes)) }
            ReminderChoice.At -> Unit
        }
    }

    fun reminderStart(task: TaskItem): LocalDateTime = reminderStart(task, graph.data.nowMillis(), TimeZone.currentSystemDefault())

    fun setReminder(date: LocalDate, time: LocalTime) {
        dismiss()
        val at = LocalDateTime(date, time).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()
        write { tasks.setReminder(taskId, ReminderSpec.At(at)) }
    }

    /** A task was turned on for full-screen reminders, and the phone doesn't allow them (8.9). Shows over [prompt]. */
    var needsFullScreenPermission by mutableStateOf(false)
        private set

    /** The reminder dialog's switch, for the whole series, kept on this phone (D56). The dialog stays open. */
    fun setFullScreen(task: TaskItem, on: Boolean) {
        graph.settings.setTaskFullScreen(task.seriesKey, on)
        needsFullScreenPermission = on && graph.lacksFullScreenPermission()
    }

    fun dismissFullScreenPermission() {
        needsFullScreenPermission = false
    }

    // Repeat ----------------------------------------------------------------------

    fun buildRepeat(task: TaskItem, today: LocalDate) {
        val date = task.dueDate ?: today
        val rule = task.repeatRule
        prompt = DetailPrompt.BuildRepeat(if (rule == null) RepeatDraft.new(date) else RepeatDraft.of(rule, task.repeatFrom, date))
    }

    fun editRepeat(draft: RepeatDraft) {
        if (prompt is DetailPrompt.BuildRepeat) prompt = DetailPrompt.BuildRepeat(draft)
    }

    /** A task with no due date first gets the rule's first date from [today], as quick-add gives it. */
    override fun setRepeat(task: TaskItem, rule: RepeatRule?, from: RepeatFrom, today: LocalDate) {
        dismiss()
        write {
            val dated = if (rule != null && task.dueDate == null) {
                tasks.setDue(taskId, rule.firstDateFrom(today), null)
            } else {
                UndoSet.EMPTY
            }
            tasks.setRepeat(taskId, rule?.toRRule(), from).then(dated)
        }
    }

    // Contexts and fields ------------------------------------------------------------

    /** Attaches the context of this name, making it first if there's none (D31). */
    fun addContext(name: String) {
        dismiss()
        write { graph.data.contexts.attachNamed(taskId, name).undo }
    }

    override fun removeContext(id: String) = write { graph.data.contexts.detach(taskId, id) }

    /** [replacing] is the field being edited. A blank value removes it, and a new key replaces it (D32). */
    fun setField(key: String, value: String, replacing: TaskField?) {
        dismiss()
        write {
            val removed = if (replacing != null && replacing.key != key.trim()) tasks.removeField(taskId, replacing.key) else UndoSet.EMPTY
            tasks.setField(taskId, key, value).then(removed)
        }
    }

    fun removeField(field: TaskField) {
        dismiss()
        write(done = "Removed ${quoted(field.key)}") { tasks.removeField(taskId, field.key) }
    }

    // Sub-tasks ---------------------------------------------------------------------

    override fun addSubtask() {
        val title = newSubtask.text.trim().toString()
        newSubtask.clearText()
        if (title.isNotEmpty()) write { tasks.createSubtask(taskId, title).undo }
    }

    override fun toggleSubtask(item: TaskItem) =
        write { if (item.isCompleted) tasks.uncomplete(item.id) else tasks.complete(item.id).undo }

    override fun deleteSubtask(item: TaskItem) = write(done = "Deleted ${quoted(item.title)}") { tasks.delete(item.id) }

    /** A sub-task was dropped at its place in [order]. */
    override fun moveSubtask(id: String, order: List<String>) {
        val before = state.value?.detail ?: return
        val moved = before.checklist.items.inOrder(order) { it.id }
        if (moved == before.checklist.items) return
        shownFirst.tryEmit(before.copy(checklist = Checklist(moved)))
        val after = moved.getOrNull(moved.indexOfFirst { it.id == id } - 1)?.id
        val saved = graph.writes.launch { tasks.reorder(id, after) }
        viewModelScope.launch { if (!saved.await()) shownFirst.emit(before) }
    }

    /** One place up or down: TalkBack's actions. */
    override fun moveSubtask(id: String, by: Int) {
        val order = state.value?.detail?.checklist?.items?.map { it.id } ?: return
        val index = order.indexOf(id)
        val target = index + by
        if (index < 0 || target !in order.indices) return
        moveSubtask(id, order.toMutableList().apply { add(target, removeAt(index)) })
    }

    // Notes -------------------------------------------------------------------------

    /** Notes from the database show unless there's typing they'd replace; that wins when it's saved. */
    private fun readNotes(stored: String) {
        if (stored == storedNotes) return replacedNotes.clear()
        if (stored in replacedNotes) return
        if (notes == storedNotes) notes = stored
        storedNotes = stored
    }

    override fun editNotes(text: String) {
        notes = text
        notesPause?.cancel()
        notesPause = viewModelScope.launch {
            delay(NOTES_PAUSE_MILLIS)
            saveNotes()
        }
    }

    override fun saveNotes() {
        val text = notes
        if (text == storedNotes || !isLive) return
        val before = storedNotes
        replacedNotes += before
        storedNotes = text
        val saved = graph.writes.launch { tasks.setNotes(taskId, text) }
        // Still to save, if it failed.
        viewModelScope.launch { if (!saved.await() && storedNotes == text) storedNotes = before }
    }

    /** The screen closed. Writes run in the app's scope, so they finish. */
    override fun onCleared() {
        saveNotes()
        addSubtask()
    }

    private companion object {
        const val NOTES_PAUSE_MILLIS = 700L
    }
}
