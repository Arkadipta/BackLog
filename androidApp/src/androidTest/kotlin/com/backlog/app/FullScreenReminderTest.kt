package com.backlog.app

import android.Manifest
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.LocalData
import com.backlog.app.remind.AndroidReminderSystem
import com.backlog.app.remind.ReminderActivity
import com.backlog.app.remind.ReminderIntents
import com.backlog.model.TaskItem
import com.backlog.remind.PlannedReminder
import com.backlog.repo.ReminderSpec
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val MINUTE = 60_000L

/**
 * The full-screen reminder (8.8), started from its own intent, with the real
 * receiver and notifications. So it's the app's own database, not the
 * harness's: it only touches the tasks it adds, and deletes them.
 */
@RunWith(AndroidJUnit4::class)
class FullScreenReminderTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val system = AndroidReminderSystem(context)
    private lateinit var data: LocalData
    private val added = mutableListOf<String>()
    private var scenario: ActivityScenario<ReminderActivity>? = null

    @Before fun open() {
        if (Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        data = runBlocking(Dispatchers.Main) { context.appContainer.graph() }.data
    }

    @After fun tidy() {
        scenario?.close()
        added.forEach { id ->
            system.dismiss("reminder:$id")
            runBlocking { if (task(id) != null) data.tasks.delete(id) }
        }
    }

    /** A task whose reminder has just rung, with its notification up. */
    private fun rung(title: String, vararg subtasks: String): PlannedReminder = runBlocking {
        val inbox = data.lists.lists().first().first { it.list.isInbox }.list.id
        val id = data.tasks.create(inbox, TaskDraft(title)).id
        added += id
        for (subtask in subtasks) data.tasks.createSubtask(id, subtask)
        val at = System.currentTimeMillis() - 1000
        data.tasks.setReminder(id, ReminderSpec.At(at))
        PlannedReminder(id, title, at, null, null).also {
            system.show(it)
            eventually { it.notificationId in system.shownIds() }
        }
    }

    private fun launch(reminder: PlannedReminder) {
        scenario = ActivityScenario.launch(ReminderIntents.fullScreen(context, reminder))
        eventually { isShown(reminder.title) }
    }

    /** Android delivers a later reminder to the one that's up. */
    private fun alsoRing(reminder: PlannedReminder) = context.startActivity(ReminderIntents.fullScreen(context, reminder))

    private fun press(label: String) {
        SystemClock.sleep(500) // past the guard against a double tap
        compose.onNodeWithText(label).performClick()
    }

    private fun task(id: String): TaskItem? = runBlocking { data.tasks.detail(id).first()?.task }
    private fun eventually(condition: () -> Boolean) = compose.waitUntil(10_000, condition)
    private fun isShown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun closed() = eventually { scenario!!.state == Lifecycle.State.DESTROYED }
    private fun cleared(reminder: PlannedReminder) = eventually { reminder.notificationId !in system.shownIds() }

    @Test fun completeDoesTheTaskAndClearsTheNotification() {
        val reminder = rung("Pack", "Passport", "Chargers")
        launch(reminder)
        eventually { isShown("0/2") && isShown("Passport") && isShown("Chargers") }
        press("Complete")
        closed()
        cleared(reminder)
        eventually { task(reminder.taskId)!!.isCompleted }
    }

    @Test fun eachSnoozeClearsTheNotificationAndRingsLater() {
        for ((label, minutes) in listOf("Snooze 10 min" to 10, "Snooze 1 h" to 60)) {
            val reminder = rung("Call bank")
            launch(reminder)
            val before = System.currentTimeMillis()
            press(label)
            closed()
            cleared(reminder)
            fun next() = runBlocking { data.reminders.plan(200) }.upcoming.firstOrNull { it.taskId == reminder.taskId }
            eventually { next() != null }
            assertTrue(label, next()!!.fireAtMillis in (before + minutes * MINUTE)..(System.currentTimeMillis() + minutes * MINUTE))
        }
    }

    @Test fun dismissClearsTheNotificationAndLeavesTheTaskOpen() {
        val reminder = rung("Call bank")
        launch(reminder)
        press("Dismiss")
        closed()
        cleared(reminder)
        assertFalse(task(reminder.taskId)!!.isCompleted)
    }

    @Test fun twoRemindersShowOneAfterTheOther() {
        val first = rung("Call bank")
        val second = rung("Pay rent")
        launch(first)
        alsoRing(second)
        eventually { isShown("1 more reminder after this") }
        assertTrue(isShown("Call bank"))
        // The first is done elsewhere, as after a sync.
        runBlocking { data.tasks.complete(first.taskId) }
        eventually { isShown("Pay rent") && !isShown("Call bank") }
        assertFalse(isShown("1 more reminder after this"))
        press("Dismiss")
        closed()
        assertEquals(emptySet<String>(), system.shownIds().intersect(setOf(first.notificationId, second.notificationId)))
    }

    @Test fun itKeepsItsRemindersThroughARotation() {
        val first = rung("Call bank")
        val second = rung("Pay rent")
        launch(first)
        alsoRing(second)
        eventually { isShown("1 more reminder after this") }
        scenario!!.recreate()
        eventually { isShown("Call bank") && isShown("1 more reminder after this") }
    }
}
