package com.backlog.app.ui.lists

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.backlog.app.data.AppGraph
import com.backlog.app.data.Message
import com.backlog.app.data.sweepCompleted
import com.backlog.app.ui.common.lacksFullScreenPermission
import com.backlog.model.ClearCompleted
import com.backlog.model.ListColor
import com.backlog.model.ListSummary
import com.backlog.model.TaskList
import com.backlog.model.TaskStatus
import com.backlog.repo.UndoSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the list editor edits. */
data class ListDraft(
    /** Null for a new list. */
    val existing: TaskList?,
    val name: String,
    val color: ListColor,
    /** The stored icon name ([com.backlog.app.ui.theme.ListIcon.symbol]); null is the default icon. */
    val icon: String?,
    /** Every status, in order. */
    val statuses: List<TaskStatus>,
    /** The ones the list uses besides TODO and DONE (D33), and the ones it used when the editor opened. */
    val chosen: Set<String>,
    val initiallyChosen: Set<String>,
) {
    val isValid: Boolean get() = name.isNotBlank()
}

/** A "Delete completed tasks" choice that would delete [count] completed top-level tasks now (D49). */
data class ClearCompletedRequest(val listId: String, val listName: String, val period: ClearCompleted, val count: Int)

/** Statuses coming off a list that has tasks with them, which fall back (D33). */
data class StatusRemoval(val names: List<String>, val taskCount: Int)

/** Creating, editing and deleting lists, from Home and from a list's own screen. */
class ListActionsViewModel(private val graph: AppGraph) : ViewModel() {
    private val lists = graph.data.lists
    private val statuses = graph.data.statuses

    /** The open editor, or null. */
    var draft by mutableStateOf<ListDraft?>(null)
        private set

    /** Waiting for "Remove and save". */
    var pendingRemoval by mutableStateOf<StatusRemoval?>(null)
        private set

    /** Waiting for "Delete list". */
    var pendingDeletion by mutableStateOf<ListSummary?>(null)
        private set

    /** A "Delete completed tasks" choice waiting for its confirmation (D49). */
    var pendingClearing by mutableStateOf<ClearCompletedRequest?>(null)
        private set

    /** A list was turned on for full-screen reminders, and the phone doesn't allow them (8.9). */
    var needsFullScreenPermission by mutableStateOf(false)
        private set

    /** The More menu's "Full-screen reminders", kept on this phone (D56). The menu's checkmark shows the change. */
    fun setFullScreen(listId: String, on: Boolean) {
        graph.settings.setListFullScreen(listId, on)
        needsFullScreenPermission = on && graph.lacksFullScreenPermission()
    }

    fun dismissFullScreenPermission() {
        needsFullScreenPermission = false
    }

    fun startCreating() {
        viewModelScope.launch {
            val color = nextListColor(lists.lists().first().map { it.list })
            val all = statuses.statuses().first()
            val given = TaskStatus.NEW_LIST_IDS.filter { id -> all.any { it.id == id } }.toSet()
            draft = ListDraft(
                existing = null,
                name = "",
                color = color,
                icon = null,
                statuses = all,
                chosen = given,
                initiallyChosen = given,
            )
        }
    }

    fun startEditing(list: TaskList) {
        viewModelScope.launch {
            val chosen = statuses.listStatuses(list.id).first().filterNot { it.isBuiltIn }.map { it.id }.toSet()
            draft = ListDraft(list, list.name, list.color, list.icon, statuses.statuses().first(), chosen, chosen)
        }
    }

    fun edit(change: ListDraft.() -> ListDraft) {
        draft = draft?.change()
    }

    fun toggle(status: TaskStatus) {
        if (status.isBuiltIn) return
        edit { copy(chosen = if (status.id in chosen) chosen - status.id else chosen + status.id) }
    }

    fun closeEditor() {
        draft = null
        pendingRemoval = null
    }

    /** Saves and closes, unless taking statuses off would change tasks; then it asks first. [onCreated] gets a new list's id. */
    fun save(onCreated: (String) -> Unit = {}) {
        val draft = draft?.takeIf { it.isValid } ?: return
        val removed = draft.initiallyChosen - draft.chosen
        if (draft.existing == null || removed.isEmpty()) return write(draft, onCreated)
        viewModelScope.launch {
            val count = removed.sumOf { statuses.tasksUsingInList(draft.existing.id, it) }
            if (count == 0) return@launch write(draft, onCreated)
            pendingRemoval = StatusRemoval(draft.statuses.filter { it.id in removed }.map { it.name }, count)
        }
    }

    fun confirmRemoval() {
        draft?.let { write(it) {} }
    }

    fun cancelRemoval() {
        pendingRemoval = null
    }

    private fun write(draft: ListDraft, onCreated: (String) -> Unit) {
        closeEditor()
        val list = draft.existing
        var createdId: String? = null
        val saved = graph.writes.launch {
            if (list == null) {
                val created = lists.create(draft.name, draft.color, draft.icon)
                createdId = created.id
                applyStatuses(created.id, draft).then(created.undo)
            } else {
                var undo = UndoSet.EMPTY
                if (draft.name.trim() != list.name) undo = lists.rename(list.id, draft.name).then(undo)
                if (draft.color != list.color) undo = lists.setColor(list.id, draft.color).then(undo)
                if (draft.icon != list.icon) undo = lists.setIcon(list.id, draft.icon).then(undo)
                applyStatuses(list.id, draft).then(undo)
            }
        }
        if (list == null) viewModelScope.launch { if (saved.await()) createdId?.let(onCreated) }
    }

