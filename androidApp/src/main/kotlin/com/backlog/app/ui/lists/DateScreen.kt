package com.backlog.app.ui.lists

import androidx.compose.material3.MaterialTheme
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
import com.backlog.app.events.ScheduleStrip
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
    val icon = if (planned) R.drawable.ic_calendar_clock else R.drawable.ic_sunny
    val colors = MaterialTheme.colorScheme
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
    val header = state?.let {
        // As on Home's tiles: Today a circle on primaryContainer, Planned a rounded square on tertiaryContainer.
        TitleBlock(if (planned) "Planned" else "Today", countsLine(rows.size)) { size ->
            if (planned) {
                IconBadge(icon, colors.tertiary, colors.tertiaryContainer, BackLogShapes.iconContainer(size), size = size)
            } else {
                IconBadge(icon, colors.primary, colors.primaryContainer, BackLogShapes.RoundContainer, size = size)
            }
        }
    }
    TaskScreen(header, onBack, button = { QuickAddButton(if (planned) QuickAddScreen.Planned else QuickAddScreen.Today, QuickAddDefaults(dueToday = true), medium = true) }) {
        val context = state?.context ?: return@TaskScreen
        // Above Overdue and Today; the all clear or the empty state still shows under it (D51).
        val schedule = events.schedule.items
        if (schedule.isNotEmpty()) {
            item("schedule-header") { GroupHeader("Schedule", colors.primary, Modifier.animateItem(), top = 0.dp) }
            item("schedule", contentType = "events") {
                ScheduleStrip(schedule, events.calendars, formats, openEvent, Modifier.animateItem())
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
            item(section.group.name) {
                GroupHeader(
                    section.group.title,
                    if (section.group == DueGroup.OVERDUE) colors.error else colors.primary,
                    Modifier.animateItem(),
                    top = if (section === sections.first() && schedule.isEmpty()) 0.dp else 20.dp,
                )
            }
            segmentedItems(section.tasks.withSubtasks(expansions), key = { it.key }, contentType = { it.contentType }) { row, position ->
                when (row) {
                    is GroupRow.Task -> TaskRow(
                        row.item, context, formats, actions,
                        onOpen = { open(TaskRoute(row.item.task.id)) },
                        Modifier.animateItem(),
                        position = position,
                        showsList = true,
                        expanded = expansions.isExpanded(row.item.task.id),
                    )
                    is GroupRow.Subtask -> SubtaskRow(row, context, actions, Modifier.animateItem(), position) { open(TaskRoute(it)) }
                }
            }
        }
    }
    TaskPrompts(actions, state?.context, formats)
}
