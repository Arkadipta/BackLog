package com.backlog.app.ui.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.backlog.app.data.AppGraph
import com.backlog.app.data.Message
import com.backlog.app.ui.tasks.RowContext
import com.backlog.app.ui.tasks.quoted
import com.backlog.app.ui.tasks.rowContext
import com.backlog.model.CalendarDay
import com.backlog.model.CalendarEntry
import com.backlog.model.DeviceCalendar
import com.backlog.model.EventOnDay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

data class CalendarState(
    /** The shared core's date, which rolls over at midnight (D10). */
    val today: LocalDate,
    /** The day the agenda shows. */
    val selected: LocalDate,
    /** The locale's, as D10's weeks use it. */
    val firstDayOfWeek: DayOfWeek,
    /** The days read so far: the month on screen and the months either side. */
    val days: Map<LocalDate, CalendarDay>,
    val context: RowContext,
    val showsCompleted: Boolean,
    /**
     * The phone's calendar events (D51) on the days read, by date, in the
     * shared order. A separate input, never a `CalendarEntry`, so the drag,
     * the drops and the dots' counts can't reach one.
     */
    val events: Map<LocalDate, List<EventOnDay>> = emptyMap(),
    /** The calendars by id, for the words TalkBack reads. */
    val calendars: Map<String, DeviceCalendar> = emptyMap(),
) {
    val selectedDay: CalendarDay? get() = days[selected]

    val selectedEvents: List<EventOnDay> get() = events[selected].orEmpty()
}

/** Why a ghost doesn't move, as the Mac says it (5.1). */
internal const val GHOST_REFUSAL = "A future repeat can’t be moved. It follows the task it repeats."

/**
 * The calendar (5.2): a month grid with dots, and the selected day's tasks
 * under it. The shared core gives each day its tasks and the ghosts of
 * recurring tasks (D26), the same `calendarRange` the Mac reads.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CalendarViewModel(private val graph: AppGraph) : ViewModel() {
    /** Null until a day is picked: then it's today, whatever today is by then. */
    private val picked = MutableStateFlow<LocalDate?>(null)

    /** The 1st of the month on screen; null until the grid first shows, which is today's month. */
    private val month = MutableStateFlow<LocalDate?>(null)

    private val dates = graph.data.dates

    private val days = combine(month, dates.currentDate, dates.firstDayOfWeek, graph.settings.calendarShowsCompleted) { month, today, first, completed ->
        CalendarMonths.range(month ?: today, first) to completed
    }.distinctUntilChanged().flatMapLatest { (range, completed) ->
        dates.calendarRange(range.start, range.endInclusive, completed).map { days -> days.associateBy { it.date } to completed }
    }

    /** The same three months' events, with the calendars' names. */
    private val events = combine(month, dates.currentDate, dates.firstDayOfWeek) { month, today, first ->
        CalendarMonths.range(month ?: today, first)
    }.distinctUntilChanged().flatMapLatest { range ->
        graph.events.days(range.start, range.endInclusive)
    }.combine(graph.events.calendarsById) { events, calendars -> events to calendars }

    val state: StateFlow<CalendarState?> = combine(
        dates.currentDate,
        picked,
        dates.firstDayOfWeek,
        days,
        graph.data.rowContext(),
    ) { today, picked, first, (days, completed), context ->
        CalendarState(today, picked ?: today, first, days, context, completed)
    }.combine(events) { state, (events, calendars) ->
        state.copy(events = events, calendars = calendars)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun select(day: LocalDate) {
        picked.value = day
    }

    /**
     * The grid settled on the month of [first]. The selection goes with it, to
     * the same day of that month or its last day, as the Mac's Page Up and
     * Down do; a day picked in that month already stays. While a task is
     * [dragging] the selection stays, because the agenda holds the task under
     * the finger: [dragEnded] catches up.
     */
    fun showMonth(first: LocalDate, dragging: Boolean = false) {
        month.value = first
        if (dragging) return
        val state = state.value ?: return
        val selected = state.selected
        if (CalendarMonths.isSameMonth(selected, first)) return
        picked.value = CalendarMonths.addingMonths(CalendarMonths.page(first) - CalendarMonths.page(selected), selected)
    }

    /**
     * A drag ended, with the task dropped on [droppedOn] or nowhere. If it
     * turned the grid to another month, the agenda follows: to the day the
     * task went to, or as a turned page does.
     */
    fun dragEnded(droppedOn: LocalDate?) {
        val month = month.value ?: return
        val selected = state.value?.selected ?: return
        if (CalendarMonths.isSameMonth(selected, month)) return
        if (droppedOn != null && CalendarMonths.isSameMonth(droppedOn, month)) picked.value = droppedOn else showMonth(month)
    }

    fun setShowsCompleted(on: Boolean) = graph.settings.setCalendarShowsCompleted(on)

    /**
     * A task dropped on [day]: it keeps its time, and an offset reminder
     * follows (D7), as a drag on the Mac's month does. [label] is the day as
     * the snackbar says it. A ghost never moves (D26).
     */
    fun drop(entry: CalendarEntry, day: LocalDate, label: String) {
        if (entry.isGhost) return refuse()
        if (entry.task.dueDate == day) return
        val task = entry.task
        graph.writes.launch(done = "${quoted(task.title)} is due $label") { graph.data.tasks.reschedule(task.id, day, null) }
    }

    /** A long press on a ghost. */
    fun refuse() = graph.messages.show(Message(GHOST_REFUSAL))
}
