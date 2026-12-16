package com.backlog.sync

import com.backlog.db.LocalDatabase
import com.backlog.db.Seeds
import com.backlog.db.column
import com.backlog.db.rows
import com.backlog.db.testDriver
import com.backlog.time.TestClock
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChangeEngineTest {
    @Test
    fun aLocalWriteCreatesTheRowStampsClocksAndLogsJson() {
        val d = Device("Mac")
        val changes = d.edit(newTask("t1", title = "Buy \"milk\"") + taskInt("t1", "priority", 3))

        val t = d.task("t1")
        assertEquals("Buy \"milk\"", t.title)
        assertEquals(Seeds.INBOX_ID, t.listId)
        assertEquals(3, t.priority.level)

        assertEquals(changes.map { it.hlc }.sorted(), changes.map { it.hlc }, "stamps rise within a batch")
        assertTrue(changes.zipWithNext().all { (a, b) -> a.hlc < b.hlc })
        assertTrue(changes.all { it.deviceId == d.id })

        val log = d.db.driver.rows("SELECT field, value, hlc, device_id, base_hlc FROM change_log ORDER BY seq", 5)
        assertEquals(
            listOf(
                listOf("list_id", "\"${Seeds.INBOX_ID}\""),
                listOf("parent_id", "null"),
                listOf("title", "\"Buy \\\"milk\\\"\""),
                listOf("sort_key", "\"a0\""),
                listOf("priority", "3"),
            ),
            log.map { it.take(2) },
        )
        assertEquals(changes.map { it.hlc.encode() }, log.map { it[2] })
        assertTrue(log.all { it[3] == d.id && it[4] == null }, "only notes carry a base")

        val clocks = d.db.driver.rows("SELECT field, hlc FROM field_clock WHERE row_id = 't1' ORDER BY field", 2).associate { it[0]!! to it[1]!! }
        assertEquals(changes.associate { it.field to it.hlc.encode() }, clocks)
        assertEquals<List<String?>>(listOf(d.clock.nowMillis().toString()), d.db.driver.column("SELECT updated_at FROM task WHERE id = 't1'"))
    }

    @Test
    fun notesChangesCarryTheFieldsPreviousHlcAsBase() {
        val d = Device("Mac")
        d.edit(newTask("t1"))
        val first = d.edit(taskText("t1", "notes_md", "one")).single()
        val second = d.edit(taskText("t1", "notes_md", "two")).single()
        assertEquals(Hlc.ZERO, first.baseHlc, "no clock yet reads as zero")
        assertEquals(first.hlc, second.baseHlc)
        assertEquals(listOf(Hlc.ZERO.encode(), first.hlc.encode()), d.db.driver.column("SELECT base_hlc FROM change_log WHERE field = 'notes_md' ORDER BY seq"))
    }

    @Test
    fun aBadEditWritesNothing() {
        val d = Device("Mac")
        val before = d.dump()
        assertFailsWith<IllegalArgumentException> { d.edit(newTask("t1") + taskText("t1", "local_id", "x")) }
        assertFailsWith<IllegalArgumentException> { d.edit(newTask("t1") + taskText("t1", "priority", "high")) }
        assertFailsWith<IllegalArgumentException> { d.edit(newTask("t1") + taskText("t1", "title", null)) }
        assertFailsWith<IllegalArgumentException> { d.edit(FieldEdit.text("tag", "x", "name", "y")) }
        assertEquals(before, d.dump())
        assertEquals(listOf("0"), d.db.driver.column("SELECT count(*) FROM change_log"))
    }

    @Test
    fun aRestartedEngineStampsAboveEverythingStored() {
        val clock = TestClock(5_000_000)
        val driver = testDriver()
        val db = LocalDatabase.open(driver, clock)
        val engine = ChangeEngine(db, clock, TimeZone.UTC)
        val remote = Hlc(9_000_000, 7, "other")
        engine.applyRemote(listOf(Change("task", "t1", "title", "\"x\"", remote)))

        // The wall clock is behind the stored stamp, as after a clock correction.
        val restarted = ChangeEngine(LocalDatabase.open(driver, clock), clock, TimeZone.UTC)
        val local = restarted.write(listOf(taskText("t1", "title", "y"))).single()
        assertTrue(local.hlc > remote, "$local should beat $remote")
        assertEquals("y", LocalDatabase.open(driver, clock).queries.inspectQueries.taskById("t1").executeAsOne().title)
    }

    @Test
    fun applyingReceivesEveryStampEvenIgnoredOnes() {
        val d = Device("Mac", startMillis = 1_000)
        d.edit(taskText("t1", "title", "mine"))
        // One stamp far ahead of the local wall clock, one older than anything local.
        val ahead = Hlc(2_000_000, 3, "zzz")
        val stale = Hlc(0, 1, "aaa")
        val result = d.engine.applyRemote(listOf(Change("task", "t1", "sort_key", "\"b\"", ahead), Change("task", "t9", "title", "\"t\"", stale)))
        assertEquals(2, result.applied)
        assertTrue(d.engine.hlc.current() > ahead)
        assertTrue(d.edit(taskText("t1", "title", "later")).single().hlc > ahead)
    }

    @Test
    fun unknownTablesAndFieldsAreSkipped() {
        val d = Device("Mac")
        val stamp = Hlc(1_763_800_000_000, 0, "other")
        val result = d.engine.applyRemote(
            listOf(
                Change("tag", "x", "name", "\"y\"", stamp),
                Change("task", "t1", "colour_v9", "\"red\"", stamp),
                Change("task", "t1", "title", "\"known\"", stamp),
            ),
        )
        assertEquals(1, result.applied)
        assertEquals(2, result.unknown)
        assertEquals("known", d.task("t1").title)
        assertEquals(listOf("title"), d.db.driver.column("SELECT field FROM field_clock WHERE row_id = 't1'"))
    }

    @Test
    fun malformedRemoteValuesBecomeTheDefaultButKeepTheirClock() {
        val d = Device("Mac")
        val stamp = Hlc(1_763_800_000_000, 0, "other")
        d.engine.applyRemote(
            listOf(
                Change("task", "t1", "title", "{\"oops\":1}", stamp),
                Change("task", "t1", "priority", "\"urgent\"", stamp),
                Change("task", "t1", "due_time", "1.5", stamp),
            ),
        )
        val row = d.row("t1")
        assertEquals("", row.title)
        assertEquals(0, row.priority)
        assertNull(row.due_time)
        assertEquals(3, d.db.driver.column("SELECT field FROM field_clock WHERE row_id = 't1'").size)
    }

    @Test
    fun remoteChangesAreNotLogged() {
        val a = Device("A")
        val b = Device("B")
        val changes = a.edit(newTask("t1"))
        b.engine.applyRemote(changes)
        assertEquals(listOf("0"), b.db.driver.column("SELECT count(*) FROM change_log"))
        assertTrue(b.engine.pending(0).changes.isEmpty())
    }

    @Test
    fun listenersHearAboutWritesOnlyAfterCommit() {
        val d = Device("Mac")
        val heard = mutableListOf<String>()
        d.db.driver.addListener("task", "list") {
            // The row is already visible when the listener runs.
            heard += d.db.driver.column("SELECT count(*) FROM task").single()!!
        }
        d.edit(newTask("t1"))
        d.engine.applyRemote(listOf(Change("task", "t2", "title", "\"r\"", Hlc(1_763_800_000_000, 0, "other"))))
        assertEquals(listOf("1", "2"), heard)
    }

    @Test
    fun pendingCollapsesEachFieldToItsLatestChange() {
        val d = Device("Mac")
        d.edit(newTask("t1"))
        d.advance()
        val renames = d.edit(taskText("t1", "title", "b")) + d.edit(taskText("t1", "title", "c"))
        val notes = d.edit(taskText("t1", "notes_md", "n1")) + d.edit(taskText("t1", "notes_md", "n2"))

        val all = d.engine.pending(0)
        assertEquals(listOf("list_id", "parent_id", "sort_key", "title", "notes_md"), all.changes.map { it.field })
        assertEquals(renames.last(), all.changes.single { it.field == "title" })
        assertEquals(notes.last().copy(baseHlc = Hlc.ZERO), all.changes.single { it.field == "notes_md" }, "keeps the run's first base")
        assertEquals(8, all.throughSeq)

        val rest = d.engine.pending(7)
        assertEquals(listOf("notes_md"), rest.changes.map { it.field })
        assertEquals(notes[0].hlc, rest.changes.single().baseHlc, "a cursor inside the run starts the run there")
        assertEquals(Outgoing(emptyList(), 8), d.engine.pending(8))
    }

    @Test
    fun dumpIsCanonicalAndOptionallyShowsClocks() {
        val d = Device("Mac")
        d.edit(newTask("t1", title = "Hi"))
        val dump = d.engine.dump().lines()
        assertEquals("list ${Seeds.INBOX_ID} name=\"Inbox\" color=\"sky\" icon=null sort_key=\"a0\" is_inbox=1 deleted_at=null clear_completed=null", dump[0])
        // Then the seeded statuses and the Inbox's two list_status rows (D33), then tasks.
        val task = dump.indexOfFirst { it.startsWith("task ") }
        assertEquals(1 + 9 + 2, task)
        assertTrue(dump[task].startsWith("task t1 list_id=\"${Seeds.INBOX_ID}\" parent_id=null title=\"Hi\" notes_md=null priority=0"), dump[task])
        val clocked = d.engine.dump(withClocks = true).lines()
        assertTrue("name=\"Inbox\"@${Hlc.ZERO.encode()}" in clocked[0], clocked[0])
        assertTrue("priority=0@${Hlc.ZERO.encode()}" in clocked[task], "unwritten fields read as zero: ${clocked[task]}")
    }
}
