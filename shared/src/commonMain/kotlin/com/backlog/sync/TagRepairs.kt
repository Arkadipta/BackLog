package com.backlog.sync

import com.backlog.id.NS_BACKLOG
import com.backlog.id.uuidV5
import com.backlog.id.uuidV7Timestamp

/** The fixed ids of D31's links and D32's fields, so the same link or key made on two devices is one row. */
internal object TagIds {
    fun link(taskId: String, contextId: String): String = uuidV5(NS_BACKLOG, "tc:$taskId:$contextId")

    fun field(taskId: String, key: String): String = uuidV5(NS_BACKLOG, "field:$taskId:${fieldKey(key)}")

    /** What makes two context names the same (D31). */
    fun contextName(name: String): String = name.trim().lowercase()

    /** What makes two field keys the same (D32). */
    fun fieldKey(key: String): String = key.trim().lowercase()
}

/** A context that has arrived (its `name` has a clock), live or tombstoned. */
internal data class RepairContext(val id: String, val name: String, val deletedAt: Long?)

/** A task–context link that has arrived (its `task_id` and `context_id` have clocks). */
internal data class RepairLink(val id: String, val taskId: String, val contextId: String, val deletedAt: Long?)

/**
 * D14's repairs for contexts (D31), run before the task repairs. Pure and
 * deterministic, like [Repairs]: the result depends only on the rows, so two
 * devices that repair the same state write the same values.
 *
 * 1. Live contexts whose names match ignoring case are merged: the lowest id
 *    survives and the others are tombstoned. A merged context's `deleted_at`
 *    is its own UUIDv7 time (0 for any other id), because a repair can't use
 *    the clock and still converge.
 * 2. A live link to a tombstoned context moves to the live context with the
 *    same name, if there is one, and is tombstoned with the context's
 *    `deleted_at` otherwise. Rule 1 makes the first case: the merged
 *    context's links move to the survivor. It also covers a link that an
 *    offline device made to a context that was merged away meanwhile.
 *    Moving means tombstoning the old link and making sure the new pair's
 *    link (its own fixed id) is live.
 *
 * Links to a context that hasn't arrived are left alone.
 */
internal object TagRepairs {
    class Plan(
        val edits: List<FieldEdit>,
        /** Tasks that still have a live link to a live context: D14's promotion rule reads it. */
        val linkedTasks: Set<String>,
    )

    fun plan(contexts: List<RepairContext>, links: List<RepairLink>): Plan {
        val sorted = contexts.sortedBy { it.id }
        val deletedAt = sorted.associate { it.id to it.deletedAt }.toMutableMap()
        val byId = sorted.associateBy { it.id }

        // Rule 1.
        val survivors = HashMap<String, String>()
        for (c in sorted) {
            if (c.deletedAt != null || c.name.isBlank()) continue
            val key = TagIds.contextName(c.name)
            if (key in survivors) deletedAt[c.id] = mergedAt(c.id) else survivors[key] = c.id
        }

        // Rule 2, over every link by id; the moves may add links that weren't there.
        class Link(val taskId: String, val contextId: String, val deletedAt: Long?, val isNew: Boolean)
        val before = links.associateBy { it.id }
        val after = links.sortedBy { it.id }.associateTo(LinkedHashMap()) { it.id to Link(it.taskId, it.contextId, it.deletedAt, isNew = false) }
        for (link in links.sortedBy { it.id }) {
            if (after.getValue(link.id).deletedAt != null) continue
            val context = byId[link.contextId] ?: continue
            val gone = deletedAt.getValue(context.id) ?: continue
            after[link.id] = Link(link.taskId, link.contextId, gone, isNew = false)
            val target = survivors[TagIds.contextName(context.name)] ?: continue
            val moved = TagIds.link(link.taskId, target)
            val existing = after[moved]
            after[moved] = if (existing != null) {
                Link(existing.taskId, existing.contextId, null, existing.isNew)
            } else {
                Link(link.taskId, target, null, isNew = true)
            }
        }

        val edits = mutableListOf<FieldEdit>()
        for (c in sorted) {
            val now = deletedAt.getValue(c.id)
            if (now != c.deletedAt) edits += FieldEdit.integer("context", c.id, "deleted_at", now)
        }
        for ((id, link) in after) {
            if (link.isNew) {
                edits += FieldEdit.text("task_context", id, "task_id", link.taskId)
                edits += FieldEdit.text("task_context", id, "context_id", link.contextId)
                edits += FieldEdit.integer("task_context", id, "deleted_at", null)
            } else if (link.deletedAt != before.getValue(id).deletedAt) {
                edits += FieldEdit.integer("task_context", id, "deleted_at", link.deletedAt)
            }
        }
        val linked = after.values
            .filter { it.deletedAt == null && it.contextId in byId && deletedAt[it.contextId] == null }
            .mapTo(HashSet()) { it.taskId }
        return Plan(edits, linked)
    }

    private fun mergedAt(id: String): Long = runCatching { uuidV7Timestamp(id) }.getOrDefault(0L)
}
