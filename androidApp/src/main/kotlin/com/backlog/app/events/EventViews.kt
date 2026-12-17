package com.backlog.app.events

import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.backlog.app.data.Message
import com.backlog.app.ui.common.LocalGraph
import com.backlog.app.ui.common.PreviewSurface
import com.backlog.app.ui.common.PreviewTones
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.Tone
import com.backlog.app.ui.theme.tabular
import com.backlog.model.DeviceCalendar
import com.backlog.model.DeviceEvent
import com.backlog.model.EventOnDay
import com.backlog.model.EventTiming
import com.backlog.model.ScheduleItem
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** How an event's times read, in the phone's zone as it is now (D51). */
internal object EventText {
    @OptIn(ExperimentalTime::class)
    fun time(ms: Long, formats: DateFormats, zone: TimeZone = TimeZone.currentSystemDefault()): String =
        formats.time(Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).time)

    /** `10:00 – 10:30`, or "All day". */
    fun span(event: DeviceEvent, formats: DateFormats, zone: TimeZone = TimeZone.currentSystemDefault()): String =
        when (val t = event.timing) {
            is EventTiming.AllDay -> "All day"
            is EventTiming.Timed -> "${time(t.startMs, formats, zone)} – ${time(t.endMs, formats, zone)}"
        }

    /** What TalkBack reads, as VoiceOver does on the Mac: "Event, Standup, 10:00 to 10:30, Work", and "ended" in the strip once it has. */
    fun spoken(
        event: DeviceEvent,
        calendar: DeviceCalendar?,
        formats: DateFormats,
        ended: Boolean = false,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): String = listOfNotNull(
        "Event",
        event.title,
        when (val t = event.timing) {
            is EventTiming.AllDay -> "all day"
            is EventTiming.Timed -> "${time(t.startMs, formats, zone)} to ${time(t.endMs, formats, zone)}"
        },
        calendar?.title,
        "ended".takeIf { ended },
    ).joinToString(", ")
}

/**
 * Opens [event] in the phone's calendar app, at its occurrence (D51). An
 * event is read-only in BackLog, so this is all a tap does.
 *
 * @return false when no app can show it.
 */
internal fun openInCalendarApp(context: Context, event: DeviceEvent): Boolean {
    val (eventId, begin) = EventLink.parse(event.id) ?: return false
    val intent = Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId))
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, EventLink.end(event))
        .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, event.isAllDay)
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

/** A tap on an event: the calendar app, or a message when there's none. */
@Composable
internal fun rememberOpenEvent(): (DeviceEvent) -> Unit {
    val context = LocalContext.current
    val graph = LocalGraph.current
    return { event -> if (!openInCalendarApp(context, event)) graph.messages.show(Message("No calendar app can open this event")) }
}

/**
 * The Schedule strip (D51): all-day events as chips, then a line per timed
 * event, in the shared order. Today shows it above Overdue and Today, and
 * the calendar's agenda above the day's tasks. It has no checkbox, no swipe,
 * no menu and no drag: a tap opens the event in the phone's calendar app.
 * Ended events are faded. Nothing is drawn when [items] is empty.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScheduleStrip(
    items: List<ScheduleItem>,
    calendars: Map<String, DeviceCalendar>,
    formats: DateFormats,
    onOpen: (DeviceEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val (allDay, timed) = items.partition { it.onDay.isAllDay }
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(BackLogShapes.GroupOuter),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            if (allDay.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    for (item in allDay) {
                        AllDayChip(item, EventText.spoken(item.event, calendars[item.event.calendarId], formats)) { onOpen(item.event) }
                    }
                }
            }
            for (item in timed) {
                TimedLine(item, formats, EventText.spoken(item.event, calendars[item.event.calendarId], formats, item.ended)) { onOpen(item.event) }
            }
        }
    }
}

/** The events of a day in the calendar: the whole day, nothing faded (D51 fades only Today's strip). */
internal fun List<EventOnDay>.asSchedule(): List<ScheduleItem> = map { ScheduleItem(it, ended = false) }

@Composable
private fun AllDayChip(item: ScheduleItem, spoken: String, onClick: () -> Unit) {
    val color = Color(item.event.color)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .heightIn(min = 32.dp)
            .widthIn(max = 240.dp)
            .clip(BackLogShapes.MetaChip)
            .background(color.copy(alpha = 0.18f))
            // Before the click, so its own semantics (a long press among them) are replaced.
            .clearAndSetSemantics {
                contentDescription = spoken
                role = Role.Button
                onClick("Open in Calendar") { onClick(); true }
            }
            .opensOnTap(onClick)
            .padding(start = 8.dp, end = 10.dp),
    ) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(item.event.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TimedLine(item: ScheduleItem, formats: DateFormats, spoken: String, onClick: () -> Unit) {
    val event = item.event
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            // Before the click, so its own semantics (a long press among them) are replaced.
            .clearAndSetSemantics {
                contentDescription = spoken
                role = Role.Button
                onClick("Open in Calendar") { onClick(); true }
            }
            .opensOnTap(onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .alpha(if (item.ended) ENDED_ALPHA else 1f),
    ) {
        Box(Modifier.width(4.dp).height(36.dp).background(Color(event.color), RoundedCornerShape(2.dp)))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(event.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(EventText.span(event, formats), event.location).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * A tap opens the event; a long press or a swipe does nothing. A plain `clickable`
 * would open it on a long press too, where the calendar's long press lifts a
 * task, and there's no menu to show (D51). The callers set their semantics
 * before it, which leaves the long press out.
 */
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.opensOnTap(onClick: () -> Unit): Modifier = combinedClickable(onLongClick = {}, onClick = onClick)
    // A swipe that stays on the event would end as a tap: it's taken here and does nothing,
    // where a task row's swipe would reschedule.
    .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> change.consume() } }

/** How faint an ended event is in Today's strip, as on the Mac (45 %). */
internal const val ENDED_ALPHA = 0.45f

@Preview(name = "Schedule strip", widthDp = 390)
@Composable
internal fun ScheduleStripPreview() = PreviewTones {
    val formats = rememberDateFormats()
    val schedule = PreviewEvents.todaySchedule()
    ScheduleStrip(schedule.items, PreviewEvents.calendarsById, formats, onOpen = {}, Modifier.padding(12.dp))
}

@Preview(name = "Schedule strip, 1.3× text", widthDp = 390, fontScale = 1.3f)
@Composable
internal fun ScheduleStripLargePreview() = PreviewSurface(Tone.LIGHT) {
    val formats = rememberDateFormats()
    ScheduleStrip(PreviewEvents.todaySchedule().items, PreviewEvents.calendarsById, formats, onOpen = {}, Modifier.padding(12.dp))
}
