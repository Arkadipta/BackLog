package com.backlog.app

import com.backlog.app.remind.FullScreenChoices
import com.backlog.app.ui.settings.FullScreenCounts
import com.backlog.app.ui.settings.fullScreenDetail
import com.backlog.remind.PlannedReminder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which reminders may open full screen, and what Settings says about it (8.9, D56). */
class FullScreenChoicesTest {
    private fun reminder(list: String?, series: String?) = PlannedReminder("t", "Call bank", 0, null, null, list, series)

    @Test fun itsListOrItsTaskIsEnough() {
        val choices = FullScreenChoices().withList("on", true).withTask("chosen", true)
        assertTrue("the list only", choices.include(reminder("on", "other")))
        assertTrue("the task only", choices.include(reminder("off", "chosen")))
        assertTrue("both", choices.include(reminder("on", "chosen")))
        assertFalse("neither", choices.include(reminder("off", "other")))
        assertFalse("an alarm without the ids", choices.include(reminder(null, null)))
        assertFalse("nothing is on at first", FullScreenChoices().include(reminder("on", "chosen")))
    }

    @Test fun turningOneOffLeavesTheOthers() {
        val choices = FullScreenChoices(setOf("a", "b"), setOf("s", "t"))
        assertEquals(FullScreenChoices(setOf("b"), setOf("s", "t")), choices.withList("a", false))
        assertEquals(FullScreenChoices(setOf("a", "b"), setOf("t")), choices.withTask("s", false))
        // A list's id is never taken for a task's.
        assertEquals(choices, choices.withTask("a", false))
    }

    @Test fun settingsSaysHowManyAreOn() {
        fun text(lists: Int, tasks: Int, waiting: Boolean = false) = fullScreenDetail(FullScreenCounts(lists, tasks), waiting).substringBefore('.')
        assertEquals("Off", text(0, 0))
        assertEquals("On for 1 list", text(1, 0))
        assertEquals("On for 3 tasks", text(0, 3))
        assertEquals("On for 2 lists and 1 task", text(2, 1))
        assertEquals("On for 1 list, but waiting for the permission below", text(1, 0, waiting = true))
    }
}
