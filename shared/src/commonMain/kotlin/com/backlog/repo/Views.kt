package com.backlog.repo

import app.cash.sqldelight.Query
import com.backlog.db.toModel
import com.backlog.model.ContextItem
import com.backlog.model.DueGroup
import com.backlog.model.DueSection
import com.backlog.model.SubtaskProgress
import com.backlog.model.TaskField
import com.backlog.model.TaskSummary
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import com.backlog.db.sql.Task as TaskRow

/*
 * Shared plumbing for the read Flows (1.5).
 */

/** The tables the change engine notifies (`touched` in ChangeEngine). */
internal object Tables {
    const val LIST = "list"
    const val TASK = "task"
    const val CONTEXT = "context"
    const val TASK_CONTEXT = "task_context"
    const val TASK_FIELD = "task_field"
    const val STATUS = "status"
    const val LIST_STATUS = "list_status"

    /** What a task row shows: the task, its list's order, its chips and its status. */
    val ROWS = arrayOf(LIST, TASK, CONTEXT, TASK_CONTEXT, TASK_FIELD, STATUS, LIST_STATUS)
}

/** A task's contexts and fields, as a tag query returns them (View.sq). */
internal class Tags(
    val contexts: Map<String, List<ContextItem>>,
    val fields: Map<String, List<TaskField>>,
) {
    fun contextsOf(taskId: String): List<ContextItem> = contexts[taskId].orEmpty()

    fun fieldsOf(taskId: String): List<TaskField> = fields[taskId].orEmpty()

    companion object {
        val NONE = Tags(emptyMap(), emptyMap())

        /** Rows of (task_id, kind, a, b), sorted: contexts by name and fields by key, ignoring case. */
        fun of(rows: List<TagRow>): Tags {
            if (rows.isEmpty()) return NONE
            val contexts = HashMap<String, MutableList<ContextItem>>()
            val fields = HashMap<String, MutableList<TaskField>>()
            for (r in rows) {
                if (r.kind == CONTEXT_KIND) {
                    contexts.getOrPut(r.taskId) { mutableListOf() } += ContextItem(r.a, r.b)
                } else {
                    fields.getOrPut(r.taskId) { mutableListOf() } += TaskField(r.a, r.b)
                }
            }
            return Tags(
                contexts.mapValues { (_, v) -> v.sortedWith(contextOrder) },
                fields.mapValues { (_, v) -> v.sortedWith(compareBy({ it.key.lowercase() }, { it.key })) },
            )
        }

        private const val CONTEXT_KIND = "c"
    }
}

internal class TagRow(val taskId: String, val kind: String, val a: String, val b: String)

/** Contexts by name ignoring case (D31: the sidebar has no manual order), then by id. */
internal val contextOrder: Comparator<ContextItem> = compareBy({ it.name.lowercase() }, { it.id })

/**
 * Runs [read] now and again after every commit that touches one of [tables],
 * on [Store.context]. Notifications that arrive while a read runs collapse
 * into one re-read, and a read that returns what the last one did isn't
 * emitted.
 *
 * A [read] that runs several queries isn't one snapshot: a commit can land
 * between them. That commit also notifies, so the next emission is
 * consistent again.
 */
internal fun <T> Store.observe(vararg tables: String, read: () -> T): Flow<T> = callbackFlow {
    val listener = Query.Listener { trySend(Unit) }
    // Listen before the first read, so a commit during it isn't missed.
    db.driver.addListener(*tables, listener = listener)
    trySend(Unit)
    awaitClose { db.driver.removeListener(*tables, listener = listener) }
}
    .conflate()
    .map { read() }
    .distinctUntilChanged()
    .flowOn(context)

/** Rows to [TaskSummary]s, with done/total from [progress] (parent id to counts), chips from [tags] and statuses from [statuses]. */
internal fun List<TaskRow>.summaries(progress: Map<String, SubtaskProgress>, tags: Tags, statuses: StatusBook): List<TaskSummary> =
    map { TaskSummary(it.toModel(), progress[it.id], tags.contextsOf(it.id), tags.fieldsOf(it.id), statuses.effective(it)) }

internal fun progressMap(rows: List<Triple<String?, Long, Long>>): Map<String, SubtaskProgress> =
    rows.mapNotNull { (parent, total, done) ->
        parent?.let { it to SubtaskProgress(done.toInt(), total.toInt()) }
    }.toMap()

/** Which Today/Planned group a due [date] falls in, seen from [today] (D10). */
internal fun dueGroupOf(date: LocalDate, today: LocalDate, firstDayOfWeek: DayOfWeek): DueGroup {
    val tomorrow = today.plus(1, DateTimeUnit.DAY)
    return when {
        date < today -> DueGroup.OVERDUE
        date == today -> DueGroup.TODAY
        date == tomorrow -> DueGroup.TOMORROW
        date <= endOfWeek(today, firstDayOfWeek) -> DueGroup.THIS_WEEK
        else -> DueGroup.LATER
    }
}

/** The last day of the week that contains [today]. */
internal fun endOfWeek(today: LocalDate, firstDayOfWeek: DayOfWeek): LocalDate {
    val sinceStart = (today.dayOfWeek.isoDayNumber - firstDayOfWeek.isoDayNumber + 7) % 7
    return today.plus(6 - sinceStart, DateTimeUnit.DAY)
}

/**
 * Groups open dated tasks, already in display order, into non-empty
 * sections in [DueGroup] order. Tasks whose date doesn't parse are left out,
 * as undated tasks are (D10).
 */
internal fun sections(tasks: List<TaskSummary>, today: LocalDate, firstDayOfWeek: DayOfWeek): List<DueSection> {
    val byGroup = LinkedHashMap<DueGroup, MutableList<TaskSummary>>()
    for (summary in tasks) {
        val date = summary.task.dueDate ?: continue
        byGroup.getOrPut(dueGroupOf(date, today, firstDayOfWeek)) { mutableListOf() } += summary
    }
    return DueGroup.entries.mapNotNull { group -> byGroup[group]?.let { DueSection(group, it) } }
}
