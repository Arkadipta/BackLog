package com.backlog.app.ui.lists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import com.backlog.app.ui.common.SymbolIcon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import com.backlog.app.events.PreviewEvents
import com.backlog.app.ui.common.PreviewSurface
import com.backlog.app.ui.quickadd.NewTaskButton
import com.backlog.app.ui.tasks.PreviewTasks
import com.backlog.app.ui.theme.Tone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.backlog.app.R
import com.backlog.app.events.EventRow
import com.backlog.app.events.rememberOpenEvent
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.Route
import com.backlog.app.ui.TaskRoute
import com.backlog.app.ui.common.IconBadge
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.segmentedItems
import com.backlog.app.ui.quickadd.QuickAddButton
import com.backlog.app.ui.quickadd.QuickAddDefaults
import com.backlog.app.ui.quickadd.QuickAddScreen
import com.backlog.app.ui.tasks.GroupRow
import com.backlog.app.ui.tasks.RowContext
import com.backlog.app.ui.tasks.SubtaskRow
import com.backlog.app.ui.tasks.TaskActionsViewModel
import com.backlog.app.ui.tasks.TaskRowActions
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.Expansions
import com.backlog.app.ui.tasks.TaskPrompts
import com.backlog.app.ui.tasks.TaskRow
import com.backlog.app.ui.tasks.closedAs
import com.backlog.app.ui.tasks.contentType
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.tasks.rememberLingering
import com.backlog.app.ui.tasks.rowContext
import com.backlog.app.ui.tasks.title
import com.backlog.app.ui.tasks.withSubtasks
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.model.DueGroup
import com.backlog.model.DeviceCalendar
import com.backlog.model.DeviceEvent
import com.backlog.model.DueSection
import com.backlog.model.Schedule
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

data class DateState(val sections: List<DueSection>, val context: RowContext)

/** Today's Schedule strip (D51) and the calendars' names. Planned has none. */
data class DateEvents(val schedule: Schedule, val calendars: Map<String, DeviceCalendar>)

