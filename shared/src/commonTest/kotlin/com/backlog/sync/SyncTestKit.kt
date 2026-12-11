package com.backlog.sync

import com.backlog.db.LocalDatabase
import com.backlog.db.MetaKeys
import com.backlog.db.Seeds
import com.backlog.db.testDriver
import com.backlog.db.toModel
import com.backlog.model.StatusCategory
import com.backlog.model.TaskItem
import com.backlog.model.TaskStatus
import com.backlog.time.TestClock
import kotlinx.datetime.TimeZone
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import com.backlog.db.sql.Task as TaskRow

/**
 * The Worker's merge in memory (spec, Sync › Phase 1): one winning change per
 * field, each stamped with a new seq when it's accepted. Pulls return a
 * device's own accepted changes too, as the Worker's will.
 */
internal class Relay {
    private val state = linkedMapOf<Triple<String, String, String>, Pair<Change, Long>>()
    private var seq = 0L

    /** Returns how many changes were accepted. */
    fun push(changes: List<Change>): Int = changes.count { c ->
        val key = Triple(c.tbl, c.rowId, c.field)
        val stored = state[key]
        if (stored == null || c.hlc > stored.first.hlc) {
            state[key] = c to ++seq
            true
        } else {
            false
        }
    }

    fun pull(since: Long): Pair<List<Change>, Long> {
        val rows = state.values.filter { it.second > since }.sortedBy { it.second }
        return rows.map { it.first } to (rows.lastOrNull()?.second ?: since)
    }
}

/** One device: its own in-memory database, clock and engine, plus its relay cursors. */
internal class Device(val name: String, startMillis: Long = 1_763_700_000_000) {
    val clock = TestClock(startMillis)
    val db = LocalDatabase.open(testDriver(), clock)
    val engine = ChangeEngine(db, clock, TimeZone.UTC)
    val id: String get() = db.deviceId
    val applies = mutableListOf<ApplyResult>()
    private var pushedSeq = 0L
    private var pulledSeq = 0L

    init {
        db.queries.localMetaQueries.insertIfAbsent(MetaKeys.DEVICE_NAME, name)
    }

    fun edit(vararg edits: FieldEdit): List<Change> = engine.write(edits.toList())

    fun edit(edits: List<FieldEdit>): List<Change> = engine.write(edits)

    fun advance(millis: Long = 1_000) = clock.advanceMillis(millis)

    /** Applies whatever the relay has since the last pull; null when there was nothing. */
    fun pull(relay: Relay): ApplyResult? {
        val (changes, next) = relay.pull(pulledSeq)
        pulledSeq = next
        if (changes.isEmpty()) return null
        return engine.applyRemote(changes).also { applies += it }
    }

    fun push(relay: Relay): Int {
        val out = engine.pending(pushedSeq)
        pushedSeq = out.throughSeq
        return relay.push(out.changes)
    }

    /** One D17 cycle: pull, then push. */
    fun sync(relay: Relay) {
        pull(relay)
        push(relay)
    }

    fun hasUnpushed(): Boolean = engine.pending(pushedSeq).changes.isNotEmpty()

    fun row(id: String): TaskRow = db.queries.inspectQueries.taskById(id).executeAsOneOrNull() ?: fail("$name has no task $id")

    fun task(id: String): TaskItem = row(id).toModel()

    fun dump(withClocks: Boolean = true) = engine.dump(withClocks)

    override fun toString() = name
}

/** Syncs every device in turn until a whole round changes nothing anywhere. */
internal fun Relay.settle(vararg devices: Device) {
    repeat(10) {
        var moved = 0
        for (d in devices) {
            val result = d.pull(this)
            if (result != null) moved += result.applied
            moved += d.push(this)
        }
        if (moved == 0 && devices.none { it.hasUnpushed() }) return
    }
    fail("devices didn't settle after 10 rounds")
}

/** Both devices hold the same values and the same clocks. */
internal fun assertConverged(a: Device, b: Device) {
    assertEquals(a.dump(withClocks = true), b.dump(withClocks = true), "$a and $b diverged")
}

/** The integrity rules that D14 restores, checked over every live task. */
internal fun assertIntegrity(d: Device) = assertIntegrity(d.name, d.db)

