package com.backlog.app.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.ui.Route
import com.backlog.app.ui.TaskRoute
import com.backlog.app.ui.common.BUTTON_SPACE
import com.backlog.app.ui.common.BackLogScaffold
import com.backlog.app.ui.common.InlineField
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.LocalSnackbars
import com.backlog.app.ui.common.PreviewSurface
import com.backlog.app.ui.common.SegmentPosition
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.inOrder
import com.backlog.app.ui.common.rememberCanNotify
import com.backlog.app.ui.common.rememberReorderState
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.PreviewTasks
import com.backlog.app.ui.tasks.StatusCheckbox
import com.backlog.app.ui.tasks.TaskActionsViewModel
import com.backlog.app.ui.tasks.TaskPrompts
import com.backlog.app.ui.tasks.TaskRowActions
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.Tone
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.drawable
import com.backlog.app.ui.theme.listIcon
import com.backlog.model.Checklist
import com.backlog.model.ContextItem
import com.backlog.model.ListColor
import com.backlog.model.Priority
import com.backlog.model.Reminder
import com.backlog.model.RepeatFrom
import com.backlog.model.StatusCategory
import com.backlog.model.TaskDetail
import com.backlog.model.TaskField
import com.backlog.model.TaskItem
import com.backlog.model.TaskList
import com.backlog.model.TaskStatus
import com.backlog.recur.RepeatRule
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant

/**
 * A task's every field (spec, Android app › Screens › Task detail), in the
 * redesign's layout (D41), or a sub-task's title and its parent. It closes if
 * the task is deleted, here or on another device.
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
    TaskDetailPage(
        detail = detail,
        today = state?.context?.today,
        nowMillis = LocalGraph.current.data.nowMillis(),
        canNotify = rememberCanNotify(),
        formats = formats,
        edits = model,
        actions = actions,
        openTask = { open(TaskRoute(it)) },
        onBack = onBack,
    )
    TaskPrompts(actions, state?.context, formats)
    if (detail != null) state?.let { DetailPrompts(detail, it.context.today, formats, model) }
}

/**
 * The screen without its view models, so previews can show it: the top bar
 * with the status split button and More, the content, and Mark done.
 * Nothing shows under the bar until [detail] and [today] are read.
 */
@Composable
internal fun TaskDetailPage(
    detail: TaskDetail?,
    today: LocalDate?,
    nowMillis: Long,
    canNotify: Boolean,
    formats: DateFormats,
    edits: TaskDetailEdits,
    actions: TaskRowActions,
    openTask: (String) -> Unit,
    onBack: () -> Unit,
) {
    BackLogScaffold(
        title = {},
        onBack = onBack,
        actions = {
            if (detail != null) {
                // A list that uses only TODO and DONE shows no status UI, and a sub-task has none (D33).
                if (detail.usesStatuses) {
                    StatusSplitButton(detail.status, detail.statuses, onPick = { actions.setStatus(detail.summary, it) })
                }
                MoreMenu(detail, actions)
            }
        },
        button = { if (detail != null) MarkDoneButton(detail, actions) },
    ) { padding ->
        if (detail != null && today != null) {
            DetailContent(detail, today, nowMillis, canNotify, formats, edits, actions, openTask, padding)
        }
    }
}

/** A list with statuses besides TODO and DONE, for a top-level task. A sub-task's [TaskDetail.statuses] is empty. */
private val TaskDetail.usesStatuses: Boolean get() = statuses.any { !it.isBuiltIn }

@Composable
private fun MoreMenu(detail: TaskDetail, actions: TaskRowActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { SymbolIcon(R.drawable.ic_more_vert, "More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (!detail.task.isSubtask) {
                DropdownMenuItem(
                    text = { Text("Move to list") },
                    leadingIcon = { SymbolIcon(R.drawable.ic_drive_file_move, label = null) },
                    onClick = {
                        open = false
                        actions.askList(detail.task)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("Delete") },
                leadingIcon = { SymbolIcon(R.drawable.ic_delete, label = null) },
                onClick = {
                    open = false
                    actions.delete(detail.task)
                },
            )
        }
    }
}

