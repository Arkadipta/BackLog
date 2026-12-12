package com.backlog.app.remind

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.backlog.app.appContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Alarms, the notification's buttons, and the system's news that alarms need
 * setting again. Android starts the process for these if it isn't running, and
 * the app never opens.
 */
@SuppressLint("UnsafeProtectedBroadcastReceiver") // parse() checks the action, and the receiver isn't exported.
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = ReminderIntents.parse(intent) ?: return
        val container = context.appContainer
        // Keeps the process, and for an alarm the phone, awake until the work is done.
        val result = goAsync()
        container.scope.launch {
            try {
                container.handle(event)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A button that failed leaves the notification up, to be pressed again.
                Log.e("Reminders", "Couldn’t handle $intent", e)
            } finally {
                result.finish()
            }
        }
    }
}
