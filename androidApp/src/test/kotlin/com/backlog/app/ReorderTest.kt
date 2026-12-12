package com.backlog.app.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class ReorderTest {
    private val keys = listOf("a", "b", "c", "d")

    @Test fun placesAfterAndBefore() {
        assertEquals(listOf("b", "c", "a", "d"), placeAfter(keys, "a", "c"))
        assertEquals(listOf("a", "d", "b", "c"), placeBefore(keys, "d", "b"))
        assertEquals(listOf("d", "a", "b", "c"), placeBefore(keys, "d", "a"))
    }

    /** A drag can run again before the next layout, so placing twice must be placing once. */
    @Test fun placingTwiceIsPlacingOnce() {
        val once = placeAfter(keys, "a", "c")
        assertEquals(once, placeAfter(once, "a", "c"))
        val back = placeBefore(keys, "d", "b")
        assertEquals(back, placeBefore(back, "d", "b"))
    }

    @Test fun anUnknownKeyChangesNothing() {
        assertEquals(keys, placeAfter(keys, "x", "a"))
        assertEquals(keys, placeAfter(keys, "a", "x"))
        assertEquals(keys, placeAfter(keys, "a", "a"))
    }

    /** A list that a sync adds during a drag shows at the end instead of vanishing. */
    @Test fun ordersItemsByKeysAndKeepsNewOnes() {
        assertEquals(listOf("c", "a", "b", "d"), keys.inOrder(listOf("c", "a")) { it })
        assertEquals(keys, keys.inOrder(null) { it })
    }
}