/** Mark done, 64 dp on `primary` (D41). A closed task's reopens it instead, as unticking does. */
@Composable
private fun MarkDoneButton(detail: TaskDetail, actions: TaskRowActions) {
    val closed = detail.task.isCompleted
    val colors = MaterialTheme.colorScheme
    val label = if (closed) "Reopen" else "Mark done"
    ExtendedFloatingActionButton(
        onClick = { actions.toggle(detail.summary) },
        shape = BackLogShapes.ExtendedFab,
        containerColor = if (closed) colors.secondaryContainer else colors.primary,
        contentColor = if (closed) colors.onSecondaryContainer else colors.onPrimary,
        icon = { SymbolIcon(if (closed) R.drawable.ic_undo else R.drawable.ic_check, label = null) },
        text = { Text(label, style = MaterialTheme.typography.titleMedium, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        // Material's button hides its text from TalkBack, so it's named here.
        modifier = Modifier.heightIn(min = 64.dp).semantics { contentDescription = label },
    )
}

@Composable
private fun DetailContent(
    detail: TaskDetail,
    today: LocalDate,
    nowMillis: Long,
    canNotify: Boolean,
    formats: DateFormats,
    edits: TaskDetailEdits,
    actions: TaskRowActions,
    openTask: (String) -> Unit,
    padding: PaddingValues,
) {
    val task = detail.task
    val column = rememberLazyListState()
    val subtasks = detail.checklist.items
    val reorder = rememberReorderState(column, remember(subtasks) { subtasks.map { it.id } }) { id, order -> edits.moveSubtask(id, order) }
    // Opens on the notes as they read, or on an empty field to write them in.
    var previews by rememberSaveable { mutableStateOf(!task.notesMd.isNullOrBlank()) }
    val direction = LocalLayoutDirection.current
    LazyColumn(
        state = column,
        contentPadding = PaddingValues(
            start = padding.calculateStartPadding(direction),
            end = padding.calculateEndPadding(direction),
            top = padding.calculateTopPadding(),
            // Room to scroll the notes above Mark done.
            bottom = padding.calculateBottomPadding() + BUTTON_SPACE,
        ),
        // Above the keyboard, so the line being typed stays in view.
        modifier = Modifier.fillMaxSize().imePadding(),
    ) {
        item("title") { TitleBlock(detail, edits, actions, openTask) }
        if (task.isSubtask) return@LazyColumn
        item("tiles") {
            PropertyTiles(
                task, today, nowMillis, formats, edits,
                warning = reminderWarning(task, nowMillis, formats, canNotify),
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 24.dp),
            )
        }
        item("tags") { TagsCard(detail.contexts, detail.fields, edits, Modifier.padding(top = 8.dp)) }
        item("subtasks") { SubtasksHeader(detail.checklist, Modifier.animateItem().padding(top = 8.dp).cardSlice(CardSlice.TOP)) }
        val shown = subtasks.inOrder(reorder.order) { it.id }
        // The add line ends the group.
        val rows = shown.size + 1
        itemsIndexed(shown, key = { _, item -> item.id }, contentType = { _, _ -> "subtask" }) { index, item ->
            SubtaskRow(item, detail.list?.color, SegmentPosition.of(index, rows), reorder, edits)
        }
        item("add-subtask") { AddSubtaskRow(SegmentPosition.of(rows - 1, rows), edits, Modifier.animateItem()) }
        item("notes") {
            Column(Modifier.animateItem().padding(top = 8.dp).cardSlice(CardSlice.WHOLE)) {
                CardHeader("Notes") {
                    NotesModeToggle(previews) {
                        if (it) edits.saveNotes()
                        previews = it
                    }
                }
                val place = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp)
                if (previews) NotesPreview(edits.notes, place) else NotesField(edits.notes, edits::editNotes, edits::saveNotes, place)
            }
        }
    }
}

/** The 44 dp checkbox and the 32 sp title, edited in place, over the list's chip, or a sub-task's parent's. */
@Composable
private fun TitleBlock(detail: TaskDetail, edits: TaskDetailEdits, actions: TaskRowActions, openTask: (String) -> Unit) {
    val task = detail.task
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 20.dp, top = 12.dp)) {
        StatusCheckbox(
            task,
            detail.status.category,
            detail.list?.color,
            onToggle = { actions.toggle(detail.summary) },
            onLongPress = if (detail.usesStatuses) ({ actions.askStatus(detail.summary) }) else null,
            size = 44.dp,
        )
        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            InlineField(
                task.title,
                "Title",
                MaterialTheme.typography.headlineLarge.copy(
                    color = if (task.isCompleted) colors.onSurfaceVariant else colors.onSurface,
                    textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
                ),
                Modifier.fillMaxWidth().padding(top = 4.dp),
            ) { edits.rename(task.id, it) }
            val parent = detail.parent
            val list = detail.list
            when {
                parent != null -> TitleChip(R.drawable.ic_checklist, parent.title, "Open", prefix = "Sub-task of") { openTask(parent.id) }
                list != null -> TitleChip(list.listIcon.drawable, list.name, "Move to another list", iconTint = list.color.color) {
                    actions.askList(task)
                }
            }
        }
    }
}

// Previews -------------------------------------------------------------------------------------

/** [TaskDetailEdits] in memory: the previews' notes and prompts, saving nothing. */
private class PreviewEdits(override val notes: String = "") : TaskDetailEdits {
    override var prompt: DetailPrompt? = null
    override val newSubtask = TextFieldState()
    override fun rename(id: String, title: String) = Unit
    override fun setPriority(priority: Priority) = Unit
    override fun setDue(date: LocalDate?, time: LocalTime?) = Unit
    override fun pickReminder(choice: ReminderChoice) = Unit
    override fun setRepeat(task: TaskItem, rule: RepeatRule?, from: RepeatFrom, today: LocalDate) = Unit
    override fun removeContext(id: String) = Unit
    override fun addSubtask() = Unit
    override fun toggleSubtask(item: TaskItem) = Unit
    override fun deleteSubtask(item: TaskItem) = Unit
    override fun moveSubtask(id: String, order: List<String>) = Unit
    override fun moveSubtask(id: String, by: Int) = Unit
    override fun editNotes(text: String) = Unit
    override fun saveNotes() = Unit
}

