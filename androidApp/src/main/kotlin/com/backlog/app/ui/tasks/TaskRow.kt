package com.backlog.app.ui.tasks

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.backlog.app.R
import com.backlog.app.ui.common.LocalReducedMotion
import com.backlog.app.ui.common.Motion
import com.backlog.app.ui.common.PreviewSurface
import com.backlog.app.ui.common.ReorderState
import com.backlog.app.ui.common.SegmentPosition
import com.backlog.app.ui.common.SwipeAction
import com.backlog.app.ui.common.SwipeActions
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.animateMotionColor
import com.backlog.app.ui.common.animateMotionDp
import com.backlog.app.ui.common.animateSwitch
import com.backlog.app.ui.common.animatedShape
import com.backlog.app.ui.common.dragAfterLongPress
import com.backlog.app.ui.common.segmentGap
import com.backlog.app.ui.common.segmentedItems
import com.backlog.app.ui.detail.localTime
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.Tone
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.listIcon
import com.backlog.model.Checklist
import com.backlog.model.ContextItem
import com.backlog.model.ListColor
import com.backlog.model.Priority
import com.backlog.model.Reminder
import com.backlog.model.RepeatFrom
import com.backlog.model.StatusCategory
import com.backlog.model.SubtaskProgress
import com.backlog.model.TaskField
import com.backlog.model.TaskItem
import com.backlog.model.TaskList
import com.backlog.model.TaskStatus
import com.backlog.model.TaskSummary
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant

/** How a row moves by hand, in a screen whose order is the user's own. */
class RowReorder(
    val state: ReorderState,
    /** One place up (-1) or down (1): TalkBack's actions. */
    val moveBy: (Int) -> Unit,
)

/** What a task row can do. [TaskActionsViewModel] does it; previews do nothing. */
interface TaskRowActions {
    /** Tasks closed from a row, which stay in place a moment (5.4). */
    val closing: ClosingTasks get() = ClosingTasks.NONE

    fun toggle(summary: TaskSummary)
    fun askReschedule(task: TaskItem)
    fun askStatus(summary: TaskSummary)
    fun setStatus(summary: TaskSummary, status: TaskStatus)
    fun askList(task: TaskItem)
    fun delete(task: TaskItem)

    /** Shows or hides a task's sub-tasks under its row (D47); [fade] fades them out first ("Remove animations"). */
    fun toggleExpanded(taskId: String, fade: Boolean = false) = Unit

    /** Ticks or unticks a sub-task shown under its task. */
    fun toggleSubtask(item: TaskItem) = Unit
}

