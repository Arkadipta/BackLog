package com.backlog.app

import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.model.ListContents
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 5.4: a row closed from a list stays a moment before it moves, the "all clear", and "Remove animations". */
@RunWith(AndroidJUnit4::class)
class MotionTest : AppHarness() {
    private val inbox get() = lists().first { it.isInbox }.id

    private fun add(title: String) = runBlocking { data.tasks.create(inbox, TaskDraft(title)).id }
    private fun contents(): ListContents = runBlocking { data.tasks.listContents(inbox).first()!! }
    private fun completed() = contents().completed.map { it.task.title }

    private fun launchInbox() {
        launch()
        shown("Inbox").performClick()
        eventually { !onHome() }
    }

    private fun tick(title: String) = compose.onNodeWithContentDescription("Complete “$title”").performClick()

    /** Waits in real time, for the write, which runs off the main thread whatever the test clock does. */
    private fun waitForWrite(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "the write didn't land" }
            Thread.sleep(20)
        }
    }

    @Test fun aTickedRowStaysInPlaceShownDoneThenMovesToCompleted() {
        add("Book flights")
        add("Call the bank")
        add("Water the plants")
        launchInbox()
        shown("Call the bank")
        compose.mainClock.autoAdvance = false
        try {
            tick("Call the bank")
            waitForWrite { completed() == listOf("Call the bank") }
            compose.mainClock.advanceTimeBy(200)
            // Saved, but still among the open tasks, drawn done, and no Completed group yet.
            compose.onNodeWithContentDescription("Mark “Call the bank” as not done").assertIsDisplayed()
            assertFalse("not in the Completed group yet", isShown("Completed"))
            compose.mainClock.advanceTimeBy(1_000)
            assertTrue("it moved to the Completed group", isShown("Completed"))
            assertFalse("which is folded", isShown("Call the bank"))
            assertTrue(isShown("2 open · 1 done"))
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun untickingWhileItStaysKeepsItOpen() {
        add("Book flights")
        add("Call the bank")
        launchInbox()
        shown("Call the bank")
        tick("Call the bank")
        compose.onNodeWithContentDescription("Mark “Call the bank” as not done").performClick()
        eventually { contents().open.any { it.task.title == "Call the bank" } && completed().isEmpty() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithContentDescription("Complete “Call the bank”").assertIsDisplayed()
        assertFalse(isShown("Completed"))
    }

    @Test fun closingTheLastTaskShowsTheAllClearOnceADay() {
        add("Book flights")
        launchInbox()
        tick("Book flights")
        shown("All clear")
        assertFalse(isShown("No open tasks"))
        assertEquals(listOf("Book flights"), completed())

        // Today's has been shown for the Inbox, so the next time it's the plain empty state.
        add("Pack")
        shown("Pack")
        gone("All clear")
        tick("Pack")
        shown("No open tasks")
        assertFalse(isShown("All clear"))
    }

    @Test fun withRemoveAnimationsARowStillMovesAndTheAllClearShows() {
        val before = shell("settings get global animator_duration_scale").trim().toFloatOrNull()
        shell("settings put global animator_duration_scale 0")
        try {
            add("Book flights")
            add("Call the bank")
            launchInbox()
            tick("Call the bank")
            shown("Completed")
            gone("Call the bank")
            tick("Book flights")
            shown("All clear")
            assertEquals(listOf("Book flights", "Call the bank"), completed().sorted())
        } finally {
            shell(if (before == null) "settings delete global animator_duration_scale" else "settings put global animator_duration_scale $before")
        }
    }

    private fun shell(command: String): String {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText() }
    }
}
