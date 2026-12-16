package com.backlog.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.backlog.app.MainActivity
import com.backlog.app.ui.ListRoute
import com.backlog.app.ui.PlannedRoute
import com.backlog.app.ui.Route
import com.backlog.app.ui.TaskRoute
import com.backlog.app.ui.TodayRoute

/** What a tap on a list widget opens in the app: its list, Today, Planned, or a task. */
object WidgetIntents {
    private const val OPEN = "com.backlog.app.action.WIDGET_OPEN"
    private const val SCHEME = "backlog-widget"

    fun openTask(context: Context, taskId: String): Intent = open(context, "task", taskId)

    fun openTarget(context: Context, target: WidgetTarget): Intent = when (target) {
        WidgetTarget.Today -> open(context, "today", "")
        WidgetTarget.Planned -> open(context, "planned", "")
        is WidgetTarget.OneList -> open(context, "list", target.listId)
    }

    /** The screen [openTask] or [openTarget] asked for, or null for any other intent. */
    fun route(intent: Intent): Route? {
        val uri = intent.data?.takeIf { intent.action == OPEN && it.scheme == SCHEME } ?: return null
        val id = uri.fragment.orEmpty()
        return when (uri.schemeSpecificPart) {
            "today" -> TodayRoute
            "planned" -> PlannedRoute
            "list" -> ListRoute(id).takeIf { id.isNotEmpty() }
            "task" -> TaskRoute(id).takeIf { id.isNotEmpty() }
            else -> null
        }
    }

    // Each its own data, so their PendingIntents stay apart. On top of whatever the app shows, as a reminder's tap is.
    private fun open(context: Context, what: String, id: String) = Intent(context, MainActivity::class.java)
        .setAction(OPEN)
        .setData(Uri.fromParts(SCHEME, what, id))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
}