/**
 * A task, as one row of a segmented group (D41): its [StatusCheckbox], the
 * title at 17 sp, then chips for the due date, reminder time, sub-task
 * progress, contexts, notes and fields (D47), and the status pill on the right. At least 56 dp
 * high (spec, Visual design).
 *
 * A tap opens it. Swipe right to complete, left to reschedule; a completed
 * task swipes right to reopen and left to delete (D48). A long press
 * lifts it to reorder, or without moving opens its menu; on the checkbox it
 * picks a status, in a list that has more than TODO and DONE. TalkBack gets
 * the same as actions.
 *
 * @param position where it sits in its group, which sets its corners.
 * @param showsList Today, Planned and a context say which list each task is in.
 * @param showsDate false shows only the due time: the calendar's agenda,
 *   whose heading gives the day (5.2).
 * @param drag a long press that moves takes the row somewhere else, as the
 *   calendar's does: the gesture it adds calls `menu` for a long press that
 *   never moved. Not with [reorder].
 * @param expanded whether the task's sub-tasks show under it (D47): the
 *   progress chip then shows or hides them, through
 *   [TaskRowActions.toggleExpanded]. Null where rows don't expand.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TaskRow(
    summary: TaskSummary,
    context: RowContext,
    formats: DateFormats,
    actions: TaskRowActions,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    position: SegmentPosition = SegmentPosition.SINGLE,
    showsList: Boolean = false,
    reorder: RowReorder? = null,
    showsDate: Boolean = true,
    drag: (Modifier.(menu: () -> Unit) -> Modifier)? = null,
    expanded: Boolean? = null,
) {
    val task = summary.task
    val list = context.listOf(summary)
    val statuses = context.statusesFor(summary)
    val colors = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    val lifted = reorder?.state?.draggedKey == task.id
    val lift = animateMotionDp(if (lifted) 6.dp else 0.dp)
    // The corners follow the row's place as rows join and leave the group (5.4).
    val shape = position.animatedShape()
    val reduced = LocalReducedMotion.current
    // With "Remove animations" on, a row closed from here fades out before it moves, then back in (ClosingTasks).
    val shown by animateSwitch(!actions.closing.isLeaving(task.id), Motion.crossfade())
    // The strike-through sweeps across once the tick has started, and the title greys.
    val struck by animateSwitch(
        task.isCompleted,
        enter = Motion.fade(Motion.STRIKE_MILLIS, Motion.STRIKE_DELAY_MILLIS),
        exit = Motion.fade(Motion.UNCHECK_MILLIS),
    )
    val titleColor = animateMotionColor(if (task.isCompleted) colors.onSurfaceVariant else colors.onSurface)
    var titleLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    // The content takes the presses, and the whole row shows them.
    val presses = remember { MutableInteractionSource() }
    val details = remember(summary, context.today, list, showsList, showsDate, formats) {
        RowDetails.of(summary, context.today, list.takeIf { showsList }, showsDate, formats, TimeZone.currentSystemDefault())
    }
    // A row with chips has more air above its title, as in the handoff.
    val top = if (details == null) 4.dp else 8.dp

    Surface(
        shape = shape,
        shadowElevation = lift,
        color = Color.Transparent,
        modifier = modifier.segmentGap(position).graphicsLayer { alpha = shown },
    ) {
        SwipeActions(
            right = SwipeAction(
                if (task.isCompleted) R.drawable.ic_undo else R.drawable.ic_check_circle,
                if (task.isCompleted) "Not done" else "Complete",
                colors.primary,
                colors.onPrimary,
            ) { actions.toggle(summary) },
            // A done task has no date to move: its left swipe deletes it, sub-tasks and all, with Undo (D48).
            left = if (task.isCompleted) {
                SwipeAction(R.drawable.ic_delete, "Delete", colors.error, colors.onError) { actions.delete(task) }
            } else {
                SwipeAction(R.drawable.ic_calendar_month, "Reschedule", colors.tertiary, colors.onTertiary) {
                    actions.askReschedule(task)
                }
            },
            shape = shape,
        ) {
            Surface(shape = shape, color = if (lifted) colors.surfaceContainerHigh else colors.surfaceContainer) {
                Row(Modifier.indication(presses, ripple()).fillMaxWidth().padding(start = 4.dp)) {
                    StatusCheckbox(
                        task,
                        summary.status.category,
                        list?.color,
                        onToggle = { actions.toggle(summary) },
                        modifier = Modifier.padding(top = top),
                        // Without statuses, a long press here still opens the menu, as anywhere else on the row.
                        onLongPress = if (statuses.isNotEmpty()) ({ actions.askStatus(summary) }) else ({ menuOpen = true }),
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .semantics { customActions = accessibilityActions(summary, statuses, actions, reorder) }
                            .then(
                                when {
                                    reorder != null -> Modifier
                                        .clickable(presses, indication = null, onClick = onOpen)
                                        .dragAfterLongPress(reorder.state, task.id) { menuOpen = true }
                                    drag != null -> Modifier.clickable(presses, indication = null, onClick = onOpen).drag { menuOpen = true }
                                    else -> Modifier.combinedClickable(
                                        interactionSource = presses,
                                        indication = null,
                                        onLongClickLabel = "Show actions",
                                        onLongClick = { menuOpen = true },
                                        onClick = onOpen,
                                    )
                                },
                            )
                            .heightIn(min = 56.dp)
                            .padding(top = top, end = 12.dp),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 6.dp, top = 13.dp, bottom = if (details == null) 13.dp else 12.dp),
                        ) {
                            val titleStyle = MaterialTheme.typography.bodyLarge
                            Text(
                                task.title,
                                style = titleStyle,
                                color = titleColor,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                onTextLayout = { titleLayout = it },
                                modifier = Modifier.strikeThrough({ titleLayout }, { struck }, reduced, { titleColor }, titleStyle.fontSize),
                            )
                            if (details != null) {
                                Details(details, task, summary, formats, expanded) { actions.toggleExpanded(task.id, fade = reduced) }
                            }
                        }
                        // Only for a status the checkbox doesn't already say, as on the Mac (D33).
                        if (!summary.status.isBuiltIn) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clickable(onClickLabel = "Set status", role = Role.Button) { actions.askStatus(summary) }
                                    .padding(start = 8.dp)
                                    .semantics { contentDescription = "Status: ${summary.status.name}" },
                            ) {
                                StatusPill(summary.status, task.isCompleted)
                            }
                        }
                        PriorityMark(task.priority)
                    }
                }
                TaskMenu(menuOpen, summary, hasStatuses = statuses.isNotEmpty(), actions) { menuOpen = false }
            }
        }
    }
}

private fun accessibilityActions(
    summary: TaskSummary,
    statuses: List<TaskStatus>,
    actions: TaskRowActions,
    reorder: RowReorder?,
): List<CustomAccessibilityAction> = buildList {
    val task = summary.task
    fun action(label: String, run: () -> Unit) = add(CustomAccessibilityAction(label) { run(); true })
    if (!task.isCompleted) action("Reschedule") { actions.askReschedule(task) }
    if (statuses.isNotEmpty()) action("Set status") { actions.askStatus(summary) }
    if (reorder != null) {
        action("Move up") { reorder.moveBy(-1) }
        action("Move down") { reorder.moveBy(1) }
    }
    action("Move to list") { actions.askList(task) }
    action("Delete") { actions.delete(task) }
}

@Composable
private fun TaskMenu(
    open: Boolean,
    summary: TaskSummary,
    hasStatuses: Boolean,
    actions: TaskRowActions,
    close: () -> Unit,
) {
    val task = summary.task
    DropdownMenu(open, onDismissRequest = close) {
        @Composable
        fun item(label: String, icon: Int, run: () -> Unit) = DropdownMenuItem(
            text = { Text(label) },
            leadingIcon = { SymbolIcon(icon, label = null) },
            onClick = {
                close()
                run()
            },
        )
        if (!task.isCompleted) item("Reschedule", R.drawable.ic_calendar_month) { actions.askReschedule(task) }
        if (hasStatuses) item("Set status", R.drawable.ic_contrast) { actions.askStatus(summary) }
        item("Move to list", R.drawable.ic_drive_file_move) { actions.askList(task) }
        item("Delete", R.drawable.ic_delete) { actions.delete(task) }
    }
}

/** What a row's chips show; null for a task with only a title. */
private data class RowDetails(
    val today: LocalDate,
    val due: LocalDate?,
    val showsDate: Boolean,
    val repeats: Boolean,
    /** When an open task's reminder rings, unless that's its due time, which the due chip's bell says. */
    val reminder: String?,
    val ringsAtDue: Boolean,
    val list: TaskList?,
) {
    companion object {
        /** The reminder is the time alone on the day the task is due (or today, with no date), else the day too, in this phone's zone. */
        fun of(summary: TaskSummary, today: LocalDate, list: TaskList?, showsDate: Boolean, formats: DateFormats, zone: TimeZone): RowDetails? {
            val task = summary.task
            val due = task.dueDate.takeIf { showsDate || task.dueTime != null }
            val repeats = task.repeatRule != null
            val rings = task.reminder?.takeIf { !task.isCompleted }?.let { localTime(it.atMillis, zone) }
            val dueAt = task.dueTime?.let { time -> task.dueDate?.atTime(time) }
            val ringsAtDue = rings != null && due != null && rings == dueAt
            val reminder = rings?.takeIf { !ringsAtDue }?.let { at ->
                if (at.date == (task.dueDate ?: today)) formats.time(at.time) else formats.due(at.date, at.time, today)
            }
            if (list == null && due == null && !repeats && reminder == null && !ringsAtDue && summary.progress == null &&
                summary.contexts.isEmpty() && !task.hasNotes && summary.fields.isEmpty()
            ) {
                return null
            }
            return RowDetails(today, due, showsDate, repeats, reminder, ringsAtDue, list)
        }
    }
}

