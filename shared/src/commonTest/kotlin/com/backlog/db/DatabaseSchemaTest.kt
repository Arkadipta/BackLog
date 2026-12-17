package com.backlog.db

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DatabaseSchemaTest {
    private val schema = BackLogDatabase.Schema

    @Test
    fun driverCreatesTheCurrentVersion() {
        // Derived from the migrations: version = highest N.sqm + 1.
        assertEquals(7, schema.version)
        assertEquals(schema.version, testDriver().userVersion())
    }

    @Test
    fun migratingAnEmptyDatabaseGivesTheSameSchemaAsCreating() {
        val created = emptyTestDriver().also { schema.create(it) }
        val migrated = emptyTestDriver().also { schema.migrate(it, 1, schema.version) }
        val master = "SELECT type, name, tbl_name, sql FROM sqlite_master ORDER BY type, name"
        val expected = created.rows(master, 4)
        assertTrue(expected.size > 10, "schema looks empty: $expected")
        assertEquals(expected, migrated.rows(master, 4))
    }

    @Test
    fun version2MigratesWithItsData() {
        val driver = emptyTestDriver()
        schema.migrate(driver, 1, 2)
        driver.exec("INSERT INTO task(id, title, reminder_at) VALUES ('t1', 'Call bank', 1763700000000)")
        driver.exec("INSERT INTO sync_state(transport, pushed_seq, pull_cursor) VALUES ('cloudflare', 7, '42')")
        schema.migrate(driver, 2, 3)
        assertEquals(
            listOf(listOf("Call bank", "1763700000000", null)),
            driver.rows("SELECT title, reminder_at, snoozed_until FROM task", 3),
        )
        // A new synced field: pull everything again, but push from where it was.
        assertEquals(listOf(listOf("7", null)), driver.rows("SELECT pushed_seq, pull_cursor FROM sync_state", 2))
        driver.exec("INSERT INTO task_fts(task_fts) VALUES ('integrity-check')")
    }

    @Test
    fun version3MigratesWithItsData() {
        val driver = emptyTestDriver()
        schema.migrate(driver, 1, 3)
        driver.exec("INSERT INTO task(id, title, snoozed_until) VALUES ('t1', 'Call bank', 1763700000000)")
        driver.exec("INSERT INTO sync_state(transport, pushed_seq, pull_cursor) VALUES ('cloudflare', 7, '42')")
        schema.migrate(driver, 3, 4)
        assertEquals(listOf(listOf("Call bank", "1763700000000")), driver.rows("SELECT title, snoozed_until FROM task", 2))
        // New synced tables: pull everything again, but push from where it was.
        assertEquals(listOf(listOf("7", null)), driver.rows("SELECT pushed_seq, pull_cursor FROM sync_state", 2))
        for (table in listOf("context", "task_context", "task_field")) {
            assertEquals(listOf("0"), driver.column("SELECT count(*) FROM $table"), table)
        }
        driver.exec("INSERT INTO task_fts(task_fts) VALUES ('integrity-check')")
    }

    @Test
    fun version4MigratesWithItsDataAndAsksForTheBackfill() {
        val driver = emptyTestDriver()
        schema.migrate(driver, 1, 4)
        driver.exec("INSERT INTO task(id, title, completed_at) VALUES ('t1', 'Call bank', 1763700000000)")
        driver.exec("INSERT INTO list(id, name) VALUES ('l1', 'Work')")
        driver.exec("INSERT INTO sync_state(transport, pushed_seq, pull_cursor) VALUES ('cloudflare', 7, '42')")
        schema.migrate(driver, 4, 5)
        // Existing tasks need no writes: NULL reads as TODO or DONE by completed_at (D33).
        assertEquals(listOf(listOf("Call bank", "1763700000000", null)), driver.rows("SELECT title, completed_at, status_id FROM task", 3))
        assertEquals(listOf(listOf("7", null)), driver.rows("SELECT pushed_seq, pull_cursor FROM sync_state", 2))
        for (table in listOf("status", "list_status")) {
            assertEquals(listOf("0"), driver.column("SELECT count(*) FROM $table"), table)
        }
        // The lists' ONGOING and CANCELLED rows need HLCs, so LocalData.open writes them.
        assertEquals(listOf("1"), driver.column("SELECT value FROM local_meta WHERE key = 'status_backfill'"))
        driver.exec("INSERT INTO task_fts(task_fts) VALUES ('integrity-check')")
    }

    @Test
    fun version5MigratesWithItsData() {
        val driver = emptyTestDriver()
        schema.migrate(driver, 1, 5)
        driver.exec("INSERT INTO list(id, name, icon) VALUES ('l1', 'Work', 'briefcase')")
        driver.exec("INSERT INTO task(id, list_id, title, completed_at) VALUES ('t1', 'l1', 'Call bank', 1763700000000)")
        driver.exec("INSERT INTO sync_state(transport, pushed_seq, pull_cursor) VALUES ('cloudflare', 7, '42')")
        schema.migrate(driver, 5, 6)
        // Every existing list never deletes its completed tasks (D49) until someone sets it.
        assertEquals(listOf(listOf("Work", "briefcase", null)), driver.rows("SELECT name, icon, clear_completed FROM list", 3))
        assertEquals(listOf(listOf("Call bank", "1763700000000")), driver.rows("SELECT title, completed_at FROM task", 2))
        // A new synced field: pull everything again, but push from where it was.
        assertEquals(listOf(listOf("7", null)), driver.rows("SELECT pushed_seq, pull_cursor FROM sync_state", 2))
        driver.exec("INSERT INTO task_fts(task_fts) VALUES ('integrity-check')")
    }

    @Test
    fun version6MigratesWithCloudflareSelected() {
        val driver = emptyTestDriver()
        schema.migrate(driver, 1, 6)
        driver.exec("INSERT INTO sync_state(transport, pushed_seq, pull_cursor) VALUES ('cloudflare', 7, '42')")
        schema.migrate(driver, 6, 7)
        // The only transport there was is the selected one (6.2), and its place is kept.
        assertEquals(listOf(listOf("cloudflare", "7", "42", "1")), driver.rows("SELECT transport, pushed_seq, pull_cursor, selected FROM sync_state", 4))
        // At most one selected row.
        driver.exec("INSERT INTO sync_state(transport, selected) VALUES ('syncthing', 0)")
        assertFailsWith<Exception> { driver.exec("UPDATE sync_state SET selected = 1 WHERE transport = 'syncthing'") }
    }

    @Test
    fun migratingWithoutSyncSelectsNothing() {
        val driver = emptyTestDriver()
        schema.migrate(driver, 1, 7)
        assertEquals(listOf("0"), driver.column("SELECT count(*) FROM sync_state"))
    }

    @Test
    fun aNewDatabaseNeedsNoBackfill() {
        assertEquals(emptyList(), testDriver().column("SELECT value FROM local_meta WHERE key = 'status_backfill'"))
    }

    @Test
    fun statusLookupsUseTheirIndexes() {
        val driver = testDriver()
        fun plan(sql: String) = driver.rows("EXPLAIN QUERY PLAN $sql", 4, "x").joinToString { it[3].orEmpty() }
        assertTrue("task_by_status" in plan("SELECT id FROM task WHERE status_id = ? AND deleted_at IS NULL"))
        assertTrue("list_status_by_list" in plan("SELECT status_id FROM list_status WHERE list_id = ? AND deleted_at IS NULL"))
    }

    @Test
    fun aTasksContextsAndFieldsUseTheirIndexes() {
        val driver = testDriver()
        fun plan(sql: String) = driver.rows("EXPLAIN QUERY PLAN $sql", 4, "x").joinToString { it[3].orEmpty() }
        assertTrue("task_context_by_task" in plan("SELECT context_id FROM task_context WHERE task_id = ? AND deleted_at IS NULL"))
        assertTrue("task_context_by_context" in plan("SELECT task_id FROM task_context WHERE context_id = ? AND deleted_at IS NULL"))
        assertTrue("task_field_by_task" in plan("SELECT key, value FROM task_field WHERE task_id = ? AND deleted_at IS NULL"))
    }

    @Test
    fun hasEveryTableIndexAndTrigger() {
        val driver = testDriver()
        val names = driver.column("SELECT name FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' AND (name NOT LIKE 'task_fts_%' OR type = 'trigger')").toSet()
        val expected = setOf(
            "list", "task", "task_fts", "field_clock", "change_log", "sync_state", "local_meta",
            "list_order", "task_by_list", "task_by_parent", "task_by_due", "task_by_reminder",
            "list_tombstones", "task_tombstones", "field_clock_by_hlc", "change_log_by_field",
            "task_fts_after_insert", "task_fts_before_delete", "task_fts_before_update", "task_fts_after_update",
            // 2.sqm adds a column only; 3.sqm (1.10):
            "context", "task_context", "task_field",
            "task_context_by_task", "task_context_by_context", "task_field_by_task",
            "context_tombstones", "task_context_tombstones", "task_field_tombstones",
            // 4.sqm (1.12):
            "status", "list_status", "list_status_by_list", "task_by_status", "status_tombstones", "list_status_tombstones",
            // 5.sqm (1.14) adds a column only; 6.sqm (6.2):
            "sync_state_selected",
        )
        assertEquals(expected, names)
        assertTrue("spike_note" !in names)
    }

    @Test
    fun listViewQueryUsesItsPartialIndex() {
        val plan = testDriver().rows(
            "EXPLAIN QUERY PLAN SELECT id FROM task WHERE list_id = ? AND parent_id IS NULL AND deleted_at IS NULL ORDER BY sort_key, id",
            4,
            "x",
        ).joinToString { it[3].orEmpty() }
        assertTrue("task_by_list" in plan, plan)
        assertTrue("TEMP B-TREE" !in plan, "the index should give the order: $plan")
    }

    @Test
    fun aRemoteRowCanBeCreatedFromItsIdAlone() {
        // 1.3's remote apply creates a missing row first, then sets fields.
        val driver = testDriver()
        driver.exec("INSERT INTO task(id) VALUES ('t1')")
        driver.exec("INSERT INTO list(id) VALUES ('l1')")
        driver.exec("INSERT INTO context(id) VALUES ('c1')")
        driver.exec("INSERT INTO task_context(id) VALUES ('tc1')")
        driver.exec("INSERT INTO task_field(id) VALUES ('f1')")
        driver.exec("INSERT INTO status(id) VALUES ('s1')")
        driver.exec("INSERT INTO list_status(id) VALUES ('ls1')")
        assertEquals(listOf(listOf("", "open", "", "", "")), driver.rows("SELECT s.name, s.category, s.sort_key, ls.list_id, ls.status_id FROM status s, list_status ls WHERE s.id = 's1'", 5))
        assertEquals(listOf(listOf("", "", "", "")), driver.rows("SELECT name, tc.task_id, tc.context_id, f.value FROM context, task_context tc, task_field f", 4))
        assertEquals(listOf(listOf("", "", "0", "due", "")), driver.rows("SELECT list_id, title, priority, repeat_from, sort_key FROM task", 5))
        assertEquals(listOf(listOf("", "sky", "0", null)), driver.rows("SELECT name, color, is_inbox, clear_completed FROM list", 4))
    }
}
