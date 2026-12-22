package com.backlog.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.backlog.app.remind.ReminderIntents
import com.backlog.app.ui.BackLogApp
import com.backlog.app.ui.TaskRoute
import com.backlog.app.widget.WidgetIntents

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Not when it's recreated, or brought back from Recents with the intent it once had.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) open(intent)
        enableEdgeToEdge()
        // The database opens while the first frame draws, not after it (8.5).
        fullyDrawnReporter.addOnReportDrawnListener(appContainer::screenDrawn)
        appContainer.open(forScreen = true)
        setContent { BackLogApp(appContainer) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    /** A tap on a reminder, or on a list widget's title or task. */
    private fun open(intent: Intent) {
        val route = ReminderIntents.taskToOpen(intent)?.let(::TaskRoute) ?: WidgetIntents.route(intent)
        route?.let { appContainer.toOpen.value = it }
    }
}
