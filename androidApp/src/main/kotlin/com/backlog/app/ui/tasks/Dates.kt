package com.backlog.app.ui.tasks

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.backlog.model.DueGroup
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How this phone writes dates and times. Due dates float (D6), so no zone is involved. */
class DateFormats(
    private val weekday: DateTimeFormatter,
    private val day: DateTimeFormatter,
    private val dayOfYear: DateTimeFormatter,
    private val weekdayAndDay: DateTimeFormatter,
    private val time: DateTimeFormatter,
) {
    /** A due chip's text, as on the Mac: "Tomorrow 17:00", "Mon", "5 Dec", "5 Dec 2027". */
    fun due(date: LocalDate, time: LocalTime?, today: LocalDate): String {
        val words = when (today.daysUntil(date)) {
            -1 -> "Yesterday"
            0 -> "Today"
            1 -> "Tomorrow"
            in 2..6 -> weekday.format(date.toJavaLocalDate())
            else -> (if (date.year == today.year) day else dayOfYear).format(date.toJavaLocalDate())
        }
        return if (time == null) words else "$words ${this.time.format(time.toJavaLocalTime())}"
    }

    /** "Mon 14 Dec". */
    fun weekdayAndDay(date: LocalDate): String = weekdayAndDay.format(date.toJavaLocalDate())

    companion object {
        /** [pattern] turns a skeleton such as `dMMM` into the locale's pattern. */
        fun of(locale: Locale, is24Hour: Boolean, pattern: (String) -> String): DateFormats {
            val formatter = { skeleton: String -> DateTimeFormatter.ofPattern(pattern(skeleton), locale) }
            return DateFormats(
                weekday = formatter("EEE"),
                day = formatter("dMMM"),
                dayOfYear = formatter("dMMMyyyy"),
                weekdayAndDay = formatter("EEEdMMM"),
                time = formatter(if (is24Hour) "Hm" else "hm"),
            )
        }
    }
}

@Composable
fun rememberDateFormats(): DateFormats {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(context)
    return remember(locale, is24Hour) {
        DateFormats.of(locale, is24Hour) { DateFormat.getBestDateTimePattern(locale, it) }
    }
}

internal fun tomorrow(today: LocalDate): LocalDate = today.plus(1, DateTimeUnit.DAY)

/** The Monday after today: the start of the week that quick-add's `next fri` is in, whatever the region's first weekday. */
internal fun nextWeek(today: LocalDate): LocalDate = today.plus(8 - today.dayOfWeek.isoDayNumber, DateTimeUnit.DAY)

val DueGroup.title: String
    get() = when (this) {
        DueGroup.OVERDUE -> "Overdue"
        DueGroup.TODAY -> "Today"
        DueGroup.TOMORROW -> "Tomorrow"
        DueGroup.THIS_WEEK -> "This week"
        DueGroup.LATER -> "Later"
    }
