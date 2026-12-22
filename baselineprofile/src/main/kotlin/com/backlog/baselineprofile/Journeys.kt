package com.backlog.baselineprofile

import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

internal const val APP = "com.backlog.app"

private const val WAIT = 10_000L

/** The quick-add field, in the sheet and in the window. Home has a search field too, but not a focused one. */
private val FIELD: BySelector = By.pkg(APP).clazz("android.widget.EditText").focused(true)
private val NEW_TASK: BySelector = By.pkg(APP).desc("New task")

/**
 * What the profiles and the benchmarks do in the app, as a person would: by
 * what's on screen, since a release build has no test hooks. The labels are
 * the ones TalkBack reads.
 */
internal class Journeys(private val device: UiDevice) {
    // Home ------------------------------------------------------------------------

    fun awaitHome() {
        find(By.pkg(APP).descStartsWith("Today, "))
        find(NEW_TASK)
    }

    fun openToday() = open(By.pkg(APP).descStartsWith("Today, "), title = "Today")

    fun openPlanned() = open(By.pkg(APP).descStartsWith("Planned, "), title = "Planned")

    fun openList(name: String) = open(By.pkg(APP).text(name), title = name)

    /** Taps [row] on Home, then waits for the screen's title, which comes with its tasks. */
    private fun open(row: BySelector, title: String) {
        find(row).click()
        // Home's rows have no Back.
        find(By.pkg(APP).desc("Back"))
        find(By.pkg(APP).text(title))
        device.waitForIdle()
    }

    fun back() {
        device.pressBack()
        awaitHome()
        device.waitForIdle()
    }

    /** Down the open screen and back up. */
    fun scroll() {
        val column = find(By.pkg(APP).scrollable(true))
        // Clear of the system's edge gestures.
        column.setGestureMarginPercentage(0.2f)
        column.fling(Direction.DOWN)
        device.waitForIdle()
        column.fling(Direction.UP)
        device.waitForIdle()
    }

    // Quick add -------------------------------------------------------------------

    /** Opens the sheet from the New task button, and waits for its field. */
    fun openQuickAdd() {
        find(NEW_TASK).click()
        find(FIELD)
        device.waitForIdle()
    }

    /** Types [text] with key presses, so the parser and the chips run on every letter, and saves it with Enter. */
    fun typeAndSave(text: String) {
        find(FIELD)
        device.executeShellCommand("input text ${text.replace(" ", "%s")}")
        find(By.pkg(APP).clazz("android.widget.EditText").text(text))
        save()
    }

    fun awaitWindow() {
        find(FIELD)
        device.waitForIdle()
    }

    private fun save() {
        device.pressEnter()
        check(device.wait(Until.gone(FIELD), WAIT)) { "The quick-add field didn't close" }
        device.waitForIdle()
    }

    // The tasks -------------------------------------------------------------------

    /**
     * Fills the app with three lists and 30 tasks, through quick add, the first
     * time after it's installed; later runs find them there. It leaves the app
     * closed.
     */
    fun seed() {
        // A reminder would ask for it, over the app.
        device.executeShellCommand("pm grant $APP android.permission.POST_NOTIFICATIONS")
        val context = InstrumentationRegistry.getInstrumentation().context
        context.startActivity(
            checkNotNull(context.packageManager.getLaunchIntentForPackage(APP)) { "$APP isn't installed" }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        awaitHome()
        if (!device.hasObject(By.pkg(APP).text(LISTS.last()))) {
            // A tap on "Create list" misses while the sheet is still rising, so these wait for it to settle.
            for (list in LISTS) add("First of $list +$list", creating = list)
            // The rest tap nothing in the sheet, and waiting for it each time would take a minute.
            val configurator = Configurator.getInstance()
            val idle = configurator.waitForIdleTimeout
            configurator.waitForIdleTimeout = 0
            try {
                TASKS.forEach { add(it) }
            } finally {
                configurator.waitForIdleTimeout = idle
            }
        }
        device.pressHome()
        device.executeShellCommand("am force-stop $APP")
    }

    /** Adds a task without the typing, which would take minutes for all of them. */
    private fun add(text: String, creating: String? = null) {
        find(NEW_TASK).click()
        find(FIELD).text = text
        if (creating != null) {
            find(By.pkg(APP).textStartsWith("Create list")).click()
            check(device.wait(Until.gone(By.pkg(APP).textStartsWith("Create list")), WAIT)) { "$creating wasn't created" }
        }
        device.pressEnter()
        check(device.wait(Until.gone(FIELD), WAIT)) { "Not saved: $text" }
    }

    private fun find(selector: BySelector): UiObject2 =
        checkNotNull(device.wait(Until.findObject(selector), WAIT)) { "Not on screen: $selector" }

    companion object {
        val LISTS = listOf("Errands", "Work", "Garden")

        /** With what [LISTS] adds, 30 tasks: enough to scroll in Today, Planned and Work. */
        private val TASKS: List<String> = buildList {
            for (n in 1..11) add("Reply to letter $n +Work today" + if (n % 3 == 0) " !high" else "")
            for (n in 1..5) add("Plan week $n +Work tomorrow\n- Read the notes\n- Book a room")
            for (n in 1..5) add("Pick up parcel $n +Errands in $n days @town")
            for (n in 1..3) add("Water bed $n +Garden every $n days")
            for (n in 1..3) add("Sharpen tool $n +Garden")
        }

        /** The quick-add window, as the widget opens it. */
        fun windowIntent(): Intent = Intent("$APP.action.NEW_TASK")
            .setClassName(APP, "$APP.capture.QuickAddActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun device(): UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    }
}
