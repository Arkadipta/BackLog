package com.backlog.backup

import com.backlog.sync.Change
import com.backlog.sync.FieldRegistry
import com.backlog.sync.Hlc
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The backup file (D20), version [VERSION]:
 *
 * ```json
 * {
 *   "app": "backlog",
 *   "format": 1,
 *   "exported_at": 1763700000000,
 *   "tables": {
 *     "list": [ { "id": "…", "fields": { "name": { "value": "Inbox", "hlc": "…" }, … } } ],
 *     "task": [ { "id": "…", "fields": { "notes_md": { "value": "…", "hlc": "…", "base_hlc": "…" }, … } } ]
 *   }
 * }
 * ```
 *
 * Every row is there, tombstones included, with each field ever written.
 * Adding a synced table or field doesn't need a new version, because an import
 * skips the ones it doesn't know. A change that old readers would get wrong does.
 */
internal object BackupFormat {
    const val VERSION = 1L
    private const val APP = "backlog"
    private val json = Json { prettyPrint = true }

    fun encode(changes: List<Change>, exportedAt: Long): String {
        val byTable = changes.groupBy { it.tbl }
        val file = buildJsonObject {
            put("app", APP)
            put("format", VERSION)
            put("exported_at", exportedAt)
            put("tables", buildJsonObject {
                for (table in FieldRegistry.tables) {
                    put(table.name, buildJsonArray {
                        for ((id, fields) in byTable[table.name].orEmpty().groupBy { it.rowId }) add(row(id, fields))
                    })
                }
            })
        }
        return json.encodeToString(JsonElement.serializer(), file)
    }

    private fun row(id: String, changes: List<Change>) = buildJsonObject {
        put("id", id)
        put("fields", buildJsonObject {
            for (c in changes) {
                put(c.field, buildJsonObject {
                    put("value", Json.parseToJsonElement(c.value))
                    put("hlc", c.hlc.encode())
                    c.baseHlc?.let { put("base_hlc", it.encode()) }
                })
            }
        })
    }

    sealed interface Decoded {
        class Changes(val changes: List<Change>) : Decoded

        class Refused(val reason: ImportRefusal) : Decoded
    }

    /** Reads a whole file, or refuses it whole: half a row would be worse than none. */
    fun decode(text: String): Decoded {
        // Some editors and file providers put a byte order mark in front.
        val root = runCatching { Json.parseToJsonElement(text.removePrefix("﻿")) }.getOrNull() as? JsonObject
        if (root == null || root.string("app") != APP) return Decoded.Refused(ImportRefusal.NOT_A_BACKUP)
        val format = (root["format"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
        return when {
            format == null || format < 1 -> Decoded.Refused(ImportRefusal.DAMAGED)
            format > VERSION -> Decoded.Refused(ImportRefusal.NEWER_VERSION)
            else -> changes(root)?.let { Decoded.Changes(it) } ?: Decoded.Refused(ImportRefusal.DAMAGED)
        }
    }

    /** Null if any part has the wrong shape or a malformed stamp. */
    private fun changes(root: JsonObject): List<Change>? {
        val tables = root["tables"] as? JsonObject ?: return null
        val out = mutableListOf<Change>()
        for ((tbl, rows) in tables) {
            for (row in rows as? JsonArray ?: return null) {
                val id = (row as? JsonObject)?.string("id")?.takeIf { it.isNotBlank() } ?: return null
                val fields = row["fields"] as? JsonObject ?: return null
                for ((name, element) in fields) {
                    val field = element as? JsonObject ?: return null
                    val value = field["value"] ?: return null
                    val hlc = field.string("hlc")?.let(Hlc::decodeOrNull) ?: return null
                    val base = if ("base_hlc" in field) field.string("base_hlc")?.let(Hlc::decodeOrNull) ?: return null else null
                    out += Change(tbl, id, name, value.toString(), hlc, base)
                }
            }
        }
        return out
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
