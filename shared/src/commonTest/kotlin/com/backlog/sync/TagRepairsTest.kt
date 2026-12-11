package com.backlog.sync

import com.backlog.id.UuidV7Generator
import com.backlog.id.uuidV7Timestamp
import com.backlog.time.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** D31's repairs, on their own: the pure planner. */
class TagRepairsTest {
    private val ids = UuidV7Generator(TestClock(1_763_700_000_000))
    private val first = ids.next()
    private val second = ids.next()

    private fun c(id: String, name: String, deleted: Long? = null) = RepairContext(id, name, deleted)

    private fun l(task: String, context: String, deleted: Long? = null) = RepairLink(TagIds.link(task, context), task, context, deleted)

    @Test
    fun distinctNamesAndLiveLinksNeedNoRepair() {
        val plan = TagRepairs.plan(listOf(c(first, "Errands"), c(second, "Calls")), listOf(l("t1", first), l("t2", second), l("t3", first, deleted = 5)))
        assertEquals(emptyList(), plan.edits)
        assertEquals(setOf("t1", "t2"), plan.linkedTasks)
    }

    @Test
    fun theSameNameIgnoringCaseMergesIntoTheLowestIdAndItsLinksMove() {
        assertTrue(first < second)
        val plan = TagRepairs.plan(
            listOf(c(second, " errands"), c(first, "Errands")),
            // t1 has both, so one link stays; t2 had only the merged one; t3's link was removed already.
            listOf(l("t1", first), l("t1", second), l("t2", second), l("t3", second, deleted = 5)),
        )
        val at = uuidV7Timestamp(second)
        val moved = TagIds.link("t2", first)
        assertEquals(
            listOf(
                FieldEdit.integer("context", second, "deleted_at", at),
                FieldEdit.integer("task_context", TagIds.link("t1", second), "deleted_at", at),
                FieldEdit.integer("task_context", TagIds.link("t2", second), "deleted_at", at),
                FieldEdit.text("task_context", moved, "task_id", "t2"),
                FieldEdit.text("task_context", moved, "context_id", first),
                FieldEdit.integer("task_context", moved, "deleted_at", null),
            ).sortedBy { it.toString() },
            plan.edits.sortedBy { it.toString() },
        )
        assertEquals(setOf("t1", "t2"), plan.linkedTasks)
    }

    @Test
    fun aRemovedLinkToTheSurvivorComesBackWhenItsTaskHadTheMergedOne() {
        val plan = TagRepairs.plan(listOf(c(first, "Errands"), c(second, "errands")), listOf(l("t1", first, deleted = 5), l("t1", second)))
        assertTrue(FieldEdit.integer("task_context", TagIds.link("t1", first), "deleted_at", null) in plan.edits)
        assertEquals(setOf("t1"), plan.linkedTasks)
    }

    @Test
    fun aLinkToADeletedContextMovesToTheLiveOneWithItsNameOrIsTombstoned() {
        // Merged away earlier, and a late link to it from an offline device.
        val merged = TagRepairs.plan(listOf(c(first, "Errands"), c(second, "errands", deleted = 9)), listOf(l("t1", second)))
        assertEquals(
            setOf(
                FieldEdit.integer("task_context", TagIds.link("t1", second), "deleted_at", 9),
                FieldEdit.text("task_context", TagIds.link("t1", first), "task_id", "t1"),
                FieldEdit.text("task_context", TagIds.link("t1", first), "context_id", first),
                FieldEdit.integer("task_context", TagIds.link("t1", first), "deleted_at", null),
            ),
            merged.edits.toSet(),
        )
        // Deleted, with no other context of that name: the link goes, with the context's deleted_at.
        val deleted = TagRepairs.plan(listOf(c(first, "Errands", deleted = 9)), listOf(l("t1", first)))
        assertEquals(listOf(FieldEdit.integer("task_context", TagIds.link("t1", first), "deleted_at", 9)), deleted.edits)
        assertEquals(emptySet(), deleted.linkedTasks)
    }

    @Test
    fun aContextThatHasntArrivedIsLeftAlone() {
        val plan = TagRepairs.plan(emptyList(), listOf(l("t1", first)))
        assertEquals(emptyList(), plan.edits)
        assertEquals(emptySet(), plan.linkedTasks, "not counted for D14's promotion until it lands")
    }

    @Test
    fun aMergedContextWithoutAUuidV7IdGetsZero() {
        val plan = TagRepairs.plan(listOf(c("a", "Errands"), c("b", "errands")), emptyList())
        assertEquals(listOf(FieldEdit.integer("context", "b", "deleted_at", 0)), plan.edits)
    }

    @Test
    fun theRepairIsIdempotent() {
        val contexts = listOf(c(first, "Errands"), c(second, "ERRANDS"))
        val links = listOf(l("t1", second), l("t2", first))
        val plan = TagRepairs.plan(contexts, links)
        // Apply the edits to the inputs and plan again: nothing left to do.
        val values = plan.edits.groupBy { it.rowId }
        fun deletedAt(id: String, old: Long?) = values[id]?.lastOrNull { it.field == "deleted_at" }?.value?.let { (it as? FieldValue.Integer)?.value } ?: if (values[id]?.any { it.field == "deleted_at" } == true) null else old
        val contexts2 = contexts.map { it.copy(deletedAt = deletedAt(it.id, it.deletedAt)) }
        val links2 = links.map { it.copy(deletedAt = deletedAt(it.id, it.deletedAt)) } +
            plan.edits.filter { it.tbl == "task_context" && it.field == "task_id" }.map { e ->
                val ctx = plan.edits.first { it.rowId == e.rowId && it.field == "context_id" }.value as FieldValue.Text
                RepairLink(e.rowId, (e.value as FieldValue.Text).value, ctx.value, null)
            }
        assertEquals(emptyList(), TagRepairs.plan(contexts2, links2).edits)
    }
}
