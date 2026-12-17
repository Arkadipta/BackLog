package com.backlog.app.ui.calendar

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.backlog.app.R
import com.backlog.app.events.EventRow
import com.backlog.app.events.rememberOpenEvent
import com.backlog.app.ui.Route
import com.backlog.app.ui.TaskRoute
import com.backlog.app.ui.common.BUTTON_SPACE
import com.backlog.app.ui.common.BackLogScaffold
import com.backlog.app.ui.common.LocalReducedMotion
import com.backlog.app.ui.common.Motion
import com.backlog.app.ui.common.SegmentPosition
import com.backlog.app.ui.common.SegmentedRow
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.animateSwitch
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.motionSpeed
import com.backlog.app.ui.common.segmentedItems
import com.backlog.app.ui.lists.GroupHeader
import com.backlog.app.ui.lists.LABEL_BOTTOM
import com.backlog.app.ui.lists.LABEL_FIRST_TOP
import com.backlog.app.ui.lists.LABEL_TOP
import com.backlog.app.ui.lists.counted
import com.backlog.app.ui.quickadd.QuickAddButton
import com.backlog.app.ui.quickadd.QuickAddDefaults
import com.backlog.app.ui.quickadd.QuickAddScreen
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.GroupRow
import com.backlog.app.ui.tasks.MetaChip
import com.backlog.app.ui.tasks.RowContext
import com.backlog.app.ui.tasks.StatusCheckbox
import com.backlog.app.ui.tasks.SubtaskRow
import com.backlog.app.ui.tasks.TaskActionsViewModel
import com.backlog.app.ui.tasks.TaskRowActions
import com.backlog.app.ui.tasks.Expansions
import com.backlog.app.ui.tasks.TaskPrompts
import com.backlog.app.ui.tasks.TaskRow
import com.backlog.app.ui.tasks.closedAs
import com.backlog.app.ui.tasks.contentType
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.tasks.rememberLingering
import com.backlog.app.ui.tasks.withSubtasks
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.eventColors
import com.backlog.app.ui.theme.listIcon
import com.backlog.app.ui.theme.tabular
import com.backlog.model.CalendarDay
import com.backlog.model.CalendarEntry
import com.backlog.model.EventOnDay
import com.backlog.model.DeviceEvent
import com.backlog.model.ScheduleItem
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import com.backlog.app.events.PreviewEvents
import com.backlog.app.ui.common.PreviewSurface
import com.backlog.app.ui.tasks.PreviewTasks
import com.backlog.app.ui.theme.Tone
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

/**
 * The calendar (5.2; spec, Android app › Screens): a month grid with a dot
 * for each task, and the selected day's tasks under it, or beside it on a
 * wide screen. Swipe the grid for other months. A long press that moves
 * lifts a task onto another day; one that doesn't opens the row's menu.
 */
@Composable
fun CalendarScreen(open: (Route) -> Unit, onBack: () -> Unit) {
    val model = graphViewModel { CalendarViewModel(it) }
    val actions = graphViewModel { TaskActionsViewModel(it, "calendar") }
    val state by model.state.collectAsStateWithLifecycle()
    val formats = rememberDateFormats()
    val drag = rememberCalendarDrag()
    SideEffect {
        drag.onDrop = { entry, day -> model.drop(entry, day, formats.weekdayAndDay(day)) }
        drag.onEnd = model::dragEnded
    }

    Box(Modifier.fillMaxSize()) {
        BackLogScaffold(
            title = { Text("Calendar") },
            onBack = onBack,
            actions = {
                val current = state
                if (current != null) {
                    TextButton(onClick = { model.select(current.today) }) { Text("Today") }
                    CalendarMenu(current.showsCompleted, model::setShowsCompleted)
                }
            },
            button = { state?.let { QuickAddButton(QuickAddScreen.Calendar(it.selected), QuickAddDefaults(dueDate = it.selected)) } },
        ) { padding ->
            state?.let { CalendarContent(it, model, actions, drag, formats, open, padding) }
        }
        DraggedCopy(drag, state?.context, formats)
    }
    TaskPrompts(actions, state?.context, formats)
}

