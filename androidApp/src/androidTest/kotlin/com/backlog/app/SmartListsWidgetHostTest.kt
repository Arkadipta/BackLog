package com.backlog.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.LocalData
import com.backlog.app.capture.QuickAddActivity
import com.backlog.app.capture.QuickAddBarWidgetReceiver
import com.backlog.app.capture.QuickAddIconWidgetReceiver
import com.backlog.app.ui.PlannedRoute
import com.backlog.app.ui.TodayRoute
import com.backlog.app.ui.home.taskCount
import com.backlog.app.widget.SmartCounts
import com.backlog.app.widget.SmartListsWidgetReceiver
import com.backlog.app.widget.WidgetIntents
import com.backlog.app.widget.smartCounts
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * The real smart-lists and quick-add widgets (5.24), drawn by Glance into a
 * host this test makes. Like `ListWidgetHostTest`, it uses the process's own
 * container, and so the app's database on the emulator: a test that adds
 * tasks makes a list of its own and deletes it afterwards. Emulator only.
 */
@RunWith(AndroidJUnit4::class)
class SmartListsWidgetHostTest {
    private lateinit var data: LocalData
    private val hosts = mutableListOf<WidgetHost>()
    private var listId: String? = null

    @Before fun openData() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        data = runBlocking(Dispatchers.Main) { context.appContainer.graph().data }
    }

    @After fun removeThem() {
        hosts.forEach { it.close() }
        listId?.let { runBlocking { data.lists.delete(it) } }
    }

    private fun place(receiver: Class<*>, width: Int, height: Int) =
        WidgetHost(receiver, HOST_ID + hosts.size).also { hosts += it }.show(width, height)

    private fun counts() = runBlocking { data.smartCounts().first() }

    private fun WidgetHost.shows(counts: SmartCounts) =
        descriptions().containsAll(listOf("Today, ${taskCount(counts.today)}", "Planned, ${taskCount(counts.planned)}")) &&
            texts().containsAll(listOf(counts.today.toString(), "Today", counts.planned.toString(), "Planned"))

    @Test fun itShowsHomesCountsAndFollowsThem() {
        val widget = place(SmartListsWidgetReceiver::class.java, 358, 80)
        val before = counts()
        widget.waitFor("Home's counts") { widget.shows(before) }

        val list = runBlocking { data.lists.create("Widget test ${UUID.randomUUID().toString().take(6)}").id }.also { listId = it }
        val today = runBlocking { data.dates.currentDate.first() }
        runBlocking { data.tasks.create(list, TaskDraft("Call the bank", dueDate = today)) }
        runBlocking { data.tasks.create(list, TaskDraft("Book flights", dueDate = today.plus(3, DateTimeUnit.DAY))) }
        val after = SmartCounts(before.today + 1, before.planned + 2)
        assertEquals(after, counts())
        widget.waitFor("the new counts", 5_000) { widget.shows(after) }
    }

    @Test fun itsButtonsOpenTodayPlannedAndQuickAdd() {
        val widget = place(SmartListsWidgetReceiver::class.java, 358, 80)
        val counts = counts()
        widget.waitFor("the counts") { widget.shows(counts) }

        val today = widget.tap("Today, ${taskCount(counts.today)}", MainActivity::class.java)
        assertEquals(TodayRoute, WidgetIntents.route(today.intent))
        finishAndWait(today)

        val planned = widget.tap("Planned, ${taskCount(counts.planned)}", MainActivity::class.java)
        assertEquals(PlannedRoute, WidgetIntents.route(planned.intent))
        finishAndWait(planned)

        val quickAdd = widget.tap("New task", QuickAddActivity::class.java)
        quickAdd.intent.assertNoPreset(voice = false)
        finishAndWait(quickAdd)
    }

    /** Narrower than 330 dp it leaves the icons out, and keeps the counts and taps. */
    @Test fun aNarrowWidgetKeepsItsCounts() {
        val widget = place(SmartListsWidgetReceiver::class.java, 266, 80)
        val counts = counts()
        widget.waitFor("the counts") { widget.shows(counts) }
    }

    @Test fun theBarsMicOpensTheWindowListeningAndTheRestTyping() {
        val bar = place(QuickAddBarWidgetReceiver::class.java, 358, 80)
        bar.waitFor("the bar") { bar.texts().containsAll(listOf("New task", "@context +list fri")) }

        val typing = bar.tap("New task", QuickAddActivity::class.java)
        typing.intent.assertNoPreset(voice = false)
        finishAndWait(typing)

        val listening = bar.tap("Speak a new task", QuickAddActivity::class.java)
        listening.intent.assertNoPreset(voice = true)
        finishAndWait(listening)
    }

    @Test fun theNewTaskButtonOpensTheWindow() {
        val button = place(QuickAddIconWidgetReceiver::class.java, 88, 88)
        button.waitFor("the button") { "New task" in button.descriptions() }
        val window = button.tap("New task", QuickAddActivity::class.java)
        window.intent.assertNoPreset(voice = false)
        finishAndWait(window)
    }

    private fun android.content.Intent.assertNoPreset(voice: Boolean) {
        assertEquals(QuickAddActivity.ACTION_NEW_TASK, action)
        assertNull(getStringExtra(QuickAddActivity.EXTRA_LIST_ID))
        assertFalse(getBooleanExtra(QuickAddActivity.EXTRA_DUE_TODAY, false))
        assertTrue(getBooleanExtra(QuickAddActivity.EXTRA_VOICE, false) == voice)
    }

    private companion object {
        const val HOST_ID = 5_240
    }
}
