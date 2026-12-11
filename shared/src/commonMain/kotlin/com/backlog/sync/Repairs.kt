package com.backlog.sync

/** What D14's repairs read about one task, live or tombstoned. */
internal data class RepairTask(
    val id: String,
    val listId: String,
    val parentId: String?,
    /** `notes_md` holds more than whitespace. */
    val hasNotes: Boolean,
    val hasRepeat: Boolean,
    val deletedAt: Long?,
    /** A live link to a live context, or a live field (D31, D32), after [TagRepairs] has run. */
    val hasTags: Boolean = false,
)

/**
 * D14: after a remote batch, put back the integrity rules that concurrent
 * edits can break once merged. Pure, so it can be tested on its own; the
 * change engine writes the edits it returns as ordinary local changes.
 *
 * Determinism is what makes two devices that repair the same state converge:
 * tasks are visited in id order, the rules run in a fixed order, and each
 * value a rule writes depends only on the state. The rules are applied to an
 * in-memory copy until nothing changes, and only the net difference from the
 * stored rows is returned, so a field is never written with the value it
 * already has (that would make devices trade new HLCs forever).
 *
 * The rules, in order, for live tasks only:
 * 1. A cycle of live tasks (A under B under A) is broken: its member with the
 *    lowest id moves to the top level.
 * 2. A sub-task with notes, a repeat rule, a context or a field moves to the
 *    top level, so nothing gets hidden (D31, D32). It runs before rule 3, so such a task survives its parent's
 *    deletion instead of being deleted with it.
 * 3. A sub-task whose parent is tombstoned is tombstoned too, with the
 *    parent's `deleted_at`.
 * 4. A sub-task whose parent is itself a sub-task moves under its grandparent.
 * 5. A task in a tombstoned list moves to the Inbox, unless it's the sub-task
 *    of a live parent (rule 6 then moves it with the parent).
 * 6. A sub-task takes its live parent's list.
 *
 * D33's status repairs ([StatusRepairs]) run after these, on the state they
 * leave.
 *
 * A parent or list that hasn't arrived yet is left alone: it may still be in
 * transit, and the rules run again when it lands. The engine passes only
 * tasks whose `list_id` and `parent_id` have arrived, so a task that a batch
 * has delivered only part of counts as not arrived.
 */
internal object Repairs {
    private const val MAX_ROUNDS = 64

    private class Node(task: RepairTask) {
        val id = task.id
        var listId = task.listId
        var parentId = task.parentId
        val hasNotes = task.hasNotes
        val hasRepeat = task.hasRepeat
        val hasTags = task.hasTags
        var deletedAt = task.deletedAt
        val live get() = deletedAt == null
    }

    /**
     * @param listDeletedAt every list row's `deleted_at`, keyed by id.
     * @param inboxId where tasks of a deleted list go (D5's fixed id).
     */
    fun plan(tasks: List<RepairTask>, listDeletedAt: Map<String, Long?>, inboxId: String): List<FieldEdit> {
        val sorted = tasks.sortedBy { it.id }
        val nodes = sorted.map(::Node)
        val byId = nodes.associateBy { it.id }

        fun parentOf(n: Node): Node? = n.parentId?.let(byId::get)
        fun listIsDeleted(id: String): Boolean = listDeletedAt.containsKey(id) && listDeletedAt[id] != null

        // The live tasks reachable from start by parent links, if they lead back to start.
        fun cycleThrough(start: Node): List<Node>? {
            val path = mutableListOf(start)
            val seen = hashSetOf(start.id)
            var cur = parentOf(start)
            while (cur != null && cur.live) {
                if (cur === start) return path
                if (!seen.add(cur.id)) return null
                path += cur
                cur = parentOf(cur)
            }
            return null
        }

        var round = 0
        while (true) {
            check(round++ < MAX_ROUNDS) { "D14 repairs didn't settle after $MAX_ROUNDS rounds" }
            var changed = false

            for (n in nodes) {
                if (!n.live || n.parentId == null) continue
                val cycle = cycleThrough(n) ?: continue
                cycle.minBy { it.id }.parentId = null
                changed = true
            }
            for (n in nodes) {
                if (n.live && n.parentId != null && (n.hasNotes || n.hasRepeat || n.hasTags)) {
                    n.parentId = null
                    changed = true
                }
            }
            for (n in nodes) {
                val p = if (n.live) parentOf(n) else null
                if (p != null && !p.live) {
                    n.deletedAt = p.deletedAt
                    changed = true
                }
            }
            for (n in nodes) {
                val p = if (n.live) parentOf(n) else null
                if (p != null && p.live && p.parentId != null) {
                    n.parentId = p.parentId
                    changed = true
                }
            }
            for (n in nodes) {
                if (!n.live || n.listId == inboxId || !listIsDeleted(n.listId)) continue
                val p = parentOf(n)
                if (p != null && p.live) continue
                n.listId = inboxId
                changed = true
            }
            for (n in nodes) {
                val p = if (n.live) parentOf(n) else null
                if (p != null && p.live && n.listId != p.listId) {
                    n.listId = p.listId
                    changed = true
                }
            }
            if (!changed) break
        }

        val edits = mutableListOf<FieldEdit>()
        for ((before, after) in sorted.zip(nodes)) {
            if (after.listId != before.listId) edits += FieldEdit.text("task", after.id, "list_id", after.listId)
            if (after.parentId != before.parentId) edits += FieldEdit.text("task", after.id, "parent_id", after.parentId)
            if (after.deletedAt != before.deletedAt) edits += FieldEdit.integer("task", after.id, "deleted_at", after.deletedAt)
        }
        return edits
    }
}
