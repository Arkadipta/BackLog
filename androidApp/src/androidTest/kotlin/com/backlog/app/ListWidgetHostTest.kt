package com.backlog.app

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.util.SizeF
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
import com.backlog.app.widget.ListWidget
import com.backlog.app.widget.ListWidgetConfigureActivity
import com.backlog.app.widget.ListWidgetReceiver
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlinx.datetime.plus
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
 * The real list widget (4.7, 5.23), drawn by Glance into a host this test makes,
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

    /** The widget on a plain screen, [width] by [height] dp: by default as big as a 3x3 on a phone. */
    private fun showWidget(width: Int = 300, height: Int = 400): AppWidgetHostView {
        lateinit var view: AppWidgetHostView
        window = ActivityScenario.launch(ComponentActivity::class.java).onActivity { activity ->
            view = host.createView(activity, appWidgetId, manager.getAppWidgetInfo(appWidgetId))
            activity.setContentView(FrameLayout(activity).apply { addView(view, view.params(width, height)) })
        }
        shownView = view
        return view
    }

    /**
     * Resizes the widget to [width] by [height] dp inside its padding, as a
     * launcher does when its frame is dragged: new bounds, and the size given
     * to the widget (which takes the padding off again). On Android 12 the new
     * bounds alone don't always change the layout shown; the size does.
     */
    private fun AppWidgetHostView.resize(width: Int, height: Int) = onMain {
        layoutParams = params(width, height)
        val padding = (paddingLeft + paddingRight) / resources.displayMetrics.density
        updateAppWidgetSize(Bundle(), listOf(SizeF(width + padding, height + padding)))
    }

    /**
     * [width] by [height] dp inside the host's padding, which a plain host adds
     * (8 dp a side) and a launcher on Android 12 and later doesn't.
     */
    private fun AppWidgetHostView.params(width: Int, height: Int): FrameLayout.LayoutParams {
        val density = resources.displayMetrics.density
        return FrameLayout.LayoutParams(
            (width * density).toInt() + paddingLeft + paddingRight,
            (height * density).toInt() + paddingTop + paddingBottom,
        )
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
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for $what; the widget shows ${shownView?.texts()}, at ${shownView?.let { v -> onMain { "${v.width}x${v.height} px, padding ${v.paddingLeft},${v.paddingTop}, density ${v.resources.displayMetrics.density}" } }}")
            Thread.sleep(100)
        }
    }

    /** Places it as a launcher does: the configuration screen first, where the list (or [choice]) is chosen. */
    private fun configure(choice: String = listName) {
        val setup = ActivityScenario.launchActivityForResult<ListWidgetConfigureActivity>(
            ListWidgetConfigureActivity.intent(context, appWidgetId),
        )
        compose.onNodeWithText("Today").assertExistsSoon()
        compose.onNodeWithText(choice).performClick()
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
        waitFor("the list") { view.texts().containsAll(listOf(listName, "2 open", "Pay rent", "Water plants")) }

        runBlocking { data.tasks.setTitle(rent, "Pay the rent") }
        waitFor("the new title", 5_000) { "Pay the rent" in view.texts() }
        add("Call the bank")
        waitFor("the new task", 5_000) { "Call the bank" in view.texts() && "3 open" in view.texts() }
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

        // The glyph's checkbox, which is named after its task.
        onMain { view.glyph("Pay rent").performClick() }
        // Shown done at once, and written a moment later.
        Thread.sleep(1_000)
        assertTrue(isOpen(rent))
        assertTrue("Pay rent" in view.texts())
        waitFor("the task to be completed", 6_000) { !isOpen(rent) }
        waitFor("the row to go", 5_000) { "Pay rent" !in view.texts() && "All clear" in view.texts() }
    }

    @Test fun aSecondTapTakesTheTickBack() {
        val rent = add("Pay rent")
        val view = showWidget()
        configure()
        waitFor("the task") { "Pay rent" in view.texts() }
        // Main thread only. Null for a moment while the list redraws its rows.
        val box = { view.glyphOrNull("Pay rent") }

        onMain { box()!!.performClick() }
        waitFor("the tick to show") { onMain { box()?.isChecked == true } }
        Thread.sleep(300)
        // Well within the 3 s wait (D40), once the redrawn row is there.
        waitFor("the row to tap again", 1_500) { onMain { box()?.performClick() != null } }
        Thread.sleep(4_500)
        assertTrue(isOpen(rent))
        assertTrue("Pay rent" in view.texts())
        waitFor("the tick to go") { onMain { box()?.isChecked == false } }
    }

    /** A row's status glyph: a clear checkbox whose text is the task's title. */
    private fun AppWidgetHostView.glyph(title: String): CompoundButton = glyphOrNull(title)!!

    private fun AppWidgetHostView.glyphOrNull(title: String): CompoundButton? =
        all().filterIsInstance<CompoundButton>().singleOrNull { it.text.toString() == title }

    private fun AppWidgetHostView.glyphs(): List<String> = onMain {
        all().filterIsInstance<CompoundButton>().filter { it.isShown }.map { it.text.toString() }.toList()
    }

    private fun addDue(title: String, date: kotlinx.datetime.LocalDate, time: kotlinx.datetime.LocalTime? = null) =
        runBlocking { data.tasks.create(listId, TaskDraft(title, dueDate = date, dueTime = time)).id }

    /**
     * 5.23: the large layout at 4x3, the medium at 4x2 and the compact at
     * 2x2, as the handoff draws them, with D50's one tag per row.
     */
    @Test fun eachSizeShowsItsLayoutAndEachRowItsTag() {
        val today = runBlocking { data.dates.currentDate.first() }
        val formats = ListWidget.dateFormats(context)
        val lateDay = today.minus(3, DateTimeUnit.DAY)
        val nextDay = today.plus(2, DateTimeUnit.DAY)
        val five = kotlinx.datetime.LocalTime(17, 0)
        addDue("Pay rent", lateDay)
        addDue("Call the bank", today, five)
        addDue("Book flights", nextDay)
        val steps = add("Pack")
        runBlocking { data.tasks.createSubtask(steps, "Socks") }
        add("Water plants")
        val late = formats.due(lateDay, null, today)
        val bank = "Today · ${formats.time(five)}"
        val flights = formats.due(nextDay, null, today)

        val view = showWidget(358, 378)
        configure()
        waitFor("the large layout") {
            view.texts().containsAll(listOf(listName, "5 open", "1 overdue", "Pay rent", late, "Call the bank", bank, "Book flights", flights, "Pack", "0/1"))
        }

        view.resize(358, 201)
        waitFor("the medium layout") {
            val texts = view.texts()
            texts.containsAll(listOf("5 open", "Pay rent", late, "Call the bank", bank)) && "Book flights" !in texts &&
                view.glyphs() == listOf("Pay rent", "Call the bank")
        }

        view.resize(171, 171)
        waitFor("the compact layout") {
            val texts = view.texts()
            texts.containsAll(listOf(listName, "5", "Pay rent", "Call the bank", "Book flights", "+2 more")) && late !in texts && "5 open" !in texts &&
                view.glyphs() == listOf("Pay rent", "Call the bank", "Book flights")
        }

        // Narrow and tall: as many rows as fit, and no more to tell. Growing within the compact sizes
        // is the step Android 12 missed while they had different rows.
        view.resize(171, 300)
        waitFor("every row") { view.glyphs() == listOf("Pay rent", "Call the bank", "Book flights", "Pack", "Water plants") }
        assertTrue("+0 more" !in view.texts() && view.texts().none { it.endsWith(" more") })
    }

    /** A tick through the compact layout's glyph, which is smaller than its touch area. */
    @Test fun aCompactGlyphTicksToo() {
        val rent = add("Pay rent")
        val view = showWidget(171, 171)
        configure()
        waitFor("the task") { "Pay rent" in view.texts() }
        onMain { view.glyph("Pay rent").performClick() }
        waitFor("the task to be completed", 6_000) { !isOpen(rent) }
        waitFor("All clear", 5_000) { "All clear" in view.texts() }
    }

    @Test fun plannedShowsEveryDatedTask() {
        val today = runBlocking { data.dates.currentDate.first() }
        addDue("Pay rent", today.minus(1, DateTimeUnit.DAY))
        addDue("Book flights", today.plus(5, DateTimeUnit.DAY))
        add("Someday")
        // Tall, because a scrolling list makes only the rows on screen, and the emulator's own tasks show too.
        val view = showWidget(358, 900)
        configure("Planned")
        waitFor("Planned") { view.texts().containsAll(listOf("Planned", "Pay rent", "Book flights")) }
        assertTrue("undated tasks aren't planned", "Someday" !in view.texts())
        // Its rows come from every list, in Planned's order: overdue first.
        val shown = view.glyphs()
        assertTrue(shown.indexOf("Pay rent") < shown.indexOf("Book flights"))
    }

    private companion object {
        const val HOST_ID = 4_700
        const val SESSION_WORKER = "androidx.glance.session.SessionWorker"
    }
}