/** The previews' fake task details, on [PreviewTasks.today] at 10:00. */
internal object PreviewDetails {
    private val zone = TimeZone.currentSystemDefault()
    private val today = PreviewTasks.today
    val nowMillis: Long = today.atTime(10, 0).toInstant(zone).toEpochMilliseconds()
    private val inbox = TaskList("inbox", "Inbox", ListColor.SKY, "tray", "a", isInbox = true)
    private val todo = TaskStatus(TaskStatus.TODO_ID, "TODO", StatusCategory.OPEN, "a")
    private val ongoing = TaskStatus("ongoing", "ONGOING", StatusCategory.ACTIVE, "c")
    private val waiting = TaskStatus("waiting", "WAITING", StatusCategory.STALLED, "d")
    private val done = TaskStatus(TaskStatus.DONE_ID, "DONE", StatusCategory.DONE, "y")
    private val cancelled = TaskStatus("cancelled", "CANCELLED", StatusCategory.CANCELLED, "z")
    private val statuses = listOf(todo, ongoing, waiting, done, cancelled)

    private fun sub(title: String, completed: Boolean = false) =
        PreviewTasks.task(title, completed = completed).copy(id = "sub:$title", parentId = "plan")

    /** Every property set: due tomorrow at 15:00, a reminder an hour before, high priority, a weekly repeat, contexts, fields, sub-tasks and notes. */
    val everything = TaskDetail(
        task = PreviewTasks.task("Plan the Goa trip", due = LocalDate(2026, 12, 14), time = LocalTime(15, 0), rrule = "FREQ=WEEKLY", priority = Priority.HIGH)
            .copy(
                id = "plan",
                notesMd = "Two weeks in **January**. See [the list](https://example.com).",
                reminder = Reminder.BeforeDue(60, LocalDate(2026, 12, 14).atTime(14, 0).toInstant(zone).toEpochMilliseconds(), null),
            ),
        list = inbox,
        parent = null,
        checklist = Checklist(listOf(sub("Book flights", completed = true), sub("Hotel"), sub("Visa"))),
        contexts = listOf(ContextItem("home", "home"), ContextItem("errands", "errands")),
        fields = listOf(TaskField("ref", "GOA-42"), TaskField("budget", "900")),
        status = ongoing,
        statuses = statuses,
    )

    /** Nothing set, in a list with statuses. */
    val nothing = TaskDetail(
        task = PreviewTasks.task("Hello Test Task.").copy(id = "hello"),
        list = inbox,
        parent = null,
        checklist = Checklist(emptyList()),
        status = todo,
        statuses = statuses,
    )

    /** A sub-task: its title and its parent, nothing else. */
    val subtask = TaskDetail(
        task = sub("Hotel"),
        list = inbox,
        parent = everything.task,
        checklist = Checklist(emptyList()),
        status = todo,
        statuses = emptyList(),
    )
}

@Composable
private fun DetailPreview(detail: TaskDetail, tone: Tone = Tone.DARK, fontScale: Float = 1f) = PreviewSurface(tone) {
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalSnackbars provides remember { SnackbarHostState() },
        LocalDensity provides Density(density.density, fontScale),
    ) {
        TaskDetailPage(
            detail = detail,
            today = PreviewTasks.today,
            nowMillis = PreviewDetails.nowMillis,
            canNotify = true,
            formats = rememberDateFormats(),
            edits = remember(detail) { PreviewEdits(detail.task.notesMd.orEmpty()) },
            actions = PreviewTasks.actions,
            openTask = {},
            onBack = {},
        )
    }
}

@Preview(name = "Task details, every property set", widthDp = 390, heightDp = 1200)
@Composable
internal fun TaskDetailsEverything() = DetailPreview(PreviewDetails.everything)

@Preview(name = "Task details, nothing set", widthDp = 390, heightDp = 1000)
@Composable
internal fun TaskDetailsNothing() = DetailPreview(PreviewDetails.nothing)

@Preview(name = "Task details, nothing set, light", widthDp = 390, heightDp = 1000)
@Composable
internal fun TaskDetailsNothingLight() = DetailPreview(PreviewDetails.nothing, Tone.LIGHT)

@Preview(name = "Task details, every property set, black", widthDp = 390, heightDp = 1200)
@Composable
internal fun TaskDetailsEverythingBlack() = DetailPreview(PreviewDetails.everything, Tone.BLACK)

@Preview(name = "Task details, sub-task", widthDp = 390, heightDp = 400)
@Composable
internal fun TaskDetailsSubtask() = DetailPreview(PreviewDetails.subtask)

@Preview(name = "Task details, every property set, 1.3× text", widthDp = 390, heightDp = 1500)
@Composable
internal fun TaskDetailsLargeText() = DetailPreview(PreviewDetails.everything, fontScale = 1.3f)
