package com.backlog.app.ui.detail

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.ui.Route
import com.backlog.app.ui.TaskRoute
import com.backlog.app.ui.common.AddField
import com.backlog.app.ui.common.BackLogScaffold
import com.backlog.app.ui.common.InlineField
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.ReorderState
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.dragHandle
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.inOrder
import com.backlog.app.ui.common.rememberCanNotify
import com.backlog.app.ui.common.rememberReorderState
import com.backlog.app.ui.common.reorderable
import com.backlog.app.ui.quickadd.title
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.TaskActionsViewModel
import com.backlog.app.ui.tasks.StatusCheckbox
import com.backlog.app.ui.tasks.plainCategory
import com.backlog.app.ui.tasks.TaskPrompts
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.contextColor
import com.backlog.app.ui.theme.drawable
import com.backlog.app.ui.theme.listIcon
import com.backlog.app.ui.theme.tabular
import com.backlog.app.ui.theme.tint
import com.backlog.model.ListColor
import com.backlog.model.RepeatFrom
import com.backlog.model.TaskDetail
import com.backlog.model.TaskItem
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/**
 * A task's every field (spec, Android app › Screens › Task detail), or a
 * sub-task's title and its parent. It closes if the task is deleted, here or
 * on another device.
 */
@Composable
fun TaskDetailScreen(taskId: String, open: (Route) -> Unit, onBack: () -> Unit) {
    val model = graphViewModel(key = "detail:$taskId") { TaskDetailViewModel(it, taskId) }
    val actions = graphViewModel(key = "actions:$taskId") { TaskActionsViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    val detail = state?.detail
    val deleted = state != null && detail == null
    LaunchedEffect(deleted) { if (deleted) onBack() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.saveNotes() }
    val formats = rememberDateFormats()

    BackLogScaffold(
        title = {},
        onBack = onBack,
        actions = {
            if (detail != null) {
                IconButton(onClick = { actions.delete(detail.task) }) { SymbolIcon(R.drawable.ic_delete, "Delete task") }
            }
        },
    ) { padding ->
        val context = state?.context
        if (detail != null && context != null) {
            DetailContent(detail, context.today, formats, model, actions, open, padding)
        }
    }
    TaskPrompts(actions, state?.context, formats)
    if (detail != null) state?.let { DetailPrompts(detail, it.context.today, formats, model) }
}

@Composable
private fun DetailContent(
    detail: TaskDetail,
    today: LocalDate,
    formats: DateFormats,
    model: TaskDetailViewModel,
    actions: TaskActionsViewModel,
    open: (Route) -> Unit,
    padding: PaddingValues,
) {
    val task = detail.task
    val column = rememberLazyListState()
    val subtasks = detail.checklist.items
    val reorder = rememberReorderState(column, remember(subtasks) { subtasks.map { it.id } }) { id, order -> model.moveSubtask(id, order) }
    // Opens on the notes as they read, or on an empty field to write them in.
    var previews by rememberSaveable { mutableStateOf(!task.notesMd.isNullOrBlank()) }
    val direction = LocalLayoutDirection.current
    LazyColumn(
        state = column,
        contentPadding = PaddingValues(
            start = padding.calculateStartPadding(direction),
            end = padding.calculateEndPadding(direction),
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding() + 24.dp,
        ),
        // Above the keyboard, so the line being typed stays in view.
        modifier = Modifier.fillMaxSize().imePadding(),
    ) {
        item("title") { TitleRow(detail, model, actions) }
        val parent = detail.parent
        if (parent != null) {
            item("parent") {
                DetailRow(R.drawable.ic_checklist, "Sub-task of", parent.title) { open(TaskRoute(parent.id)) }
            }
        }
        if (task.isSubtask) return@LazyColumn
        item("list") {
            DetailRow(
                detail.list?.listIcon?.drawable ?: R.drawable.ic_checklist,
                "List",
                detail.list?.name.orEmpty(),
                iconTint = detail.list?.color?.color,
            ) { actions.askList(task) }
        }
        // A list that uses only TODO and DONE shows no status UI (D33).
        if (detail.statuses.any { !it.isBuiltIn }) {
            item("status") {
                DetailRow(detail.status.category.drawable, "Status", detail.status.name, iconTint = detail.status.category.tint) {
                    actions.askStatus(detail.summary)
                }
            }
        }
        item("priority") {
            DetailRow(R.drawable.ic_priority_high, "Priority", task.priority.title) { model.prompt = DetailPrompt.PickPriority }
        }
        schedule(task, today, formats, model)
        item("contexts") { Contexts(detail, model) }
        item("fields") { Section("Fields") }
        items(detail.fields, key = { "field:${it.key.lowercase()}" }) { field ->
            DetailRow(R.drawable.ic_sell, field.key, field.value, Modifier.animateItem()) { model.prompt = DetailPrompt.EditField(field) }
        }
        item("add-field") {
            AddRow("Add a field", Modifier.animateItem()) { model.prompt = DetailPrompt.EditField(null) }
        }
        item("subtasks") {
            Section("Sub-tasks") {
                detail.checklist.progress?.let {
                    Text(
                        "${it.done}/${it.total}",
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { contentDescription = "${it.done} of ${it.total} sub-tasks done" },
                    )
                }
            }
        }
        items(subtasks.inOrder(reorder.order) { it.id }, key = { it.id }, contentType = { "subtask" }) { item ->
            SubtaskRow(item, detail.list?.color, reorder, model)
        }
        item("add-subtask") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.animateItem().fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp, end = 16.dp),
            ) {
                SymbolIcon(R.drawable.ic_add, label = null, Modifier.padding(12.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                AddField(
                    model.newSubtask,
                    "Add a sub-task",
                    MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    Modifier.weight(1f).padding(start = 4.dp, top = 12.dp, bottom = 12.dp),
                    onAdd = model::addSubtask,
                )
            }
        }
        item("notes-header") {
            Section("Notes", Modifier.animateItem()) {
                NotesModeToggle(previews) {
                    if (it) model.saveNotes()
                    previews = it
                }
            }
        }
        item("notes") {
            val place = Modifier.animateItem().padding(horizontal = 16.dp, vertical = 8.dp)
            if (previews) NotesPreview(model.notes, place) else NotesField(model.notes, model::editNotes, model::saveNotes, place)
        }
    }
}

