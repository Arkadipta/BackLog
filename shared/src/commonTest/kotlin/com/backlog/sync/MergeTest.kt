package com.backlog.sync

import com.backlog.db.Seeds
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Spec, Sync › Merge rules: per-field last-write-wins, sticky deletes, idempotent apply. */
class MergeTest {
    private fun pair(): Triple<Relay, Device, Device> {
        val relay = Relay()
        val a = Device("Mac")
        val b = Device("Phone")
        a.edit(newTask("t1", title = "Call the bank"))
        relay.settle(a, b)
        a.advance()
        b.advance()
        return Triple(relay, a, b)
    }

    @Test
    fun renameOnOneDeviceAndCompleteOnTheOtherKeepsBoth() {
        val (relay, a, b) = pair()
        a.edit(taskText("t1", "title", "Call the bank about the mortgage"))
        b.edit(taskInt("t1", "completed_at", b.clock.nowMillis()))
        relay.settle(a, b)

        for (d in listOf(a, b)) {
            assertEquals("Call the bank about the mortgage", d.task("t1").title, "$d")
            assertEquals(b.clock.nowMillis(), d.task("t1").completedAt, "$d")
        }
        assertConverged(a, b)
    }

    @Test
    fun aDeleteIsStickyAndOnlyANewerRestoreBringsTheRowBack() {
        val (relay, a, b) = pair()
        a.advance(5_000)
        val deletedAt = a.clock.nowMillis()
        a.edit(taskInt("t1", "deleted_at", deletedAt))
        // B, offline with an earlier clock, renames the task and also "restores" it.
        b.edit(taskText("t1", "title", "Renamed on the phone"), taskInt("t1", "deleted_at", null))
        relay.settle(a, b)

        for (d in listOf(a, b)) {
            assertEquals(deletedAt, d.row("t1").deleted_at, "$d: the older restore loses")
            assertEquals("Renamed on the phone", d.row("t1").title, "$d: other fields still merge")
        }
        assertConverged(a, b)

        b.clock.set(a.clock.nowMillis() + 60_000)
        b.edit(taskInt("t1", "deleted_at", null))
        relay.settle(a, b)
        for (d in listOf(a, b)) assertNull(d.row("t1").deleted_at, "$d: the newer restore wins")
        assertConverged(a, b)
    }

    @Test
    fun equalWallTimesAreDecidedByDeviceId() {
        val (relay, a, b) = pair()
        val now = 1_763_900_000_000
        a.clock.set(now)
        b.clock.set(now)
        val fromA = a.edit(taskText("t1", "title", "from Mac")).single()
        val fromB = b.edit(taskText("t1", "title", "from Phone")).single()
        assertEquals(fromA.hlc.wallMillis, fromB.hlc.wallMillis)
        assertEquals(fromA.hlc.counter, fromB.hlc.counter)
        assertNotEquals(a.id, b.id)

        relay.settle(a, b)
        val expected = if (a.id > b.id) "from Mac" else "from Phone"
        for (d in listOf(a, b)) assertEquals(expected, d.task("t1").title, "$d")
        assertConverged(a, b)
    }

    /** A batch with creates, repeated edits to one field, notes, a sub-task and a delete. */
    private fun busyBatch(a: Device): List<Change> = buildList {
        addAll(a.edit(newList("l1", "Errands")))
        addAll(a.edit(newTask("t2", "Groceries", list = "l1")))
        addAll(a.edit(newTask("s1", "Milk", list = "l1", parent = "t2")))
        a.advance()
        addAll(a.edit(taskText("t2", "title", "Groceries for Sunday")))
        addAll(a.edit(taskText("t2", "title", "Groceries, Sunday")))
        addAll(a.edit(taskText("t2", "notes_md", "- oat milk\n- bread")))
        addAll(a.edit(taskInt("t2", "priority", 2), taskText("t2", "due_date", "2026-11-22"), taskInt("t2", "due_time", 9 * 60L)))
        a.advance()
        addAll(a.edit(taskInt("s1", "completed_at", a.clock.nowMillis())))
        addAll(a.edit(taskText("t1", "title", "Call the bank (done)"), taskInt("t1", "deleted_at", a.clock.nowMillis())))
    }

