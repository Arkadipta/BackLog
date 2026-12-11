package com.backlog.repo

import com.backlog.db.parseLocalDateOrNull
import com.backlog.id.NS_BACKLOG
import com.backlog.id.uuidV5
import com.backlog.model.RepeatFrom
import com.backlog.recur.Recurrence
import com.backlog.recur.RepeatRule
import com.backlog.sync.FieldEdit
import com.backlog.sync.FieldRegistry
import com.backlog.sync.TagIds
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import com.backlog.db.sql.Task as TaskRow

/** D21's fixed ids, so two devices completing the same instance offline create the same rows. */
internal object SeriesIds {
    fun next(completedId: String): String = uuidV5(NS_BACKLOG, "next:$completedId")

    fun subtask(nextId: String, sourceSubtaskId: String): String = uuidV5(NS_BACKLOG, "sub:$nextId:$sourceSubtaskId")
}

/** The instance that completing a recurring task leads to, and the edits that create it (none if it's already there). */
internal class NextInstance(val id: String, val edits: List<FieldEdit>)

/**
 * The next instance of [task], which is being completed now, or null when it
 * doesn't repeat, its rule doesn't parse (one synced from a newer version, say)
 * or its series has ended (D22).
 *
 * The instance gets D21's id and the same list, title, priority, notes, due
 * time, repeat rule (`COUNT` lowered by one), series, contexts and fields,
 * with unchecked copies of the live sub-tasks, and goes just after [task] in
 * the list. Its
 * due date comes from [Recurrence.next]: after the due date, or after today
 * for repeat-from-completion and for a task with no due date. The reminder
 * moves per D7: an offset follows the new due time, and an absolute reminder
 * moves by as many days as the due date did, keeping its wall time in the
 * task's zone.
 *
 * - If the instance already exists and is live (the task was completed,
 *   reopened and completed again), it's left as it is.
 * - If it's a tombstone (the completion was undone), it's written again in
 *   full and comes back unchecked.
 * - A new row writes only the fields that differ from their defaults, plus
 *   `list_id` and `parent_id` (D14), so a second device creating the same row
 *   offline can't clear an edit or a delete made in the meantime.
 */
@OptIn(ExperimentalTime::class)
internal fun WriteScope.nextInstance(task: TaskRow): NextInstance? {
    if (task.parent_id != null) return null
    val rule = task.rrule?.let(RepeatRule::parseOrNull) ?: return null
    val nextRule = rule.successor() ?: return null
    val mode = RepeatFrom.fromToken(task.repeat_from)
    val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).date
    val due = task.due_date?.let(::parseLocalDateOrNull)
    val from = if (mode == RepeatFrom.COMPLETION) today else due ?: today
    val date = Recurrence.next(rule, from, mode) ?: return null

    val id = SeriesIds.next(task.id)
    val existing = q.taskById(id).executeAsOneOrNull()
    if (existing != null && existing.deleted_at == null) return NextInstance(id, emptyList())

    val schedule = Schedule.of(task)
    schedule.moveTo(date, shiftFrom = due ?: from, current = zone)
    val siblings = q.liveTopLevel(task.list_id).executeAsList().map { Sibling(it.id, it.sort_key) }
    val keys = Ordering.after(siblings, id, task.id)
    val row = mutableListOf(
        text(id, "list_id", task.list_id),
        text(id, "parent_id", null),
        text(id, "title", task.title),
        text(id, "sort_key", keys.getValue(id)),
        integer(id, "priority", task.priority),
        text(id, "notes_md", task.notes_md),
    )
    row += schedule.edits(id)
    row += text(id, "rrule", nextRule.toRRule())
    row += text(id, "repeat_from", task.repeat_from)
    row += text(id, "series_id", task.series_id ?: task.id)
    // A next instance starts as TODO (D33); this only matters for a tombstone written again.
    row += text(id, "status_id", null)

    val edits = recreateOrCreate(row, exists = existing != null)
    for ((otherId, key) in keys) if (otherId != id) edits += text(otherId, "sort_key", key)
    for (source in q.subtasksToCopy(task.id).executeAsList()) {
        val subId = SeriesIds.subtask(id, source.id)
        val sub = listOf(
            text(subId, "list_id", task.list_id),
            text(subId, "parent_id", id),
            text(subId, "title", source.title),
            text(subId, "sort_key", source.sort_key),
            integer(subId, "priority", source.priority),
        )
        edits += recreateOrCreate(sub, exists = q.taskById(subId).executeAsOneOrNull() != null)
    }
    edits += copyTags(task.id, id)
    return NextInstance(id, edits)
}

/**
 * The completed task's contexts and fields, for its next instance [nextId]
 * (D31, D32). Their ids follow from the instance's, so two devices that
 * complete the same instance offline make the same rows (D21). A new row
 * writes only the fields that say what it is, not `deleted_at`, so a second
 * device's copy can't bring back a context or field removed from the shared
 * instance meanwhile. A row that's there already is a tombstone from an
 * undone completion; it's written in full and comes back.
 */
private fun WriteScope.copyTags(sourceId: String, nextId: String): List<FieldEdit> {
    val edits = mutableListOf<FieldEdit>()
    for (contextId in q.liveContextIdsOfTask(sourceId).executeAsList()) {
        val linkId = TagIds.link(nextId, contextId)
        edits += FieldEdit.text(TASK_CONTEXT, linkId, "task_id", nextId)
        edits += FieldEdit.text(TASK_CONTEXT, linkId, "context_id", contextId)
        if (q.linkById(linkId).executeAsOneOrNull() != null) edits += FieldEdit.integer(TASK_CONTEXT, linkId, "deleted_at", null)
    }
    for (field in q.liveFieldsOfTask(sourceId).executeAsList()) {
        val fieldId = TagIds.field(nextId, field.key)
        edits += FieldEdit.text(TASK_FIELD, fieldId, "task_id", nextId)
        edits += FieldEdit.text(TASK_FIELD, fieldId, "key", field.key)
        edits += FieldEdit.text(TASK_FIELD, fieldId, "value", field.value_)
        if (q.fieldById(fieldId).executeAsOneOrNull() != null) edits += FieldEdit.integer(TASK_FIELD, fieldId, "deleted_at", null)
    }
    return edits
}

private const val TASK_CONTEXT = "task_context"
private const val TASK_FIELD = "task_field"


/**
 * A new row's edits without the default values (keeping `list_id` and
 * `parent_id`, D14's "arrived" test), or an existing tombstone's edits plus
 * the fields that bring it back open.
 */
private fun recreateOrCreate(row: List<FieldEdit>, exists: Boolean): MutableList<FieldEdit> {
    if (!exists) {
        return row.filter { e ->
            e.field == "list_id" || e.field == "parent_id" || FieldRegistry.task.field(e.field)?.default != e.value
        }.toMutableList()
    }
    val id = row.first().rowId
    return (row + integer(id, "completed_at", null) + integer(id, "deleted_at", null)).toMutableList()
}

private fun text(id: String, field: String, value: String?) = FieldEdit.text("task", id, field, value)

private fun integer(id: String, field: String, value: Long?) = FieldEdit.integer("task", id, field, value)
