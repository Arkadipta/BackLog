package com.backlog.app.ui.lists

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.backlog.app.R
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.Route
import com.backlog.app.ui.TaskRoute
import com.backlog.app.ui.common.IconBadge
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.segmentedItems
import com.backlog.app.ui.quickadd.QuickAddButton
import com.backlog.app.ui.quickadd.QuickAddDefaults
import com.backlog.app.ui.tasks.RowContext
import com.backlog.app.ui.tasks.TaskActionsViewModel
import com.backlog.app.ui.tasks.TaskPrompts
import com.backlog.app.ui.tasks.TaskRow
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.tasks.rowContext
import com.backlog.app.ui.tasks.title
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.model.DueGroup
import com.backlog.model.DueSection
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class DateState(val sections: List<DueSection>, val context: RowContext)

/** Today or Planned. The shared core moves tasks between the groups at midnight (D10). */
class DateViewModel(graph: AppGraph, planned: Boolean) : ViewModel() {
    val state: StateFlow<DateState?> = combine(
        if (planned) graph.data.dates.planned() else graph.data.dates.today(),
        graph.data.rowContext(),
        ::DateState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** Open tasks by due date (D10). Their order is the dates', so nothing is dragged here. */
@Composable
fun DateScreen(planned: Boolean, open: (Route) -> Unit, onBack: () -> Unit) {
    val model = graphViewModel { DateViewModel(it, planned) }
    val actions = graphViewModel { TaskActionsViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    val formats = rememberDateFormats()
    val icon = if (planned) R.drawable.ic_calendar_clock else R.drawable.ic_sunny
    val colors = MaterialTheme.colorScheme
    val header = state?.let { (sections) ->
        // As on Home's tiles: Today a circle on primaryContainer, Planned a rounded square on tertiaryContainer.
        TitleBlock(if (planned) "Planned" else "Today", countsLine(sections.sumOf { it.tasks.size })) { size ->
            if (planned) {
                IconBadge(icon, colors.tertiary, colors.tertiaryContainer, BackLogShapes.iconContainer(size), size = size)
            } else {
                IconBadge(icon, colors.primary, colors.primaryContainer, BackLogShapes.RoundContainer, size = size)
            }
        }
    }
    TaskScreen(header, onBack, button = { QuickAddButton(QuickAddDefaults(dueToday = true), medium = true) }) {
        val (sections, context) = state ?: return@TaskScreen
        if (sections.isEmpty()) {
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
                    top = if (section === sections.first()) 0.dp else 20.dp,
                )
            }
            segmentedItems(section.tasks, key = { it.task.id }, contentType = { "task" }) { summary, position ->
                TaskRow(
                    summary, context, formats, actions,
                    onOpen = { open(TaskRoute(summary.task.id)) },
                    Modifier.animateItem(),
                    position = position,
                    showsList = true,
                )
            }
        }
    }
    TaskPrompts(actions, state?.context, formats)
}
