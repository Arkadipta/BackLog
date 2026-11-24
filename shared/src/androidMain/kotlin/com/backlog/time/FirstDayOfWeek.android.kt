package com.backlog.time

import android.icu.util.Calendar
import kotlinx.datetime.DayOfWeek

// ICU's default calendar follows the locale, including the first-day-of-week
// regional preference that Android 14+ adds as the `fw` locale extension.
internal actual fun systemFirstDayOfWeek(): DayOfWeek = dayOfWeekFromSundayFirst(Calendar.getInstance().firstDayOfWeek)
