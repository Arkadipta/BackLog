package com.backlog.sync

import com.backlog.db.column
import com.backlog.db.exec
import com.backlog.db.rows
import com.backlog.db.testDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FieldRegistryTest {
    private val localOnly = setOf("id", "local_id", "updated_at")

    @Test
    fun registryListsEverySyncedColumnWithItsTypeAndNullability() {
        val driver = testDriver()
        for (table in FieldRegistry.tables) {
            // table_info: cid, name, type, notnull, dflt_value, pk
            val columns = driver.rows("SELECT name, type, \"notnull\" FROM pragma_table_info('${table.name}')", 3)
                .filter { it[0] !in localOnly }
            assertEquals(columns.map { it[0] }, table.fields.map { it.name }, "columns of ${table.name}, in schema order")
            for ((name, type, notNull) in columns) {
                val spec = table.field(name!!)!!
                assertEquals(type, spec.type.name, "$spec type")
                assertEquals(notNull == "0", spec.nullable, "$spec nullability")
            }
        }
    }

    @Test
    fun defaultsMatchTheSchema() {
        // Remote apply creates a row from its id alone, so a field with no
        // change yet must read as the registry's default.
        val driver = testDriver()
        for (table in FieldRegistry.tables) {
            driver.exec("INSERT INTO ${table.name}(id) VALUES ('fresh')")
            for (spec in table.fields) {
                val stored = driver.column("SELECT ${spec.name} FROM ${table.name} WHERE id = 'fresh'").single()
                val expected = when (val d = spec.default) {
                    FieldValue.Null -> null
                    is FieldValue.Text -> d.value
                    is FieldValue.Integer -> d.value.toString()
                }
                assertEquals(expected, stored, "$spec default")
            }
        }
    }

    @Test
    fun onlyNotesMergeText() {
        val merging = FieldRegistry.tables.flatMap { it.fields }.filter { it.mergesText }
        assertEquals(listOf("task.notes_md"), merging.map { it.toString() })
    }

    @Test
    fun jsonEncodingRoundTrips() {
        val values = listOf(
            FieldValue.Null,
            FieldValue.Text(""),
            FieldValue.Text("Buy milk"),
            FieldValue.Text("quote \" backslash \\ newline \n tab \t emoji 🥛 nul \u0000"),
            FieldValue.Integer(0),
            FieldValue.Integer(-1),
            FieldValue.Integer(1_763_700_000_000),
            FieldValue.Integer(Long.MAX_VALUE),
            FieldValue.Integer(Long.MIN_VALUE),
        )
        for (v in values) assertEquals(v, FieldValue.fromJsonOrNull(v.toJson()), v.toJson())
        assertEquals("null", FieldValue.Null.toJson())
        assertEquals("\"a\\\"b\"", FieldValue.Text("a\"b").toJson())
        assertEquals("42", FieldValue.Integer(42).toJson())
    }

    @Test
    fun malformedJsonIsRejected() {
        for (json in listOf("", "nul", "{}", "[1]", "true", "1.5", "1e3", "\"unterminated", "99999999999999999999")) {
            assertNull(FieldValue.fromJsonOrNull(json), json)
        }
    }

    @Test
    fun remoteValuesDecodeLenientlyToTheFieldDefault() {
        val title = FieldRegistry.field("task", "title")!!
        val priority = FieldRegistry.field("task", "priority")!!
        val notes = FieldRegistry.field("task", "notes_md")!!
        assertEquals(FieldValue.Text("x"), title.coerce("\"x\""))
        assertEquals(FieldValue.Text(""), title.coerce("null"), "NOT NULL column gets its default")
        assertEquals(FieldValue.Text(""), title.coerce("7"), "wrong type")
        assertEquals(FieldValue.Integer(0), priority.coerce("\"high\""))
        assertEquals(FieldValue.Integer(2), priority.coerce("2"))
        assertEquals(FieldValue.Null, notes.coerce("garbage"))
        assertEquals(FieldValue.Null, notes.coerce("null"))
    }
}
