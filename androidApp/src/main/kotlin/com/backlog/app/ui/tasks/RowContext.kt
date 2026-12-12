package com.backlog.app.ui.tasks

import com.backlog.LocalData
import com.backlog.model.TaskList
import com.backlog.model.TaskStatus
import com.backlog.model.TaskSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.datetime.LocalDate

/** What a task row needs beyond its task. */
data class RowContext(
    /** Follows the shared core's date, so due chips roll over at midnight with Today and Planned (D10). */
    val today: LocalDate,
    /** Every live list, by id. */
    val lists: Map<String, TaskList>,
    /** Each list's statuses, in order, by list id (D33). */
    val statuses: Map<String, List<TaskStatus>>,
) {
    fun listOf(summary: TaskSummary): TaskList? = lists[summary.task.listId]

    /** What the task's status can be. Empty when its list uses only TODO and DONE, and so shows no status UI. */
    fun statusesFor(summary: TaskSummary): List<TaskStatus> =
        statuses[summary.task.listId].orEmpty().takeIf { all -> all.any { !it.isBuiltIn } }.orEmpty()
}

fun LocalData.rowContext(): Flow<RowContext> =
    combine(dates.currentDate, lists.lists(), statuses.listStatusSets()) { today, lists, statuses ->
        RowContext(today, lists.associate { it.list.id to it.list }, statuses)
    }
