package com.backlog.repo

import com.backlog.id.uuidV7TimestampOrNull
import com.backlog.model.TaskTimes
import com.backlog.sync.Hlc

/**
 * D46's times for a list's tasks, from `sortStampsOfList`'s rows
 * (task id, kind, stamp). A stamp's wall time is the time; [Hlc.ZERO], a
 * seed's stamp, counts as none.
 */
internal object SortTimes {
    fun of(taskIds: List<String>, rows: List<Triple<String, String, String?>>): Map<String, TaskTimes> {
        val stamps = HashMap<String, HashMap<String, Long>>()
        for ((taskId, kind, hlc) in rows) {
            val wall = hlc?.let(Hlc::decodeOrNull)?.wallMillis?.takeIf { it > 0 } ?: continue
            stamps.getOrPut(taskId) { HashMap() }[kind] = wall
        }
        return taskIds.associateWith { id ->
            val s = stamps[id].orEmpty()
            // A UUIDv7 says when the task was made. A next instance's id is a
            // UUIDv5 (D21), so its series_id stamp, written once, says it
            // instead. Anything else (a copied sub-task that a repair
            // promoted) falls back to its oldest stamp.
            val created = uuidV7TimestampOrNull(id) ?: s[SERIES] ?: s[OLDEST] ?: 0L
            val modified = listOfNotNull(s[NEWEST], s[TAGS]).maxOrNull() ?: created
            TaskTimes(createdAt = created, modifiedAt = modified, statusChangedAt = s[STATUS] ?: created)
        }
    }

    // The kinds View.sq's sortStampsOfList returns.
    private const val NEWEST = "m"
    private const val OLDEST = "f"
    private const val SERIES = "s"
    private const val STATUS = "c"
    private const val TAGS = "t"
}
