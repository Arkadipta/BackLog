package com.backlog.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.app.data.AppContainer
import com.backlog.app.data.AppSettings
import com.backlog.app.remind.FullScreenChoices
import com.backlog.app.ui.TaskRoute
import com.backlog.model.Reminder
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val ITEM = "Full-screen reminders"
private const val SWITCH = "Full screen"
private const val DIALOG = "Allow full-screen reminders?"

/** Turning full-screen reminders on for a list and for a task (8.9, D56), with a fake Android that allows them or not. */
@RunWith(AndroidJUnit4::class)
class FullScreenChoiceTest : AppHarness() {
    private val system = FakeReminderSystem()
    private var app: AppContainer? = null
    private val list by lazy { runBlocking { data.lists.create("Groceries").id } }

    @Before fun askNothingElse() {
        settings.askedToNotify = true
    }

    @After fun stop() {
        app?.scope?.cancel()
    }

    private val choices get() = settings.fullScreen.value

    private fun create(title: String, rrule: String? = null): String =
        runBlocking { data.tasks.create(list, TaskDraft(title, dueDate = LocalDate(2027, 1, 4), rrule = rrule)).id }

    private fun openGroceries() {
        list
        app = launch(system)
        shown("Groceries").performClick()
        eventually { !onHome() }
    }

    private fun openMenu() {
        compose.onNodeWithContentDescription("More").performClick()
        shown(ITEM)
    }

    private fun openTask(id: String) {
        if (app == null) app = launch(system)
        app!!.toOpen.value = TaskRoute(id)
        eventually { isShown("Priority") }
    }

    private fun openReminderDialog() {
        compose.onNodeWithText("Reminder").performScrollTo().performClick()
        shown(SWITCH)
    }

    private fun state(text: String) =
        compose.onNode(isToggleable() and hasText(text)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState)

    @Test fun aListIsTurnedOnAndOffInItsMenu() {
        openGroceries()
        openMenu()
        assertEquals("off by default", ToggleableState.Off, state(ITEM))
        compose.onNodeWithText(ITEM).performClick()
        gone(ITEM)
        assertEquals(FullScreenChoices(listIds = setOf(list)), choices)
        assertFalse("the phone allows it", isShown(DIALOG))
        // Kept for the next process.
        assertEquals(choices, AppSettings(context, SETTINGS).fullScreen.value)

        openMenu()
        assertEquals(ToggleableState.On, state(ITEM))
        compose.onNodeWithText(ITEM).performClick()
        gone(ITEM)
        assertEquals(FullScreenChoices(), choices)
    }

    @Test fun turningAListOnWithoutThePermissionAsksForItAndKeepsTheChoice() {
        system.fullScreenAllowed = false
        openGroceries()
        openMenu()
        compose.onNodeWithText(ITEM).performClick()
        shown(DIALOG)
        assertTrue("saved before the answer", list in choices.listIds)
        compose.onNodeWithText("Not now").performClick()
        gone(DIALOG)
        assertTrue(list in choices.listIds)

        openMenu()
        compose.onNodeWithText(ITEM).performClick()
        gone(ITEM)
        assertFalse(list in choices.listIds)
        assertFalse("turning it off asks nothing", isShown(DIALOG))
    }

    @Test fun aTasksSwitchCoversItsSeriesAndLeavesTheDialogOpen() {
        val first = create("Water plants", rrule = "FREQ=DAILY")
        openTask(first)
        openReminderDialog()
        assertEquals("off by default", ToggleableState.Off, state(SWITCH))
        compose.onNodeWithText(SWITCH).performClick()
        eventually { state(SWITCH) == ToggleableState.On }
        assertEquals(FullScreenChoices(seriesKeys = setOf(first)), choices)
        assertFalse("the phone allows it", isShown(DIALOG))
        // Still there, so a reminder can be picked after it.
        compose.onNodeWithText("30 minutes before").performScrollTo().performClick()
        gone(SWITCH)
        eventually { runBlocking { data.tasks.detail(first).first() }!!.task.reminder is Reminder.BeforeDue }

        val next = runBlocking { data.tasks.complete(first) }.nextInstanceId!!
        openTask(next)
        compose.onNodeWithText("30 minutes before").performScrollTo().performClick()
        shown(SWITCH)
        assertEquals(ToggleableState.On, state(SWITCH))
        compose.onNodeWithText(SWITCH).performClick()
        eventually { state(SWITCH) == ToggleableState.Off }
        assertEquals(FullScreenChoices(), choices)
    }

    @Test fun turningATaskOnWithoutThePermissionAsksForItAndKeepsTheChoice() {
        system.fullScreenAllowed = false
        val id = create("Call bank")
        openTask(id)
        openReminderDialog()
        compose.onNodeWithText(SWITCH).performClick()
        shown(DIALOG)
        assertTrue("saved before the answer", id in choices.seriesKeys)
        compose.onNodeWithText("Not now").performClick()
        gone(DIALOG)
        assertTrue(id in choices.seriesKeys)
        // The reminder's own dialog is where it was.
        compose.onNodeWithText(SWITCH).performClick()
        eventually { id !in choices.seriesKeys }
        assertFalse("turning it off asks nothing", isShown(DIALOG))
    }

    @Test fun aTaskCantBeLeftOutOfAListThatsOn() {
        val id = create("Milk")
        settings.setListFullScreen(list, true)
        openTask(id)
        openReminderDialog()
        assertEquals(ToggleableState.On, state(SWITCH))
        compose.onNode(isToggleable() and hasText(SWITCH)).assertIsNotEnabled()
        assertTrue(isShown("On for every task in “Groceries”"))
        // Once the list is off, the task is as it was.
        settings.setListFullScreen(list, false)
        eventually { state(SWITCH) == ToggleableState.Off }
    }

    @Test fun settingsCountsWhatsOnAndLinksToThePermission() {
        system.fullScreenAllowed = false
        val id = create("Call bank")
        app = launch(system)
        compose.onNodeWithContentDescription("Settings").performClick()
        shown(ITEM).performScrollTo()
        fun says(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        eventually { says("Off. Turn it on in a list’s More menu") }
        assertFalse("nothing is waiting for it", isShown("Allow full-screen notifications"))
        settings.setListFullScreen(list, true)
        settings.setTaskFullScreen(id, true)
        eventually { says("On for 1 list and 1 task, but waiting for the permission") }
        assertTrue(isShown("Allow full-screen notifications"))
        // One that's done isn't counted, though its choice stays in case it's reopened.
        runBlocking { data.tasks.complete(id) }
        eventually { says("On for 1 list, but") }
        assertTrue(id in choices.seriesKeys)
        runBlocking { data.lists.delete(list) }
        eventually { says("Off. Turn it on") }
        assertFalse(isShown("Allow full-screen notifications"))
    }
}
