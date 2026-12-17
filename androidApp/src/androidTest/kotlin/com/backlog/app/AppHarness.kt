package com.backlog.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.LocalData
import com.backlog.app.data.AppContainer
import com.backlog.app.data.AppSettings
import com.backlog.app.events.FakeEventSource
import com.backlog.app.remind.PendingReminders
import com.backlog.app.remind.ReminderSystem
import com.backlog.app.sync.SyncController
import com.backlog.app.sync.SyncRecord
import com.backlog.app.sync.SyncSystem
import com.backlog.app.ui.BackLogApp
import com.backlog.app.widget.WidgetSystem
import com.backlog.openInMemoryLocalData
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule

/** The whole app over an in-memory database. Run on an emulator only (androidApp/build.gradle.kts). */
@OptIn(ExperimentalComposeUiApi::class)
abstract class AppHarness {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    protected val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    protected lateinit var data: LocalData
    protected lateinit var settings: AppSettings

    /** The phone's calendars as the app sees them (5.27): none, with access, until a test adds some. */
    protected val events = FakeEventSource()

    /** Added to the real time to give the app's. */
    @Volatile protected var clockOffset = 0L

    @Before fun openDatabase() {
        context.deleteSharedPreferences(SETTINGS)
        context.deleteSharedPreferences(PENDING)
        context.deleteSharedPreferences(SYNC)
        settings = AppSettings(context, SETTINGS)
        data = runBlocking { openInMemoryLocalData(context) { System.currentTimeMillis() + clockOffset } }
    }

    /** A new process's container, with no UI. With no [syncSystem], it can't sync; with no [widgetSystem], it has no list widgets. */
    protected fun container(
        reminderSystem: ReminderSystem? = null,
        syncSystem: SyncSystem? = null,
        syncTiming: SyncController.Timing = SyncController.Timing(),
        widgetSystem: WidgetSystem? = null,
    ) = AppContainer(
        context, settings, reminderSystem, PendingReminders(context, PENDING), syncSystem, SyncRecord(context, SYNC), syncTiming, widgetSystem,
        eventSource = events,
    ) { data }

    /** With no [reminderSystem], nothing is scheduled and nothing asks to notify. */
    protected fun launch(reminderSystem: ReminderSystem? = null): AppContainer = show(container(reminderSystem))

    protected fun show(container: AppContainer): AppContainer {
        compose.setContent { App(container) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Inbox").fetchSemanticsNodes().isNotEmpty() }
        return container
    }

    /**
     * Shows the app as `MainActivity` does, with `setContent` in `onCreate`,
     * for a test that [recreate]s it. The rule's own `setContent` saves its
     * state under another key, so a screen opened under it wouldn't come back.
     * The test clock doesn't drive this content.
     */
    protected fun launchToRecreate(): AppContainer {
        val container = container()
        recreate(container)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Inbox").fetchSemanticsNodes().isNotEmpty() }
        return container
    }

    /**
     * A configuration change, as a rotation makes: the activity is made again,
     * keeping its view models and restoring its saved state (the screens open),
     * and the app is set on it again in `onCreate`. Start with [launchToRecreate].
     */
    protected fun recreate(container: AppContainer) {
        val app = context.applicationContext as Application
        // In onCreate, as MainActivity sets it: set any later and the saved state is passed over.
        val setsContent = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity is ComponentActivity) activity.setContent { App(container) }
            }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        app.registerActivityLifecycleCallbacks(setsContent)
        try {
            compose.activityRule.scenario.recreate()
        } finally {
            app.unregisterActivityLifecycleCallbacks(setsContent)
        }
        compose.waitForIdle()
    }

    @Composable
    private fun App(container: AppContainer) {
        // No on-screen keyboard: Compose's idling doesn't wait for its
        // animation, so a tap could land where a button was a moment ago.
        InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) { BackLogApp(container) }
    }

    protected fun lists() = runBlocking { data.lists.lists().first().map { it.list } }
    protected fun names() = lists().map { it.name }
    protected fun statuses() = runBlocking { data.statuses.statuses().first() }
    protected fun eventually(condition: () -> Boolean) = compose.waitUntil(5_000, condition)
    protected fun isShown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    protected fun shown(text: String): SemanticsNodeInteraction {
        eventually { isShown(text) }
        return compose.onNodeWithText(text)
    }
    protected fun gone(text: String) = eventually { !isShown(text) }

    /** Home's Lists page is up. Its New list button is an icon, so it's found by description (5.9). */
    protected fun onHome() = compose.onAllNodesWithContentDescription("New list").fetchSemanticsNodes().isNotEmpty()

    /** Waits for Home's Lists page and gives its New list button. */
    protected fun newListButton(): SemanticsNodeInteraction {
        eventually { onHome() }
        return compose.onNodeWithContentDescription("New list")
    }

    protected companion object {
        const val SETTINGS = "test-settings"
        const val PENDING = "test-reminders"
        const val SYNC = "test-sync"
    }
}
