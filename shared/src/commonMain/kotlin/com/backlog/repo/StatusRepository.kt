package com.backlog.repo

import com.backlog.db.LocalDatabase
import com.backlog.db.MetaKeys
import com.backlog.db.sql.StatusQueries
import com.backlog.model.StatusCategory
import com.backlog.model.TaskStatus
import com.backlog.sync.ChangeEngine
import com.backlog.sync.FieldEdit
import com.backlog.sync.StatusIds
import com.backlog.sync.StatusInfo
import com.backlog.sync.StatusRules
import com.backlog.sync.StatusSeeds
import kotlinx.coroutines.flow.Flow
import com.backlog.db.sql.Status as StatusRow
import com.backlog.db.sql.Task as TaskRow

/**
 * Task statuses (D33): the global set, each list's subset, and writes. Each
 * write is one transaction and returns its inverse (D15). A task's own status
 * is set with [TaskRepository.setStatus].
 *
 * - Every list has TODO and DONE, which can be renamed and reordered but not
 *   deleted or taken off a list. A new list also gets ONGOING and CANCELLED.
 * - A status's category is chosen when it's made and never changes, so no
 *   edit here opens or closes a task.
 * - Deleting a status, or taking it off a list, falls its tasks back: an
 *   open task becomes TODO and a closed one DONE. Nothing reopens. Ask
 *   [tasksUsing] or [tasksUsingInList] first, for the confirmation.
 */
class StatusRepository internal constructor(private val store: Store) {
    private val statusQueries get() = store.db.queries.statusQueries

    /** Live statuses in order, TODO and DONE included: Settings' list. */
    fun statuses(): Flow<List<TaskStatus>> = store.observe(Tables.STATUS) {
        StatusBook.load(statusQueries).live
    }

    /**
     * The statuses [listId] uses, in the global order: TODO and DONE, plus
     * the ones added to it. Only TODO and DONE means the list hides all
     * status UI (D33). Emits an empty list while the list doesn't exist or is
     * deleted.
     */
    fun listStatuses(listId: String): Flow<List<TaskStatus>> = store.observe(Tables.LIST, Tables.STATUS, Tables.LIST_STATUS) {
        val list = store.db.queries.viewQueries.liveListById(listId).executeAsOneOrNull() ?: return@observe emptyList()
        StatusBook.load(statusQueries).setOf(list.id)
    }

    /**
     * Every live list's statuses, keyed by list id, each as [listStatuses]
     * gives it: for a key that steps a task's status in a view that shows
     * tasks from many lists, and for a list's editor.
     */
    fun listStatusSets(): Flow<Map<String, List<TaskStatus>>> = store.observe(Tables.LIST, Tables.STATUS, Tables.LIST_STATUS) {
        val book = StatusBook.load(statusQueries)
        statusQueries.liveListIds().executeAsList().associateWith { book.setOf(it) }
    }

    /**
     * Makes a status at the end of its category: just after the last live
     * status of the same category or an earlier one, in [StatusCategory]'s
     * order, or first if there's none. So a list grouped by category stays
     * grouped (2.10). Its [category] can't change afterwards. It isn't on any
     * list until it's added with [addToList].
     *
     * @throws IllegalArgumentException for a blank name.
     */
    @Throws(Exception::class)
    suspend fun create(name: String, category: StatusCategory): Created = store.write {
        val id = store.newId()
        val live = StatusBook.load(statusQueries).live
        val afterId = live.lastOrNull { it.category.ordinal <= category.ordinal }?.id
        val keys = Ordering.after(liveStatuses(), id, afterId)
        Created(
            id,
            commit(
                listOf(
                    text(STATUS, id, "name", cleanName(name)),
                    text(STATUS, id, "category", category.token),
                ) + keys.map { (row, key) -> text(STATUS, row, "sort_key", key) },
            ),
        )
    }

    /** Renames any status, TODO and DONE included. */
    @Throws(Exception::class)
    suspend fun rename(statusId: String, name: String): UndoSet = store.write {
        liveStatus(statusId)
        commit(listOf(text(STATUS, statusId, "name", cleanName(name))))
    }

    /** Moves the status to just after [afterStatusId], or first when it's null. */
    @Throws(Exception::class)
    suspend fun reorder(statusId: String, afterStatusId: String?): UndoSet = store.write {
        liveStatus(statusId)
        commit(Ordering.after(liveStatuses(), statusId, afterStatusId).map { (id, key) -> text(STATUS, id, "sort_key", key) })
    }

