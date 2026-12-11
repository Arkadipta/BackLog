package com.backlog.repo

import com.backlog.model.ContextContents
import com.backlog.model.ContextItem
import com.backlog.model.ContextSummary
import com.backlog.sync.FieldEdit
import com.backlog.sync.TagIds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.backlog.db.sql.Context as ContextRow

/**
 * Contexts (D31): the sidebar's Contexts section, a context's view, and
 * writes. Each write is one transaction and returns its inverse (D15).
 *
 * - Names are trimmed, never empty, and unique ignoring case; they keep the
 *   casing first typed.
 * - Only top-level tasks carry contexts. A task's link to a context has a
 *   fixed id ([TagIds.link]), so the same link made on two devices is one row.
 * - Deleting a task or a list leaves its links, so restoring it brings its
 *   contexts back.
 */
class ContextRepository internal constructor(private val store: Store) {
    private val views get() = store.db.queries.viewQueries

    /** Live contexts by name, ignoring case, each with its open count. */
    fun contexts(): Flow<List<ContextSummary>> = store.observe(*Tables.ROWS) {
        views.contextsWithOpenCounts().executeAsList()
            .map { ContextSummary(ContextItem(it.id, it.name), it.open_count.toInt(), it.task_count.toInt()) }
            .sortedWith(compareBy(contextOrder) { it.context })
    }

    /** Live context names, in [contexts]' order: what quick-add suggests after `@`. */
    fun names(): Flow<List<String>> = contexts().map { list -> list.map { it.context.name } }.distinctUntilChanged()

    /**
     * A context's open tasks across all lists, with progress and chips. Emits
     * null while the context doesn't exist or is deleted, which includes
     * after a merge took it away (the survivor has its tasks).
     */
    fun contents(contextId: String): Flow<ContextContents?> = store.observe(*Tables.ROWS) {
        val context = views.liveContextById(contextId).executeAsOneOrNull() ?: return@observe null
        val progress = progressMap(
            views.progressOfContext(contextId).executeAsList().map { Triple(it.parent_id, it.total, it.done) },
        )
        val tags = Tags.of(views.tagsOfContext(contextId, ::TagRow).executeAsList())
        ContextContents(ContextItem(context.id, context.name), views.openTasksOfContext(contextId).executeAsList().summaries(progress, tags, StatusBook.load(store.db.queries.statusQueries)))
    }

    /**
     * Creates a context with no tasks.
     *
     * @throws IllegalArgumentException for a blank name, or one another live
     *   context has, ignoring case. [contexts] has every name, to check first.
     */
    @Throws(Exception::class)
    suspend fun create(name: String): Created = store.write {
        val clean = cleanName(name)
        require(named(clean) == null) { "a context named '$clean' exists" }
        val id = store.newId()
        Created(id, commit(listOf(text(CONTEXT, id, "name", clean))))
    }

    /**
     * Renames a context. A new name that another live context has, ignoring
     * case, returns [ContextRenameResult.NameTaken] and writes nothing,
     * unless [merge] is set (the UI asked first, D31). Then the two become one,
     * the way D14's repair merges them: the lower id survives with the new
     * name, the other's tasks move to it, and the other is deleted. The undo
     * puts both back. A change of case only is an ordinary rename.
     *
     * @throws IllegalArgumentException for a blank name, or an unknown or
     *   deleted context.
     */
    @Throws(Exception::class)
    suspend fun rename(contextId: String, name: String, merge: Boolean): ContextRenameResult = store.write {
        liveContext(contextId)
        val clean = cleanName(name)
        val other = named(clean)?.takeIf { it.id != contextId }
            ?: return@write ContextRenameResult.Renamed(contextId, commit(listOf(text(CONTEXT, contextId, "name", clean))))
        if (!merge) return@write ContextRenameResult.NameTaken(ContextItem(other.id, other.name))
        val (survivor, merged) = if (contextId < other.id) contextId to other.id else other.id to contextId
        val edits = mutableListOf(text(CONTEXT, survivor, "name", clean), deletedAt(CONTEXT, merged, now))
        for (link in q.liveLinksOfContext(merged).executeAsList()) {
            edits += deletedAt(TASK_CONTEXT, link.id, now)
            edits += linkEdits(link.task_id, survivor)
        }
        ContextRenameResult.Renamed(survivor, commit(edits))
    }