/** Due date and time, reminder and repeat. */
private fun LazyListScope.schedule(task: TaskItem, today: LocalDate, formats: DateFormats, model: TaskDetailViewModel) {
    val date = task.dueDate
    val time = task.dueTime
    item("due") {
        DetailRow(
            R.drawable.ic_calendar_month,
            "Due date",
            date?.let { formats.due(it, null, today) } ?: "None",
            clear = if (date == null) null else ({ model.setDue(null, null) }),
            valueTint = if (date != null && date < today && !task.isCompleted) MaterialTheme.colorScheme.error else null,
        ) { model.prompt = DetailPrompt.PickDueDate }
    }
    if (date != null) {
        item("time") {
            DetailRow(
                R.drawable.ic_schedule,
                "Time",
                time?.let(formats::time) ?: "All day",
                Modifier.animateItem(),
                clear = if (time == null) null else ({ model.setDue(date, null) }),
            ) { model.prompt = DetailPrompt.PickDueTime }
        }
    }
    item("reminder") {
        val zone = TimeZone.currentSystemDefault()
        val graph = LocalGraph.current
        DetailRow(
            R.drawable.ic_notifications,
            "Reminder",
            task.reminder?.let { reminderValue(it, today, zone, formats) } ?: "None",
            Modifier.animateItem(),
            note = reminderNote(task, graph.data.nowMillis(), zone, formats, rememberCanNotify()),
            clear = if (task.reminder == null) null else ({ model.pickReminder(ReminderChoice.None) }),
        ) { model.prompt = DetailPrompt.PickReminder }
    }
    item("repeat") {
        val rule = remember(task.rrule) { task.repeatRule }
        DetailRow(
            R.drawable.ic_repeat,
            "Repeat",
            rule?.describe() ?: "Never",
            Modifier.animateItem(),
            note = if (rule != null && task.repeatFrom == RepeatFrom.COMPLETION) "Counts from the day it’s done." else null,
            clear = if (rule == null) null else ({ model.setRepeat(task, null, RepeatFrom.DUE, today) }),
        ) { model.prompt = DetailPrompt.PickRepeat }
    }
}

