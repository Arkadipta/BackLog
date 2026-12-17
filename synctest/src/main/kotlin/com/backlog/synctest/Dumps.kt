package com.backlog.synctest

import com.backlog.diagnostics.DumpedRow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** A device's dump, indexed for the scenarios' checks. */
class Snapshot(val device: String, val rows: List<DumpedRow>) {
    private val byKey = rows.associateBy { it.table to it.id }

    fun task(id: String): DumpedRow = byKey["task" to id] ?: throw ScenarioFailure("$device has no task $id")

    fun list(id: String): DumpedRow = byKey["list" to id] ?: throw ScenarioFailure("$device has no list $id")

    fun tasks(): List<DumpedRow> = rows.filter { it.table == "task" }

    /** Whether the device has the row at all, live or a tombstone. */
    fun has(table: String, id: String): Boolean = (table to id) in byKey

    /** Live sub-tasks of [parentId]. */
    fun liveChildren(parentId: String) = tasks().filter { it.text("parent_id") == parentId && it.isLive }
}

/** The field's value as text: a JSON string's content, a number's digits, or null. */
fun DumpedRow.text(field: String): String? {
    val f = this[field] ?: throw ScenarioFailure("$table has no field $field")
    return when (val e = Json.parseToJsonElement(f.json)) {
        JsonNull -> null
        is JsonPrimitive -> e.content
        else -> f.json
    }
}

fun DumpedRow.long(field: String): Long? = text(field)?.toLong()

val DumpedRow.isLive: Boolean get() = long("deleted_at") == null

/** The wall-clock part of the field's HLC (D11), UTC ms. */
fun DumpedRow.stampMillis(field: String): Long = this[field]!!.hlc.substringBefore('-').toLong()

/**
 * A readable account of how [b] differs from [a]: per row, the fields whose
 * value or stamp differ, and rows only one side has. Empty when they're equal.
 */
fun diff(a: Snapshot, b: Snapshot, limit: Int = 40): String {
    val left = a.rows.associateBy { it.table to it.id }
    val right = b.rows.associateBy { it.table to it.id }
    val keys = (left.keys + right.keys).sortedWith(compareBy({ it.first }, { it.second }))
    val width = maxOf(a.device.length, b.device.length) + 1
    val out = mutableListOf<String>()
    for (key in keys) {
        val l = left[key]
        val r = right[key]
        if (l == r) continue
        // A title or name, from whichever side has one.
        val name = listOfNotNull(l, r).firstNotNullOfOrNull { row ->
            listOf("title", "name").firstNotNullOfOrNull { f -> if (row[f] != null) row.text(f)?.ifBlank { null } else null }
        }
        val label = "${key.first} ${key.second}" + (name?.let { " ($it)" } ?: "")
        when {
            l == null -> out += "  $label: only on ${b.device}"
            r == null -> out += "  $label: only on ${a.device}"
            else -> {
                out += "  $label"
                for (field in l.fields) {
                    val other = r[field.name]
                    if (field == other) continue
                    out += "      ${field.name}"
                    out += "        ${(a.device + ":").padEnd(width)} ${field.json} @ ${field.hlc}"
                    out += "        ${(b.device + ":").padEnd(width)} ${other?.json} @ ${other?.hlc}"
                }
            }
        }
    }
    if (out.isEmpty()) return ""
    val shown = out.take(limit) + if (out.size > limit) listOf("  … ${out.size - limit} more lines") else emptyList()
    return "${a.device} and ${b.device} differ:\n" + shown.joinToString("\n")
}

/**
 * The integrity rules D14 restores, checked over every live task of [s]:
 * no live task in a deleted list, at most two levels, no sub-task with notes
 * or a repeat, a sub-task in its parent's list, no live sub-task under a
 * deleted parent. Returns the violations.
 */
fun integrityProblems(s: Snapshot): List<String> {
    val tasks = s.tasks().associateBy { it.id }
    val deadLists = s.rows.filter { it.table == "list" && !it.isLive }.map { it.id }.toSet()
    val problems = mutableListOf<String>()
    for (t in tasks.values.filter { it.isLive }) {
        val listId = t.text("list_id")
        if (listId in deadLists) problems += "live task ${t.id} is in deleted list $listId"
        val parentId = t.text("parent_id") ?: continue
        val p = tasks[parentId]
        if (p == null) {
            problems += "${t.id}'s parent $parentId is missing"
            continue
        }
        if (!p.isLive) problems += "live ${t.id} is under deleted $parentId"
        if (p.text("parent_id") != null) problems += "${t.id} is three levels deep"
        if (!t.text("notes_md").isNullOrBlank() || !t.text("rrule").isNullOrEmpty()) problems += "sub-task ${t.id} has notes or a repeat"
        if (p.text("list_id") != listId) problems += "sub-task ${t.id} isn't in its parent's list"
    }
    return problems
}
