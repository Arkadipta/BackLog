package com.backlog.sync

import app.cash.sqldelight.db.QueryResult
import com.backlog.db.LocalDatabase
import com.backlog.db.Seeds

/** One row of a synced table. */
internal data class RowRef(val tbl: String, val rowId: String)

/**
 * A tombstone to purge, with the rows that go with it (6.1, D27). The
 * Worker can't see which rows are tombstones (D18), so a device puts them
 * forward and the Worker checks the stamps and its devices' cursors.
 *
 * @param deletedHlc the root's `deleted_at` stamp as this device has it, or
 *   null for a root this device doesn't have.
 * @param with rows that only mean something with the root: a task's context
 *   links and fields, a list's or a status's `list_status` rows. They go
 *   whatever their own `deleted_at`, since nothing shows them without it.
 */
internal data class PurgeGroup(val root: RowRef, val deletedHlc: Hlc?, val with: List<RowRef>) {
    val rows: List<RowRef> get() = listOf(root) + with
}

/** What a rebase after a purge did (6.1): rows dropped, and live tasks moved off a purged list or parent. */
internal data class RebaseResult(val dropped: Int, val rehomed: Int)

/**
 * The device's side of purging (6.1, D27): which tombstones to put forward,
 * dropping purged rows, and the rebase after a `resync_required` for a purge.
 * Every function runs inside the caller's transaction.
 *
 * Seeds (D5, D33) are never purged: every device seeds them again on open,
 * so a purged seed would come back live.
 */
internal class Purger(private val db: LocalDatabase, private val engine: ChangeEngine) {
    private val driver = db.driver
    private val sync = db.queries.syncQueries

    /**
     * Every tombstone whose `deleted_at` was stamped before [cutoffMillis]
     * (wall time), as a group with its dependent rows, by table and id.
     */
    fun candidates(cutoffMillis: Long): List<PurgeGroup> {
        if (cutoffMillis <= 0) return emptyList()
        // An HLC sorts below this exactly when its wall time is below the cutoff.
        val bound = cutoffMillis.toString().padStart(Hlc.WALL_DIGITS, '0')
        val seeds = seedRows()
        val dependents = HashMap<String, Map<String, List<String>>>()
        fun dependentsOf(table: String, column: String): Map<String, List<String>> =
            dependents.getOrPut("$table.$column") {
                query("SELECT id, $column FROM $table ORDER BY id") { getString(0)!! to getString(1)!! }
                    .groupBy({ it.second }, { it.first })
            }
        val groups = mutableListOf<PurgeGroup>()
        for (table in FieldRegistry.tables) {
            if (table.field(DELETED_AT) == null) continue
            val rows = query(
                "SELECT t.id, c.hlc FROM ${table.name} t " +
                    "JOIN field_clock c ON c.tbl = '${table.name}' AND c.row_id = t.id AND c.field = '$DELETED_AT' " +
                    "WHERE t.deleted_at IS NOT NULL AND c.hlc < ? ORDER BY t.id",
                bind = bound,
            ) { getString(0)!! to getString(1)!! }
            for ((id, stamp) in rows) {
                val root = RowRef(table.name, id)
                val hlc = Hlc.decodeOrNull(stamp) ?: continue
                if (root in seeds || hlc == Hlc.ZERO) continue
                val with = DEPENDENTS[table.name].orEmpty().flatMap { (depTable, column) ->
                    dependentsOf(depTable, column)[id].orEmpty().map { RowRef(depTable, it) }
                }.filter { it !in seeds }
                groups += PurgeGroup(root, hlc, with)
            }
        }
        return groups
    }

    /**
     * Deletes [rows] for good: the row, its field clocks and its change log
     * entries. Returns how many rows there were. Seeds are kept.
     */
    fun purge(rows: Collection<RowRef>): Int = db.queries.transactionWithResult {
        val seeds = seedRows()
        val touched = mutableSetOf<String>()
        var purged = 0
        for (row in rows.toSet()) {
            val table = FieldRegistry.table(row.tbl) ?: continue
            if (row in seeds) continue
            val deleted = driver.execute(null, "DELETE FROM ${table.name} WHERE id = ?", 1) { bindString(0, row.rowId) }.value
            driver.execute(null, "DELETE FROM field_clock WHERE tbl = ? AND row_id = ?", 2) {
                bindString(0, row.tbl)
                bindString(1, row.rowId)
            }
            driver.execute(null, "DELETE FROM change_log WHERE tbl = ? AND row_id = ?", 2) {
                bindString(0, row.tbl)
                bindString(1, row.rowId)
            }
            if (deleted > 0) {
                purged++
                touched += table.name
            }
        }
        if (touched.isNotEmpty()) afterCommit { driver.notifyListeners(*touched.toTypedArray()) }
        purged
    }