    /** Deletes the context and its links, all with the same `deleted_at`. Its tasks stay. */
    @Throws(Exception::class)
    suspend fun delete(contextId: String): UndoSet = store.write {
        liveContext(contextId)
        val links = q.liveLinksOfContext(contextId).executeAsList()
        commit(listOf(deletedAt(CONTEXT, contextId, now)) + links.map { deletedAt(TASK_CONTEXT, it.id, now) })
    }

    /**
     * Attaches a context to a top-level task. Attaching one it has does nothing.
     *
     * @throws IllegalArgumentException for an unknown or deleted task or context.
     * @throws IllegalStateException on a sub-task.
     */
    @Throws(Exception::class)
    suspend fun attach(taskId: String, contextId: String): UndoSet = store.write {
        taggableTask(taskId)
        liveContext(contextId)
        commit(linkEdits(taskId, contextId))
    }

    /**
     * Attaches the context named [name] (ignoring case) to a top-level task,
     * creating it first if there's none: what quick-add's `@name` does.
     * Undo removes the link, and the context too if this made it.
     *
     * @throws IllegalArgumentException for a blank name, or an unknown or deleted task.
     * @throws IllegalStateException on a sub-task.
     */
    @Throws(Exception::class)
    suspend fun attachNamed(taskId: String, name: String): Attached = store.write {
        taggableTask(taskId)
        val (contextId, edits) = attachNamedEdits(taskId, cleanName(name))
        Attached(contextId, commit(edits))
    }

    /** Takes a context off a task. Detaching one it doesn't have does nothing. */
    @Throws(Exception::class)
    suspend fun detach(taskId: String, contextId: String): UndoSet = store.write {
        val link = q.linkById(TagIds.link(taskId, contextId)).executeAsOneOrNull()
        if (link == null || link.deleted_at != null) return@write UndoSet.EMPTY
        commit(listOf(deletedAt(TASK_CONTEXT, link.id, now)))
    }

    // Reads and checks, inside a write ------------------------------------------

    private fun WriteScope.liveContext(id: String): ContextRow {
        val row = requireNotNull(q.contextById(id).executeAsOneOrNull()) { "no context $id" }
        require(row.deleted_at == null) { "context $id is deleted" }
        return row
    }

    private fun WriteScope.taggableTask(id: String) {
        val task = requireNotNull(q.taskById(id).executeAsOneOrNull()) { "no task $id" }
        require(task.deleted_at == null) { "task $id is deleted" }
        check(task.parent_id == null) { "sub-tasks can't have contexts" }
    }

    private fun cleanName(name: String): String = name.trim().also { require(it.isNotEmpty()) { "a context needs a name" } }
}

/** The live context with this name ignoring case; the lowest id, should a merge be pending. */
internal fun WriteScope.named(name: String): ContextItem? {
    val key = TagIds.contextName(name)
    return q.liveContexts().executeAsList().firstOrNull { TagIds.contextName(it.name) == key }?.let { ContextItem(it.id, it.name) }
}

/**
 * Attaching the context named [name] to [taskId], creating it first if
 * there's none: `@name` in quick-add. [name] is trimmed and not blank.
 */
internal fun WriteScope.attachNamedEdits(taskId: String, name: String): Pair<String, List<FieldEdit>> {
    val existing = named(name)
    val contextId = existing?.id ?: store.newId()
    val create = if (existing == null) listOf(text(Tables.CONTEXT, contextId, "name", name)) else emptyList()
    return contextId to create + linkEdits(taskId, contextId)
}

/**
 * A live link from [taskId] to [contextId]. On a new or removed link,
 * every field is written, `deleted_at` too, so adding it beats a removal
 * another device made earlier. The commit drops what's already so.
 */
internal fun linkEdits(taskId: String, contextId: String): List<FieldEdit> {
    val id = TagIds.link(taskId, contextId)
    return listOf(
        text(Tables.TASK_CONTEXT, id, "task_id", taskId),
        text(Tables.TASK_CONTEXT, id, "context_id", contextId),
        deletedAt(Tables.TASK_CONTEXT, id, null),
    )
}

private fun text(table: String, id: String, field: String, value: String) = FieldEdit.text(table, id, field, value)

private fun deletedAt(table: String, id: String, at: Long?) = FieldEdit.integer(table, id, "deleted_at", at)

private const val CONTEXT = Tables.CONTEXT
private const val TASK_CONTEXT = Tables.TASK_CONTEXT