@Composable
private fun CalendarMenu(showsCompleted: Boolean, onChange: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { SymbolIcon(R.drawable.ic_more_vert, "More options") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                // The Mac's View menu says the same (5.1).
                text = { Text(if (showsCompleted) "Hide completed tasks" else "Show completed tasks") },
                leadingIcon = { SymbolIcon(R.drawable.ic_check_circle, label = null) },
                onClick = {
                    open = false
                    onChange(!showsCompleted)
                },
            )
        }
    }
}

@Composable
private fun CalendarContent(
    state: CalendarState,
    model: CalendarViewModel,
    actions: TaskActionsViewModel,
    drag: CalendarDrag,
    formats: DateFormats,
    open: (Route) -> Unit,
    padding: PaddingValues,
) {
    val pager = rememberPagerState(initialPage = CalendarMonths.page(state.selected)) { CalendarMonths.PAGE_COUNT }
    val scope = rememberCoroutineScope()
    val reduced = LocalReducedMotion.current
    val turner = remember(pager, reduced) { MonthTurner(pager, reduced) }
    SideEffect { drag.turnPage = { by -> scope.launch { turner.turnTo(pager.currentPage + by) } } }
    // The grid settled on a month: read its days, and take the selection along.
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.distinctUntilChanged().collect { page ->
            model.showMonth(CalendarMonths.firstOfPage(page), dragging = drag.entry != null)
        }
    }
    // A day picked in another month (Today, or a day outside this month): turn to it.
    LaunchedEffect(state.selected) {
        val page = CalendarMonths.page(state.selected)
        if (page != pager.currentPage) turner.turnTo(page)
    }

    val direction = LocalLayoutDirection.current
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(top = padding.calculateTopPadding(), start = padding.calculateStartPadding(direction), end = padding.calculateEndPadding(direction)),
    ) {
        val wide = maxWidth > maxHeight && maxWidth >= 560.dp
        val agendaPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = padding.calculateBottomPadding() + BUTTON_SPACE)
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight().padding(bottom = padding.calculateBottomPadding())) {
                    Month(state, model, turner, drag, formats, fill = true)
                }
                Agenda(state, model, actions, drag, formats, open, agendaPadding, Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Month(state, model, turner, drag, formats, fill = false)
                Agenda(state, model, actions, drag, formats, open, agendaPadding, Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

/** The month's title with ‹ and ›, the weekdays, and the pages of days. [fill] stretches the rows to the height there is. */
@Composable
private fun ColumnScope.Month(
    state: CalendarState,
    model: CalendarViewModel,
    turner: MonthTurner,
    drag: CalendarDrag,
    formats: DateFormats,
    fill: Boolean,
) {
    val pager = turner.pager
    val scope = rememberCoroutineScope()
    val shown = CalendarMonths.firstOfPage(pager.currentPage)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        IconButton(
            onClick = { scope.launch { turner.turnTo(pager.currentPage - 1) } },
            modifier = Modifier.onGloballyPositioned { drag.previousArrow = it },
        ) { SymbolIcon(R.drawable.ic_chevron_right, "Previous month", Modifier.rotate(180f)) }
        Text(
            formats.monthAndYear(shown),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        IconButton(
            onClick = { scope.launch { turner.turnTo(pager.currentPage + 1) } },
            modifier = Modifier.onGloballyPositioned { drag.nextArrow = it },
        ) { SymbolIcon(R.drawable.ic_chevron_right, "Next month") }
    }
    // The cells say their weekday to TalkBack, so these letters are only for the eye.
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).clearAndSetSemantics { }) {
        for (weekday in CalendarMonths.weekdays(state.firstDayOfWeek)) {
            Text(
                formats.narrowWeekday(weekday),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).padding(vertical = 4.dp),
            )
        }
    }
    HorizontalPager(
        state = pager,
        key = { it },
        modifier = (if (fill) Modifier.weight(1f).fillMaxWidth() else Modifier.fillMaxWidth()).graphicsLayer { alpha = turner.alpha.value },
    ) { page ->
        MonthGrid(page, pager.settledPage == page, state, drag, formats, fill, onSelect = model::select)
    }
}

