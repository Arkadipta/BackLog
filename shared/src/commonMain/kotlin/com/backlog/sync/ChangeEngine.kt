package com.backlog.sync

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlPreparedStatement
import com.backlog.db.LocalDatabase
import com.backlog.db.MetaKeys
import com.backlog.db.Seeds
import com.backlog.diagnostics.DumpedField
import com.backlog.diagnostics.DumpedRow
import com.backlog.model.StatusCategory
import com.backlog.time.Clock
import com.backlog.time.SystemClock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.abs
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Field-by-field change tracking and merging (spec, Sync › Merge rules). Every
 * synced write goes through here: local edits from the repositories ([write])
 * and changes from transports ([applyRemote]). Both run in one transaction per
 * batch, and both keep `field_clock` current. Only local edits reach
 * `change_log`, the outbox (D12).
 *
 * Make one engine per database and share it: it owns the device's [HlcClock],
 * which restarts from the highest stored stamp.
 *
 * Writes go through the driver with SQL built from [FieldRegistry], so after
 * each commit the engine notifies SQLDelight's listeners for the tables it
 * touched, and query Flows re-run.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class ChangeEngine(
    private val db: LocalDatabase,
    private val clock: Clock = SystemClock,
    /** For the edit time in a notes conflict line (D13). */
    private val timeZone: TimeZone = TimeZone.currentSystemDefault(),
) {
    val deviceId: String = db.deviceId

    private val driver = db.driver
    private val sync = db.queries.syncQueries

    private val meta = db.queries.localMetaQueries

    /**
     * How far the device clock runs ahead of the sync server's (D17), in ms.
     * Stamps use the device clock minus this, so a fast clock's edits aren't
     * refused as `clock_skew` again and again. Kept in `local_meta`, so it
     * holds across launches.
     */
    private val offset = AtomicLong(meta.selectValue(MetaKeys.CLOCK_OFFSET).executeAsOneOrNull()?.toLongOrNull() ?: 0L)

    /** The clock the HLC reads: the device clock corrected by [clockOffsetMillis]. */
    private val hlcTime = object : Clock {
        override fun nowMillis(): Long = clock.nowMillis() - offset.load()
    }

    internal val hlc = HlcClock(
        deviceId,
        hlcTime,
        last = sync.maxClock().executeAsOne().hlc?.let(Hlc::decodeOrNull),
    )

    /** The current correction to the device clock; see [observeServerTime]. */
    val clockOffsetMillis: Long get() = offset.load()

    /**
     * Takes in the server's clock from a sync response (D17). [localMillis]
     * is the device clock at the moment the server read its own, best taken
     * halfway through the request. A difference within [SKEW_TOLERANCE_MS]
     * is network noise and leaves stamps on the device clock; anything more
     * becomes the offset. That also undoes the offset once the device clock
     * is put right.
     */
    fun observeServerTime(localMillis: Long, serverMillis: Long) {
        val skew = localMillis - serverMillis
        val next = if (abs(skew) > SKEW_TOLERANCE_MS) skew else 0L
        if (offset.exchange(next) == next) return
        if (next == 0L) meta.deleteKey(MetaKeys.CLOCK_OFFSET) else meta.upsert(MetaKeys.CLOCK_OFFSET, next.toString())
    }

    /**
     * Applies local edits in order, in one transaction. Each edit gets its
     * own HLC, updates the field's clock and is appended to `change_log`. A
     * row that doesn't exist yet is created, which is how a new list or task
     * comes about.
     *
     * @throws IllegalArgumentException for a field that isn't in
     *   [FieldRegistry] or a value its column can't hold. Nothing is written.
     */
    fun write(edits: List<FieldEdit>): List<Change> {
        val specs = edits.map { e ->
            val spec = requireNotNull(FieldRegistry.field(e.tbl, e.field)) { "not a synced field: ${e.tbl}.${e.field}" }
            require(spec.accepts(e.value)) { "$spec can't hold ${e.value}" }
            spec
        }
        return inTransaction { touched -> writeInTransaction(edits, specs, touched) }
    }

    /**
     * Merges a batch from another device, in one transaction:
     * - The local clock receives every stamp first, so any local change made
     *   afterwards is higher than the whole batch.
     * - Each change is written only when its HLC is above the field's
     *   (missing clock = [Hlc.ZERO]). Equal or lower stamps are ignored, which
     *   makes applying a change twice harmless. A missing row is created.
     * - `notes_md` conflicts are merged per D13, after the batch, against the
     *   batch's final winning text.
     * - If anything was applied and [repair] is set, the D14 repairs run.
     *   A transport that pulls several pages in one cycle can pass false for
     *   each page and call [repair] once at the end (D17), so repairs don't see
     *   a state that's only half delivered.
     *
     * Notes merges and repairs are local edits, so they're logged and pushed.
     * Remote changes themselves are not logged, unless [relay] is set: an
     * imported file (D20) didn't come from a transport, so what it adds still
     * has to be pushed. Those are logged with their own stamps.
     */
    fun applyRemote(changes: List<Change>, repair: Boolean = true, relay: Boolean = false): ApplyResult = inTransaction { touched ->
        for (c in changes) hlc.receive(c.hlc)

        var applied = 0
        var ignored = 0
        var unknown = 0
        // Per notes field: this device's own text and stamp, as they were before the batch overwrote them.
        val conflicts = linkedMapOf<Pair<String, String>, Pair<String, Hlc>>()

        for (c in changes) {
            val spec = FieldRegistry.field(c.tbl, c.field)
            if (spec == null) {
                unknown++
                continue
            }
            val current = clockOf(c.tbl, c.rowId, c.field)
            if (c.hlc <= current) {
                ignored++
                continue
            }
            val key = c.tbl to c.rowId
            if (spec.mergesText && key !in conflicts && current.deviceId == deviceId && c.baseHlc != current) {
                // D13: the winner was made without seeing this device's current text.
                val own = (readField(spec, c.rowId) as? FieldValue.Text)?.value
                if (!own.isNullOrBlank()) conflicts[key] = own to current
            }
            setField(spec, c.rowId, spec.coerce(c.value))
            sync.setClock(c.tbl, c.rowId, c.field, c.hlc.encode())
            if (relay) sync.appendChange(c.tbl, c.rowId, c.field, c.value, c.hlc.encode(), c.deviceId, c.baseHlc?.encode())
            touched += c.tbl
            applied++
        }

        val merges = mutableListOf<Change>()
        for ((key, own) in conflicts) {
            val spec = FieldRegistry.field(key.first, NOTES_FIELD) ?: continue
            val winner = (readField(spec, key.second) as? FieldValue.Text)?.value
            val merged = NotesMerge.merge(winner, own.first, deviceName(), formatEditTime(own.second)) ?: continue
            merges += writeInTransaction(listOf(FieldEdit(spec.table, key.second, spec.name, FieldValue.Text(merged))), listOf(spec), touched)
        }

        val repairs = if (applied > 0 && repair) repairInTransaction(touched) else emptyList()
        ApplyResult(applied, ignored, unknown, merges, repairs)
    }

    /**
     * D17's answer to a `clock_skew` result: gives every field stamped more
     * than [maxAheadMillis] past [serverMillis] a new stamp the server will
     * take, and logs each as a new local change with the field's current
     * value. Call it after [observeServerTime] has set the offset, or the
     * next edit is skewed again.
     *
     * The new stamps sit at the server's limit, [serverMillis] +
     * [maxAheadMillis]: every stamp the server holds for those fields was
     * accepted at or below its own limit, so the re-stamped edits still win.
     * Until the corrected clock passes that, later stamps share its wall time
     * and count up.
     *
     * Only this device's fast clock can put a stamp out there, since the
     * server refuses others' too, so it re-stamps every such field as its own.
     * That includes imported changes still carrying another device's id
     * (1.9): they're re-stamped under this device's id, never under theirs.
     *
     * @param bases the `base_hlc` each re-stamped `notes_md` change keeps:
     *   that of the edit it replaces (D13), by (tbl, row, field).
     * @return the new changes, or none when no stamp was over the limit.
     */
    fun restamp(
        serverMillis: Long,
        maxAheadMillis: Long,
        bases: Map<Triple<String, String, String>, Hlc?> = emptyMap(),
    ): List<Change> = inTransaction { _ ->
        val limit = serverMillis + maxAheadMillis
        // The clock is at or above every stored stamp, so if it's within the limit, they are.
        if (hlc.current().wallMillis <= limit) return@inTransaction emptyList()
        // An HLC sorts above this exactly when its wall time is above the limit:
        // the counter can't pass ffff, and '~' sorts after every device id character.
        val bound = limit.toString().padStart(Hlc.WALL_DIGITS, '0') + "-ffff-~"
        val skewed = sync.clocksAbove(bound).executeAsList()
        val kept = sync.maxClockAtMost(bound).executeAsOne().hlc?.let(Hlc::decodeOrNull) ?: Hlc.ZERO
        if (skewed.isEmpty()) {
            hlc.reset(kept)
            return@inTransaction emptyList()
        }
        hlc.reset(maxOf(kept, Hlc(limit, 0, deviceId)))
        skewed.mapNotNull { row ->
            val spec = FieldRegistry.field(row.tbl, row.field_) ?: return@mapNotNull null
            val value = readField(spec, row.row_id) ?: return@mapNotNull null
            val stamp = hlc.tick()
            val base = if (spec.mergesText) bases[Triple(row.tbl, row.row_id, row.field_)] else null
            sync.setClock(row.tbl, row.row_id, row.field_, stamp.encode())
            val change = Change(row.tbl, row.row_id, row.field_, value.toJson(), stamp, base)
            sync.appendChange(change.tbl, change.rowId, change.field, change.value, stamp.encode(), deviceId, base?.encode())
            change
        }
    }

    /** Runs the D14 repairs on their own, and returns the local changes they wrote. */
    fun repair(): List<Change> = inTransaction { touched -> repairInTransaction(touched) }

    /**
     * The outbox after [afterSeq], collapsed to the latest change per field
     * (D12). The collapsed change's `base_hlc` is the base of its run of
     * edits: the base of the first edit, unless a later edit's base isn't the
     * edit just before it. That happens when a remote value landed in
     * between, such as a D13 merge, whose base is the winner it merged; using
     * the first edit's base there would make the other device see a conflict
     * with text it already has. A run is one device's edits, so it also
     * restarts after an imported change ([applyRemote]'s `relay`).
     */
    fun pending(afterSeq: Long): Outgoing {
        val rows = sync.changesAfter(afterSeq).executeAsList()
        if (rows.isEmpty()) return Outgoing(emptyList(), afterSeq)
        class Run(var last: Change, var lastSeq: Long, var base: Hlc?)
        val runs = linkedMapOf<Triple<String, String, String>, Run>()
        for (r in rows) {
            val change = Change(r.tbl, r.row_id, r.field_, r.value_, Hlc.decode(r.hlc), r.base_hlc?.let(Hlc::decode))
            val key = Triple(r.tbl, r.row_id, r.field_)
            val run = runs[key]
            if (run == null) {
                runs[key] = Run(change, r.seq, change.baseHlc)
            } else {
                if (change.baseHlc != run.last.hlc || change.deviceId != run.last.deviceId) run.base = change.baseHlc
                run.last = change
                run.lastSeq = r.seq
            }
        }
        val changes = runs.values.sortedBy { it.lastSeq }.map { it.last.copy(baseHlc = it.base) }
        return Outgoing(changes, rows.last().seq)
    }

    /**
     * A canonical text snapshot of the user tables: one line per row, every
     * row including tombstones, ordered by table and id, with each synced
     * field's JSON value. Two devices that have exchanged all their changes
     * give the same dump. Local-only columns are left out.
     *
     * @param withClocks also show each field's HLC (missing = [Hlc.ZERO]).
     *   Leave it off to compare values only, for example before and after an
     *   undo, which writes the old values with new stamps.
     */
    fun dump(withClocks: Boolean = false): String = buildString {
        for (row in dumpRows()) {
            val fields = row.fields.map { if (withClocks) it.toString() else "${it.name}=${it.json}" }
            appendLine("${row.table} ${row.id} ${fields.joinToString(" ")}")
        }
    }

    /** [dump]'s rows, with every field's JSON value and HLC (missing = [Hlc.ZERO]). */
    fun dumpRows(): List<DumpedRow> = FieldRegistry.tables.flatMap { table ->
        val clocks = sync.clocksOfTable(table.name).executeAsList().associate { (it.row_id to it.field_) to it.hlc }
        readRows(table).map { (id, values) ->
            DumpedRow(
                table.name,
                id,
                table.fields.zip(values) { spec, value ->
                    DumpedField(spec.name, value.toJson(), clocks[id to spec.name] ?: Hlc.ZERO.encode())
                },
            )
        }
    }

    /**
     * Every row of the user tables as the changes that would rebuild it,
     * tombstones included, ordered by table, id and field (D20's export).
     * Fields that were never written are left out, since a row starts out with
     * their defaults. A notes change carries its `base_hlc` when this device
     * still has it in `change_log`, so importing it doesn't look like a
     * conflict (D13) to a device whose text it was based on.
     */
    fun snapshot(): List<Change> {
        val bases = pending(0).changes.filter { it.baseHlc != null }.associateBy { Triple(it.tbl, it.rowId, it.field) }
        return FieldRegistry.tables.flatMap { table ->
            val clocks = sync.clocksOfTable(table.name).executeAsList().associate { (it.row_id to it.field_) to it.hlc }
            readRows(table).flatMap { (id, values) ->
                table.fields.zip(values).mapNotNull { (spec, value) ->
                    val stamp = clocks[id to spec.name]?.let(Hlc::decodeOrNull) ?: return@mapNotNull null
                    val base = bases[Triple(table.name, id, spec.name)]?.takeIf { it.hlc == stamp }?.baseHlc
                    Change(table.name, id, spec.name, value.toJson(), stamp, base)
                }
            }
        }
    }

    /** Every row of [table] by id, with its synced fields' values in registry order. */
    private fun readRows(table: TableSpec): List<Pair<String, List<FieldValue>>> {
        val sql = "SELECT id, ${table.fields.joinToString { it.name }} FROM ${table.name} ORDER BY id"
        return driver.executeQuery(null, sql, { cursor ->
            val out = mutableListOf<Pair<String, List<FieldValue>>>()
            while (cursor.next().value) {
                out += cursor.getString(0)!! to table.fields.mapIndexed { i, spec -> cursor.read(i + 1, spec.type) }
            }
            QueryResult.Value(out)
        }, 0).value
    }

    // Internals; every function below expects to run inside a transaction. ---

    private fun writeInTransaction(edits: List<FieldEdit>, specs: List<FieldSpec>, touched: MutableSet<String>): List<Change> =
        edits.zip(specs).map { (e, spec) ->
            val base = if (spec.mergesText) clockOf(e.tbl, e.rowId, e.field) else null
            val stamp = hlc.tick()
            setField(spec, e.rowId, e.value)
            sync.setClock(e.tbl, e.rowId, e.field, stamp.encode())
            val change = Change(e.tbl, e.rowId, e.field, e.value.toJson(), stamp, base)
            sync.appendChange(e.tbl, e.rowId, e.field, change.value, stamp.encode(), deviceId, base?.encode())
            touched += e.tbl
            change
        }

    private fun repairInTransaction(touched: MutableSet<String>): List<Change> {
        val tags = TagRepairs.plan(
            sync.repairContexts().executeAsList().filter { it.arrived }.map { RepairContext(it.id, it.name, it.deleted_at) },
            sync.repairLinks().executeAsList().filter { it.arrived }.map { RepairLink(it.id, it.task_id, it.context_id, it.deleted_at) },
        )
        val fielded = sync.repairFieldTasks().executeAsList().toHashSet()
        val tasks = sync.repairTasks().executeAsList().filter { it.arrived }.map {
            val tagged = it.id in tags.linkedTasks || it.id in fielded
            RepairTask(it.id, it.list_id, it.parent_id, it.has_notes, it.has_repeat, it.deleted_at, tagged)
        }
        val lists = sync.repairLists().executeAsList().associate { it.id to it.deleted_at }
        val taskEdits = Repairs.plan(tasks, lists, Seeds.INBOX_ID)
        val edits = tags.edits + taskEdits + statusRepairs(tasks, taskEdits, lists.keys)
        if (edits.isEmpty()) return emptyList()
        return writeInTransaction(edits, edits.map { FieldRegistry.field(it.tbl, it.field)!! }, touched)
    }

    /**
     * D33's repairs, judged on each task as D14's task repairs leave it
     * ([taskEdits] applied to [tasks]), so a task promoted out of a checklist
     * or moved to the Inbox is checked where it ends up. Tasks that haven't
     * arrived are left alone, as D14 leaves them.
     */
    private fun statusRepairs(tasks: List<RepairTask>, taskEdits: List<FieldEdit>, listIds: Set<String>): List<FieldEdit> {
        val stored = db.queries.statusQueries.repairStatusTasks().executeAsList()
        if (stored.isEmpty()) return emptyList()
        val byId = tasks.associateBy { it.id }
        val after = HashMap<String, RepairTask>()
        for (e in taskEdits) {
            val t = after[e.rowId] ?: byId[e.rowId] ?: continue
            after[e.rowId] = when (e.field) {
                "list_id" -> t.copy(listId = (e.value as FieldValue.Text).value)
                "parent_id" -> t.copy(parentId = (e.value as? FieldValue.Text)?.value)
                "deleted_at" -> t.copy(deletedAt = (e.value as? FieldValue.Integer)?.value)
                else -> t
            }
        }
        val statusQueries = db.queries.statusQueries
        val statuses = statusQueries.statusRows().executeAsList()
            .associate { it.id to StatusInfo(it.id, StatusCategory.fromToken(it.category), it.deleted_at, it.arrived) }
        val sets = statusQueries.liveListStatusPairs().executeAsList().mapTo(HashSet()) { it.list_id to it.status_id }
        val candidates = stored.mapNotNull { row ->
            val t = after[row.id] ?: byId[row.id] ?: return@mapNotNull null
            if (t.deletedAt != null) return@mapNotNull null
            StatusTask(t.id, t.listId, t.parentId != null, row.status_id ?: return@mapNotNull null, row.completed_at != null)
        }
        return StatusRepairs.plan(candidates, statuses, listIds, sets)
    }

    private fun clockOf(tbl: String, rowId: String, field: String): Hlc =
        sync.clockOf(tbl, rowId, field).executeAsOneOrNull()?.let(Hlc::decodeOrNull) ?: Hlc.ZERO

    /** Creates the row if it's missing, then sets one column. */
    private fun setField(spec: FieldSpec, rowId: String, value: FieldValue) {
        driver.execute(null, "INSERT OR IGNORE INTO ${spec.table}(id) VALUES (?)", 1) { bindString(0, rowId) }
        driver.execute(null, "UPDATE ${spec.table} SET ${spec.name} = ?, updated_at = ? WHERE id = ?", 3) {
            bind(0, value)
            bindLong(1, clock.nowMillis())
            bindString(2, rowId)
        }
    }

    /** True if the table has a row with this id, live or tombstoned. */
    internal fun rowExists(table: TableSpec, rowId: String): Boolean =
        driver.executeQuery(null, "SELECT 1 FROM ${table.name} WHERE id = ?", { cursor ->
            QueryResult.Value(cursor.next().value)
        }, 1) { bindString(0, rowId) }.value

    /** One field's stored value, or null when the row doesn't exist. */
    internal fun readField(spec: FieldSpec, rowId: String): FieldValue? =
        driver.executeQuery(null, "SELECT ${spec.name} FROM ${spec.table} WHERE id = ?", { cursor ->
            QueryResult.Value(if (cursor.next().value) cursor.read(0, spec.type) else null)
        }, 1) { bindString(0, rowId) }.value

    private fun deviceName(): String =
        db.queries.localMetaQueries.selectValue(MetaKeys.DEVICE_NAME).executeAsOneOrNull()?.takeIf { it.isNotBlank() }
            ?: UNNAMED_DEVICE

    @OptIn(ExperimentalTime::class)
    private fun formatEditTime(stamp: Hlc): String {
        val t = Instant.fromEpochMilliseconds(stamp.wallMillis).toLocalDateTime(timeZone)
        fun two(n: Int) = n.toString().padStart(2, '0')
        return "${t.date} ${two(t.hour)}:${two(t.minute)}"
    }

    private inline fun <T> inTransaction(crossinline body: (MutableSet<String>) -> T): T =
        db.queries.transactionWithResult {
            val touched = mutableSetOf<String>()
            val result = body(touched)
            if (touched.isNotEmpty()) afterCommit { driver.notifyListeners(*touched.toTypedArray()) }
            result
        }

    private fun SqlPreparedStatement.bind(index: Int, value: FieldValue) = when (value) {
        FieldValue.Null -> bindString(index, null)
        is FieldValue.Text -> bindString(index, value.value)
        is FieldValue.Integer -> bindLong(index, value.value)
    }

    private fun SqlCursor.read(index: Int, type: ColumnType): FieldValue = when (type) {
        ColumnType.TEXT -> FieldValue.of(getString(index))
        ColumnType.INTEGER -> FieldValue.of(getLong(index))
    }

    companion object {
        const val NOTES_FIELD = "notes_md"

        /** A server clock difference up to this is taken for network delay, not skew. */
        const val SKEW_TOLERANCE_MS = 60_000L

        /**
         * Used in the conflict line when `local_meta` has no `device_name` yet.
         * Whoever reads the note sees it from the other device's side, so
         * "another device" reads right on both.
         */
        const val UNNAMED_DEVICE = "another device"
    }
}
