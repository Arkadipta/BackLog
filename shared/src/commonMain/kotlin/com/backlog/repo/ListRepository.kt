package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.model.ClearCompleted
import com.backlog.model.ListColor
import com.backlog.model.ListSummary
import com.backlog.model.TaskList
import com.backlog.sync.FieldEdit
import com.backlog.sync.StatusSeeds
import kotlinx.coroutines.flow.Flow
import com.backlog.db.sql.List as ListRow

/**
 * Lists: a Flow of the sidebar, and writes. Each write is one transaction and
 * returns its inverse (D15).
 */
class ListRepository internal constructor(private val store: Store) {
    /** Live lists in sidebar order, the Inbox included, each with its open count. */
    fun lists(): Flow<List<ListSummary>> = store.observe(Tables.LIST, Tables.TASK) {
        store.db.queries.viewQueries.listsWithOpenCounts().executeAsList().map {
            ListSummary(
                TaskList(
                    id = it.id,
                    name = it.name,
                    color = ListColor.fromToken(it.color),
                    icon = it.icon,
                    sortKey = it.sort_key,
                    isInbox = it.is_inbox != 0L,
                    clearCompleted = ClearCompleted.fromTokenOrNull(it.clear_completed),
                ),
                it.open_count.toInt(),
            )
        }
    }

    /** Creates a list after every other list, using ONGOING and CANCELLED besides TODO and DONE (D33). */
    @Throws(Exception::class)
    suspend fun create(name: String, color: ListColor = ListColor.SKY, icon: String? = null): Created = store.write {
        val id = store.newId()
        val key = Ordering.atEnd(liveLists(), id).getValue(id)
        val undo = commit(
            listOf(
                text(id, "name", cleanName(name)),
                text(id, "color", color.token),
                text(id, "icon", icon?.takeIf { it.isNotBlank() }),
                text(id, "sort_key", key),
                FieldEdit.integer("list", id, "is_inbox", 0),
            ) + StatusSeeds.NEW_LIST.flatMap { listStatusEdits(id, it) },
        )
        Created(id, undo)
    }

    @Throws(Exception::class)
    suspend fun rename(listId: String, name: String): UndoSet = store.write {
        liveList(listId)
        commit(listOf(text(listId, "name", cleanName(name))))
    }

    @Throws(Exception::class)
    suspend fun setColor(listId: String, color: ListColor): UndoSet = store.write {
        liveList(listId)
        commit(listOf(text(listId, "color", color.token)))
    }

    /** An SF Symbol or Material icon name; null or blank clears it. */
    @Throws(Exception::class)
    suspend fun setIcon(listId: String, icon: String?): UndoSet = store.write {
        liveList(listId)
        commit(listOf(text(listId, "icon", icon?.takeIf { it.isNotBlank() })))
    }

    /**
     * Sets when the list deletes its completed tasks (D49); null means never.
     * The tasks go at the next [TaskRepository.sweepCompleted], not here. Ask
     * [completedToClear] first, for the confirmation.
     */
    @Throws(Exception::class)
    suspend fun setClearCompleted(listId: String, period: ClearCompleted?): UndoSet = store.write {
        liveList(listId)
        commit(listOf(text(listId, "clear_completed", period?.token)))
    }

    /**
     * How many of [listId]'s completed tasks a sweep would delete now under
     * [period], for the confirmation (D49). Counts top-level tasks: their
     * sub-tasks go with them.
     */
    @Throws(Exception::class)
    suspend fun completedToClear(listId: String, period: ClearCompleted): Int = store.transact {
        val cutoff = store.clock.nowMillis() - period.periodMillis
        store.queries.completedTopLevelBefore(listId, cutoff).executeAsList().size
    }

    /** Moves the list to just after [afterListId], or to the top when it's null. */
    @Throws(Exception::class)
    suspend fun reorder(listId: String, afterListId: String?): UndoSet = store.write {
        liveList(listId)
        val keys = Ordering.after(liveLists(), listId, afterListId)
        commit(keys.map { (id, key) -> text(id, "sort_key", key) })
    }

    /**
     * Tombstones the list and every live task in it, sub-tasks included, all
     * with the same `deleted_at`. Undo restores exactly those rows.
     *
     * @throws IllegalArgumentException for the Inbox, which can't be deleted.
     */
    @Throws(Exception::class)
    suspend fun delete(listId: String): UndoSet = store.write {
        val list = liveList(listId)
        require(list.is_inbox == 0L && list.id != Seeds.INBOX_ID) { "the Inbox can't be deleted" }
        val tasks = q.liveTasksOfList(listId).executeAsList()
        commit(
            listOf(FieldEdit.integer("list", listId, "deleted_at", now)) +
                tasks.map { FieldEdit.integer("task", it, "deleted_at", now) },
        )
    }

    private fun WriteScope.liveList(id: String): ListRow {
        val row = q.listById(id).executeAsOneOrNull()
        requireNotNull(row) { "no list $id" }
        require(row.deleted_at == null) { "list $id is deleted" }
        return row
    }

    private fun WriteScope.liveLists(): List<Sibling> =
        q.liveListOrder().executeAsList().map { Sibling(it.id, it.sort_key) }

    private fun cleanName(name: String): String = name.trim().also { require(it.isNotEmpty()) { "a list needs a name" } }

    private fun text(id: String, field: String, value: String?) = FieldEdit.text("list", id, field, value)
}
