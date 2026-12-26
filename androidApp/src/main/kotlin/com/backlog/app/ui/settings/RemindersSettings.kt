package com.backlog.app.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.data.AppSettings
import com.backlog.app.remind.ReminderSystem
import com.backlog.app.ui.common.rememberCanNotify
import com.backlog.app.ui.common.rememberReminderSetting

/** The phone's own settings that can silence or delay BackLog (4.4). */
@Composable
internal fun RemindersSettings(settings: AppSettings) {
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
    FullScreenReminders(settings)
    val samsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
    SettingsRow(
        if (samsung) "Never sleeping apps" else "Battery",
        if (samsung) "Add BackLog there, so the phone doesn’t delay its work in the background"
        else "Let BackLog run without battery optimisation, so its work in the background isn’t delayed",
    ) {
        context.openFirst(neverSleepingApps, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appDetails(context))
    }
}

/** The switch (8.8, D56) and, where Android doesn't allow it, the way to the phone's own switch for it. */
@Composable
private fun FullScreenReminders(settings: AppSettings) {
    val context = LocalContext.current
    val on by settings.fullScreenReminders.collectAsStateWithLifecycle()
    val waiting = on && !rememberReminderSetting(ReminderSystem::canShowFullScreen)
    SwitchRow(
        "Full-screen reminders",
        if (waiting) "Waiting for the permission below. Until then, reminders are ordinary notifications"
        else "Only while the phone is locked or asleep. The task shows without unlocking",
        on,
        settings::setFullScreenReminders,
    )
    // Only from Android 14 can it be off.
    if (waiting && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        SettingsRow("Allow full-screen notifications", "Off in the phone’s settings") {
            context.openFirst(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, context.packageUri), notificationSettings(context), appDetails(context))
        }
    }
}

/** One UI's list, as Samsung documents it: developer.samsung.com/mobile/app-management.html. No other phone has it. */
private val neverSleepingApps = Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY")
    .setPackage("com.samsung.android.lool")
    .putExtra("activity_type", 2)

private fun notificationSettings(context: Context) =
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

private fun appDetails(context: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, context.packageUri)

private val Context.packageUri: Uri get() = Uri.fromParts("package", packageName, null)

/** Opens the first of these that this phone has. */
private fun Context.openFirst(vararg screens: Intent) {
    for (screen in screens) {
        try {
            return startActivity(screen)
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
            // There, but not for other apps.
        }
    }
}
