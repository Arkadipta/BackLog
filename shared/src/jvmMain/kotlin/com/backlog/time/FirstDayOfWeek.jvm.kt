package com.backlog.time

import kotlinx.datetime.DayOfWeek
import java.time.temporal.WeekFields
import java.util.Locale

internal actual fun systemFirstDayOfWeek(): DayOfWeek =
    DayOfWeek(WeekFields.of(Locale.getDefault(Locale.Category.FORMAT)).firstDayOfWeek.value)