/**
 * Turns the month's pages: they slide (spec, Animated moments), or with
 * "Remove animations" on the new month fades in where the old one was.
 */
@Stable
private class MonthTurner(val pager: PagerState, private val reduced: Boolean) {
    val alpha = Animatable(1f)

    suspend fun turnTo(page: Int) {
        if (!reduced) return pager.animateScrollToPage(page)
        pager.scrollToPage(page)
        alpha.snapTo(0f)
        motionSpeed(reduced = true) { alpha.animateTo(1f, Motion.crossfade()) }
    }
}

/** Six weeks from the week of the month's 1st. */
@Composable
private fun MonthGrid(
    page: Int,
    settled: Boolean,
    state: CalendarState,
    drag: CalendarDrag,
    formats: DateFormats,
    fill: Boolean,
    onSelect: (LocalDate) -> Unit,
) {
    val first = CalendarMonths.firstOfPage(page)
    val days = remember(first, state.firstDayOfWeek) { CalendarMonths.grid(first, state.firstDayOfWeek) }
    val anchor = remember { GridAnchor() }
    // The settled page is the one a drag aims at.
    LaunchedEffect(settled, days) {
        if (settled) {
            anchor.coordinates?.let { drag.showGrid(it, days) }
        }
    }
    Column(
        Modifier
            .padding(horizontal = 8.dp)
            .then(if (fill) Modifier.fillMaxHeight() else Modifier)
            .onGloballyPositioned {
                anchor.coordinates = it
                if (settled) drag.showGrid(it, days)
            },
    ) {
        for (week in days.chunked(7)) {
            Row(if (fill) Modifier.weight(1f).fillMaxWidth() else Modifier.height(CELL_HEIGHT).fillMaxWidth()) {
                for (date in week) {
                    DayCell(
                        date,
                        inMonth = CalendarMonths.isSameMonth(date, first),
                        state,
                        isTarget = drag.target == date && drag.entry != null,
                        formats,
                        onClick = { onSelect(date) },
                    )
                }
            }
        }
    }
}

private class GridAnchor {
    var coordinates: LayoutCoordinates? = null
}

private val CELL_HEIGHT = 52.dp

private enum class DotKind { OPEN, GHOST, DONE }

private val CalendarEntry.kind: DotKind
    get() = when {
        isGhost -> DotKind.GHOST
        task.isCompleted -> DotKind.DONE
        else -> DotKind.OPEN
    }

/**
 * A day: its number, ringed for today and filled when selected, up to three
 * dots, and a thin bar under them when it has events (D51). It glows while a
 * task is dragged over it.
 */
@Composable
private fun RowScope.DayCell(
    date: LocalDate,
    inMonth: Boolean,
    state: CalendarState,
    isTarget: Boolean,
    formats: DateFormats,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isToday = date == state.today
    val isSelected = date == state.selected
    val entries = state.days[date]?.entries.orEmpty()
    val events = state.events[date].orEmpty()
    val shape = RoundedCornerShape(12.dp)
    // The drop target glows in as the finger arrives, and the selection's fill follows the tap (5.4).
    val glow by animateSwitch(isTarget, enter = Motion.fade(120), exit = Motion.fade(Motion.CROSSFADE_MILLIS))
    val fill by animateSwitch(isSelected, enter = Motion.fade(Motion.CROSSFADE_MILLIS))
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .padding(2.dp)
            .clip(shape)
            .then(
                if (glow > 0f) {
                    Modifier.background(colors.primaryContainer.copy(alpha = glow)).border(2.dp, colors.primary.copy(alpha = glow), shape)
                } else {
                    Modifier
                },
            )
            .clickable(onClickLabel = "Show its tasks", role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = dayDescription(date, isToday, entries, formats, events.size)
                selected = isSelected
            },
    ) {
        val content = Modifier.alpha(if (inMonth || isSelected) 1f else 0.45f)
        Box(
            contentAlignment = Alignment.Center,
            // Up to 32 dp, smaller when the rows are short (a phone on its side), so the dots always fit.
            modifier = content
                .weight(1f, fill = false)
                .sizeIn(maxWidth = 32.dp, maxHeight = 32.dp)
                .aspectRatio(1f, matchHeightConstraintsFirst = true)
                .clip(CircleShape)
                .then(if (isToday) Modifier.border(1.5.dp, colors.primary, CircleShape) else Modifier)
                .then(if (fill > 0f) Modifier.background(colors.primary.copy(alpha = fill)) else Modifier),
        ) {
            Text(
                "${date.day}",
                style = MaterialTheme.typography.bodyMedium.tabular(),
                fontWeight = if (isToday || isSelected) FontWeight.Bold else null,
                color = lerp(if (isToday) colors.primary else colors.onSurface, colors.onPrimary, fill),
            )
        }
        Dots(entries, state.context, content)
        EventBar(events.firstOrNull(), content)
    }
}