/**
 * The chips under the title: due (with the repeat and reminder marks), reminder, sub-task progress, list, contexts,
 * then the notes mark and the fields (D47). They wrap onto more lines as needed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Details(
    details: RowDetails,
    task: TaskItem,
    summary: TaskSummary,
    formats: DateFormats,
    expanded: Boolean?,
    onToggleExpanded: () -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val due = details.due
        if (due != null) {
            DueChip(task, due, details.today, formats, details.showsDate, repeats = details.repeats, ringsAtDue = details.ringsAtDue)
        } else if (details.repeats) {
            MetaChip("Repeats", icon = R.drawable.ic_repeat)
        }
        details.reminder?.let { text ->
            MetaChip(
                text,
                icon = R.drawable.ic_notifications,
                modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "Reminder $text" },
            )
        }
        summary.progress?.let { progress -> ProgressChip(progress, expanded, onToggleExpanded) }
        details.list?.let { list -> MetaChip(list.name, icon = list.listIcon.drawable, iconTint = list.color.color, maxWidth = 140.dp) }
        RowContexts(summary.contexts)
        if (task.hasNotes) NotesMark()
        if (summary.fields.isNotEmpty()) FieldsChip(summary.fields)
    }
}

/** A task with notes (D47): the icon alone. Notes that are only white space don't count. */
@Composable
private fun NotesMark() = MetaChip(
    "",
    icon = R.drawable.ic_notes,
    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "Has notes" },
)

