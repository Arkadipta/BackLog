package com.backlog.app.remind

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.data.AppContainer
import com.backlog.app.data.DataState
import com.backlog.app.ui.common.LocalReducedMotion
import com.backlog.app.ui.common.PreviewSurface
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.animatePanelEntrance
import com.backlog.app.ui.common.panelEntrance
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.BackLogTheme
import com.backlog.app.ui.theme.Tone
import com.backlog.app.ui.theme.tabular
import com.backlog.model.Checklist
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.SubtaskProgress
import com.backlog.model.TaskItem
import com.backlog.remind.PlannedReminder
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.toKotlinLocalDate

/** The full-screen reminder's buttons, in the notification's words. */
internal enum class ReminderButton(val label: String) {
    COMPLETE("Complete"),
    SNOOZE_10("Snooze 10 min"),
    SNOOZE_60("Snooze 1 h"),
    DISMISS("Dismiss"),
}

/**
 * What [ReminderActivity] shows: [queue]'s first reminder. Its title and due
 * text come with it, so they're there from the first frame; the sub-tasks
 * follow once the database is open, and stay current.
 */
@Composable
internal fun ReminderScreen(container: AppContainer, queue: ReminderQueue, onPress: (ReminderButton, PlannedReminder) -> Unit) {
    val wallpaperColors by container.settings.wallpaperColors.collectAsStateWithLifecycle()
    val blackBackground by container.settings.blackBackground.collectAsStateWithLifecycle()
    val state by container.state.collectAsStateWithLifecycle()
    val data = (state as? DataState.Ready)?.graph?.data
    BackLogTheme(wallpaperColors, blackBackground) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val reminder = queue.current ?: return@Surface
            // A new page for each, so each one arrives.
            key(reminder.taskId) {
                val detail by remember(data) { data?.tasks?.detail(reminder.taskId) ?: flowOf(null) }.collectAsStateWithLifecycle(null)
                val today by remember(data) { data?.dates?.currentDate ?: flowOf() }
                    .collectAsStateWithLifecycle(java.time.LocalDate.now().toKotlinLocalDate())
                // The next one's Complete lands under the finger that pressed the last one's.
                val arrived = remember { SystemClock.uptimeMillis() }
                val entrance by animatePanelEntrance()
                ReminderPage(
                    title = detail?.task?.title ?: reminder.title,
                    due = dueText(reminder, today, rememberDateFormats()),
                    checklist = detail?.checklist,
                    waiting = queue.waiting,
                    modifier = Modifier.panelEntrance({ entrance }, LocalReducedMotion.current),
                ) { if (SystemClock.uptimeMillis() - arrived >= DOUBLE_TAP_MILLIS) onPress(it, reminder) }
            }
        }
    }
}

private const val DOUBLE_TAP_MILLIS = 400L

/** The reminder above its buttons, or beside them where the screen is wide and low. */
@Composable
private fun ReminderPage(
    title: String,
    due: String?,
    checklist: Checklist?,
    waiting: Int,
    modifier: Modifier = Modifier,
    onPress: (ReminderButton) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize().safeDrawingPadding().padding(24.dp).semantics { paneTitle = "Reminder" }) {
        if (maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Reminder(title, due, checklist, bell = false) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Buttons(waiting, onPress) }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Reminder(title, due, checklist, bell = true) }
                Buttons(waiting, onPress)
            }
        }
    }
}

/** [bell] is left out where the screen is low, to leave room for the sub-tasks. */
@Composable
private fun Reminder(title: String, due: String?, checklist: Checklist?, bell: Boolean) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
    ) {
        if (bell) {
            Surface(shape = BackLogShapes.RoundContainer, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(72.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    SymbolIcon(R.drawable.ic_notifications, label = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(36.dp))
                }
            }
        }
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp).semantics { heading() },
        )
        if (due != null) {
            Text(due, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        checklist?.progress?.let { Subtasks(checklist.items, it) }
    }
}

