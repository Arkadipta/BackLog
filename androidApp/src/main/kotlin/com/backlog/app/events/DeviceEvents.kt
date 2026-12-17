package com.backlog.app.events

import com.backlog.app.data.AppSettings
import com.backlog.model.DeviceCalendar
import com.backlog.model.DeviceEventLayout
import com.backlog.model.EventOnDay
import com.backlog.model.Schedule
import com.backlog.repo.DateViewRepository
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.datetime.LocalDate

/**
 * The phone's calendar events as the screens show them (D51): [source]
 * through this phone's settings, laid out by the shared rules (5.25). Events
 * are never stored or synced, and never a `CalendarEntry`, so nothing that
 * counts or walks tasks sees one.
 *
 * Everything is empty while "Show calendar events" is off or BackLog can't
 * read the calendars. Layouts follow the zone: [timeChanged] re-reads it.
 *
 * @param now the app's clock, epoch ms (the shared core's, which tests move).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DeviceEvents(
    private val source: EventSource,
    private val settings: AppSettings,
    private val dates: DateViewRepository,
    private val now: () -> Long,
) {
    private val _access = MutableStateFlow(source.hasAccess())

    /** Whether BackLog may read the calendars. Checked again by [checkAccess]. */
    val access: StateFlow<Boolean> = _access.asStateFlow()

    /** Checks the permission again: after asking, and whenever the app comes back to the front. */
    fun checkAccess() {
        _access.value = source.hasAccess()
    }

    /** Checks the permission again, and says whether it's granted. */
    fun hasAccessNow(): Boolean {
        checkAccess()
        return access.value
    }

    private val ticks = MutableStateFlow(0L)

    /** The zone or the clock may have changed: lay everything out again. */
    fun timeChanged() = ticks.update { it + 1 }

    /**
     * The zone, again after every [timeChanged]: a clock set by hand in the
     * same zone still moves what has ended. The tick keeps equal zones apart.
     */
    private val zone: Flow<String> = ticks.map { it to ZoneId.systemDefault().id }.map { (_, zone) -> zone }

    /** Reading at all: the setting is on and access is granted. */
    private val reading: Flow<Boolean> = combine(settings.showsEvents, access) { on, granted -> on && granted }.distinctUntilChanged()

    /** Every calendar the phone has, for the picker, by account then name. Empty without access. */
    val calendars: Flow<List<DeviceCalendar>> = access.flatMapLatest { if (it) source.calendars() else flowOf(emptyList()) }

    /** The calendars by id, for the words TalkBack reads. Empty while nothing shows. */
    val calendarsById: Flow<Map<String, DeviceCalendar>> = reading.flatMapLatest { on ->
        if (on) source.calendars().map { all -> all.associateBy { it.id } } else flowOf(emptyMap())
    }

    /**
     * Each day of [from]..[to] that has events, with them in the shared order
     * (5.25). Read again when the provider changes, a setting changes, the
     * date moves on or the zone changes.
     */
    fun days(from: LocalDate, to: LocalDate): Flow<Map<LocalDate, List<EventOnDay>>> =
        combine(reading, zone, dates.currentDate) { on, zone, _ -> on to zone }.flatMapLatest { (on, zone) ->
            if (!on) return@flatMapLatest flowOf(emptyMap())
            combine(
                source.events(DeviceEventLayout.window(from, to, zone)),
                settings.hiddenCalendarIds,
                settings.hidesDeclinedEvents,
            ) { events, hidden, hideDeclined ->
                DeviceEventLayout.days(DeviceEventLayout.shown(events, hidden, hideDeclined), from, to, zone)
                    .filter { it.events.isNotEmpty() }
                    .associate { it.date to it.events }
            }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)

    /**
     * Today's Schedule strip (D51): today's events, with ended ones marked,
     * or left out with "Hide events that have ended", and those on now marked
     * in progress (D53). It lays out again at the next start or end, on a
     * timer, with no polling; midnight comes through the date.
     */
    fun schedule(): Flow<Schedule> =
        combine(reading, zone, dates.currentDate) { on, zone, today -> Triple(on, zone, today) }.flatMapLatest { (on, zone, today) ->
            if (!on) return@flatMapLatest flowOf(NO_SCHEDULE)
            combine(
                source.events(DeviceEventLayout.window(today, today, zone)),
                settings.hiddenCalendarIds,
                settings.hidesDeclinedEvents,
                settings.hidesEndedEvents,
            ) { events, hidden, hideDeclined, hideEnded -> Pair(DeviceEventLayout.shown(events, hidden, hideDeclined), hideEnded) }
                .transformLatest { (events, hideEnded) ->
                    while (true) {
                        val at = now()
                        val schedule = DeviceEventLayout.schedule(events, today, at, zone, hideEnded)
                        emit(schedule)
                        val next = schedule.nextChangeMs ?: awaitCancellation()
                        delay((next - at).coerceAtLeast(1))
                    }
                }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)

    private companion object {
        val NO_SCHEDULE = Schedule(emptyList(), null)
    }
}
