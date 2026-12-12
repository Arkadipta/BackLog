package com.backlog.app.ui.tasks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.backlog.app.R
import com.backlog.app.ui.common.ChoiceDialog
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.theme.tabular
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/** Whatever [TaskActionsViewModel] is asking. Every screen with task rows has one. */
@Composable
fun TaskPrompts(actions: TaskActionsViewModel, context: RowContext?, formats: DateFormats) {
    if (context == null) return
    when (val prompt = actions.prompt) {
        null -> Unit
        is TaskPrompt.OpenSubtasks -> OpenSubtasksDialog(prompt, actions)
        is TaskPrompt.Reschedule -> RescheduleSheet(prompt, context.today, formats, actions)
        is TaskPrompt.PickDate -> PickDateDialog(prompt, context.today, formats, actions)
        is TaskPrompt.PickStatus -> ChoiceDialog(
            title = "Status",
            options = context.statusesFor(prompt.summary),
            selected = prompt.summary.status,
            label = { it.name },
            onPick = { actions.setStatus(prompt.summary, it) },
            onDismiss = actions::dismiss,
        )
        is TaskPrompt.PickList -> ChoiceDialog(
            title = "Move to list",
            options = prompt.lists,
            selected = prompt.lists.firstOrNull { it.id == prompt.task.listId },
            label = { it.name },
            onPick = { actions.move(prompt.task, it) },
            onDismiss = actions::dismiss,
        )
    }
}

@Composable
private fun OpenSubtasksDialog(prompt: TaskPrompt.OpenSubtasks, actions: TaskActionsViewModel) {
    val count = prompt.openCount
    AlertDialog(
        onDismissRequest = actions::dismiss,
        title = { Text(if (count == 1) "Complete its open sub-task too?" else "Complete its $count open sub-tasks too?") },
        text = { Text(quoted(prompt.summary.task.title)) },
        confirmButton = {
            TextButton(onClick = { actions.answer(prompt, includeSubtasks = true) }) {
                Text(if (count == 1) "Complete both" else "Complete all")
            }
        },
        dismissButton = {
            TextButton(onClick = { actions.answer(prompt, includeSubtasks = false) }) { Text("Leave open") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RescheduleSheet(prompt: TaskPrompt.Reschedule, today: LocalDate, formats: DateFormats, actions: TaskActionsViewModel) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    val task = prompt.task
    // Slides away first, then acts.
    fun closing(act: () -> Unit) {
        scope.launch { sheet.hide() }.invokeOnCompletion { if (actions.prompt == prompt) act() }
    }
    ModalBottomSheet(onDismissRequest = actions::dismiss, sheetState = sheet) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(
                task.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            val tomorrow = tomorrow(today)
            val nextWeek = nextWeek(today)
            SheetRow(R.drawable.ic_wb_twilight, "Tomorrow", formats.weekdayAndDay(tomorrow)) {
                closing { actions.reschedule(task, tomorrow, "tomorrow") }
            }
            SheetRow(R.drawable.ic_next_week, "Next week", formats.weekdayAndDay(nextWeek)) {
                closing { actions.reschedule(task, nextWeek, formats.weekdayAndDay(nextWeek)) }
            }
            SheetRow(R.drawable.ic_calendar_month, "Pick a date", null) { closing { actions.askDate(task) } }
        }
    }
}

@Composable
private fun SheetRow(icon: Int, label: String, detail: String?, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 24.dp),
    ) {
        SymbolIcon(icon, label = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Opens on the task's due date, or today. The picker counts in UTC days, and due dates have no zone (D6). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickDateDialog(prompt: TaskPrompt.PickDate, today: LocalDate, formats: DateFormats, actions: TaskActionsViewModel) {
    val state = rememberDatePickerState(initialSelectedDateMillis = (prompt.task.dueDate ?: today).toEpochDays() * DAY_MILLIS)
    DatePickerDialog(
        onDismissRequest = actions::dismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = {
                    val date = state.selectedDateMillis?.let { LocalDate.fromEpochDays(it.floorDiv(DAY_MILLIS)) }
                    if (date != null) actions.reschedule(prompt.task, date, formats.weekdayAndDay(date))
                },
            ) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = actions::dismiss) { Text("Cancel") } },
    ) {
        DatePicker(state, Modifier.verticalScroll(rememberScrollState()))
    }
}

private const val DAY_MILLIS = 86_400_000L
