package com.backlog.app.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.data.AppGraph
import com.backlog.app.remind.ReminderSystem
import com.backlog.app.ui.common.appDetails
import com.backlog.app.ui.common.notificationSettings
import com.backlog.app.ui.common.openFirst
import com.backlog.app.ui.common.openFullScreenSettings
import com.backlog.app.ui.common.packageUri
import com.backlog.app.ui.common.rememberCanNotify
import com.backlog.app.ui.common.rememberReminderSetting
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest

/** The phone's own settings that can silence or delay BackLog (4.4). */
@Composable
internal fun RemindersSettings(graph: AppGraph) {
    val context = LocalContext.current
    SettingsRow("Notifications", if (rememberCanNotify()) "On" else "Off, so reminders don’t show") {
        context.openFirst(notificationSettings(context), appDetails(context))
    }
    // Android 12 only; later versions always allow them.
    if (!rememberReminderSetting(ReminderSystem::canSetExactAlarms)) {
        SettingsRow("Alarms & reminders", "Off, so reminders can ring late") {
            context.openFirst(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, context.packageUri), appDetails(context))
        }
    }
    FullScreenReminders(graph)
    val samsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
    SettingsRow(
        if (samsung) "Never sleeping apps" else "Battery",
        if (samsung) "Add BackLog there, so the phone doesn’t delay its work in the background"
        else "Let BackLog run without battery optimisation, so its work in the background isn’t delayed",
    ) {
        context.openFirst(neverSleepingApps, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appDetails(context))
    }
}

/**
 * How many lists and tasks open their reminders full screen, and where to
 * turn it on (8.9, D56). While any do and Android doesn't allow it, the way to
 * the phone's own switch for it.
 */
@Composable
private fun FullScreenReminders(graph: AppGraph) {
    val context = LocalContext.current
    val counts by remember(graph) { graph.fullScreenCounts() }.collectAsStateWithLifecycle(FullScreenCounts(0, 0))
    val waiting = counts.any && !rememberReminderSetting(ReminderSystem::canShowFullScreen)
    ListItem(supportingContent = { Text(fullScreenDetail(counts, waiting)) }, colors = rowColors()) { Text("Full-screen reminders") }
    if (waiting) SettingsRow("Allow full-screen notifications", "Off in the phone’s settings", onClick = context::openFullScreenSettings)
}

/** The lists and tasks that are on and still there: a task counts while its series has an open one. */
internal data class FullScreenCounts(val lists: Int, val tasks: Int) {
    val any: Boolean get() = lists + tasks > 0
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun AppGraph.fullScreenCounts(): Flow<FullScreenCounts> = settings.fullScreen.flatMapLatest { choices ->
    combine(data.lists.lists(), data.reminders.openSeries(choices.seriesKeys)) { lists, open ->
        FullScreenCounts(lists.count { it.list.id in choices.listIds }, open.size)
    }
}

/** The row's text. [waiting]: something is on, but the phone doesn't allow it. */
internal fun fullScreenDetail(counts: FullScreenCounts, waiting: Boolean): String {
    if (!counts.any) return "Off. Turn it on in a list’s More menu or in a task’s reminder. Those reminders show over the lock screen, without unlocking"
    val on = listOfNotNull(
        counts.lists.takeIf { it > 0 }?.let { if (it == 1) "1 list" else "$it lists" },
        counts.tasks.takeIf { it > 0 }?.let { if (it == 1) "1 task" else "$it tasks" },
    ).joinToString(" and ")
    return if (waiting) {
        "On for $on, but waiting for the permission below. Until then, they’re ordinary notifications"
    } else {
        "On for $on. Change it in a list’s More menu or in a task’s reminder"
    }
}

/** One UI's list, as Samsung documents it: developer.samsung.com/mobile/app-management.html. No other phone has it. */
private val neverSleepingApps: Intent
    get() = Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY")
        .setPackage("com.samsung.android.lool")
        .putExtra("activity_type", 2)
