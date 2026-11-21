package com.backlog.sync

import com.backlog.db.Seeds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D14: repairs after a merge, and their convergence when both devices make them. */
class RepairsTest {
    // The pure planner ----------------------------------------------------------

    private fun t(id: String, parent: String? = null, list: String = "l", notes: Boolean = false, repeat: Boolean = false, deleted: Long? = null) =
        RepairTask(id, list, parent, notes, repeat, deleted)

    private fun plan(vararg tasks: RepairTask, lists: Map<String, Long?> = mapOf("l" to null, "m" to null)) =
        Repairs.plan(tasks.toList(), lists + (Seeds.INBOX_ID to null), Seeds.INBOX_ID)

    @Test
    fun aValidTreeNeedsNoRepair() {
        assertEquals(emptyList(), plan(t("p"), t("c1", "p"), t("c2", "p"), t("q", list = "m"), t("gone", "p", deleted = 5)))
    }

    @Test
    fun deepChainsFlattenUnderTheRoot() {
        val edits = plan(t("a"), t("b", "a"), t("c", "b"), t("d", "c"))
        assertEquals(
            listOf(FieldEdit.text("task", "c", "parent_id", "a"), FieldEdit.text("task", "d", "parent_id", "a")),
            edits,
        )
    }

    @Test
    fun cyclesBreakAtTheLowestId() {
        assertEquals(listOf(FieldEdit.text("task", "x", "parent_id", null)), plan(t("x", "x")))
        assertEquals(listOf(FieldEdit.text("task", "a", "parent_id", null)), plan(t("b", "a"), t("a", "b")))
        // a -> c -> b -> a: a goes to the top, and c (under b, under a) moves up to a.
        assertEquals(
            listOf(FieldEdit.text("task", "a", "parent_id", null), FieldEdit.text("task", "c", "parent_id", "a")),
            plan(t("a", "c"), t("b", "a"), t("c", "b")),
        )
    }

    @Test
    fun aSubTaskWithNotesSurvivesItsParentsDeletion() {
        val edits = plan(t("p", deleted = 9), t("c", "p", notes = true), t("d", "p"))
        assertEquals(
            listOf(FieldEdit.text("task", "c", "parent_id", null), FieldEdit.integer("task", "d", "deleted_at", 9)),
            edits,
        )
    }

    @Test
    fun aMissingParentOrListIsLeftAlone() {
        assertEquals(emptyList(), plan(t("c", "not-here"), t("d", list = "not-here-either")))
    }

    @Test
    fun aDeletedListSendsTopLevelTasksToTheInboxAndTheirSubTasksFollow() {
        val edits = plan(t("p", list = "gone"), t("c", "p", list = "gone"), t("old", list = "gone", deleted = 3), lists = mapOf("gone" to 7))
        assertEquals(
            listOf(FieldEdit.text("task", "c", "list_id", Seeds.INBOX_ID), FieldEdit.text("task", "p", "list_id", Seeds.INBOX_ID)),
            edits,
        )
    }

    @Test
    fun aHalfDeliveredRowIsNotRepairedAndRepairsCanWaitForTheLastPage() {
        val a = Device("Mac")
        val b = Device("Phone")
        val batch = a.edit(newList("work")) + a.edit(newTask("p", list = "work")) + a.edit(newTask("c", list = "work", parent = "p"))
        // The parent arrives without its list_id: it reads as '' until the rest lands.
        val (early, late) = batch.partition { !(it.rowId == "p" && it.field == "list_id") }
        assertTrue(b.engine.applyRemote(early).repairs.isEmpty(), "c mustn't follow p's default list")
        assertTrue(b.engine.applyRemote(late).repairs.isEmpty())
        assertEquals(a.dump(withClocks = true), b.dump(withClocks = true))

        // A cycle that pulls pages without repairing, then repairs once.
        val c = Device("Spare")
        c.engine.applyRemote(batch)
        val indent = a.edit(taskText("p", "parent_id", "q")) + a.edit(newTask("q", list = "work"))
        assertTrue(c.engine.applyRemote(indent, repair = false).repairs.isEmpty())
        assertEquals("p", c.task("c").parentId, "not repaired yet")
        val repairs = c.engine.repair()
        assertEquals(listOf("parent_id"), repairs.map { it.field })
        assertEquals("q", c.task("c").parentId)
        assertTrue(c.engine.repair().isEmpty(), "a second run has nothing to do")
    }

    // Two devices -----------------------------------------------------------------