    /**
     * Deletes a status. Every live task with it falls back (open to TODO,
     * closed to DONE), and every list stops using it, all in this write, so
     * undo puts them back.
     *
     * @throws IllegalArgumentException for TODO and DONE, or an unknown or deleted status.
     */
    @Throws(Exception::class)
    suspend fun delete(statusId: String): UndoSet = store.write {
        require(!StatusIds.isBuiltIn(statusId)) { "TODO and DONE can't be deleted" }
        liveStatus(statusId)
        val edits = mutableListOf(deletedAt(STATUS, statusId, now))
        for (row in statusQueries.liveListStatusesOfStatus(statusId).executeAsList()) edits += deletedAt(LIST_STATUS, row, now)
        for (task in statusQueries.liveTasksWithStatus(statusId).executeAsList()) edits += fallBack(task.id)
        commit(edits)
    }

    /**
     * Lets [listId]'s tasks use a status. Adding TODO, DONE or one the list
     * has does nothing.
     */
    @Throws(Exception::class)
    suspend fun addToList(listId: String, statusId: String): UndoSet = store.write {
        liveList(listId)
        liveStatus(statusId)
        if (StatusIds.isBuiltIn(statusId)) return@write UndoSet.EMPTY
        commit(listStatusEdits(listId, statusId))
    }

    /**
     * Takes a status off [listId]. The list's live tasks with it fall back
     * (open to TODO, closed to DONE), in this write. Taking off one the list
     * doesn't have does nothing.
     *
     * @throws IllegalArgumentException for TODO and DONE.
     */
    @Throws(Exception::class)
    suspend fun removeFromList(listId: String, statusId: String): UndoSet = store.write {
        require(!StatusIds.isBuiltIn(statusId)) { "every list has TODO and DONE" }
        val row = statusQueries.listStatusById(StatusIds.inList(listId, statusId)).executeAsOneOrNull()
        if (row == null || row.deleted_at != null) return@write UndoSet.EMPTY
        val edits = mutableListOf(deletedAt(LIST_STATUS, row.id, now))
        for (task in statusQueries.liveTasksOfListWithStatus(statusId, listId).executeAsList()) edits += fallBack(task.id)
        commit(edits)
    }

    /** How many live tasks deleting [statusId] falls back, for the confirmation. */
    @Throws(Exception::class)
    suspend fun tasksUsing(statusId: String): Int = store.transact {
        statusQueries.liveTasksWithStatus(statusId).executeAsList().size
    }

    /** How many of [listId]'s live tasks taking [statusId] off it falls back, for the confirmation. */
    @Throws(Exception::class)
    suspend fun tasksUsingInList(listId: String, statusId: String): Int = store.transact {
        statusQueries.liveTasksOfListWithStatus(statusId, listId).executeAsList().size
    }

    // Reads and checks, inside a write ------------------------------------------

    private fun WriteScope.liveStatuses(): List<Sibling> =
        statusQueries.liveStatusOrder().executeAsList().map { Sibling(it.id, it.sort_key) }

    private fun WriteScope.liveList(id: String) {
        val row = requireNotNull(q.listById(id).executeAsOneOrNull()) { "no list $id" }
        require(row.deleted_at == null) { "list $id is deleted" }
    }

    private fun cleanName(name: String): String = name.trim().also { require(it.isNotEmpty()) { "a status needs a name" } }
}

/** A live status, or throws [IllegalArgumentException]. */
internal fun WriteScope.liveStatus(id: String): StatusRow {
    val row = requireNotNull(store.db.queries.statusQueries.statusById(id).executeAsOneOrNull()) { "no status $id" }
    require(row.deleted_at == null) { "status $id is deleted" }
    return row
}

/**
 * The status a task gets on falling back: NULL, which reads as TODO while
 * open and DONE once closed (D33). The commit writes `completed_at` with it.
 */
internal fun fallBack(taskId: String): FieldEdit = FieldEdit.text(Tables.TASK, taskId, "status_id", null)

/**
 * The fallback for [task] landing in [listId] (a move, or a restore to the
 * Inbox), if its status isn't one that list uses; nothing otherwise.
 */
internal fun WriteScope.fallBackOnMove(task: TaskRow, listId: String): List<FieldEdit> {
    val statusId = task.status_id ?: return emptyList()
    if (StatusIds.isBuiltIn(statusId)) return emptyList()
    val pair = store.db.queries.statusQueries.listStatusById(StatusIds.inList(listId, statusId)).executeAsOneOrNull()
    return if (pair != null && pair.deleted_at == null) emptyList() else listOf(fallBack(task.id))
}

/**
 * A live row for [statusId] on [listId]. A new or removed one writes every
 * field, `deleted_at` too, so adding it beats a removal another device made
 * earlier (as for context links, D31). The commit drops what's already so.
 */
