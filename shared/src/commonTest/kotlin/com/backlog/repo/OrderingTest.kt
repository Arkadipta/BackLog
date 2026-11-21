package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.sync.newTask
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Placing rows among siblings ordered by (sort_key, id), equal keys included (D8). */
class OrderingTest {
    private fun s(id: String, key: String) = Sibling(id, key)

    /** The siblings' order once [keys] are applied. */
    private fun reorder(siblings: List<Sibling>, keys: Map<String, String>, moving: Sibling? = null): List<String> =
        (siblings + listOfNotNull(moving)).distinctBy { it.id }
            .map { Sibling(it.id, keys[it.id] ?: it.sortKey) }
            .sortedWith(compareBy({ it.sortKey }, { it.id }))
            .map { it.id }

    @Test
    fun onlyTheMovedRowGetsAKeyWhenThereIsRoom() {
        val sibs = listOf(s("a", "a0"), s("b", "a1"), s("c", "a2"))
        val keys = Ordering.after(sibs, "c", "a")
        assertEquals(setOf("c"), keys.keys)
        assertEquals(listOf("a", "c", "b"), reorder(sibs, keys))
        assertEquals(listOf("c", "a", "b"), reorder(sibs, Ordering.after(sibs, "c", null)))
        assertEquals(listOf("b", "c", "a"), reorder(sibs, Ordering.after(sibs, "a", "c")))
    }

    @Test
    fun equalKeysAfterTheGapAreRekeyedAfterTheMovedRow() {
        // Two devices inserted b and c at the same spot, so both have a1.
        val sibs = listOf(s("a", "a0"), s("b", "a1"), s("c", "a1"), s("d", "a2"))
        val keys = Ordering.after(sibs, "d", "b")
        assertEquals(setOf("d", "c"), keys.keys)
        assertEquals(listOf("a", "b", "d", "c"), reorder(sibs, keys))
        // Only the row before the gap's ties move; a tie before it stays.
        val front = Ordering.after(sibs, "a", "c")
        assertEquals(setOf("a"), front.keys)
        assertEquals(listOf("b", "c", "a", "d"), reorder(sibs, front))
    }

    @Test
    fun aMalformedKeyRekeysEverySibling() {
        val sibs = listOf(s("x", ""), s("a", "a0"), s("b", "a1"))
        val keys = Ordering.after(sibs, "b", null)
        assertEquals(listOf("b", "x", "a"), reorder(sibs, keys))
        assertTrue(keys.values.all { it.isNotEmpty() })
        assertEquals(listOf("x", "a", "b", "n"), reorder(sibs, Ordering.atEnd(sibs, "n"), Sibling("n", "")))
    }

    @Test
    fun atEndAndAlreadyInPlaceWriteNothingNew() {
        val sibs = listOf(s("a", "a0"), s("b", "a1"))
        assertEquals(emptyMap(), Ordering.atEnd(sibs, "b"))
        assertEquals(emptyMap(), Ordering.after(sibs, "b", "a"))
        assertEquals(emptyMap(), Ordering.after(sibs, "a", null))
        assertEquals(listOf("a", "b", "n"), reorder(sibs, Ordering.atEnd(sibs, "n"), Sibling("n", "")))
        assertEquals(mapOf("n" to "a0"), Ordering.atEnd(emptyList(), "n"))
    }

    @Test
    fun theRepositoryReordersAcrossTiedKeysFromAMerge() = runTest {
        val f = RepoFixture()
        // As if two devices had each added a task at the end: equal keys.
        f.engine.write(newTask("t1", sortKey = "a1") + newTask("t2", sortKey = "a1") + newTask("t0", sortKey = "a0"))
        assertEquals(listOf("t0", "t1", "t2"), f.order(Seeds.INBOX_ID))
        val undo = f.tasks.reorder("t0", "t1")
        assertEquals(listOf("t1", "t0", "t2"), f.order(Seeds.INBOX_ID))
        assertEquals(2, undo.edits.size, "t0 and the tied t2 got new keys")
    }
}
