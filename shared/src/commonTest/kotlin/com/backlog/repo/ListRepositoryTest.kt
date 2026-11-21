package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.db.rows
import com.backlog.model.ListColor
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ListRepositoryTest {
    @Test
    fun newListsGoToTheEndWithEveryFieldWritten() = runTest {
        val f = RepoFixture()
        val a = f.lists.create("  Work ", ListColor.CORAL, "briefcase").id
        val b = f.lists.create("Home").id
        val c = f.lists.create("Errands", icon = " ").id
        assertEquals(listOf(Seeds.INBOX_ID, a, b, c), f.listOrder())
        assertEquals("Work", f.list(a).name)
        assertEquals("coral", f.list(a).color)
        assertEquals("briefcase", f.list(a).icon)
        assertNull(f.list(c).icon, "a blank icon is no icon")
        val fields = f.db.driver.rows("SELECT field FROM change_log WHERE row_id = ? ORDER BY seq", 1, b).map { it[0] }
        assertEquals(listOf("name", "color", "icon", "sort_key", "is_inbox"), fields)
    }

    @Test
    fun renameColourAndIconChangeOneFieldEach() = runTest {
        val f = RepoFixture()
        val id = f.lists.create("Work").id
        f.lists.rename(id, "Office")
        f.lists.setColor(id, ListColor.VIOLET)
        f.lists.setIcon(id, "building")
        f.lists.setIcon(id, null)
        val row = f.list(id)
        assertEquals(listOf("Office", "violet", null), listOf(row.name, row.color, row.icon))
        assertFailsWith<IllegalArgumentException> { f.lists.rename(id, "   ") }
        assertFailsWith<IllegalArgumentException> { f.lists.rename("missing", "x") }
    }

    @Test
    fun reorderMovesAListToTheTopBetweenOthersOrToTheEnd() = runTest {
        val f = RepoFixture()
        val (a, b, c) = listOf("A", "B", "C").map { f.lists.create(it).id }
        f.lists.reorder(c, null)
        assertEquals(listOf(c, Seeds.INBOX_ID, a, b), f.listOrder())
        f.lists.reorder(b, c)
        assertEquals(listOf(c, b, Seeds.INBOX_ID, a), f.listOrder())
        f.lists.reorder(c, a)
        assertEquals(listOf(b, Seeds.INBOX_ID, a, c), f.listOrder())
        assertFailsWith<IllegalArgumentException> { f.lists.reorder(a, "not-a-list") }
        assertFailsWith<IllegalArgumentException> { f.lists.reorder(a, a) }
    }

    @Test
    fun theInboxCantBeDeleted() = runTest {
        val f = RepoFixture()
        val before = f.dump()
        assertFailsWith<IllegalArgumentException> { f.lists.delete(Seeds.INBOX_ID) }
        assertEquals(before, f.dump())
        assertEquals(0, f.logSize())
    }

    @Test
    fun deletingAListTombstonesItsTasksAndSubTasksAndUndoRestoresExactlyThose() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val p = f.tasks.create(work, TaskDraft("P")).id
        val c1 = f.tasks.createSubtask(p, "C1").id
        val c2 = f.tasks.createSubtask(p, "C2").id
        val q = f.tasks.create(work, TaskDraft("Q")).id
        val gone = f.tasks.create(work, TaskDraft("Deleted earlier")).id
        val inbox = f.tasks.create(Seeds.INBOX_ID, TaskDraft("Elsewhere")).id
        f.tasks.delete(gone)
        f.tasks.delete(c2)
        val earlier = f.task(gone).deleted_at
        f.tick()

        val undo = f.lists.delete(work)
        val stamp = f.clock.nowMillis()
        assertEquals(stamp, f.list(work).deleted_at)
        for (id in listOf(p, c1, q)) assertEquals(stamp, f.task(id).deleted_at, id)
        assertEquals(earlier, f.task(gone).deleted_at, "an earlier tombstone keeps its time")
        assertEquals(earlier, f.task(c2).deleted_at)
        assertNull(f.task(inbox).deleted_at)
        assertEquals(4, undo.edits.size, "the list, P, C1 and Q")

        f.tick()
        f.history.undo(undo)
        assertNull(f.list(work).deleted_at)
        for (id in listOf(p, c1, q)) assertNull(f.task(id).deleted_at, id)
        assertEquals(earlier, f.task(gone).deleted_at, "undo leaves rows the delete didn't touch")
        assertEquals(earlier, f.task(c2).deleted_at)
    }

    @Test
    fun aDeletedListTakesNoMoreWrites() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        f.lists.delete(work)
        assertFailsWith<IllegalArgumentException> { f.lists.rename(work, "x") }
        assertFailsWith<IllegalArgumentException> { f.lists.delete(work) }
        assertFailsWith<IllegalArgumentException> { f.tasks.create(work, TaskDraft("x")) }
        assertTrue(f.listOrder() == listOf(Seeds.INBOX_ID))
    }
}
