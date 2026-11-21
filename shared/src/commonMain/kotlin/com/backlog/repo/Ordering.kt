package com.backlog.repo

import com.backlog.order.FractionalIndex

/** A row's place among its siblings. */
internal data class Sibling(val id: String, val sortKey: String)

/**
 * Picks `sort_key`s for placing one row among its siblings, ordered by
 * (`sort_key`, `id`) (D8). Usually only the moved row gets a new key.
 */
internal object Ordering {
    /** A key after every sibling. */
    fun atEnd(siblings: List<Sibling>, movingId: String): Map<String, String> {
        val others = siblings.filter { it.id != movingId }
        if (siblings.lastOrNull()?.id == movingId) return emptyMap()
        return place(others, movingId, others.size)
    }

    /**
     * Keys that put [movingId] right after [afterId] among [siblings], or
     * first when [afterId] is null. [siblings] is in display order and may
     * include [movingId].
     *
     * @throws IllegalArgumentException if [afterId] isn't a sibling.
     */
    fun after(siblings: List<Sibling>, movingId: String, afterId: String?): Map<String, String> {
        require(afterId != movingId) { "can't place $movingId after itself" }
        val others = siblings.filter { it.id != movingId }
        val index = if (afterId == null) 0 else others.indexOfFirst { it.id == afterId } + 1
        require(index > 0 || afterId == null) { "$afterId isn't a sibling of $movingId" }
        // Already there: the order holds, so nothing needs writing.
        if (siblings.indexOfFirst { it.id == movingId }.let { it >= 0 && it == index }) return emptyMap()
        return place(others, movingId, index)
    }

    /**
     * Keys for the moving row at [index] of [others], and for any rows that
     * must move with it:
     * - Two devices can give siblings equal keys (D8). If the row before the
     *   gap shares its key with the rows after it, no key fits between them,
     *   so those rows get new keys after the moving one.
     * - A malformed key (only possible from a buggy or partial remote row)
     *   makes every sibling get a fresh key, in the new order.
     */
    private fun place(others: List<Sibling>, movingId: String, index: Int): Map<String, String> {
        if (others.any { !FractionalIndex.isValidKey(it.sortKey) }) {
            val order = others.map { it.id }.toMutableList().apply { add(index, movingId) }
            val keys = FractionalIndex.keysBetween(null, null, order.size)
            return order.zip(keys).filter { (id, key) -> id == movingId || others.first { it.id == id }.sortKey != key }.toMap()
        }
        val lo = others.getOrNull(index - 1)?.sortKey
        val tied = if (lo == null) emptyList() else others.drop(index).takeWhile { it.sortKey == lo }
        val hi = others.getOrNull(index + tied.size)?.sortKey
        val keys = FractionalIndex.keysBetween(lo, hi, 1 + tied.size)
        return buildMap {
            put(movingId, keys[0])
            tied.forEachIndexed { i, s -> put(s.id, keys[i + 1]) }
        }
    }
}
