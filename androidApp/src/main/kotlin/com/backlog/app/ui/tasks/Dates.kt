package com.backlog.app.ui.tasks

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.backlog.model.DueGroup
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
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
    private val longDay: DateTimeFormatter,
    private val monthAndYear: DateTimeFormatter,
    private val narrowWeekday: DateTimeFormatter,
    /** The am/pm marker alone, in a 12-hour locale; null in a 24-hour one. */
    private val marker: DateTimeFormatter? = null,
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
        return if (time == null) words else "$words ${time(time)}"
    }

    /** "17:00". */
    fun time(time: LocalTime): String = this.time.format(time.toJavaLocalTime())

    /**
     * "17:30 – 18:00", or "5:30 – 6:00 pm" where both have the same am or
     * pm, which is then said once, on the side the locale puts it ("오후 5:30 – 6:00").
     */
    fun timeSpan(start: LocalTime, end: LocalTime): String {
        val from = time(start)
        val to = time(end)
        val marker = this.marker ?: return "$from – $to"
        val a = marker.format(start.toJavaLocalTime())
        if (a != marker.format(end.toJavaLocalTime()) || a.isEmpty()) return "$from – $to"
        return when {
            from.endsWith(a) && to.endsWith(a) -> "${from.removeSuffix(a).trimEnd(' ', '\u00A0', '\u202F')} – $to"
            from.startsWith(a) && to.startsWith(a) -> "$from – ${to.removePrefix(a).trimStart(' ', '\u00A0', '\u202F')}"
            else -> "$from – $to"
        }
    }

    /** "14 Dec 2026". */
    fun dayAndYear(date: LocalDate): String = dayOfYear.format(date.toJavaLocalDate())

    /** "Mon 14 Dec". */
    fun weekdayAndDay(date: LocalDate): String = weekdayAndDay.format(date.toJavaLocalDate())

    /** "Monday 14 December": the calendar's agenda and TalkBack's name for a day. */
    fun longDay(date: LocalDate): String = longDay.format(date.toJavaLocalDate())

    /** "December 2026". */
    fun monthAndYear(date: LocalDate): String = monthAndYear.format(date.toJavaLocalDate())

    /** "M", over a calendar column. */
    fun narrowWeekday(day: DayOfWeek): String = narrowWeekday.format(java.time.DayOfWeek.of(day.isoDayNumber))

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
                longDay = formatter("EEEEdMMMM"),
                monthAndYear = formatter("MMMMyyyy"),
                narrowWeekday = DateTimeFormatter.ofPattern("EEEEE", locale),
                marker = if (is24Hour) null else DateTimeFormatter.ofPattern("a", locale),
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

/** "At due time", "30 minutes before", "1 day 2 hours before": a reminder's offset. */
internal fun offsetLabel(minutes: Int): String {
    if (minutes <= 0) return "At due time"
    fun part(n: Int, unit: String) = if (n == 0) null else "$n $unit" + if (n == 1) "" else "s"
    val parts = listOfNotNull(part(minutes / 1440, "day"), part(minutes / 60 % 24, "hour"), part(minutes % 60, "minute"))
    return parts.joinToString(" ") + " before"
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
