package com.backlog.app.ui.settings

import com.backlog.model.StatusCategory
import com.backlog.model.StatusCategory.ACTIVE
import com.backlog.model.StatusCategory.OPEN
import com.backlog.model.StatusCategory.STALLED
import com.backlog.model.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusMoveTest {
    private fun status(id: String, category: StatusCategory) = TaskStatus(id, id, category, id)
    private val statuses = listOf(
        status("o1", OPEN), status("o2", OPEN),
        status("a1", ACTIVE), status("a2", ACTIVE), status("a3", ACTIVE),
        status("s1", STALLED),
    )

    private fun move(id: String, vararg group: String, of: List<TaskStatus> = statuses) = statusMove(of, id, group.toList())

    @Test fun goesAfterTheOneBeforeItInItsGroup() {
        val move = move("a1", "a2", "a1", "a3")!!
        assertEquals("a2", move.afterId)
        assertEquals(listOf("o1", "o2", "a2", "a1", "a3", "s1"), move.shown.map { it.id })
    }

    @Test fun firstInItsGroupGoesAfterThePreviousGroup() {
        assertEquals("o2", move("a3", "a3", "a1", "a2")!!.afterId)
        assertNull(move("o2", "o2", "o1")!!.afterId)
    }

    @Test fun anUnchangedOrderIsNoMove() = assertNull(move("a2", "a1", "a2", "a3"))

    /** An order made elsewhere may not be grouped; a move still lands right within the group. */
    @Test fun worksWhenTheGlobalOrderIsNotGrouped() {
        val mixed = listOf(status("a1", ACTIVE), status("o1", OPEN), status("a2", ACTIVE))
        val move = move("a2", "a2", "a1", of = mixed)!!
        assertNull(move.afterId)
        assertEquals(listOf("a2", "a1"), move.shown.filter { it.category == ACTIVE }.map { it.id })
    }
}
