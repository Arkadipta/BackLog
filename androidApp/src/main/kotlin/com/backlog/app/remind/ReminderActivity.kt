package com.backlog.app.remind

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.os.BundleCompat
import androidx.lifecycle.lifecycleScope
import com.backlog.app.appContainer
import com.backlog.remind.PlannedReminder
import kotlinx.coroutines.launch

/**
 * A reminder over the lock screen (8.8, D56). Android opens it from the
 * notification's full-screen intent, only while the phone is locked or its
 * screen is off. It's the notification drawn large, not an alarm: it makes no
 * sound of its own and lets the screen go off again.
 *
 * The buttons send the notification's own intents to [ReminderReceiver], so
 * the notification goes with them. Leaving any other way (Back, Home) keeps
 * the notification. If the screen just goes off, the reminder is still here
 * when the phone wakes.
 */
class ReminderActivity : ComponentActivity() {
    private var queue by mutableStateOf(ReminderQueue())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val saved = savedInstanceState?.let { BundleCompat.getParcelableArrayList(it, QUEUE, Intent::class.java) }
        (saved ?: listOf(intent)).mapNotNull(ReminderIntents::reminderToShow).forEach { queue = queue.with(it) }
        enableEdgeToEdge()
        val container = appContainer
        container.open()
        // While it's stopped too: a task done on the Mac meanwhile must not be here when the phone wakes.
        lifecycleScope.launch { container.dismissedReminders.collect { show(queue.without(it)) } }
        // Android may show one that rings now only as a heads-up over this.
        lifecycleScope.launch { container.rangReminders.collect { queue = queue.with(it) } }
        setContent { ReminderScreen(container, queue, ::press) }
    }

    /** Another reminder rang while this one is up. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        ReminderIntents.reminderToShow(intent)?.let { queue = queue.with(it) }
    }

    override fun onStart() {
        super.onStart()
        // Swiped away in the shade, or gone while this process wasn't running.
        show(queue.only(appContainer.shownReminders()))
    }

    override fun onResume() {
        super.onResume()
        inFront = true
    }

    override fun onPause() {
        super.onPause()
        inFront = false
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelableArrayList(QUEUE, queue.reminders.mapTo(ArrayList()) { ReminderIntents.fullScreen(this, it) })
    }

    private fun show(next: ReminderQueue) {
        // The last one stays drawn while the window closes.
        if (next.current == null) finish() else queue = next
    }

    private fun press(button: ReminderButton, reminder: PlannedReminder) {
        val id = reminder.notificationId
        sendBroadcast(
            when (button) {
                ReminderButton.COMPLETE -> ReminderIntents.complete(this, id)
                ReminderButton.SNOOZE_10 -> ReminderIntents.snooze10(this, id)
                ReminderButton.SNOOZE_60 -> ReminderIntents.snooze60(this, id)
                ReminderButton.DISMISS -> ReminderIntents.dismiss(this, id)
            },
        )
        // At once, not when the write is done. If that fails, the notification stays.
        show(queue.without(id))
    }

    internal companion object {
        private const val QUEUE = "queue"

        /** It's on screen, and the screen is on. */
        @Volatile var inFront = false
            private set
    }
}