    /**
     * Sets up [shared] on both devices, lets each make its offline edit, then
     * has each pull the other's edit before either pushes a repair, so both
     * devices repair. Returns once everything has settled.
     */
    private fun bothRepair(shared: (Device) -> Unit, onA: (Device) -> Unit, onB: (Device) -> Unit): Pair<Device, Device> {
        val relay = Relay()
        val a = Device("Mac")
        val b = Device("Phone")
        shared(a)
        relay.settle(a, b)
        a.advance(1_000)
        onA(a)
        b.advance(2_000)
        onB(b)
        a.push(relay)
        b.push(relay)
        val ra = a.pull(relay)!!
        val rb = b.pull(relay)!!
        assertTrue(ra.repairs.isNotEmpty(), "Mac should repair")
        assertTrue(rb.repairs.isNotEmpty(), "Phone should repair")
        relay.settle(a, b)

        assertConverged(a, b)
        assertIntegrity(a)
        assertIntegrity(b)
        // Settled means settled: another round changes nothing.
        assertEquals(null, a.pull(relay))
        assertEquals(0, a.push(relay) + b.push(relay))
        return a to b
    }

    @Test
    fun aThirdLevelMovesUnderItsGrandparent() {
        val (a, _) = bothRepair(
            shared = { it.edit(newTask("p") + newTask("q")) },
            onA = { it.edit(taskText("p", "parent_id", "q")) },
            onB = { it.edit(newTask("c", parent = "p")) },
        )
        assertEquals("q", a.task("p").parentId)
        assertEquals("q", a.task("c").parentId)
    }

    @Test
    fun aSubTaskWithNotesIsPromoted() {
        val (a, _) = bothRepair(
            shared = { it.edit(newTask("p") + newTask("t")) },
            onA = { it.edit(taskText("t", "parent_id", "p")) },
            onB = { it.edit(taskText("t", "notes_md", "keep me visible")) },
        )
        assertNull(a.task("t").parentId)
        assertEquals("keep me visible", a.task("t").notesMd)
    }

    @Test
    fun aSubTaskWithARepeatRuleIsPromoted() {
        val (a, _) = bothRepair(
            shared = { it.edit(newTask("p") + newTask("t")) },
            onA = { it.edit(taskText("t", "parent_id", "p")) },
            onB = { it.edit(taskText("t", "rrule", "FREQ=WEEKLY")) },
        )
        assertNull(a.task("t").parentId)
        assertEquals("FREQ=WEEKLY", a.task("t").rrule)
    }

    @Test
    fun aSubTaskTakesItsParentsList() {
        val (a, _) = bothRepair(
            shared = { it.edit(newList("work") + newTask("p")) },
            onA = { it.edit(taskText("p", "list_id", "work")) },
            onB = { it.edit(newTask("c", parent = "p")) },
        )
        assertEquals("work", a.task("p").listId)
        assertEquals("work", a.task("c").listId)
    }

    @Test
    fun aTaskInADeletedListMovesToTheInbox() {
        val (a, _) = bothRepair(
            shared = { it.edit(newList("trip") + newTask("old", list = "trip")) },
            onA = {
                val now = it.clock.nowMillis()
                it.edit(FieldEdit.integer("list", "trip", "deleted_at", now), taskInt("old", "deleted_at", now))
            },
            onB = { it.edit(newTask("new", list = "trip") + newTask("step", list = "trip", parent = "new")) },
        )
        assertEquals(Seeds.INBOX_ID, a.task("new").listId)
        assertEquals(Seeds.INBOX_ID, a.task("step").listId)
        assertNull(a.row("new").deleted_at)
        assertTrue(a.row("old").deleted_at != null, "tasks deleted with the list stay deleted")
    }

    @Test
    fun aSubTaskUnderADeletedParentIsDeletedWithIt() {
        var deletedAt = 0L
        val (a, _) = bothRepair(
            shared = { it.edit(newTask("p") + newTask("c1", parent = "p")) },
            onA = {
                deletedAt = it.clock.nowMillis()
                it.edit(taskInt("p", "deleted_at", deletedAt), taskInt("c1", "deleted_at", deletedAt))
            },
            onB = { it.edit(newTask("c2", parent = "p")) },
        )
        assertEquals(deletedAt, a.row("c2").deleted_at)
    }

    @Test
    fun concurrentIndentsThatMakeACycleBreakTheSameWayOnBoth() {
        val (a, _) = bothRepair(
            shared = { it.edit(newTask("x") + newTask("y")) },
            onA = { it.edit(taskText("x", "parent_id", "y")) },
            onB = { it.edit(taskText("y", "parent_id", "x")) },
        )
        assertNull(a.task("x").parentId, "the lower id goes to the top")
        assertEquals("x", a.task("y").parentId)
    }
}
