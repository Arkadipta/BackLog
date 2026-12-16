package com.backlog.app

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.app.data.AppContainer
import com.backlog.app.data.AppGraph
import com.backlog.app.remind.ReminderEvent
import com.backlog.app.ui.ListRoute
import com.backlog.app.ui.PlannedRoute
import com.backlog.app.ui.TaskRoute
import com.backlog.app.ui.TodayRoute
import com.backlog.app.widget.SmartCounts
import com.backlog.app.widget.WidgetData
import com.backlog.app.widget.WidgetIntents
import com.backlog.app.widget.WidgetTarget
import com.backlog.app.widget.smartCounts
import com.backlog.app.widget.widgetData
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * What keeps the list widgets and the smart-lists widget current (4.7, 5.23,
 * 5.24), with a fake home screen that counts redraws. `ListWidgetHostTest` draws the real widget.
 */
@RunWith(AndroidJUnit4::class)
class ListWidgetTest : AppHarness() {
    private val widgets = FakeWidgetSystem()
    private val reminders = FakeReminderSystem()
    private val containers = mutableListOf<AppContainer>()

    @After fun stop() = containers.forEach { it.scope.cancel() }

    private fun startProcess(): Pair<AppContainer, AppGraph> {
        val container = container(reminders, widgetSystem = widgets).also { containers += it }
        return container to runBlocking(Dispatchers.Main) { container.graph() }
    }

    private fun list(name: String) = runBlocking { data.lists.create(name).id }
    private fun add(list: String, title: String, due: LocalDate? = null) =
        runBlocking { data.tasks.create(list, TaskDraft(title, dueDate = due)).id }
    private fun isOpen(id: String) = runBlocking { data.tasks.detail(id).first()!!.task.completedAt == null }
    private fun shown(graph: AppGraph, target: WidgetTarget): WidgetData =
        runBlocking { data.widgetData(target, graph.widgets!!.ticked).first() }
    private fun today() = runBlocking { data.dates.currentDate.first() }

    /** Nothing more is drawn for a while. */
    private fun nothingRedrawn(block: () -> Unit) {
        settle()
        val before = widgets.redraws.get()
        block()
        Thread.sleep(700)
        assertEquals(before, widgets.redraws.get())
    }

    /** [block] has the widgets drawn again. */
    private fun redrawn(block: () -> Unit) {
        settle()
        val before = widgets.redraws.get()
        block()
        eventually { widgets.redraws.get() > before }
    }

    /** Until a burst of redraws is over. */
    private fun settle() {
        do {
            val count = widgets.redraws.get()
            Thread.sleep(300)
        } while (widgets.redraws.get() != count)
    }

    @Test fun anEditRedrawsOnlyWhenAPlacedWidgetsTasksChange() {
        val home = list("Home")
        val work = list("Work")
        val rent = add(home, "Pay rent")
        val report = add(work, "Write report")
        widgets.targets = setOf(WidgetTarget.OneList(home))
        startProcess()
        eventually { widgets.redraws.get() == 1 }
        assertTrue("wakes at midnight", widgets.midnight)

        nothingRedrawn { runBlocking { data.tasks.setTitle(report, "Write the report") } }
        redrawn { runBlocking { data.tasks.setTitle(rent, "Pay the rent") } }
        redrawn { runBlocking { data.lists.rename(home, "House") } }
        redrawn { add(home, "Water plants") }
        redrawn { runBlocking { data.tasks.complete(rent) } }
        nothingRedrawn { runBlocking { data.tasks.setTitle(report, "Write the whole report") } }
    }

    @Test fun aWidgetSetUpLaterIsFollowedFromThen() {
        val (_, graph) = startProcess()
        eventually { widgets.redraws.get() == 1 }
        assertFalse("no widgets, so no wake at midnight", widgets.midnight)
        nothingRedrawn { add(data.inbox(), "Before", today()) }

        widgets.targets = setOf(WidgetTarget.Today)
        redrawn { runBlocking(Dispatchers.Main) { graph.widgets!!.targetsChanged() } }
        assertTrue(widgets.midnight)
        redrawn { add(data.inbox(), "After", today()) }
        assertEquals(listOf("Before", "After"), shown(graph, WidgetTarget.Today).tasks!!.map { it.task.title })
    }

