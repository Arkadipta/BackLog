package com.backlog.app

import androidx.compose.ui.unit.dp
import com.backlog.app.ui.lists.packLines
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The filter sheet's layout (5.8). The filter's rules moved to the shared
 * module with their tests in 5.13 (`shared/…/model/TaskFilterTest.kt`).
 */
class FilterSheetTest {
    @Test fun statusButtonsWrapIntoLines() {
        assertEquals(listOf(listOf(0, 1, 2, 3)), packLines(listOf(80.dp, 80.dp, 80.dp, 80.dp), 330.dp, 2.dp))
        assertEquals("spread evenly", listOf(listOf(0, 1), listOf(2, 3)), packLines(listOf(100.dp, 100.dp, 100.dp, 100.dp), 310.dp, 2.dp))
        assertEquals(
            "greedily when the even spread doesn't fit",
            listOf(listOf(0, 1, 2), listOf(3)),
            packLines(listOf(10.dp, 10.dp, 150.dp, 200.dp), 310.dp, 2.dp),
        )
        assertEquals("a button wider than the row has a line to itself", listOf(listOf(0), listOf(1)), packLines(listOf(400.dp, 50.dp), 300.dp, 2.dp))
        assertEquals(emptyList<List<Int>>(), packLines(emptyList(), 300.dp, 2.dp))
    }
}
