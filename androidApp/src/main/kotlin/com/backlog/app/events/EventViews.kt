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
import com.backlog.app.R
import com.backlog.app.ui.common.SegmentPosition
import com.backlog.app.ui.common.SegmentedRow
import com.backlog.app.ui.common.SegmentedGroup
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.tasks.ChipEmphasis
import com.backlog.app.ui.tasks.MetaChip
import com.backlog.app.ui.theme.eventColors
import com.backlog.model.EventReply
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

    /**
     * An event row's time tag (D53): "5:30 – 6:00 pm", "All day", or "Now – 6:00 pm" while it's on. [live] false
     * (the calendar's agenda) never says "Now".
     */
    fun tag(item: ScheduleItem, formats: DateFormats, live: Boolean = true, zone: TimeZone = TimeZone.currentSystemDefault()): String =
        when (val t = item.event.timing) {
            is EventTiming.AllDay -> "All day"
            is EventTiming.Timed -> if (live && item.inProgress) {
                "Now – ${time(t.endMs, formats, zone)}"
            } else {
                formats.timeSpan(localTime(t.startMs, zone), localTime(t.endMs, zone))
            }
        }

    @OptIn(ExperimentalTime::class)
    private fun localTime(ms: Long, zone: TimeZone) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).time

    /** The reply tag (D53): only tentative and unanswered invitations have one. */
    fun reply(reply: EventReply): String? = when (reply) {
        EventReply.TENTATIVE -> "Tentative"
        EventReply.NEEDS_ACTION -> "Not responded"
        EventReply.NONE, EventReply.ACCEPTED, EventReply.DECLINED -> null
    }

    /**
     * What TalkBack reads, as VoiceOver does on the Mac: "Event, Standup, 10:00 to 10:30, Work", then the reply and,
     * in Today, the state (D53): "…, Work, tentative, now on", or "…, ended".
     */
    fun spoken(
        event: DeviceEvent,
        calendar: DeviceCalendar?,
        formats: DateFormats,
        ended: Boolean = false,
        inProgress: Boolean = false,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): String = listOfNotNull(
        "Event",
        event.title,
        when (val t = event.timing) {
            is EventTiming.AllDay -> "all day"
            is EventTiming.Timed -> "${time(t.startMs, formats, zone)} to ${time(t.endMs, formats, zone)}"
        },
        calendar?.title,
        reply(event.reply)?.lowercase(),
        "now on".takeIf { inProgress && !ended },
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

/**
 * An event as one row of a segmented group (D53), sized like a task row: a
 * 30 dp badge in its calendar's pair where a task has its checkbox, the
 * title, then the time tag, the calendar's tag and, for a tentative or
 * unanswered invitation, the reply. There's no checkbox, swipe, menu or
 * drag: a tap opens it in the phone's calendar app (D51).
 *
 * @param live Today's rows: an ended event is drawn at reduced emphasis
 *   and one that's on reads "Now". The calendar's agenda shows the whole
 *   day as it is (false).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EventRow(
    item: ScheduleItem,
    calendar: DeviceCalendar?,
    formats: DateFormats,
    onOpen: (DeviceEvent) -> Unit,
    modifier: Modifier = Modifier,
    position: SegmentPosition = SegmentPosition.SINGLE,
    live: Boolean = true,
) {
    val event = item.event
    val ended = live && item.ended
    val pair = eventColors(event.color)
    val colors = MaterialTheme.colorScheme
    val spoken = EventText.spoken(event, calendar, formats, ended = ended, inProgress = live && item.inProgress)
    // An ended event's badge and tags step back, and its title greys (D53).
    val emphasis = if (ended) ENDED_TAG_ALPHA else 1f
    SegmentedRow(position, modifier) {
        Row(
            Modifier
                // Before the click, so its own semantics (a long press among them) are replaced.
                .clearAndSetSemantics {
                    contentDescription = spoken
                    role = Role.Button
                    onClick("Open in Calendar") { onOpen(event); true }
                }
                .opensOnTap { onOpen(event) }
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(start = 4.dp, top = 8.dp, end = 12.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp).alpha(emphasis)) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(30.dp).background(pair.container, BADGE_SHAPE)) {
                    SymbolIcon(R.drawable.ic_calendar_today, label = null, Modifier.size(18.dp), pair.content)
                }
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f).padding(start = 6.dp, top = 13.dp, bottom = 12.dp),
            ) {
                Text(
                    event.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (ended) colors.onSurfaceVariant else colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.alpha(emphasis),
                ) {
                    // Emphasised, as a task's Today chip is, in the calendar's pair.
                    MetaChip(
                        EventText.tag(item, formats, live),
                        icon = R.drawable.ic_schedule,
                        emphasis = ChipEmphasis.TODAY,
                        container = pair.container,
                        content = pair.content,
                        maxWidth = 220.dp,
                    )
                    if (calendar != null) {
                        MetaChip(calendar.title, maxWidth = 140.dp, leading = { Box(Modifier.size(8.dp).background(pair.content, CircleShape)) })
                    }
                    EventText.reply(event.reply)?.let { MetaChip(it) }
                }
            }
        }
    }
}

/** The badge where a task has its checkbox: 30 dp, with 10 dp corners (D53). */
private val BADGE_SHAPE = RoundedCornerShape(10.dp)

/** An ended event's badge and tags in Today (D53). */
internal const val ENDED_TAG_ALPHA = 0.6f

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

/**
 * Each calendar's pair in light, dark and black (D53): the hard cases, a
 * light yellow and a dark blue (drawn ended), and the handoff's green.
 */
@Preview(name = "Event colours", widthDp = 390)
@Composable
internal fun EventColorsPreview() = PreviewTones {
    val formats = rememberDateFormats()
    val schedule = PreviewEvents.handoffSchedule()
    val base = schedule.items.first()
    val calendars = listOf(PreviewEvents.lightYellow, PreviewEvents.darkBlue, PreviewEvents.handoffCalendar)
    Column(Modifier.padding(12.dp)) {
        SegmentedGroup(calendars) { calendar, position ->
            val event = base.event.copy(id = "colours-${calendar.id}", calendarId = calendar.id, title = calendar.title, color = calendar.color)
            EventRow(base.copy(onDay = base.onDay.copy(event = event), ended = calendar == PreviewEvents.darkBlue), calendar, formats, onOpen = {}, position = position)
        }
    }
}
