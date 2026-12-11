package com.backlog.sync

import com.backlog.id.NS_BACKLOG
import com.backlog.id.uuidV5
import com.backlog.model.StatusCategory
import com.backlog.model.TaskStatus

/** D33's fixed ids: the built-in statuses, and a list's use of a status, so the same pair added on two devices is one row. */
internal object StatusIds {
    fun seed(key: String): String = uuidV5(NS_BACKLOG, "status:$key")

    fun inList(listId: String, statusId: String): String = uuidV5(NS_BACKLOG, "ls:$listId:$statusId")

    /** TODO and DONE: every list has them, so they're never in `list_status`, and they can't be deleted. */
    fun isBuiltIn(statusId: String): Boolean = statusId == TaskStatus.TODO_ID || statusId == TaskStatus.DONE_ID
}

/** The nine built-in statuses (D33), seeded on every device at [Hlc.ZERO] like the Inbox (D5). */
internal object StatusSeeds {
    class Seed(val key: String, val name: String, val category: StatusCategory) {
        val id: String = StatusIds.seed(key)
    }

    /** In their initial order. */
    val ALL: List<Seed> = listOf(
        Seed("todo", "TODO", StatusCategory.OPEN),
        Seed("planning", "PLANNING", StatusCategory.OPEN),
        Seed("ongoing", "ONGOING", StatusCategory.ACTIVE),
        Seed("almost", "ALMOST", StatusCategory.ACTIVE),
        Seed("waiting", "WAITING", StatusCategory.STALLED),
        Seed("delegated", "DELEGATED", StatusCategory.STALLED),
        Seed("blocked", "BLOCKED", StatusCategory.STALLED),
        Seed("done", "DONE", StatusCategory.DONE),
        Seed("cancelled", "CANCELLED", StatusCategory.CANCELLED),
    )

    val ONGOING_ID: String = StatusIds.seed("ongoing")
    val CANCELLED_ID: String = StatusIds.seed("cancelled")

    /** What a new list uses besides TODO and DONE (D33). */
    val NEW_LIST: List<String> = listOf(ONGOING_ID, CANCELLED_ID)
}

/** What [StatusRules] reads about one status. [arrived]: its `category` has a clock. */
internal data class StatusInfo(val id: String, val category: StatusCategory, val deletedAt: Long?, val arrived: Boolean = true)

/**
 * Whether a task's stored `status_id` stands (D33). The views and D14's
 * repairs both ask this, so a row shows the status a repair would leave.
 * A NULL status always stands: it reads as TODO or DONE.
 */
internal object StatusRules {
    enum class Verdict {
        /** Keep it. */
        STANDS,

        /** It becomes NULL: TODO if the task is open, DONE if it's closed. */
        FALLS_BACK,

        /** The status, or the task's list, hasn't arrived; a repair waits, and a view shows TODO or DONE. */
        UNKNOWN,
    }

    /**
     * @param closed the task's `completed_at` is set.
     * @param listArrived the task's list has a row.
     * @param inSet whether the task's list uses the status (a live `list_status` pair).
     */
    fun verdict(
        statusId: String?,
        closed: Boolean,
        isSubtask: Boolean,
        status: StatusInfo?,
        listArrived: Boolean,
        inSet: Boolean,
    ): Verdict {
        if (statusId == null) return Verdict.STANDS
        val builtIn = StatusIds.isBuiltIn(statusId)
        if (status == null || !status.arrived) return if (builtIn) builtInVerdict(statusId, closed) else Verdict.UNKNOWN
        if (builtIn) return builtInVerdict(statusId, closed)
        return when {
            status.deletedAt != null -> Verdict.FALLS_BACK
            // An older build wrote only one of the two fields.
            status.category.isClosed != closed -> Verdict.FALLS_BACK
            // Sub-tasks have only the checkbox.
            isSubtask -> Verdict.FALLS_BACK
            !listArrived -> Verdict.UNKNOWN
            !inSet -> Verdict.FALLS_BACK
            else -> Verdict.STANDS
        }
    }

    /** TODO and DONE can't be deleted, and every list has them; only their category can disagree. */
    private fun builtInVerdict(statusId: String, closed: Boolean): Verdict =
        if ((statusId == TaskStatus.DONE_ID) == closed) Verdict.STANDS else Verdict.FALLS_BACK
}

/** A live task with a stored status, as it stands after D14's task repairs. */
internal data class StatusTask(
    val id: String,
    val listId: String,
    val isSubtask: Boolean,
    val statusId: String,
    val closed: Boolean,
)

/**
 * D33's repairs, run after D14's task repairs on the state they leave. Pure
 * and deterministic, like [Repairs]: a task whose status no longer stands
 * gets `status_id` = NULL, so it reads as TODO if open and DONE if closed.
 * Only `status_id` is written, never `completed_at`, which a repair must not
 * stamp over a real completion or reopening.
 *
 * It covers the three D33 repairs: a category that disagrees with
 * `completed_at`; a status that's deleted or not in the task's list's set;
 * and a sub-task with a status other than TODO or DONE.
 */
internal object StatusRepairs {
    /**
     * @param statuses every status row by id.
     * @param listIds every list row's id: a list that has arrived.
     * @param sets live (list id, status id) pairs from `list_status`.
     */
    fun plan(
        tasks: List<StatusTask>,
        statuses: Map<String, StatusInfo>,
        listIds: Set<String>,
        sets: Set<Pair<String, String>>,
    ): List<FieldEdit> = tasks.sortedBy { it.id }.mapNotNull { t ->
        val verdict = StatusRules.verdict(
            t.statusId,
            t.closed,
            t.isSubtask,
            statuses[t.statusId],
            listArrived = t.listId in listIds,
            inSet = (t.listId to t.statusId) in sets,
        )
        if (verdict == StatusRules.Verdict.FALLS_BACK) FieldEdit.text("task", t.id, "status_id", null) else null
    }
}
