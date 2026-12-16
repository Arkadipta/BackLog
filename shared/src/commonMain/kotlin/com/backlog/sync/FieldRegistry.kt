package com.backlog.sync

import com.backlog.model.ListColor
import com.backlog.model.RepeatFrom
import com.backlog.model.StatusCategory

internal enum class ColumnType { TEXT, INTEGER }

/**
 * One synced column. [default] must equal the column's SQL default
 * (`FieldRegistryTest` checks), because remote apply creates a missing row
 * from its id alone and a value that can't be read falls back to it.
 */
internal class FieldSpec(
    val table: String,
    val name: String,
    val type: ColumnType,
    val nullable: Boolean,
    val default: FieldValue,
    /** `notes_md`: concurrent edits keep both texts (D13), and its changes carry `base_hlc`. */
    val mergesText: Boolean = false,
) {
    fun accepts(value: FieldValue): Boolean = when (value) {
        FieldValue.Null -> nullable
        is FieldValue.Text -> type == ColumnType.TEXT
        is FieldValue.Integer -> type == ColumnType.INTEGER
    }

    /**
     * Decodes a remote JSON value leniently, like the row mapping in
     * `db/Rows.kt`: anything this column can't hold reads as [default]. Every
     * device decodes the same way, so they still agree on the result.
     */
    fun coerce(json: String): FieldValue =
        FieldValue.fromJsonOrNull(json)?.takeIf(::accepts) ?: default

    override fun toString(): String = "$table.$name"
}

/** A user table whose rows are keyed by a TEXT `id` and synced field by field. */
internal class TableSpec(val name: String, val fields: List<FieldSpec>) {
    private val byName = fields.associateBy { it.name }

    fun field(name: String): FieldSpec? = byName[name]

    override fun toString(): String = name
}

/**
 * Every synced column, per table. The change engine is generic over this, so
 * a new synced field costs one line here (plus its migration). Columns not
 * listed are local only: `id`, `task.local_id` and `updated_at`.
 *
 * Names are only ever taken from here, never from remote input, which is
 * what makes building SQL from them safe.
 */
internal object FieldRegistry {
    val list = table("list") {
        text("name", "")
        text("color", ListColor.SKY.token)
        textOrNull("icon")
        text("sort_key", "")
        integer("is_inbox", 0)
        integerOrNull("deleted_at")
        /** D49: a [com.backlog.model.ClearCompleted] token, or NULL for never. */
        textOrNull("clear_completed")
    }

    val task = table("task") {
        text("list_id", "")
        textOrNull("parent_id")
        text("title", "")
        textOrNull("notes_md", mergesText = true)
        integer("priority", 0)
        textOrNull("due_date")
        integerOrNull("due_time")
        textOrNull("time_zone")
        integerOrNull("reminder_at")
        integerOrNull("reminder_offset_min")
        textOrNull("rrule")
        text("repeat_from", RepeatFrom.DUE.token)
        textOrNull("series_id")
        integerOrNull("completed_at")
        text("sort_key", "")
        integerOrNull("deleted_at")
        integerOrNull("snoozed_until")
        /** D33: NULL reads as TODO or DONE, by `completed_at`. Written together with `completed_at`. */
        textOrNull("status_id")
    }

    /** D33: a status. Its category never changes after it's made. */
    val status = table("status") {
        text("name", "")
        text("category", StatusCategory.OPEN.token)
        text("sort_key", "")
        integerOrNull("deleted_at")
    }

    /** D33: a status a list uses besides TODO and DONE; its id follows from the pair ([StatusIds.inList]). */
    val listStatus = table("list_status") {
        text("list_id", "")
        text("status_id", "")
        integerOrNull("deleted_at")
    }

    /** D31. */
    val context = table("context") {
        text("name", "")
        integerOrNull("deleted_at")
    }

    /** D31: a task–context link; its id follows from the pair ([com.backlog.repo.TagIds]). */
    val taskContext = table("task_context") {
        text("task_id", "")
        text("context_id", "")
        integerOrNull("deleted_at")
    }

    /** D32: a key:value field; its id follows from the task and the lowercase key. */
    val taskField = table("task_field") {
        text("task_id", "")
        text("key", "")
        text("value", "")
        integerOrNull("deleted_at")
    }

    /**
     * In the order a full push and an export send them. Statuses and list
     * sets come before tasks, so a device that pulls a full push half way
     * through never sees a task's status before the status and its list's set,
     * and doesn't fall the task back (D33's repairs).
     */
    val tables: List<TableSpec> = listOf(list, status, listStatus, task, context, taskContext, taskField)

    private val byName = tables.associateBy { it.name }

    fun table(name: String): TableSpec? = byName[name]

    fun field(table: String, field: String): FieldSpec? = byName[table]?.field(field)

    private fun table(name: String, build: TableBuilder.() -> Unit) =
        TableSpec(name, TableBuilder(name).apply(build).fields)

    private class TableBuilder(val table: String) {
        val fields = mutableListOf<FieldSpec>()

        fun text(name: String, default: String) {
            fields += FieldSpec(table, name, ColumnType.TEXT, nullable = false, FieldValue.Text(default))
        }

        fun textOrNull(name: String, mergesText: Boolean = false) {
            fields += FieldSpec(table, name, ColumnType.TEXT, nullable = true, FieldValue.Null, mergesText)
        }

        fun integer(name: String, default: Long) {
            fields += FieldSpec(table, name, ColumnType.INTEGER, nullable = false, FieldValue.Integer(default))
        }

        fun integerOrNull(name: String) {
            fields += FieldSpec(table, name, ColumnType.INTEGER, nullable = true, FieldValue.Null)
        }
    }
}
