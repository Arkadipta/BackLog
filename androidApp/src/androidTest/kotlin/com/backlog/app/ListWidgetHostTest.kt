package com.backlog.app

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.backlog.LocalData
import com.backlog.app.widget.ListWidgetConfigureActivity
import com.backlog.app.widget.ListWidgetReceiver
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileInputStream
import java.util.UUID

/**
 * The real list widget (4.7), drawn by Glance into a host this test makes,
 * as a launcher would. It uses the process's own container, and so the app's
 * database on the emulator: each test makes a list of its own and deletes it
 * afterwards. Emulator only, like every instrumented test here.
 */
@RunWith(AndroidJUnit4::class)
class ListWidgetHostTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val manager = AppWidgetManager.getInstance(context)
    private val host = AppWidgetHost(context, HOST_ID)
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var data: LocalData
    private lateinit var listName: String
    private lateinit var listId: String
    private var window: ActivityScenario<ComponentActivity>? = null

    @Before fun bindAWidget() {
        shell("appwidget grantbind --package ${context.packageName} --user 0")
        data = runBlocking(Dispatchers.Main) { context.appContainer.graph().data }
        listName = "Widget test ${UUID.randomUUID().toString().take(6)}"
        listId = runBlocking { data.lists.create(listName).id }
        host.startListening()
        appWidgetId = host.allocateAppWidgetId()
        assertTrue(manager.bindAppWidgetIdIfAllowed(appWidgetId, ComponentName(context, ListWidgetReceiver::class.java)))
    }

    @After fun removeIt() {
        window?.close()
        host.deleteAppWidgetId(appWidgetId)
        host.stopListening()
        runBlocking { data.lists.delete(listId) }
    }

    private fun shell(command: String) {
        instrumentation.uiAutomation.executeShellCommand(command).use { FileInputStream(it.fileDescriptor).readBytes() }
    }

    private fun add(title: String) = runBlocking { data.tasks.create(listId, TaskDraft(title)).id }
    private fun isOpen(id: String) = runBlocking { data.tasks.detail(id).first()!!.task.completedAt == null }

    /** The widget on a plain screen, as big as a 3x3 on a phone. */
    private fun showWidget(): AppWidgetHostView {
        lateinit var view: AppWidgetHostView
        window = ActivityScenario.launch(ComponentActivity::class.java).onActivity { activity ->
            view = host.createView(activity, appWidgetId, manager.getAppWidgetInfo(appWidgetId))
            val density = activity.resources.displayMetrics.density
            activity.setContentView(
                FrameLayout(activity).apply {
                    addView(view, FrameLayout.LayoutParams((300 * density).toInt(), (400 * density).toInt()))
                },
            )
        }
        shownView = view
        return view
    }

    private fun View.all(): Sequence<View> = sequence {
        yield(this@all)
        if (this@all is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).all())
    }

    private fun AppWidgetHostView.texts(): List<String> = onMain {
        all().filterIsInstance<TextView>().filter { it.isShown && it !is CompoundButton }.map { it.text.toString() }.toList()
    }

    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private var shownView: AppWidgetHostView? = null

    private fun waitFor(what: String, timeout: Long = 10_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeout
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for $what; the widget shows ${shownView?.texts()}")
            Thread.sleep(100)
        }
    }

    /** Places it as a launcher does: the configuration screen first, where the list is chosen. */
    private fun configure() {
        val setup = ActivityScenario.launchActivityForResult<ListWidgetConfigureActivity>(
            ListWidgetConfigureActivity.intent(context, appWidgetId),
        )
        compose.onNodeWithText("Today").assertExistsSoon()
        compose.onNodeWithText(listName).performClick()
        assertEquals(Activity.RESULT_OK, setup.result.resultCode)
        assertEquals(appWidgetId, setup.result.resultData.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsSoon() {
        compose.waitUntil(10_000) { runCatching { fetchSemanticsNode() }.isSuccess }
    }

    @Test fun itShowsTheChosenListAndFollowsChangesWithinSeconds() {
        val rent = add("Pay rent")
        add("Water plants")
        val view = showWidget()
        waitFor("the first-time notice") { "Tap to choose a list" in view.texts() }

        configure()
        waitFor("the list") { view.texts().containsAll(listOf(listName, "2", "Pay rent", "Water plants")) }

        runBlocking { data.tasks.setTitle(rent, "Pay the rent") }
        waitFor("the new title", 5_000) { "Pay the rent" in view.texts() }
        add("Call the bank")
        waitFor("the new task", 5_000) { "Call the bank" in view.texts() && "3" in view.texts() }
        runBlocking { data.lists.rename(listId, "$listName!") }
        waitFor("the new name", 5_000) { "$listName!" in view.texts() }
    }

    /**
     * While Glance's session runs, the widget follows the database by itself.
     * The session ends soon after the last draw; after that, only the app's
     * follower (`ListWidgets`) can bring a change in.
     */
    @Test fun aChangeLongAfterTheLastDrawStillShows() {
        add("Pay rent")
        val view = showWidget()
        configure()
        waitFor("the task") { "Pay rent" in view.texts() }
        // It runs as a WorkManager job, for 45 s here. Glance may queue another behind it, which waits.
        val work = WorkManager.getInstance(context)
        Thread.sleep(5_000)
        waitFor("Glance's session to end", 90_000) {
            work.getWorkInfosByTag(SESSION_WORKER).get().none { it.state == WorkInfo.State.RUNNING }
        }
        add("Call the bank")
        waitFor("the new task", 5_000) { "Call the bank" in view.texts() }
    }

    @Test fun tickingInTheWidgetCompletesTheTask() {
        val rent = add("Pay rent")
        val view = showWidget()
        configure()
        waitFor("the task") { "Pay rent" in view.texts() }

        onMain { view.all().filterIsInstance<CompoundButton>().single().performClick() }
        // Shown done at once, and written a moment later.
        Thread.sleep(1_000)
        assertTrue(isOpen(rent))
        assertTrue("Pay rent" in view.texts())
        waitFor("the task to be completed", 6_000) { !isOpen(rent) }
        waitFor("the row to go", 5_000) { "Pay rent" !in view.texts() && "No tasks" in view.texts() }
    }

    @Test fun aSecondTapTakesTheTickBack() {
        val rent = add("Pay rent")
        val view = showWidget()
        configure()
        waitFor("the task") { "Pay rent" in view.texts() }
        // Main thread only.
        val box = { view.all().filterIsInstance<CompoundButton>().single() }

        onMain { box().performClick() }
        waitFor("the tick to show") { onMain { box().isChecked } }
        Thread.sleep(300)
        onMain { box().performClick() }
        Thread.sleep(4_500)
        assertTrue(isOpen(rent))
        assertTrue("Pay rent" in view.texts())
        assertTrue(!onMain { box().isChecked })
    }

    private companion object {
        const val HOST_ID = 4_700
        const val SESSION_WORKER = "androidx.glance.session.SessionWorker"
    }
}