/** A task's `key:value` fields (D47): a tag and how many. TalkBack reads them. */
@Composable
private fun FieldsChip(fields: List<TaskField>) = MetaChip(
    "${fields.size}",
    icon = R.drawable.ic_sell,
    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = spokenFields(fields) },
)

/** "Fields: ticket, BL-42; room, 4.12", as on the Mac. */
internal fun spokenFields(fields: List<TaskField>): String = "Fields: " + fields.joinToString("; ") { "${it.key}, ${it.value}" }

/**
 * The due date: "Today" stands out, and an open task's past date is in the
 * error colours. [repeats] adds the repeat mark, and [ringsAtDue] a bell for
 * a reminder at the due time.
 */
@Composable
internal fun DueChip(
    task: TaskItem,
    date: LocalDate,
    today: LocalDate,
    formats: DateFormats,
    showsDate: Boolean = true,
    repeats: Boolean = false,
    ringsAtDue: Boolean = false,
) {
    val overdue = date < today && !task.isCompleted
    val isToday = date == today && !task.isCompleted
    val time = task.dueTime
    val text = if (showsDate || time == null) formats.due(date, time, today) else formats.time(time)
    MetaChip(
        text,
        icon = when {
            !showsDate -> R.drawable.ic_schedule
            isToday -> R.drawable.ic_sunny
            else -> R.drawable.ic_calendar_month
        },
        emphasis = when {
            overdue -> ChipEmphasis.OVERDUE
            isToday && showsDate -> ChipEmphasis.TODAY
            else -> ChipEmphasis.PLAIN
        },
        trailingIcons = listOfNotNull(R.drawable.ic_notifications.takeIf { ringsAtDue }, R.drawable.ic_repeat.takeIf { repeats }),
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = (if (overdue) "Overdue, $text" else "Due $text") +
                (if (ringsAtDue) ", reminder at the due time" else "") +
                (if (repeats) ", repeats" else "")
        },
    )
}