@Composable
private fun TitleRow(detail: TaskDetail, model: TaskDetailViewModel, actions: TaskActionsViewModel) {
    val task = detail.task
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, bottom = 8.dp)) {
        StatusCheckbox(task, detail.status.category, detail.list?.color, onToggle = { actions.toggle(detail.summary) })
        InlineField(
            task.title,
            "Title",
            MaterialTheme.typography.titleLarge.copy(
                color = if (task.isCompleted) colors.onSurfaceVariant else colors.onSurface,
                textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
            ),
            Modifier.weight(1f).padding(start = 4.dp, top = 10.dp, bottom = 10.dp),
        ) { model.rename(task.id, it) }
    }
}

/** A field: its name, its value, and a button that clears it. A tap changes it. */
@Composable
private fun DetailRow(
    @DrawableRes icon: Int,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    iconTint: Color? = null,
    valueTint: Color? = null,
    note: String? = null,
    clear: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .weight(1f)
                .clickable(onClickLabel = "Change", role = Role.Button, onClick = onClick)
                .heightIn(min = 56.dp)
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        ) {
            SymbolIcon(icon, label = null, tint = iconTint ?: colors.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(value, style = MaterialTheme.typography.bodyLarge.tabular(), color = valueTint ?: colors.onSurface)
                if (note != null) {
                    Text(note, style = MaterialTheme.typography.bodySmall.tabular(), color = colors.onSurfaceVariant)
                }
            }
        }
        if (clear != null) {
            IconButton(onClick = clear, modifier = Modifier.padding(end = 4.dp)) {
                SymbolIcon(R.drawable.ic_close, "Clear ${label.lowercase()}", Modifier.size(20.dp), colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun AddRow(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp),
    ) {
        SymbolIcon(R.drawable.ic_add, label = null, tint = color)
        Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

@Composable
private fun Section(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

/** A tap on a context takes it off; suggestions come from the existing ones (D31). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Contexts(detail: TaskDetail, model: TaskDetailViewModel) {
    Column {
        Section("Contexts")
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (context in detail.contexts) {
                InputChip(
                    selected = false,
                    onClick = { model.removeContext(context.id) },
                    label = { Text("@${context.name}", color = contextColor, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingIcon = { SymbolIcon(R.drawable.ic_close, "Remove", Modifier.size(18.dp)) },
                )
            }
            AssistChip(
                onClick = { model.prompt = DetailPrompt.AddContext },
                label = { Text("Add a context") },
                leadingIcon = { SymbolIcon(R.drawable.ic_add, label = null, Modifier.size(18.dp)) },
            )
        }
    }
}

/** Ticked, renamed in place and dragged by its handle. The delete button shows while it's being edited. */
@Composable
private fun LazyItemScope.SubtaskRow(item: TaskItem, color: ListColor?, reorder: ReorderState, model: TaskDetailViewModel) {
    var editing by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val lift by animateDpAsState(if (reorder.draggedKey == item.id) 6.dp else 0.dp, label = "lift")
    Surface(
        shape = RoundedCornerShape(16.dp),
        shadowElevation = lift,
        color = if (lift > 0.dp) colors.surfaceContainerHigh else Color.Transparent,
        modifier = Modifier.reorderable(this, reorder, item.id).padding(horizontal = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusCheckbox(item, item.plainCategory, color, onToggle = { model.toggleSubtask(item) })
            InlineField(
                item.title,
                "Sub-task",
                MaterialTheme.typography.bodyLarge.copy(
                    color = if (item.isCompleted) colors.onSurfaceVariant else colors.onSurface,
                    textDecoration = if (item.isCompleted) TextDecoration.LineThrough else null,
                ),
                Modifier
                    .weight(1f)
                    .padding(start = 4.dp, top = 12.dp, bottom = 12.dp)
                    .semantics {
                        customActions = listOf(
                            CustomAccessibilityAction("Move up") { model.moveSubtask(item.id, -1); true },
                            CustomAccessibilityAction("Move down") { model.moveSubtask(item.id, 1); true },
                            CustomAccessibilityAction("Delete") { model.deleteSubtask(item); true },
                        )
                    },
                onFocus = { editing = it },
            ) { model.rename(item.id, it) }
            if (editing) {
                IconButton(onClick = { model.deleteSubtask(item) }) {
                    SymbolIcon(R.drawable.ic_close, "Delete “${item.title}”", Modifier.size(20.dp), colors.onSurfaceVariant)
                }
            }
            SymbolIcon(
                R.drawable.ic_drag_handle,
                label = "Drag “${item.title}”",
                Modifier.dragHandle(reorder, item.id).padding(12.dp),
                colors.onSurfaceVariant,
            )
        }
    }
}
