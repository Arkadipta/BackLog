package com.backlog.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.backlog.app.remind.ReminderIntents
import com.backlog.app.ui.BackLogApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Not when it's recreated, or brought back from Recents with the intent it once had.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) openTask(intent)
        enableEdgeToEdge()
        setContent { BackLogApp(appContainer) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openTask(intent)
    }

    /** A tap on a reminder. */
    private fun openTask(intent: Intent) {
        ReminderIntents.taskToOpen(intent)?.let { appContainer.taskToOpen.value = it }
    }
}
