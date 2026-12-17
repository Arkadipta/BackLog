package com.backlog.app.events

import com.backlog.model.DeviceCalendar
import com.backlog.model.DeviceEvent
import com.backlog.model.EventTiming
import com.backlog.model.EventWindow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus

/**
 * The phone's calendars and their events, read-only (D51). The app reads the
 * calendar provider ([AndroidEventSource]); tests and previews use
 * [FakeEventSource]. Without access, both flows give empty lists and never
 * throw.
 */
interface EventSource {
    /** Whether BackLog may read the phone's calendars now. */
    fun hasAccess(): Boolean

    /** Every calendar the phone has, again whenever the provider changes. */
    fun calendars(): Flow<List<DeviceCalendar>>

    /** Each occurrence that overlaps [window], again whenever the provider changes. */
    fun events(window: EventWindow): Flow<List<DeviceEvent>>
}

/** No calendars at all: for a container that never shows events. */
object NoEventSource : EventSource {
    override fun hasAccess() = false
    override fun calendars(): Flow<List<DeviceCalendar>> = flowOf(emptyList())
    override fun events(window: EventWindow): Flow<List<DeviceEvent>> = flowOf(emptyList())
}

/** Made-up calendars and events, for tests and previews. Change them and the flows emit again, as the provider's observer would. */
class FakeEventSource(
    calendars: List<DeviceCalendar> = emptyList(),
    events: List<DeviceEvent> = emptyList(),
    granted: Boolean = true,
) : EventSource {
    val calendars = MutableStateFlow(calendars)
    val events = MutableStateFlow(events)
    val granted = MutableStateFlow(granted)

    override fun hasAccess() = granted.value

    override fun calendars(): Flow<List<DeviceCalendar>> = this.calendars.map { if (granted.value) it else emptyList() }

    override fun events(window: EventWindow): Flow<List<DeviceEvent>> = this.events.map { all ->
        if (!granted.value) emptyList() else all.filter { it.overlaps(window) }
    }

    private fun DeviceEvent.overlaps(window: EventWindow): Boolean = when (val t = timing) {
        is EventTiming.Timed -> t.startMs < window.endMs && maxOf(t.endMs, t.startMs + 1) > window.startMs
        // As the provider keys them: UTC midnights, the end excluded.
        is EventTiming.AllDay -> {
            val start = t.first.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
            val end = t.last.plus(1, DateTimeUnit.DAY).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
            start < window.endMs && end > window.startMs
        }
    }
}