    /**
     * Finishes a rebase (D27): the device fell behind a purge, has pulled
     * everything again from 0, and saw the rows in [seen]. A row it has that
     * the server didn't send:
     * - was synced (one of its fields has a stamp that isn't an unpushed
     *   local edit, after [pushedSeq]): the server purged it, so it goes,
     *   with its unpushed edits. Pushing them would bring back half a row.
     * - is new (every field is an unpushed edit, or a seed): it stays, and
     *   the push sends all of it.
     *
     * Then a live task left on a list or under a parent that no longer exists
     * (new, made offline in something purged meanwhile) moves to the Inbox or
     * to the top level, as D14 does for a deleted one, so it isn't lost.
     *
     * A transport starting as new ([pushedSeq] is [SyncEngine.FULL_PUSH]: a
     * switch back from Syncthing, or pairing again, 6.3) is different. Its log
     * was pruned against another transport, so "synced" says nothing about
     * this server: a live row it lacks may have been made while this device
     * synced elsewhere. And the push that follows sends every row whole, so
     * nothing can come back as half a row. Then only tombstones the server
     * lacks go, with the rows that hang off them ([DEPENDENTS]).
     */
    fun rebase(seen: Set<RowRef>, pushedSeq: Long): RebaseResult {
        if (pushedSeq == SyncEngine.FULL_PUSH) return RebaseResult(purge(tombstonesNotIn(seen)), rehome())
        val unpushed = sync.changesAfter(pushedSeq).executeAsList()
            .mapTo(HashSet()) { "${it.tbl}\u0000${it.row_id}\u0000${it.field_}\u0000${it.hlc}" }
        val seeds = seedRows()
        val zero = Hlc.ZERO.encode()
        val drop = mutableListOf<RowRef>()
        for (table in FieldRegistry.tables) {
            val clocks = sync.clocksOfTable(table.name).executeAsList().groupBy { it.row_id }
            for (id in query("SELECT id FROM ${table.name} ORDER BY id") { getString(0)!! }) {
                val row = RowRef(table.name, id)
                if (row in seen || row in seeds) continue
                val synced = clocks[id].orEmpty().any { c ->
                    c.hlc != zero && "${table.name}\u0000$id\u0000${c.field_}\u0000${c.hlc}" !in unpushed
                }
                if (synced) drop += row
            }
        }
        val dropped = purge(drop)
        return RebaseResult(dropped, rehome())
    }

    /** Every tombstone not in [seen], with its dependents that aren't either; seeds never. */
    private fun tombstonesNotIn(seen: Set<RowRef>): List<RowRef> {
        val seeds = seedRows()
        val drop = mutableListOf<RowRef>()
        for (table in FieldRegistry.tables) {
            if (table.field(DELETED_AT) == null) continue
            for (id in query("SELECT id FROM ${table.name} WHERE deleted_at IS NOT NULL ORDER BY id") { getString(0)!! }) {
                val root = RowRef(table.name, id)
                if (root in seen || root in seeds) continue
                drop += root
                for ((depTable, column) in DEPENDENTS[table.name].orEmpty()) {
                    query("SELECT id FROM $depTable WHERE $column = ? ORDER BY id", bind = id) { getString(0)!! }
                        .map { RowRef(depTable, it) }
                        .filterTo(drop) { it !in seen && it !in seeds }
                }
            }
        }
        return drop
    }

    private fun rehome(): Int {
        val tasks = sync.repairTasks().executeAsList().filter { it.arrived && it.deleted_at == null }
        val taskIds = query("SELECT id FROM task") { getString(0)!! }.toHashSet()
        val listIds = query("SELECT id FROM list") { getString(0)!! }.toHashSet()
        val edits = mutableListOf<FieldEdit>()
        for (t in tasks) {
            val orphaned = t.parent_id != null && t.parent_id !in taskIds
            if (orphaned) edits += FieldEdit(TASK, t.id, "parent_id", FieldValue.Null)
            if (t.list_id !in listIds && (t.parent_id == null || orphaned)) {
                edits += FieldEdit(TASK, t.id, "list_id", FieldValue.Text(Seeds.INBOX_ID))
            }
        }
        if (edits.isNotEmpty()) engine.write(edits)
        return edits.map { it.rowId }.distinct().size
    }

    private fun seedRows(): Set<RowRef> = buildSet {
        add(RowRef("list", Seeds.INBOX_ID))
        for (s in StatusSeeds.ALL) add(RowRef("status", s.id))
        for (statusId in StatusSeeds.NEW_LIST) add(RowRef("list_status", StatusIds.inList(Seeds.INBOX_ID, statusId)))
    }

    private fun <T> query(sql: String, bind: String? = null, map: app.cash.sqldelight.db.SqlCursor.() -> T): List<T> =
        driver.executeQuery(null, sql, { cursor ->
            val out = mutableListOf<T>()
            while (cursor.next().value) out += cursor.map()
            QueryResult.Value(out)
        }, if (bind == null) 0 else 1) { if (bind != null) bindString(0, bind) }.value

    companion object {
        private const val DELETED_AT = "deleted_at"
        private const val TASK = "task"

        /** The rows that go with a purged root, as (table, column naming the root). */
        val DEPENDENTS: Map<String, List<Pair<String, String>>> = mapOf(
            "task" to listOf("task_context" to "task_id", "task_field" to "task_id"),
            "list" to listOf("list_status" to "list_id"),
            "status" to listOf("list_status" to "status_id"),
            "context" to listOf("task_context" to "context_id"),
        )
    }
}