internal fun assertIntegrity(d: String, db: LocalDatabase) {
    val tasks = db.queries.syncQueries.repairTasks().executeAsList()
    val byId = tasks.associateBy { it.id }
    val deadLists = db.queries.syncQueries.repairLists().executeAsList().filter { it.deleted_at != null }.map { it.id }.toSet()
    for (t in tasks.filter { it.deleted_at == null }) {
        assertTrue(t.list_id !in deadLists, "$d: live task ${t.id} is in deleted list ${t.list_id}")
        val parentId = t.parent_id ?: continue
        val p = byId[parentId] ?: fail("$d: ${t.id}'s parent $parentId is missing")
        assertTrue(p.deleted_at == null, "$d: live ${t.id} is under deleted $parentId")
        assertTrue(p.parent_id == null, "$d: ${t.id} is three levels deep")
        assertTrue(!t.has_notes && !t.has_repeat, "$d: sub-task ${t.id} has notes or a repeat")
        assertEquals(p.list_id, t.list_id, "$d: sub-task ${t.id} isn't in its parent's list")
    }
    // D31, D32: one live context per name, links only to live contexts, and tags on top-level tasks only.
    val sync = db.queries.syncQueries
    val contexts = sync.repairContexts().executeAsList().filter { it.arrived }
    val live = contexts.filter { it.deleted_at == null }
    val dupes = live.groupBy { TagIds.contextName(it.name) }.filterValues { it.size > 1 }
    assertTrue(dupes.isEmpty(), "$d: contexts share a name: $dupes")
    val deadContexts = contexts.filter { it.deleted_at != null }.map { it.id }.toSet()
    val liveLinks = sync.repairLinks().executeAsList().filter { it.arrived && it.deleted_at == null }
    for (link in liveLinks) {
        assertTrue(link.context_id !in deadContexts, "$d: live link ${link.id} to deleted context ${link.context_id}")
        assertEquals(TagIds.link(link.task_id, link.context_id), link.id, "$d: link ${link.id} isn't its pair's")
    }
    val tagged = liveLinks.map { it.task_id }.toSet() + sync.repairFieldTasks().executeAsList()
    for (t in tasks.filter { it.deleted_at == null && it.parent_id != null }) {
        assertTrue(t.id !in tagged, "$d: sub-task ${t.id} has a context or a field")
    }
    assertStatusIntegrity(d, db)
}

/**
 * D33: every live task's stored status stands. Its category agrees with
 * `completed_at`, it's live, its list uses it, and a sub-task has only TODO
 * or DONE.
 */
internal fun assertStatusIntegrity(d: String, db: LocalDatabase) {
    val q = db.queries.statusQueries
    val statuses = q.statusRows().executeAsList().associateBy { it.id }
    val sets = q.liveListStatusPairs().executeAsList().map { it.list_id to it.status_id }.toSet()
    for (t in db.queries.inspectQueries.allTasks().executeAsList().filter { it.deleted_at == null && it.status_id != null }) {
        val id = t.status_id!!
        val closed = t.completed_at != null
        if (StatusIds.isBuiltIn(id)) {
            assertEquals(id == TaskStatus.DONE_ID, closed, "$d: ${t.id} is ${if (closed) "closed" else "open"} with built-in $id")
            continue
        }
        val s = statuses[id] ?: fail("$d: ${t.id}'s status $id is missing")
        assertTrue(s.deleted_at == null, "$d: ${t.id} has deleted status ${s.name}")
        assertEquals(StatusCategory.fromToken(s.category).isClosed, closed, "$d: ${t.id}'s status ${s.name} disagrees with completed_at")
        assertTrue(t.parent_id == null, "$d: sub-task ${t.id} has status ${s.name}")
        assertTrue((t.list_id to id) in sets, "$d: ${t.id}'s list ${t.list_id} doesn't use ${s.name}")
    }
}

// Edit builders -------------------------------------------------------------

internal fun newTask(id: String, title: String = id, list: String = Seeds.INBOX_ID, parent: String? = null, sortKey: String = "a0") = listOf(
    FieldEdit.text("task", id, "list_id", list),
    FieldEdit.text("task", id, "parent_id", parent),
    FieldEdit.text("task", id, "title", title),
    FieldEdit.text("task", id, "sort_key", sortKey),
)

internal fun newList(id: String, name: String = id, sortKey: String = "a1") = listOf(
    FieldEdit.text("list", id, "name", name),
    FieldEdit.text("list", id, "sort_key", sortKey),
)

internal fun taskText(id: String, field: String, value: String?) = FieldEdit.text("task", id, field, value)

internal fun taskInt(id: String, field: String, value: Long?) = FieldEdit.integer("task", id, field, value)
