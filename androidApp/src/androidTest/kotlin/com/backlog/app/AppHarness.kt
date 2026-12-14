package com.backlog.app

import android.content.Context
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.LocalData
import com.backlog.app.data.AppContainer
import com.backlog.app.data.AppSettings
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
    @get:Rule val compose = createComposeRule()

    protected val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    protected lateinit var data: LocalData
    protected lateinit var settings: AppSettings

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
    ) { data }

    /** With no [reminderSystem], nothing is scheduled and nothing asks to notify. */
    protected fun launch(reminderSystem: ReminderSystem? = null): AppContainer = show(container(reminderSystem))

    protected fun show(container: AppContainer): AppContainer {
        compose.setContent {
            // No on-screen keyboard: Compose's idling doesn't wait for its
            // animation, so a tap could land where a button was a moment ago.
            InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) { BackLogApp(container) }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Inbox").fetchSemanticsNodes().isNotEmpty() }
        return container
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