    @Test fun todayRollsOverAtMidnight() {
        val day = today()
        val tomorrow = add(data.inbox(), "Tomorrow's", day.plus(1, DateTimeUnit.DAY))
        widgets.targets = setOf(WidgetTarget.Today)
        val (_, graph) = startProcess()
        eventually { widgets.redraws.get() == 1 }
        assertTrue(shown(graph, WidgetTarget.Today).tasks!!.isEmpty())

        val now = ZonedDateTime.now(ZoneId.systemDefault())
        clockOffset = now.withHour(23).withMinute(59).withSecond(57).toInstant().toEpochMilli() - now.toInstant().toEpochMilli()
        runBlocking { data.dates.timeChanged() }
        compose.waitUntil(10_000) { widgets.redraws.get() >= 2 }
        assertEquals(listOf(tomorrow), shown(graph, WidgetTarget.Today).tasks!!.map { it.task.id })
    }

    @Test fun aTickShowsAtOnceAndCompletesAMomentLater() {
        val home = list("Home")
        val rent = add(home, "Pay rent")
        widgets.targets = setOf(WidgetTarget.OneList(home))
        val (_, graph) = startProcess()
        eventually { widgets.redraws.get() == 1 }

        val started = System.currentTimeMillis()
        val ticking = runBlocking(Dispatchers.Main) { graph.widgets!!.tick(rent, checked = true) }!!
        assertTrue("returns at once, for the next tap", System.currentTimeMillis() - started < 1_000)
        assertTrue("drawn ticked before it returns", widgets.redraws.get() >= 2)
        assertEquals(setOf(rent), shown(graph, WidgetTarget.OneList(home)).ticked)
        assertTrue("not written yet", isOpen(rent))

        compose.waitUntil(6_000) { ticking.isCompleted }
        assertTrue("waited", System.currentTimeMillis() - started >= 2_900)
        assertFalse(isOpen(rent))
        val after = shown(graph, WidgetTarget.OneList(home))
        assertEquals(emptySet<String>(), after.ticked)
        assertEquals(emptyList<String>(), after.tasks!!.map { it.task.id })
        assertTrue(widgets.redraws.get() >= 3)
    }

    @Test fun aSecondTapTakesATickBack() {
        val home = list("Home")
        val rent = add(home, "Pay rent")
        widgets.targets = setOf(WidgetTarget.OneList(home))
        val (_, graph) = startProcess()
        fun tick(checked: Boolean) = runBlocking(Dispatchers.Main) { graph.widgets!!.tick(rent, checked) }
        val first = tick(true)!!
        assertEquals(setOf(rent), shown(graph, WidgetTarget.OneList(home)).ticked)
        assertNull(tick(false))
        assertEquals(emptySet<String>(), shown(graph, WidgetTarget.OneList(home)).ticked)

        // Ticked again: the first tick's wait ends, but only the second's completes it.
        Thread.sleep(1_500)
        val second = tick(true)!!
        compose.waitUntil(4_000) { first.isCompleted }
        assertTrue("the first tick was taken back", isOpen(rent))
        compose.waitUntil(5_000) { second.isCompleted }
        assertFalse(isOpen(rent))
    }

    @Test fun aRemindersCompleteRedrawsBeforeItReturns() {
        val home = list("Home")
        val rent = add(home, "Pay rent")
        widgets.targets = setOf(WidgetTarget.OneList(home))
        val (container, _) = startProcess()
        eventually { widgets.redraws.get() == 1 }
        runBlocking(Dispatchers.Main) { container.handle(ReminderEvent.Complete(rent)) }
        // Before handle returned, not by the follower a moment later.
        assertTrue(widgets.redraws.get() >= 2)
        assertFalse(isOpen(rent))
    }

    @Test fun aDeletedListLeavesItsWidgetEmpty() {
        val home = list("Home")
        add(home, "Pay rent")
        widgets.targets = setOf(WidgetTarget.OneList(home))
        val (_, graph) = startProcess()
        eventually { widgets.redraws.get() == 1 }
        redrawn { runBlocking { data.lists.delete(home) } }
        assertNull(shown(graph, WidgetTarget.OneList(home)).tasks)
    }

