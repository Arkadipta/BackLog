package com.backlog.time

import kotlinx.datetime.DayOfWeek

/**
 * The first day of the week in the user's region settings, which decides
 * where Planned's "This week" ends (D10). Read again on every
 * [DayTicker] tick, so a settings change applies from the next tick or
 * [DayTicker.nudge].
 */
internal expect fun systemFirstDayOfWeek(): DayOfWeek

/** Calendar APIs number weekdays 1 = Sunday … 7 = Saturday. */
internal fun dayOfWeekFromSundayFirst(weekday: Int): DayOfWeek = DayOfWeek((weekday + 5) % 7 + 1)
