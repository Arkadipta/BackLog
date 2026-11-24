package com.backlog.time

import kotlinx.datetime.DayOfWeek
import platform.Foundation.NSCalendar

// The auto-updating calendar follows System Settings › General › Language & Region.
internal actual fun systemFirstDayOfWeek(): DayOfWeek =
    dayOfWeekFromSundayFirst(NSCalendar.autoupdatingCurrentCalendar.firstWeekday.toInt())