    /** Writes what changed between the editor's opening and saving, in the statuses' own order. */
    private suspend fun applyStatuses(listId: String, draft: ListDraft): UndoSet {
        var undo = UndoSet.EMPTY
        for (status in draft.statuses) {
            val before = status.id in draft.initiallyChosen
            val after = status.id in draft.chosen
            if (after && !before) undo = statuses.addToList(listId, status.id).then(undo)
            if (before && !after) undo = statuses.removeFromList(listId, status.id).then(undo)
        }
        return undo
    }

    /** Asks first. The Inbox can't be deleted. */
    fun requestDeletion(listId: String) {
        viewModelScope.launch {
            pendingDeletion = lists.lists().first().firstOrNull { it.list.id == listId && !it.list.isInbox }
        }
    }

    fun cancelDeletion() {
        pendingDeletion = null
    }

    /**
     * The More menu's "Delete completed tasks" choice. One that would delete
     * completed tasks now (turning it on, or shortening it) asks first, with
     * their number; otherwise it's saved at once.
     */
    fun chooseClearCompleted(list: TaskList, period: ClearCompleted?) {
        if (period == list.clearCompleted) return
        viewModelScope.launch {
            if (period != null) {
                val count = try {
                    lists.completedToClear(list.id, period)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return@launch graph.messages.show(Message("That didn’t work: ${e.message ?: e}"))
                }
                if (count > 0) {
                    pendingClearing = ClearCompletedRequest(list.id, list.name, period, count)
                    return@launch
                }
            }
            setClearCompleted(list.id, period)
        }
    }

    fun cancelClearing() {
        pendingClearing = null
    }

    /** Saves the setting, and the sweep deletes the tasks the confirmation counted. */
    fun confirmClearing() {
        val request = pendingClearing ?: return
        pendingClearing = null
        setClearCompleted(request.listId, request.period)
    }

    /** No snackbar: the menu's checkmark shows the change, and an Undo couldn't bring back what the sweep deletes. */
    private fun setClearCompleted(listId: String, period: ClearCompleted?) {
        graph.writes.launch {
            lists.setClearCompleted(listId, period).also { if (period != null) graph.data.sweepCompleted() }
        }
    }

    /** Deletes the list and its tasks, with Undo in a snackbar. */
    fun confirmDeletion() {
        val list = pendingDeletion?.list ?: return
        pendingDeletion = null
        graph.writes.launch(done = "Deleted “${list.name}”") { lists.delete(list.id) }
    }
}

/** What a new list starts with: the first colour no other list uses. */
internal fun nextListColor(lists: List<TaskList>): ListColor {
    val used = lists.map { it.color }.toSet()
    return ListColor.entries.firstOrNull { it !in used } ?: ListColor.SKY
}

/** What the dialog says deleting a list does. */
internal fun listDeletionMessage(openCount: Int): String = when (openCount) {
    0 -> "Its completed tasks are deleted too."
    1 -> "Its open task and any completed ones are deleted too."
    else -> "Its $openCount open tasks and any completed ones are deleted too."
}

internal fun removalTitle(removal: StatusRemoval, listName: String): String {
    val list = listName.trim().let { if (it.isEmpty()) "this list" else "“$it”" }
    return if (removal.names.size == 1) "Take ${removal.names[0]} off $list?" else "Take ${removal.names.size} statuses off $list?"
}

internal fun removalMessage(taskCount: Int): String =
    if (taskCount == 1) {
        "One task in this list has it. It becomes TODO if it’s open, or DONE if it’s closed."
    } else {
        "$taskCount tasks in this list have them. Open ones become TODO and closed ones DONE."
    }

/** The More menu's choices, Never first (D49). */
internal val clearCompletedChoices: List<ClearCompleted?> = listOf(null) + ClearCompleted.entries

/** "a day", for sentences. */
internal val ClearCompleted.span: String
    get() = when (this) {
        ClearCompleted.DAY -> "a day"
        ClearCompleted.WEEK -> "a week"
        ClearCompleted.MONTH -> "a month"
        ClearCompleted.YEAR -> "a year"
    }

/** A choice in the menu: "Never", "After a day". */
internal fun clearCompletedLabel(period: ClearCompleted?): String = if (period == null) "Never" else "After ${period.span}"

internal fun clearingTitle(request: ClearCompletedRequest): String = "Delete completed tasks after ${request.period.span}?"

internal fun clearingMessage(request: ClearCompletedRequest): String {
    val tasks = if (request.count == 1) "1 completed task" else "${request.count} completed tasks"
    val were = if (request.count == 1) "was" else "were"
    val span = request.period.span
    return "$tasks in “${request.listName}” $were completed more than $span ago, and will be deleted now. " +
        "From then on, completed tasks are deleted $span after they’re completed."
}

internal fun clearingConfirm(request: ClearCompletedRequest): String =
    if (request.count == 1) "Delete 1 task" else "Delete ${request.count} tasks"
