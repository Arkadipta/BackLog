package com.backlog.app.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.ui.common.ChoiceDialog
import com.backlog.app.ui.common.DateDialog
import com.backlog.app.ui.common.ExtraButton
import com.backlog.app.ui.common.FullScreenPermissionDialog
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.TimeDialog
import com.backlog.app.ui.quickadd.title
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.theme.contextColor
import com.backlog.model.ContextItem
import com.backlog.model.Priority
import com.backlog.model.TaskDetail
import com.backlog.model.TaskField
import com.backlog.model.TaskItem
import com.backlog.model.TaskList
import com.backlog.recur.RepeatPreset
import com.backlog.recur.RepeatRule
import kotlinx.datetime.LocalDate

/** Whatever [TaskDetailViewModel] is asking. */
@Composable
internal fun DetailPrompts(detail: TaskDetail, list: TaskList?, today: LocalDate, formats: DateFormats, model: TaskDetailViewModel) {
    val task = detail.task
    when (val prompt = model.prompt) {
        null -> Unit
        DetailPrompt.PickPriority ->
            ChoiceDialog("Priority", Priority.entries, task.priority, { it.title }, model::setPriority, model::dismiss)
        // The due tile holds the date and the time: Time goes on to the time, keeping the date picked.
        DetailPrompt.PickDueDate -> DateDialog(
            initial = task.dueDate ?: today,
            onPick = { model.setDue(it, task.dueTime) },
            onDismiss = model::dismiss,
            extra = ExtraButton("Time") { model.prompt = DetailPrompt.PickDueTime(it) },
        )
        is DetailPrompt.PickDueTime -> TimeDialog(
            title = "Due time",
            initial = task.dueTime ?: NINE,
            onPick = { model.setDue(prompt.date, it) },
            onDismiss = model::dismiss,
            extra = ExtraButton("All day") { model.setDue(prompt.date, null) },
        )
        DetailPrompt.PickReminder -> ChoiceDialog(
            title = "Reminder",
            options = ReminderChoice.all(task),
            selected = ReminderChoice.of(task.reminder),
            label = { it.label },
            onPick = model::pickReminder,
            onDismiss = model::dismiss,
            extra = { FullScreenSwitch(task, list) { model.setFullScreen(task, it) } },
        )
        DetailPrompt.PickReminderDate -> {
            val start = remember { model.reminderStart(task) }
            DateDialog(start.date, { model.prompt = DetailPrompt.PickReminderTime(it, start.time) }, model::dismiss)
        }
        is DetailPrompt.PickReminderTime ->
            TimeDialog("Reminder time", prompt.initial, { model.setReminder(prompt.date, it) }, model::dismiss)
        DetailPrompt.PickRepeat -> RepeatDialog(task, today, model)
        is DetailPrompt.BuildRepeat -> RepeatBuilder(
            prompt.draft,
            formats,
            onEdit = model::editRepeat,
            onSave = { rule, from -> model.setRepeat(task, rule, from, today) },
            onDismiss = model::dismiss,
        )
        DetailPrompt.AddContext -> ContextDialog(detail.contexts, model)
        is DetailPrompt.EditField -> FieldDialog(prompt.field, detail.fields, model)
    }
    if (model.needsFullScreenPermission) FullScreenPermissionDialog(model::dismissFullScreenPermission)
}

/**
 * Whether this task's reminders open over the lock screen (8.9, D56). A list
 * that's on covers all its tasks, so then the switch is on and can't be
 * turned off here.
 */
@Composable
private fun FullScreenSwitch(task: TaskItem, list: TaskList?, onChange: (Boolean) -> Unit) {
    val choices by LocalGraph.current.settings.fullScreen.collectAsStateWithLifecycle()
    val byList = task.listId in choices.listIds
    val on = byList || task.seriesKey in choices.seriesKeys
    Column {
        HorizontalDivider()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(on, enabled = !byList, role = Role.Switch, onValueChange = onChange)
                .padding(top = 12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Full screen", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    if (byList) "On for every task in “${list?.name.orEmpty()}”" else "While the phone is locked or asleep. Shows the task without unlocking",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Switch(on, onCheckedChange = null, enabled = !byList)
        }
    }
}