/** The sub-tasks (D56), to read only: ticking them is for the app. */
@Composable
private fun Subtasks(items: List<TaskItem>, progress: SubtaskProgress) {
    val lines = remember(items) { ReminderSubtasks.of(items) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = BackLogShapes.Tile, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "${progress.done}/${progress.total}",
                style = MaterialTheme.typography.labelLarge.tabular(),
                color = quiet,
                modifier = Modifier.semantics { contentDescription = "${progress.done} of ${progress.total} sub-tasks done" },
            )
            for (item in lines.shown) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.semantics(mergeDescendants = true) {},
                ) {
                    val done = item.isCompleted
                    SymbolIcon(
                        if (done) R.drawable.ic_check_circle else R.drawable.ic_circle,
                        label = if (done) "Done" else "Open",
                        tint = if (done) quiet else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        item.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (done) quiet else MaterialTheme.colorScheme.onSurface,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (lines.more > 0) Text("+${lines.more} more", style = MaterialTheme.typography.bodyMedium, color = quiet)
        }
    }
}

@Composable
private fun Buttons(waiting: Int, onPress: (ReminderButton) -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
    ) {
        if (waiting > 0) {
            Text(
                if (waiting == 1) "1 more reminder after this" else "$waiting more reminders after this",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val tall = Modifier.heightIn(min = 56.dp)
        Button(onClick = { onPress(ReminderButton.COMPLETE) }, modifier = tall.fillMaxWidth()) { Text(ReminderButton.COMPLETE.label) }
        // As tall as each other when large text wraps in one.
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (snooze in listOf(ReminderButton.SNOOZE_10, ReminderButton.SNOOZE_60)) {
                FilledTonalButton(onClick = { onPress(snooze) }, modifier = tall.weight(1f).fillMaxHeight()) { Text(snooze.label, textAlign = TextAlign.Center) }
            }
        }
        TextButton(onClick = { onPress(ReminderButton.DISMISS) }, modifier = tall.fillMaxWidth()) { Text(ReminderButton.DISMISS.label) }
    }
}

private fun previewSubtasks(vararg titles: Pair<String, Boolean>) = Checklist(
    titles.mapIndexed { index, (title, done) ->
        TaskItem(
            id = "sub-$index", listId = "list", parentId = "task", title = title, notesMd = null, priority = Priority.NONE,
            dueDate = null, dueTime = null, reminder = null, rrule = null, repeatFrom = RepeatFrom.DUE, seriesId = null,
            completedAt = if (done) 1L else null, sortKey = "a$index",
        )
    },
)

private val packing = previewSubtasks(
    "Passport" to true, "Chargers" to false, "Sunscreen" to false, "Book the cab" to true,
    "Medicines" to false, "Rain jackets" to false, "Snacks for the train" to false, "Water the plants" to true,
)

@Composable
private fun PreviewReminder(tone: Tone, checklist: Checklist? = packing, waiting: Int = 0, fontScale: Float = 1f) = PreviewSurface(tone) {
    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
        ReminderPage("Pack for the Goa trip", "Due today 17:00", checklist, waiting) { }
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
internal fun ReminderFullScreenDark() = PreviewReminder(Tone.DARK, waiting = 1)

@Preview(widthDp = 390, heightDp = 844)
@Composable
internal fun ReminderFullScreenLight() = PreviewReminder(Tone.LIGHT)

@Preview(widthDp = 390, heightDp = 844)
@Composable
internal fun ReminderFullScreenBlack() = PreviewReminder(Tone.BLACK, checklist = null)

@Preview(widthDp = 390, heightDp = 844)
@Composable
internal fun ReminderFullScreenLargeText() = PreviewReminder(Tone.DARK, fontScale = 1.5f)

@Preview(widthDp = 844, heightDp = 390)
@Composable
internal fun ReminderFullScreenLandscape() = PreviewReminder(Tone.DARK, waiting = 2)