/**
 * D51's mark for a day with events: a thin bar under the dots, which isn't
 * counted as a dot. It's in its first event's content colour (D53), so a
 * dark calendar's bar still shows on the dark grid and a light one's on
 * the light grid. A day without events keeps the space, so the rows line up.
 */
@Composable
private fun EventBar(first: EventOnDay?, modifier: Modifier) {
    val color = first?.let { eventColors(it.event.color).content }
    Box(
        modifier
            .width(EVENT_BAR_WIDTH)
            .height(EVENT_BAR_HEIGHT)
            .then(if (color != null) Modifier.background(color, RoundedCornerShape(1.dp)) else Modifier),
    )
}

private val EVENT_BAR_WIDTH = 14.dp
private val EVENT_BAR_HEIGHT = 2.dp

/** One dot per task, at most three: open tasks in their list's colour, then ghosts as rings, then completed ones in grey. */
@Composable
private fun Dots(entries: List<CalendarEntry>, context: RowContext, modifier: Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = modifier.height(DOT)) {
        for (entry in entries.sortedBy { it.kind }.take(MAX_DOTS)) {
            val color = context.lists[entry.task.listId]?.color?.color ?: muted
            Box(
                Modifier.size(DOT).then(
                    when (entry.kind) {
                        DotKind.OPEN -> Modifier.background(color, CircleShape)
                        DotKind.GHOST -> Modifier.border(1.dp, color.copy(alpha = 0.8f), CircleShape)
                        DotKind.DONE -> Modifier.background(muted.copy(alpha = 0.4f), CircleShape)
                    },
                ),
            )
        }
    }
}

private val DOT = 5.dp
private const val MAX_DOTS = 3

/** "Monday 14 December, today, 2 tasks, 1 future repeat, 3 events". */
internal fun dayDescription(date: LocalDate, isToday: Boolean, entries: List<CalendarEntry>, formats: DateFormats, events: Int = 0): String {
    val ghosts = entries.count { it.isGhost }
    val done = entries.count { !it.isGhost && it.task.isCompleted }
    val open = entries.size - ghosts - done
    return listOfNotNull(
        formats.longDay(date),
        "today".takeIf { isToday },
        count(open, "task", "tasks").takeIf { open > 0 } ?: "no tasks".takeIf { ghosts == 0 && done == 0 },
        count(ghosts, "future repeat", "future repeats").takeIf { ghosts > 0 },
        "$done completed".takeIf { done > 0 },
        count(events, "event", "events").takeIf { events > 0 },
    ).joinToString(", ")
}