/** Never, the presets for the due date, or today's for a task without one (D23), and the builder. */
@Composable
private fun RepeatDialog(task: TaskItem, today: LocalDate, model: TaskDetailViewModel) {
    val custom = "Custom…"
    val rule = task.repeatRule
    val presets = RepeatPreset.suggestions(task.dueDate ?: today).map { it.toRule() }
    // Null is Never; the string is the builder, which also stands for a rule that isn't a preset.
    val options: List<Any?> = listOf(null) + presets + custom
    ChoiceDialog(
        title = "Repeat",
        options = options,
        selected = if (rule == null || rule in presets) rule else custom,
        label = { option ->
            when (option) {
                null -> "Never"
                is RepeatRule -> option.describe()
                else -> custom
            }
        },
        onPick = { option ->
            if (option == custom) model.buildRepeat(task, today) else model.setRepeat(task, option as RepeatRule?, task.repeatFrom, today)
        },
        onDismiss = model::dismiss,
    )
}

/** Names a context, with the existing ones that start with what's typed. */
@Composable
private fun ContextDialog(attached: List<ContextItem>, model: TaskDetailViewModel) {
    val names by model.contextNames.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val typed = text.trim().removePrefix("@").trim()
    val has = attached.firstOrNull { it.name.equals(typed, ignoreCase = true) }
    val existing = names.firstOrNull { it.equals(typed, ignoreCase = true) }
    val suggestions = names.filter { name ->
        name.startsWith(typed, ignoreCase = true) && attached.none { it.name.equals(name, ignoreCase = true) }
    }
    fun add() {
        if (typed.isNotEmpty() && has == null) model.addContext(existing ?: typed)
    }
    AlertDialog(
        onDismissRequest = model::dismiss,
        title = { Text("Add a context") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Name") },
                    singleLine = true,
                    supportingText = {
                        Text(
                            when {
                                typed.isEmpty() -> "Such as errands, or calls"
                                has != null -> "The task has @${has.name} already."
                                existing != null -> "Adds @$existing."
                                else -> "Creates the context @$typed."
                            },
                        )
                    },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                for (name in suggestions) {
                    Text(
                        "@$name",
                        style = MaterialTheme.typography.bodyLarge,
                        color = contextColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { model.addContext(name) }
                            .heightIn(min = 48.dp)
                            .wrapContentHeight()
                            .padding(horizontal = 16.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = ::add, enabled = typed.isNotEmpty() && has == null) { Text("Add") } },
        dismissButton = { TextButton(onClick = model::dismiss) { Text("Cancel") } },
    )
}

/** A field's key and value (D32). A blank value removes it, and so does its button. */
@Composable
private fun FieldDialog(field: TaskField?, fields: List<TaskField>, model: TaskDetailViewModel) {
    var key by rememberSaveable { mutableStateOf(field?.key.orEmpty()) }
    var value by rememberSaveable { mutableStateOf(field?.value.orEmpty()) }
    val keyFocus = remember { FocusRequester() }
    val valueFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { (if (field == null) keyFocus else valueFocus).requestFocus() }
    val replaced = fields.firstOrNull { it != field && it.key.equals(key.trim(), ignoreCase = true) }
    val valid = key.isNotBlank() && (field != null || value.isNotBlank())
    fun save() {
        if (valid) model.setField(key, value, field)
    }
    AlertDialog(
        onDismissRequest = model::dismiss,
        title = { Text(if (field == null) "Add a field" else "Edit field") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text("Key") },
                    singleLine = true,
                    supportingText = replaced?.let { { Text("Replaces the value of ${it.key}.") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { valueFocus.requestFocus() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(keyFocus),
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("Value") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(valueFocus),
                )
                if (field != null) {
                    TextButton(onClick = { model.removeField(field) }) { Text("Remove field", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = { TextButton(onClick = ::save, enabled = valid) { Text(if (field == null) "Add" else "Save") } },
        dismissButton = { TextButton(onClick = model::dismiss) { Text("Cancel") } },
    )
}
