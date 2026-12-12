package com.backlog.app.ui.lists

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.backlog.app.data.AppGraph
import com.backlog.model.ListColor
import com.backlog.model.ListSummary
import com.backlog.model.TaskList
import com.backlog.model.TaskStatus
import com.backlog.repo.UndoSet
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
