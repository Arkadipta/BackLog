package com.backlog.app.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.backlog.app.data.AppGraph

/** Opens the first of these screens of the phone's own settings that it has. */
internal fun Context.openFirst(vararg screens: Intent) {
    for (screen in screens) {
        try {
            return startActivity(screen)
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
            // There, but not for other apps.
        }
    }
}

internal val Context.packageUri: Uri get() = Uri.fromParts("package", packageName, null)

internal fun notificationSettings(context: Context) =
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

internal fun appDetails(context: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, context.packageUri)

/** The phone's own switch for full-screen reminders (8.8). Only from Android 14 can it be off. */
internal fun Context.openFullScreenSettings() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        openFirst(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri), notificationSettings(this), appDetails(this))
    }
}

/** Whether Android would keep a reminder from opening full screen, asked as a list or a task is turned on (8.9). */
internal fun AppGraph.lacksFullScreenPermission(): Boolean = reminderSystem?.canShowFullScreen() == false

/** Full screen was turned on for a list or a task, but the phone doesn't allow it. The choice is saved whatever is picked here (D56). */
@Composable
internal fun FullScreenPermissionDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Allow full-screen reminders?") },
        text = {
            Text(
                "Your phone doesn’t let BackLog open reminders full screen yet. Until you allow it in the phone’s settings, " +
                    "they stay ordinary notifications.",
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                context.openFullScreenSettings()
            }) { Text("Open settings") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}