internal fun listStatusEdits(listId: String, statusId: String): List<FieldEdit> {
    val id = StatusIds.inList(listId, statusId)
    return listOf(
        text(LIST_STATUS, id, "list_id", listId),
        text(LIST_STATUS, id, "status_id", statusId),
        deletedAt(LIST_STATUS, id, null),
    )
}

/**
 * Every status row and every list's set, read once for a view, so each
 * task's status is judged as D33's repairs judge it ([StatusRules]). A status
 * that doesn't stand shows as TODO or DONE, which is what the repair writes.
 */
internal class StatusBook private constructor(
    private val all: Map<String, Pair<TaskStatus, StatusInfo>>,
    /** Live and arrived, in (sort_key, id) order. */
    val live: List<TaskStatus>,
    private val sets: Set<Pair<String, String>>,
) {
    private val todo = all[TaskStatus.TODO_ID]?.first ?: TaskStatus(TaskStatus.TODO_ID, "TODO", StatusCategory.OPEN, "")
    private val done = all[TaskStatus.DONE_ID]?.first ?: TaskStatus(TaskStatus.DONE_ID, "DONE", StatusCategory.DONE, "")

    /** The status [listId] uses: TODO, DONE and its set's live statuses, in order. */
    fun setOf(listId: String): List<TaskStatus> = live.filter { it.isBuiltIn || (listId to it.id) in sets }

    /** What a task shows: its stored status if that stands, else TODO or DONE by `completed_at`. */
    fun effective(task: TaskRow): TaskStatus {
        val closed = task.completed_at != null
        val implied = if (closed) done else todo
        val id = task.status_id ?: return implied
        val verdict = StatusRules.verdict(
            id,
            closed,
            task.parent_id != null,
            all[id]?.second,
            // A view only shows tasks in a list it has, or a task in its own detail.
            listArrived = true,
            inSet = (task.list_id to id) in sets,
        )
        return if (verdict == StatusRules.Verdict.STANDS) all[id]?.first ?: implied else implied
    }

    companion object {
        fun load(queries: StatusQueries): StatusBook {
            val all = LinkedHashMap<String, Pair<TaskStatus, StatusInfo>>()
            for (row in queries.statusRows().executeAsList()) {
                val category = StatusCategory.fromToken(row.category)
                all[row.id] = TaskStatus(row.id, row.name, category, row.sort_key) to StatusInfo(row.id, category, row.deleted_at, row.arrived)
            }
            val live = all.values.filter { (_, info) -> info.deletedAt == null && info.arrived }.map { it.first }
            val sets = queries.liveListStatusPairs().executeAsList().mapTo(HashSet()) { it.list_id to it.status_id }
            return StatusBook(all, live, sets)
        }
    }
}

/**
 * Gives every list that a migrated database already had its ONGOING and
 * CANCELLED rows (D33), once, as ordinary logged changes, so a device that
 * bootstraps later receives them. `4.sqm` asks for it with
 * [MetaKeys.STATUS_BACKFILL]; a new database has only the Inbox, whose rows
 * are seeds.
 *
 * Only `list_id` and `status_id` are written, not `deleted_at`, so a device
 * that migrates after another has taken a status off a list doesn't put it
 * back. Rows that exist already (the Inbox's seeds) are left alone.
 */
internal object StatusBackfill {
    fun runIfPending(db: LocalDatabase, engine: ChangeEngine) {
        val meta = db.queries.localMetaQueries
        db.queries.transaction {
            if (meta.selectValue(MetaKeys.STATUS_BACKFILL).executeAsOneOrNull() == null) return@transaction
            val statusQueries = db.queries.statusQueries
            val edits = mutableListOf<FieldEdit>()
            for (listId in statusQueries.allListIds().executeAsList()) {
                for (statusId in StatusSeeds.NEW_LIST) {
                    val id = StatusIds.inList(listId, statusId)
                    if (statusQueries.listStatusById(id).executeAsOneOrNull() != null) continue
                    edits += text(LIST_STATUS, id, "list_id", listId)
                    edits += text(LIST_STATUS, id, "status_id", statusId)
                }
            }
            if (edits.isNotEmpty()) engine.write(edits)
            meta.deleteKey(MetaKeys.STATUS_BACKFILL)
        }
    }
}

private fun text(table: String, id: String, field: String, value: String) = FieldEdit.text(table, id, field, value)

private fun deletedAt(table: String, id: String, at: Long?) = FieldEdit.integer(table, id, "deleted_at", at)

private const val STATUS = Tables.STATUS
private const val LIST_STATUS = Tables.LIST_STATUS
