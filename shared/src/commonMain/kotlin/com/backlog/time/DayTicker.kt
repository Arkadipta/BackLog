package com.backlog.time

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The local date and the week's first day: what the date-based views depend on. */
internal data class Day(val date: LocalDate, val firstDayOfWeek: DayOfWeek)

/**
 * Emits the current [Day] when collected, then again whenever it changes: at
 * local midnight, and after [nudge], which the platforms call when the
 * time zone, the wall clock or the region settings change, and on wake.
 *
 * The wait before the next check never exceeds [recheck], so a missed
 * platform signal (a laptop asleep through midnight, a clock that jumped)
 * is caught within that long. A tick that finds the same [Day] emits nothing.
 */
internal class DayTicker(
    private val clock: Clock,
    private val zone: () -> TimeZone,
    private val firstDayOfWeek: () -> DayOfWeek,
    private val recheck: Duration = 5.minutes,
) {
    private val _nudges = MutableStateFlow(0L)

    /** Changes on every [nudge], even one that finds the same [Day]. The value means nothing. */
    val nudges: StateFlow<Long> = _nudges

    fun nudge() = _nudges.update { it + 1 }

    @OptIn(ExperimentalTime::class)
    val days: Flow<Day> = flow {
        while (true) {
            // Read before computing, so a nudge that lands while computing
            // still ends the wait below.
            val seen = nudges.value
            val zone = zone()
            val now = Instant.fromEpochMilliseconds(clock.nowMillis())
            val date = now.toLocalDateTime(zone).date
            emit(Day(date, firstDayOfWeek()))
            // The first instant of tomorrow; a DST change at midnight moves it.
            val midnight = date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone)
            val wait = (midnight - now).coerceIn(1.milliseconds, recheck)
            withTimeoutOrNull(wait) { nudges.first { it != seen } }
        }
    }.distinctUntilChanged()
}