/** Today or Planned. The shared core moves tasks between the groups at midnight (D10). */
class DateViewModel(graph: AppGraph, planned: Boolean) : ViewModel() {
    val state: StateFlow<DateState?> = combine(
        if (planned) graph.data.dates.planned() else graph.data.dates.today(),
        graph.data.rowContext(),
        ::DateState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Never counted: Today's count, its tile and the all clear are the tasks' alone (D51). */
    val events: StateFlow<DateEvents> = (
        if (planned) flowOf(NO_EVENTS) else combine(graph.events.schedule(), graph.events.calendarsById, ::DateEvents)
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NO_EVENTS)

    private companion object {
        val NO_EVENTS = DateEvents(Schedule(emptyList(), null), emptyMap())
    }
}

/** Open tasks by due date (D10). Their order is the dates', so nothing is dragged here. */
@Composable
fun DateScreen(planned: Boolean, open: (Route) -> Unit, onBack: () -> Unit) {
    val model = graphViewModel { DateViewModel(it, planned) }
    val actions = graphViewModel { TaskActionsViewModel(it, if (planned) "planned" else "today") }
    val state by model.state.collectAsStateWithLifecycle()
    val events by model.events.collectAsStateWithLifecycle()
    val openEvent = rememberOpenEvent()
    val expansions by actions.expansions.collectAsStateWithLifecycle()
    val formats = rememberDateFormats()
    val settings = LocalGraph.current.settings
    var allClear by remember { mutableStateOf(false) }
    // A task closed from its row stays in its group a moment, shown done, then leaves (5.4).
    val rows = rememberLingering(
        state?.sections.orEmpty().flatMap { section -> section.tasks.map { section.group to it } },
        emptyList(),
        actions.closing,
        id = { it.second.task.id },
        closedAs = { (group, summary), how -> group to summary.closedAs(how.status) },
    ) {
        val today = state?.context?.today
        if (today != null && settings.claimAllClear(if (planned) "planned" else "today", today)) allClear = true
    }.open
    val sections = remember(rows) { rows.groupBy({ it.first }, { it.second }).toSortedMap().map { (group, tasks) -> DueSection(group, tasks) } }
    LaunchedEffect(rows.isEmpty()) { if (rows.isNotEmpty()) allClear = false }
    val collapsed by settings.scheduleCollapsed.collectAsStateWithLifecycle()
    DatePage(
        planned, sections, state?.context, formats, actions, expansions, events, allClear,
        collapsed = collapsed, onCollapse = settings::setScheduleCollapsed,
        openTask = { open(TaskRoute(it)) }, openEvent = openEvent, onBack = onBack,
        button = { QuickAddButton(if (planned) QuickAddScreen.Planned else QuickAddScreen.Today, QuickAddDefaults(dueToday = true), medium = true) },
    )
    TaskPrompts(actions, state?.context, formats)
}

/**
 * Today or Planned as drawn, from what [DateScreen] gathers; previews give it
 * made-up tasks and events. Nothing shows until [context] is known.
 *
 * Today (D53): the title's line counts the open tasks shown and the
 * Schedule's events, then come the Schedule, Overdue and Today, each with
 * its label row. [collapsed] leaves the Schedule's label row alone, with
 * Show; [onCollapse] is its Hide and Show. Planned keeps its "N open" and
 * plain group names.
 */
@Composable
internal fun DatePage(
    planned: Boolean,
    sections: List<DueSection>,
    context: RowContext?,
    formats: DateFormats,
    actions: TaskRowActions,
    expansions: Expansions,
    events: DateEvents,
    allClear: Boolean,
    collapsed: Boolean,
    onCollapse: (Boolean) -> Unit,
    openTask: (String) -> Unit,
    openEvent: (DeviceEvent) -> Unit,
    onBack: () -> Unit,
    button: @Composable () -> Unit,
) {
    val icon = if (planned) R.drawable.ic_calendar_clock else R.drawable.ic_sunny
    val colors = MaterialTheme.colorScheme
    val schedule = events.schedule.items
    val header = context?.let {
        val tasks = sections.sumOf { it.tasks.size }
        if (planned) {
            // As on Home's tile: a rounded square on tertiaryContainer.
            TitleBlock("Planned", countsLine(tasks)) { size ->
                IconBadge(icon, colors.tertiary, colors.tertiaryContainer, BackLogShapes.iconContainer(size), size = size)
            }
        } else {
            // The handoff's 52 dp rounded square (D53); Home's tile keeps its circle.
            TitleBlock("Today", todayLine(formats.weekdayAndDay(context.today), tasks, schedule.size)) { size ->
                IconBadge(icon, colors.primary, colors.primaryContainer, BackLogShapes.iconContainer(size), size = size)
            }
        }
    }
    TaskScreen(header, onBack, button = button) {
        context ?: return@TaskScreen
        // Above Overdue and Today; the all clear or the empty state still shows under it (D51). Gone when it has nothing (D53).
        if (schedule.isNotEmpty()) {
            item("schedule-header") {
                GroupHeader(
                    "Schedule", colors.primary, Modifier.animateItem(),
                    top = LABEL_FIRST_TOP, bottom = LABEL_BOTTOM, count = counted(schedule.size, "event"),
                ) { ScheduleToggle(collapsed) { onCollapse(!collapsed) } }
            }
            // In the shared order: all-day events, then timed ones by start (D51). They come and go as rows do (D42).
            if (!collapsed) segmentedItems(schedule, key = { "event:" + it.onDay.key }, contentType = { "event" }) { event, position ->
                EventRow(event, events.calendars[event.event.calendarId], formats, openEvent, Modifier.animateItem(), position)
            }
        }
        if (sections.isEmpty() && allClear) {
            item("all-clear") {
                if (planned) AllClear(colors.tertiary, colors.tertiaryContainer, Modifier.animateItem()) else AllClear(colors.primary, colors.primaryContainer, Modifier.animateItem())
            }
        } else if (sections.isEmpty()) {
            item("none") {
                NoTasks(
                    icon, colors.primary,
                    if (planned) "Nothing planned" else "Nothing due today",
                    Modifier.animateItem(),
                    "Tasks with a due date appear here.",
                )
            }
        }
        for (section in sections) {
            val first = section === sections.first() && schedule.isEmpty()
            item(section.group.name) {
                val color = if (section.group == DueGroup.OVERDUE) colors.error else colors.primary
                if (planned) {
                    GroupHeader(section.group.title, color, Modifier.animateItem(), top = if (first) 0.dp else 20.dp)
                } else {
                    // Today's label rows have the handoff's spacing and say how many are open (D53).
                    GroupHeader(
                        section.group.title, color, Modifier.animateItem(),
                        top = if (first) LABEL_FIRST_TOP else LABEL_TOP, bottom = LABEL_BOTTOM,
                        count = "${section.tasks.size} open",
                    )
                }
            }
            segmentedItems(section.tasks.withSubtasks(expansions), key = { it.key }, contentType = { it.contentType }) { row, position ->
                when (row) {
                    is GroupRow.Task -> TaskRow(
                        row.item, context, formats, actions,
                        onOpen = { openTask(row.item.task.id) },
                        Modifier.animateItem(),
                        position = position,
                        showsList = true,
                        expanded = expansions.isExpanded(row.item.task.id),
                    )
                    is GroupRow.Subtask -> SubtaskRow(row, context, actions, Modifier.animateItem(), position, openTask)
                }
            }
        }
    }
}

/**
 * The Schedule's Hide ⌃ and Show ⌄ (D53): a 32 dp text button, whose touch
 * area Compose stretches to 48 dp without moving the row. TalkBack reads
 * "Hide schedule" or "Show schedule".
 */
@Composable
private fun ScheduleToggle(collapsed: Boolean, onClick: () -> Unit) {
    val label = if (collapsed) "Show" else "Hide"
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(BackLogShapes.Pill)
            // Before the click, so the words are these and not the text's.
            .clearAndSetSemantics {
                contentDescription = "$label schedule"
                role = Role.Button
                onClick { onClick(); true }
            }
            .clickable(onClick = onClick)
            .height(32.dp)
            .padding(horizontal = 10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
        SymbolIcon(R.drawable.ic_keyboard_arrow_down, label = null, Modifier.size(16.dp).rotate(if (collapsed) 0f else 180f), tint)
    }
}

/** Today's label rows (D53): 22 dp above, 10 below; the first under the title block has its 16 dp already. */
private val LABEL_TOP = 22.dp
private val LABEL_FIRST_TOP = 6.dp
private val LABEL_BOTTOM = 10.dp

/** Today's tasks in the previews: the landlord overdue, then the laundry and the plants. */
private fun previewSections(): List<DueSection> {
    val byTitle = PreviewTasks.rows.associateBy { it.task.title }
    return listOf(
        DueSection(DueGroup.OVERDUE, listOf(byTitle.getValue("Waiting on the landlord about the boiler, who said he'd call back"))),
        DueSection(DueGroup.TODAY, listOf(byTitle.getValue("Do laundry"), byTitle.getValue("Water the plants"))),
    )
}

@Composable
private fun TodayPreview(schedule: Schedule, tone: Tone = Tone.DARK, fontScale: Float = 1f, collapsed: Boolean = false) = PreviewSurface(tone) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        DatePage(
            planned = false, previewSections(), PreviewTasks.context, rememberDateFormats(), PreviewTasks.actions, Expansions.NONE,
            DateEvents(schedule, PreviewEvents.allById), allClear = false, collapsed = collapsed, onCollapse = {},
            openTask = {}, openEvent = {}, onBack = {}, button = { NewTaskButton(medium = true) {} },
        )
    }
}

@Preview(name = "Today, no events", widthDp = 390, heightDp = 900)
@Composable
internal fun TodayNoEvents() = TodayPreview(Schedule(emptyList(), null))

@Preview(name = "Today, 2 events (the handoff's)", widthDp = 390, heightDp = 1000)
@Composable
internal fun TodayTwoEvents() = TodayPreview(PreviewEvents.handoffSchedule())

@Preview(name = "Today, 6 events", widthDp = 390, heightDp = 1500)
@Composable
internal fun TodaySixEvents() = TodayPreview(PreviewEvents.sixEvents())

@Preview(name = "Today, 6 events, light", widthDp = 390, heightDp = 1500)
@Composable
internal fun TodaySixEventsLight() = TodayPreview(PreviewEvents.sixEvents(), Tone.LIGHT)

@Preview(name = "Today, 6 events, 1.3× text", widthDp = 390, heightDp = 1800)
@Composable
internal fun TodaySixEventsLargeText() = TodayPreview(PreviewEvents.sixEvents(), fontScale = 1.3f)

@Preview(name = "Today, Schedule hidden", widthDp = 390, heightDp = 900)
@Composable
internal fun TodayScheduleHidden() = TodayPreview(PreviewEvents.handoffSchedule(), collapsed = true)