    /** D50: the widgets follow the Wallpaper colours setting, and changing it draws every widget again. */
    @Test fun turningWallpaperColoursOffAndOnRestylesEveryWidget() {
        settings.setWallpaperColors(true)
        startProcess()
        eventually { widgets.redraws.get() == 1 }
        eventually { widgets.previews.toList() == listOf(true) }
        assertEquals("not at start", 0, widgets.restyles.get())

        settings.setWallpaperColors(false)
        eventually { widgets.restyles.get() == 1 }
        eventually { widgets.previews.toList() == listOf(true, false) }
        settings.setWallpaperColors(true)
        eventually { widgets.restyles.get() == 2 }
        eventually { widgets.previews.toList() == listOf(true, false, true) }
    }

    @Test fun plannedFollowsEveryDatedTask() {
        val home = list("Home")
        val day = today()
        val later = add(home, "Book flights", day.plus(9, DateTimeUnit.DAY))
        val late = add(data.inbox(), "Pay rent", day.plus(-2, DateTimeUnit.DAY))
        add(home, "Someday")
        widgets.targets = setOf(WidgetTarget.Planned)
        val (_, graph) = startProcess()
        eventually { widgets.redraws.get() == 1 }
        assertEquals("overdue first, undated left out", listOf(late, later), shown(graph, WidgetTarget.Planned).tasks!!.map { it.task.id })

        nothingRedrawn { add(home, "Also someday") }
        redrawn { add(home, "Call the bank", day) }
        assertEquals(3, shown(graph, WidgetTarget.Planned).tasks!!.size)
    }

    // The smart-lists widget (5.24): ListWidgets follows its counts with the list widgets'.

    private fun counts() = runBlocking { data.smartCounts().first() }

    /** [block] has the smart-lists widgets drawn again, and only them. */
    private fun countsRedrawn(block: () -> Unit) {
        settle()
        Thread.sleep(300)
        val lists = widgets.redraws.get()
        val before = widgets.smartListRedraws.get()
        block()
        eventually { widgets.smartListRedraws.get() > before }
        assertEquals("no list widget to draw", lists, widgets.redraws.get())
    }

    private fun countsNotRedrawn(block: () -> Unit) {
        settle()
        Thread.sleep(300)
        val before = widgets.smartListRedraws.get()
        block()
        Thread.sleep(700)
        assertEquals(before, widgets.smartListRedraws.get())
    }

    @Test fun theSmartListsCountsAreHomesTiles() {
        val home = list("Home")
        val day = today()
        add(home, "Pay rent", day.plus(-1, DateTimeUnit.DAY))
        add(home, "Call the bank", day)
        add(home, "Book flights", day.plus(4, DateTimeUnit.DAY))
        add(home, "Someday")
        val tiles = runBlocking {
            com.backlog.app.ui.home.HomeViewModel(startProcess().second).state.first { it != null }!!
        }
        assertEquals(SmartCounts(today = 2, planned = 3), counts())
        assertEquals(SmartCounts(tiles.todayCount, tiles.plannedCount), counts())
    }

    @Test fun theSmartListsFollowTheirCountsOnly() {
        val home = list("Home")
        val undated = add(home, "Someday")
        widgets.smartLists = true
        startProcess()
        eventually { widgets.smartListRedraws.get() == 1 }
        assertTrue("wakes at midnight with no list widget", widgets.midnight)

        countsRedrawn { add(home, "Call the bank", today()) }
        assertEquals(SmartCounts(today = 1, planned = 1), counts())
        countsRedrawn { add(home, "Book flights", today().plus(3, DateTimeUnit.DAY)) }
        countsNotRedrawn { runBlocking { data.tasks.setTitle(undated, "Some other day") } }
        countsNotRedrawn { add(home, "Also someday") }
        countsRedrawn { runBlocking { data.tasks.setDue(undated, today(), null) } }
        assertEquals(SmartCounts(today = 2, planned = 3), counts())
    }