/** At most two, and a count of the rest, as on the Mac. */
@Composable
private fun RowContexts(contexts: List<ContextItem>) {
    for (context in contexts.take(SHOWN_CONTEXTS)) {
        MetaChip("@${context.name}", emphasis = ChipEmphasis.CONTEXT, maxWidth = 120.dp)
    }
    if (contexts.size > SHOWN_CONTEXTS) {
        val rest = contexts.drop(SHOWN_CONTEXTS)
        MetaChip(
            "+${rest.size}",
            modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = rest.joinToString { "@${it.name}" } },
        )
    }
}

private const val SHOWN_CONTEXTS = 2

/**
 * "2/5" sub-tasks done. Where rows expand ([expanded] isn't null) it's the
 * control that shows and hides them (D47), with a chevron that turns down
 * when they show; the row's checkbox has the left edge, so it's here.
 */
@Composable
private fun ProgressChip(progress: SubtaskProgress, expanded: Boolean?, onToggle: () -> Unit) {
    val text = "${progress.done}/${progress.total}"
    val description = "${progress.done} of ${progress.total} sub-tasks done"
    if (expanded == null) {
        MetaChip(
            text,
            icon = R.drawable.ic_checklist,
            rolls = true,
            modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = description },
        )
        return
    }
    // A quarter turn, as the Completed pill's chevron; Remove animations makes it instant.
    val turn by animateFloatAsState(if (expanded) 0f else -90f, label = "chevron")
    MetaChip(
        text,
        icon = R.drawable.ic_checklist,
        rolls = true,
        trailing = { tint ->
            SymbolIcon(R.drawable.ic_keyboard_arrow_down, label = null, Modifier.size(16.dp).rotate(turn), tint)
        },
        // Under 48 dp high, but Compose widens a small target's touch area to 48 dp.
        modifier = Modifier
            .clip(BackLogShapes.MetaChip)
            .clickable(
                onClickLabel = if (expanded) "Hide sub-tasks" else "Show sub-tasks",
                role = Role.Button,
                onClick = onToggle,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = description
                stateDescription = if (expanded) "Expanded" else "Collapsed"
            },
    )
}

