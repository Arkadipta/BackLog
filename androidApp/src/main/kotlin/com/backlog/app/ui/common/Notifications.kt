package com.backlog.app.ui.common

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.data.AppGraph
import com.backlog.app.remind.ReminderSystem

/**
 * Asks to show notifications the first time a reminder is waiting to ring,
 * so it's clear what for. Once only; a no can be changed in Settings.
 * Before Android 13 there's nothing to ask.
 */
@Composable
fun AskToNotify(graph: AppGraph) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val system = graph.reminderSystem ?: return
    val upcoming by (graph.reminders ?: return).hasUpcoming.collectAsStateWithLifecycle()
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(upcoming) {
        if (upcoming && !graph.settings.askedToNotify && !system.canNotify()) {
            graph.settings.askedToNotify = true
            request.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

/** [read] from the reminders' system, again each time the app comes back, since the phone's settings may have changed it. */
@Composable
fun rememberReminderSetting(read: (ReminderSystem) -> Boolean): Boolean {
    val system = LocalGraph.current.reminderSystem ?: return true
    var value by remember(system) { mutableStateOf(read(system)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { value = read(system) }
    return value
}

/** Whether a reminder's notification would appear. */
@Composable
fun rememberCanNotify(): Boolean = rememberReminderSetting(ReminderSystem::canNotify)