    @Test fun aTickInAListWidgetChangesTheSmartListsCountsOnceWritten() {
        val home = list("Home")
        val bank = add(home, "Call the bank", today())
        widgets.targets = setOf(WidgetTarget.OneList(home))
        widgets.smartLists = true
        val (_, graph) = startProcess()
        eventually { widgets.smartListRedraws.get() == 1 && widgets.redraws.get() == 1 }

        val ticking = runBlocking(Dispatchers.Main) { graph.widgets!!.tick(bank, checked = true) }!!
        // Counted as Home counts it, from the database: not until the tick is written.
        assertEquals(1, widgets.smartListRedraws.get())
        compose.waitUntil(6_000) { ticking.isCompleted }
        eventually { widgets.smartListRedraws.get() == 2 }
        assertEquals(SmartCounts(today = 0, planned = 0), counts())
    }

    @Test fun theSmartListsRollOverAtMidnight() {
        add(list("Home"), "Tomorrow's", today().plus(1, DateTimeUnit.DAY))
        widgets.smartLists = true
        startProcess()
        eventually { widgets.smartListRedraws.get() == 1 }
        assertEquals(SmartCounts(today = 0, planned = 1), counts())

        val now = ZonedDateTime.now(ZoneId.systemDefault())
        clockOffset = now.withHour(23).withMinute(59).withSecond(57).toInstant().toEpochMilli() - now.toInstant().toEpochMilli()
        runBlocking { data.dates.timeChanged() }
        compose.waitUntil(10_000) { widgets.smartListRedraws.get() >= 2 }
        assertEquals(SmartCounts(today = 1, planned = 1), counts())
    }

    /** One placed after the process started is followed once it's first drawn, which tells ListWidgets. */
    @Test fun aSmartListsWidgetPlacedLaterIsFollowedFromThen() {
        val (_, graph) = startProcess()
        eventually { widgets.redraws.get() == 1 }
        assertFalse(widgets.midnight)
        countsNotRedrawn { add(list("Home"), "Before", today()) }

        widgets.smartLists = true
        runBlocking(Dispatchers.Main) { graph.widgets!!.targetsChanged() }
        eventually { widgets.smartListRedraws.get() == 1 }
        assertTrue(widgets.midnight)
        countsRedrawn { add(list("Work"), "After", today()) }
    }

    /** A reminder's Complete, or a background sync, may be the process's last work: drawn before it returns. */
    @Test fun aRemindersCompleteRedrawsTheSmartListsBeforeItReturns() {
        val bank = add(list("Home"), "Call the bank", today())
        widgets.smartLists = true
        val (container, _) = startProcess()
        eventually { widgets.smartListRedraws.get() == 1 }
        runBlocking(Dispatchers.Main) { container.handle(ReminderEvent.Complete(bank)) }
        assertEquals(2, widgets.smartListRedraws.get())
    }

    @Test fun turningWallpaperColoursOffRestylesTheSmartListsToo() {
        settings.setWallpaperColors(true)
        widgets.smartLists = true
        startProcess()
        eventually { widgets.smartListRedraws.get() == 1 }
        settings.setWallpaperColors(false)
        // Restyling draws every widget, whatever it shows (AndroidWidgetSystem.restyle).
        eventually { widgets.restyles.get() == 1 }
    }

    @Test fun aTapOpensItsScreenInTheApp() {
        assertEquals(PlannedRoute, WidgetIntents.route(WidgetIntents.openTarget(context, WidgetTarget.Planned)))
        assertEquals(TaskRoute("019b-a"), WidgetIntents.route(WidgetIntents.openTask(context, "019b-a")))
        assertEquals(TodayRoute, WidgetIntents.route(WidgetIntents.openTarget(context, WidgetTarget.Today)))
        assertEquals(ListRoute("019b-l"), WidgetIntents.route(WidgetIntents.openTarget(context, WidgetTarget.OneList("019b-l"))))
        assertNull(WidgetIntents.route(Intent(Intent.ACTION_MAIN)))

        val home = list("Home")
        add(home, "Pay rent")
        val app = launch().also { containers += it }
        app.toOpen.value = ListRoute(home)
        shown("Pay rent")
        assertNotNull(compose.onNodeWithContentDescriptionOrNull("Back"))
    }

    private fun com.backlog.LocalData.inbox() = runBlocking { lists.lists().first().first { it.list.isInbox }.list.id }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onNodeWithContentDescriptionOrNull(label: String) =
        onAllNodes(androidx.compose.ui.test.hasContentDescription(label)).fetchSemanticsNodes().firstOrNull()
}