private fun count(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"

/**
 * The selected day: its events first, under a Schedule label row (D51,
 * D53), then its tasks: open, then ghosts, then completed (5.1's order).
 */
@Composable
private fun Agenda(
    state: CalendarState,
    model: CalendarViewModel,
    actions: TaskActionsViewModel,
    drag: CalendarDrag,
    formats: DateFormats,
    open: (Route) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier,
) {
    val day: CalendarDay? = state.selectedDay
    val all = day?.entries.orEmpty()
    // A task closed from its row stays with the open ones a moment, shown done, then moves to the completed ones or leaves (5.4).
    val lingered = rememberLingering(
        all.filterNot { !it.isGhost && it.task.isCompleted },
        all.filter { !it.isGhost && it.task.isCompleted },
        actions.closing,
        id = { it.id },
        closedAs = { entry, how -> entry.copy(summary = entry.summary.closedAs(how.status)) },
    )
    val entries = lingered.open + lingered.closed
    val expansions by actions.expansions.collectAsStateWithLifecycle()
    AgendaList(state, entries, expansions, actions, drag, formats, open, rememberOpenEvent(), model::refuse, contentPadding, modifier)
}

/**
 * The agenda's rows, for [Agenda] and the previews: the heading, then, when
 * the day has events, the Schedule label row and the events in Today's rows
 * (D53) and a Tasks label row; then [entries]. The events show the whole day
 * as it is: none faded, no "Now" (D51).
 */
@Composable
private fun AgendaList(
    state: CalendarState,
    entries: List<CalendarEntry>,
    expansions: Expansions,
    actions: TaskRowActions,
    drag: CalendarDrag,
    formats: DateFormats,
    open: (Route) -> Unit,
    openEvent: (DeviceEvent) -> Unit,
    onRefuse: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier,
) {
    val day: CalendarDay? = state.selectedDay
    // A task's sub-tasks stay out of the way while it's dragged onto a day.
    val rows = entries.withSubtasks(expansions, { it.id }, { it.summary.takeUnless { _ -> it.isGhost } }, hidden = drag.entry?.id)
    val events = state.selectedEvents
    val colors = MaterialTheme.colorScheme
    LazyColumn(contentPadding = contentPadding, modifier = modifier) {
        item("heading") { AgendaHeading(state.selected, state.today, formats, Modifier.animateItem()) }
        if (events.isNotEmpty()) {
            // No Hide or Show here: that's Today's (D53).
            item("schedule-header") {
                GroupHeader(
                    "Schedule", colors.primary, Modifier.animateItem(),
                    top = LABEL_FIRST_TOP, bottom = LABEL_BOTTOM, count = counted(events.size, "event"),
                )
            }
            // Read-only: no checkbox, swipe, menu or drag, so CalendarDrag never starts on one.
            segmentedItems(events, key = { "event:" + it.key }, contentType = { "event" }) { event, position ->
                EventRow(
                    ScheduleItem(event, ended = false), state.calendars[event.event.calendarId], formats, openEvent,
                    Modifier.animateItem(), position, live = false,
                )
            }
            // So the two groups read apart; above the empty text too, which is about tasks.
            if (day != null) {
                item("tasks-header") { GroupHeader("Tasks", colors.primary, Modifier.animateItem(), top = LABEL_TOP, bottom = LABEL_BOTTOM) }
            }
        }
        if (day != null && entries.isEmpty()) {
            item("none") {
                Text(
                    "Nothing due. Tasks due this day, and repeats of recurring ones, appear here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.animateItem().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        // The day's tasks, ghosts and all, are one segmented group (D41).
        segmentedItems(rows, key = { it.key }, contentType = { row -> if (row is GroupRow.Task && row.item.isGhost) "ghost" else row.contentType }) { row, position ->
            if (row is GroupRow.Subtask) {
                SubtaskRow(row, state.context, actions, Modifier.animateItem(), position) { open(TaskRoute(it)) }
                return@segmentedItems
            }
            val entry = (row as GroupRow.Task).item
            if (entry.isGhost) {
                GhostRow(
                    entry, state.context, formats,
                    onOpen = { open(TaskRoute(entry.task.id)) },
                    onLongPress = onRefuse,
                    position = position,
                    modifier = Modifier.animateItem(),
                )
            } else {
                val anchor = remember { RowAnchor() }
                anchor.entry = entry
                TaskRow(
                    entry.summary, state.context, formats, actions,
                    onOpen = { open(TaskRoute(entry.task.id)) },
                    modifier = Modifier.animateItem().alpha(if (drag.entry?.id == entry.id) 0.4f else 1f),
                    position = position,
                    showsList = true,
                    showsDate = false,
                    drag = { menu -> liftsInto(drag, anchor, menu) },
                    expanded = expansions.isExpanded(entry.task.id),
                )
            }
        }
    }
}

/** "Today" over "Sunday 13 December", or just the long day when it's further off. */
@Composable
private fun AgendaHeading(date: LocalDate, today: LocalDate, formats: DateFormats, modifier: Modifier) {
    val relative = when (today.daysUntil(date)) {
        -1 -> "Yesterday"
        0 -> "Today"
        1 -> "Tomorrow"
        else -> null
    }
    val colors = MaterialTheme.colorScheme
    Column(modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics(mergeDescendants = true) { heading() }) {
        Text(
            relative ?: formats.longDay(date),
            style = MaterialTheme.typography.titleSmall,
            color = if (date == today) colors.primary else colors.onSurfaceVariant,
        )
        if (relative != null) {
            Text(formats.longDay(date), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

/**
 * A future occurrence of a recurring task (D26): faint, with a dashed circle
 * and no checkbox. A tap opens the task it repeats; a long press says why it
 * can't be moved.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun GhostRow(
    entry: CalendarEntry,
    context: RowContext,
    formats: DateFormats,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    position: SegmentPosition,
    modifier: Modifier,
) {
    val task = entry.task
    val list = context.lists[task.listId]
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val time = task.dueTime?.let(formats::time)
    SegmentedRow(position, modifier) {
        Row(
            modifier = Modifier
                .combinedClickable(onLongClickLabel = "Why it can’t move", onLongClick = onLongPress, onClickLabel = "Open the task it repeats", onClick = onOpen)
                .semantics(mergeDescendants = true) {
                    contentDescription = listOfNotNull("Future repeat", time, task.title, list?.name).joinToString(", ")
                }
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(start = 4.dp, end = 12.dp, top = 8.dp)
                .alpha(0.6f),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp)) {
                DashedCircle(list?.color?.color ?: muted)
            }
            Column(Modifier.weight(1f).padding(start = 6.dp, top = 13.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(task.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MetaChip(time ?: "Repeats", icon = if (time != null) R.drawable.ic_schedule else R.drawable.ic_repeat, trailingIcons = if (time != null) listOf(R.drawable.ic_repeat) else emptyList())
                    if (list != null) MetaChip(list.name, icon = list.listIcon.drawable, iconTint = list.color.color, maxWidth = 140.dp)
                }
            }
        }
    }
}

@Composable
private fun DashedCircle(color: Color) {
    val density = LocalDensity.current
    val stroke = remember(density) {
        with(density) { Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))) }
    }
    Canvas(Modifier.size(20.dp)) {
        drawCircle(color, radius = size.minDimension / 2 - stroke.width / 2, style = stroke)
    }
}

/**
 * The lifted task, floating above the finger so the day under it stays in
 * sight, and saying where it would go. It stays inside the screen.
 */
@Composable
private fun DraggedCopy(drag: CalendarDrag, context: RowContext?, formats: DateFormats) {
    val entry = drag.entry ?: return
    var origin by remember { mutableStateOf(Offset.Zero) }
    val list = context?.lists?.get(entry.task.listId)
    val target = drag.target
    val density = LocalDensity.current
    val margin = with(density) { 8.dp.roundToPx() }
    val lift = with(density) { 40.dp.roundToPx() }
    Layout(
        content = {
            Surface(shape = RoundedCornerShape(20.dp), shadowElevation = 8.dp, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.widthIn(max = 280.dp).padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                ) {
                    StatusCheckbox(
                        entry.summary.status.category,
                        list?.color?.color ?: MaterialTheme.colorScheme.onSurfaceVariant,
                        onToggle = null,
                        size = 20.dp,
                    )
                    Column {
                        Text(entry.task.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (target == null || target == entry.date) "Drop on another day" else "Move to ${formats.weekdayAndDay(target)}",
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        },
        modifier = Modifier.fillMaxSize().zIndex(1f).onGloballyPositioned { origin = it.positionInRoot() },
    ) { measurables, constraints ->
        val copy = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val finger = drag.pointer - origin
            val x = (finger.x.roundToInt() - copy.width / 2).coerceIn(margin, (constraints.maxWidth - copy.width - margin).coerceAtLeast(margin))
            val above = finger.y.roundToInt() - lift - copy.height
            // Below the finger when there's no room above it.
            val y = if (above >= margin) above else finger.y.roundToInt() + lift
            copy.place(x, y)
        }
    }
}

/**
 * The month and the agenda with made-up events (5.27): today's events in
 * their rows under the Schedule label row, then the Tasks label row and its
 * tasks (D53), and the bars under the days that have events. The grid's
 * columns start on Monday. [events] defaults to the busy week; the agenda
 * previews have a lighter day in a light yellow and a dark blue calendar.
 */
@Composable
private fun CalendarPreview(
    tone: Tone,
    fontScale: Float = 1f,
    events: Map<LocalDate, List<EventOnDay>> = PreviewEvents.days(),
) = PreviewSurface(tone) {
    val today = PreviewEvents.today()
    fun on(day: Int, title: String, time: LocalTime? = null): CalendarEntry {
        val row = PreviewTasks.rows.first { it.task.title == title }
        val date = today.plus(day, DateTimeUnit.DAY)
        return CalendarEntry(row.copy(task = row.task.copy(dueDate = date, dueTime = time ?: row.task.dueTime)), date, isGhost = false)
    }
    val entries = listOf(on(0, "Do laundry"), on(0, "Water the plants", LocalTime(18, 30)), on(1, "Hello Test Task."), on(3, "Help"))
    val days = entries.groupBy { it.date }.mapValues { (date, all) -> CalendarDay(date, all.filter { it.task.dueTime == null }, all.filter { it.task.dueTime != null }) }
    val state = CalendarState(today, today, DayOfWeek.MONDAY, days, PreviewTasks.context, showsCompleted = false, events, PreviewEvents.allById)
    val formats = rememberDateFormats()
    val drag = rememberCalendarDrag()
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        Column(Modifier.fillMaxSize()) {
            MonthGrid(CalendarMonths.page(today), settled = false, state, drag, formats, fill = false, onSelect = {})
            AgendaList(
                state, days[today]?.entries.orEmpty(), Expansions.NONE, PreviewTasks.actions, drag, formats,
                open = {}, openEvent = {}, onRefuse = {}, PaddingValues(horizontal = 8.dp), Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}

@Preview(name = "Calendar with events, dark", widthDp = 390, heightDp = 1400)
@Composable
internal fun CalendarEventsDark() = CalendarPreview(Tone.DARK)

@Preview(name = "Calendar with events, light", widthDp = 390, heightDp = 1400)
@Composable
internal fun CalendarEventsLight() = CalendarPreview(Tone.LIGHT)

@Preview(name = "Calendar with events, black", widthDp = 390, heightDp = 1400)
@Composable
internal fun CalendarEventsBlack() = CalendarPreview(Tone.BLACK)

@Preview(name = "Calendar with events, 1.3× text", widthDp = 390, heightDp = 1700)
@Composable
internal fun CalendarEventsLargeText() = CalendarPreview(Tone.DARK, fontScale = 1.3f)

@Preview(name = "Calendar agenda, dark", widthDp = 390, heightDp = 1000)
@Composable
internal fun CalendarAgendaDark() = CalendarPreview(Tone.DARK, events = PreviewEvents.agendaDays())

@Preview(name = "Calendar agenda, light", widthDp = 390, heightDp = 1000)
@Composable
internal fun CalendarAgendaLight() = CalendarPreview(Tone.LIGHT, events = PreviewEvents.agendaDays())

@Preview(name = "Calendar agenda, black", widthDp = 390, heightDp = 1000)
@Composable
internal fun CalendarAgendaBlack() = CalendarPreview(Tone.BLACK, events = PreviewEvents.agendaDays())

@Preview(name = "Calendar agenda, 1.3× text", widthDp = 390, heightDp = 1200)
@Composable
internal fun CalendarAgendaLargeText() = CalendarPreview(Tone.DARK, fontScale = 1.3f, events = PreviewEvents.agendaDays())
