package com.backlog.app.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.common.SymbolIcon

/**
 * Settings › Calendar events (D51): the switch, which asks for
 * `READ_CALENDAR`; the strip's and the invitations' switches; whether
 * BackLog may read the calendars; and the calendars by account, each with a
 * checkbox. Per phone, never synced.
 */
@Composable
internal fun EventsSettings(graph: AppGraph) {
    val settings = graph.settings
    val events = graph.events
    val shows by settings.showsEvents.collectAsStateWithLifecycle()
    val hidesEnded by settings.hidesEndedEvents.collectAsStateWithLifecycle()
    val hidesDeclined by settings.hidesDeclinedEvents.collectAsStateWithLifecycle()
    val access by events.access.collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { events.checkAccess() }

    SwitchRow("Show calendar events", "Your calendars’ events in the calendar and Today. BackLog never changes them", shows) { on ->
        settings.setShowsEvents(on)
        // Only turning it on asks; a refusal then shows below, with the way to the phone's settings.
        if (on && !events.hasAccessNow()) ask.launch(Manifest.permission.READ_CALENDAR)
    }
    if (!shows) return
    if (!access) {
        AccessOff()
        return
    }
    SwitchRow("Hide events that have ended", "Today’s schedule drops an event once it ends, instead of fading it", hidesEnded, settings::setHidesEndedEvents)
    SwitchRow("Hide declined invitations", "Events you’ve said no to", hidesDeclined, settings::setHidesDeclinedEvents)
    Calendars(graph)
}

/** The permission is off: say so, with a button to the app's page in the phone's settings. Nothing asks again on its own (D51). */
@Composable
private fun AccessOff() {
    val context = LocalContext.current
    ListItem(
        leadingContent = { SymbolIcon(R.drawable.ic_warning, label = null, tint = MaterialTheme.colorScheme.error) },
        supportingContent = { Text("BackLog can’t read your calendars, so no events show. Allow Calendar in the app’s settings.") },
        trailingContent = {
            TextButton(onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                } catch (_: ActivityNotFoundException) {
                }
            }) { Text("Open settings") }
        },
        colors = rowColors(),
    ) { Text("Calendar access is off") }
}

/** Every calendar the phone has, by account, each with its colour and a checkbox. A new one shows until it's unticked (D51). */
@Composable
private fun Calendars(graph: AppGraph) {
    val calendars by graph.events.calendars.collectAsStateWithLifecycle(emptyList())
    val hidden by graph.settings.hiddenCalendarIds.collectAsStateWithLifecycle()
    if (calendars.isEmpty()) {
        ListItem(supportingContent = { Text("This phone has no calendars") }, colors = rowColors()) { Text("Calendars") }
        return
    }
    for ((account, group) in calendars.groupBy { it.accountName }) {
        Text(
            account.ifEmpty { "On this phone" },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
        )
        for (calendar in group) {
            val shown = calendar.id !in hidden
            ListItem(
                leadingContent = { Box(Modifier.size(14.dp).background(Color(calendar.color), CircleShape)) },
                trailingContent = { Checkbox(shown, onCheckedChange = null) },
                colors = rowColors(),
                modifier = Modifier.toggleable(shown, role = Role.Checkbox) { graph.settings.setCalendarShown(calendar.id, it) },
            ) { Text(calendar.title) }
        }
    }
}

@Composable
internal fun SwitchRow(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        supportingContent = { Text(detail) },
        trailingContent = { Switch(on, onCheckedChange = null) },
        colors = rowColors(),
        modifier = Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange),
    ) { Text(title) }
}