    @Test
    fun replayingABatchTwiceEqualsApplyingItOnce() {
        val (relay, a, _) = pair()
        val base = Device("base")
        relay.settle(base)
        val twice = Device("twice")
        relay.settle(twice)
        val batch = busyBatch(a)

        val first = base.engine.applyRemote(batch)
        assertEquals(batch.size, first.applied)
        twice.engine.applyRemote(batch)
        val again = twice.engine.applyRemote(batch)
        assertEquals(0, again.applied)
        assertEquals(batch.size, again.ignored)
        assertTrue(again.localChanges.isEmpty())

        assertConverged(base, twice)
        assertEquals(a.dump(withClocks = true), base.dump(withClocks = true))
    }

    @Test
    fun batchesInReverseOrShuffledOrderConverge() {
        val (relay, a, _) = pair()
        val batch = busyBatch(a)
        val inOrder = Device("in order").also { relay.settle(it) }
        val reversed = Device("reversed").also { relay.settle(it) }
        inOrder.engine.applyRemote(batch)
        reversed.engine.applyRemote(batch.reversed())
        assertConverged(inOrder, reversed)

        // Split into small batches that arrive out of order, as pages of a pull might.
        val random = Random(42)
        repeat(5) { round ->
            val shuffled = Device("shuffled $round").also { relay.settle(it) }
            for (chunk in batch.shuffled(random).chunked(3).shuffled(random)) shuffled.engine.applyRemote(chunk)
            assertConverged(inOrder, shuffled)
        }
        assertEquals(a.dump(withClocks = true), inOrder.dump(withClocks = true))
    }

    @Test
    fun manyRandomConcurrentEditsConverge() {
        val relay = Relay()
        val devices = listOf(Device("A"), Device("B"), Device("C"))
        val random = Random(7)
        val fields = listOf("title", "priority", "due_date", "completed_at", "sort_key", "deleted_at")
        devices[0].edit((1..5).flatMap { newTask("t$it") })
        relay.settle(*devices.toTypedArray())

        repeat(30) { step ->
            val d = devices[random.nextInt(devices.size)]
            d.advance(random.nextLong(0, 3_000))
            val id = "t${random.nextInt(1, 6)}"
            when (val f = fields[random.nextInt(fields.size)]) {
                "title", "due_date", "sort_key" -> d.edit(taskText(id, f, if (f == "due_date") "2026-12-${10 + step % 9}" else "$f $step ${d.name}"))
                "deleted_at" -> d.edit(taskInt(id, f, if (random.nextBoolean()) null else d.clock.nowMillis()))
                else -> d.edit(taskInt(id, f, random.nextLong(0, 4)))
            }
            if (random.nextInt(4) == 0) devices[random.nextInt(devices.size)].sync(relay)
        }
        relay.settle(*devices.toTypedArray())
        assertConverged(devices[0], devices[1])
        assertConverged(devices[1], devices[2])
    }

    @Test
    fun aTaskCanArriveBeforeItsList() {
        val (relay, a, b) = pair()
        a.edit(newList("l1", "Work"))
        a.edit(newTask("t2", list = "l1"))
        a.push(relay)
        val onlyTask = relay.pull(0).first.filter { it.tbl == "task" && it.rowId == "t2" }
        val result = b.engine.applyRemote(onlyTask)
        assertTrue(result.repairs.isEmpty(), "a list that hasn't arrived isn't treated as deleted")
        assertEquals("l1", b.task("t2").listId)
        relay.settle(a, b)
        assertConverged(a, b)
        assertEquals(listOf(Seeds.INBOX_ID, "l1"), b.db.queries.inspectQueries.liveLists().executeAsList().map { it.id })
    }
}