/** `!`, `!!` or `!!!`, as quick-add writes them. */
@Composable
private fun PriorityMark(priority: Priority) {
    val (color, label) = when (priority) {
        Priority.NONE -> return
        Priority.LOW -> ListColor.SKY.color to "Low priority"
        Priority.MEDIUM -> ListColor.AMBER.color to "Medium priority"
        Priority.HIGH -> MaterialTheme.colorScheme.error to "High priority"
    }
    Box(contentAlignment = Alignment.Center, modifier = Modifier.heightIn(min = 48.dp).padding(start = 8.dp)) {
        Text(
            "!".repeat(priority.level),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = color,
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

/** Fake tasks for previews. */
internal object PreviewTasks {
    val today: LocalDate = LocalDate(2026, 12, 13)
    val inbox = TaskList("inbox", "Inbox", ListColor.SKY, "tray", "a", isInbox = true)
    private val work = TaskList("work", "Work", ListColor.ROSE, "briefcase", "b", isInbox = false)
    private val todo = TaskStatus(TaskStatus.TODO_ID, "TODO", StatusCategory.OPEN, "a")
    private val done = TaskStatus(TaskStatus.DONE_ID, "DONE", StatusCategory.DONE, "z")
    private val ongoing = TaskStatus("ongoing", "ONGOING", StatusCategory.ACTIVE, "c")
    private val waiting = TaskStatus("waiting", "WAITING", StatusCategory.STALLED, "d")

    val context = RowContext(
        today,
        mapOf(inbox.id to inbox, work.id to work),
        mapOf(inbox.id to listOf(todo, ongoing, waiting, done), work.id to listOf(todo, done)),
    )

    fun task(
        title: String,
        list: TaskList = inbox,
        due: LocalDate? = null,
        time: LocalTime? = null,
        remindAt: LocalTime? = null,
        rrule: String? = null,
        priority: Priority = Priority.NONE,
        completed: Boolean = false,
        notes: String? = null,
    ) = TaskItem(
        id = title, listId = list.id, parentId = null, title = title, notesMd = notes, priority = priority,
        dueDate = due, dueTime = time,
        reminder = remindAt?.let { Reminder.Absolute((due ?: today).atTime(it).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds(), null) },
        rrule = rrule, repeatFrom = RepeatFrom.DUE, seriesId = null, completedAt = if (completed) 1L else null, sortKey = title,
    )

    /** Rows with notes, fields, both and neither (D47); "Sync from android" has notes of white space alone, which show no mark. */
    val rows: List<TaskSummary> = listOf(
        TaskSummary(task("Help"), SubtaskProgress(0, 1), status = todo),
        TaskSummary(
            task("Hello Test Task.", due = LocalDate(2026, 12, 14), remindAt = LocalTime(15, 0)),
            null,
            fields = listOf(TaskField("ticket", "BL-42")),
            status = ongoing,
        ),
        TaskSummary(task("Do laundry", due = today, notes = "Cold wash for the darks."), SubtaskProgress(0, 1), listOf(ContextItem("home", "home")), status = todo),
        TaskSummary(
            task("Waiting on the landlord about the boiler, who said he'd call back", due = LocalDate(2026, 12, 11), priority = Priority.HIGH, notes = "Ask about the radiator too."),
            null,
            fields = listOf(TaskField("flat", "4B"), TaskField("landlord", "Mr Rao")),
            status = waiting,
        ),
        TaskSummary(task("Water the plants", due = today, time = LocalTime(18, 30), rrule = "FREQ=WEEKLY", list = work), null, status = todo),
        TaskSummary(task("Sync from android", notes = "  \n "), null, status = todo),
        TaskSummary(task("Sync from Mac", completed = true), null, status = done),
    )

    /** "Do laundry", expanded with three sub-tasks, one done (5.18). */
    val expanded: Pair<List<TaskSummary>, Expansions> by lazy {
        val parent = rows.first { it.task.title == "Do laundry" }
        val subtasks = listOf("Darks", "Towels", "Fold the whites").mapIndexed { i, title ->
            task(title).copy(id = "laundry-$i", parentId = parent.task.id, completedAt = if (i == 0) 1L else null)
        }
        val checklist = Checklist(subtasks)
        val shown = rows.map { if (it === parent) it.copy(progress = checklist.progress) else it }
        shown to Expansions(setOf(parent.task.id), mapOf(parent.task.id to checklist))
    }

    val actions = object : TaskRowActions {
        override fun toggle(summary: TaskSummary) = Unit
        override fun askReschedule(task: TaskItem) = Unit
        override fun askStatus(summary: TaskSummary) = Unit
        override fun setStatus(summary: TaskSummary, status: TaskStatus) = Unit
        override fun askList(task: TaskItem) = Unit
        override fun delete(task: TaskItem) = Unit
    }
}

@Composable
private fun TaskRowsPreview(tone: Tone, showsList: Boolean = false, fontScale: Float = 1f) = PreviewSurface(tone) {
    val formats = rememberDateFormats()
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        LazyColumn(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            segmentedItems(PreviewTasks.rows, key = { it.task.id }) { summary, position ->
                TaskRow(summary, PreviewTasks.context, formats, PreviewTasks.actions, onOpen = {}, position = position, showsList = showsList)
            }
        }
    }
}

@Preview(name = "Task rows, dark", widthDp = 390, heightDp = 700)
@Composable
internal fun TaskRowsDark() = TaskRowsPreview(Tone.DARK)

@Preview(name = "Task rows, light, with lists", widthDp = 390, heightDp = 780)
@Composable
internal fun TaskRowsLight() = TaskRowsPreview(Tone.LIGHT, showsList = true)

@Preview(name = "Task rows, black", widthDp = 390, heightDp = 700)
@Composable
internal fun TaskRowsBlack() = TaskRowsPreview(Tone.BLACK)

@Preview(name = "Task rows, 1.3× text", widthDp = 390, heightDp = 900)
@Composable
internal fun TaskRowsLargeText() = TaskRowsPreview(Tone.DARK, fontScale = 1.3f)
