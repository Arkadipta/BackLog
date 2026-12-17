import BackLogCore
import SwiftUI

/// How an event's times read (5.26). A timed event is a fixed instant,
/// shown in this Mac's zone as it is now (D51); an all-day one is dates.
enum EventText {
    /// `10:00`, or `10:00 AM`, in this Mac's zone.
    static func time(_ ms: Int64, locale: Locale = .autoupdatingCurrent, zone: TimeZone = .current) -> String {
        Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
            .formatted(Date.FormatStyle(locale: locale, timeZone: zone).hour().minute())
    }

    /// The start time a month cell shows, or nil for an all-day event and one
    /// that began on an earlier day.
    static func start(_ onDay: EventOnDay) -> String? {
        guard case .timed(let timed) = onEnum(of: onDay.event.timing), !onDay.continuesFromPreviousDay else { return nil }
        return time(timed.startMs)
    }

    /// `10:00 – 10:30`, or "All day".
    static func span(_ event: DeviceEvent) -> String {
        switch onEnum(of: event.timing) {
        case .allDay: "All day"
        case .timed(let timed): "\(time(timed.startMs)) – \(time(timed.endMs))"
        }
    }

    /// What VoiceOver reads: "Event, Standup, 10:00 to 10:30, Work".
    static func spoken(
        _ event: DeviceEvent, calendar: DeviceCalendar?, ended: Bool = false,
        locale: Locale = .autoupdatingCurrent, zone: TimeZone = .current
    ) -> String {
        var parts = ["Event", event.title]
        switch onEnum(of: event.timing) {
        case .allDay: parts.append("all day")
        case .timed(let timed):
            parts.append("\(time(timed.startMs, locale: locale, zone: zone)) to \(time(timed.endMs, locale: locale, zone: zone))")
        }
        if let calendar { parts.append(calendar.title) }
        if ended { parts.append("ended") }
        return parts.joined(separator: ", ")
    }

    /// The popover's when: "Thursday 17 December, 10:00 – 10:30", "17–19
    /// December, all day", or both ends' dates when it crosses midnight.
    static func when(_ event: DeviceEvent) -> String {
        switch onEnum(of: event.timing) {
        case .allDay(let allDay):
            let style = Date.FormatStyle(timeZone: .gmt)
            if allDay.first == allDay.last {
                return allDay.first.utc.formatted(style.weekday(.wide).day().month(.wide)) + ", all day"
            }
            let range = allDay.first.utc..<allDay.last.utc.addingTimeInterval(1)
            return range.formatted(.interval.day().month(.wide)) + ", all day"
        case .timed(let timed):
            let start = Date(timeIntervalSince1970: TimeInterval(timed.startMs) / 1000)
            let end = Date(timeIntervalSince1970: TimeInterval(max(timed.endMs, timed.startMs)) / 1000)
            if Calendar.current.isDate(start, inSameDayAs: end) || end == start {
                return start.formatted(.dateTime.weekday(.wide).day().month(.wide)) + ", " + span(event)
            }
            return (start..<end).formatted(.interval.day().month(.abbreviated).hour().minute())
        }
    }
}

/// An event on a day, read-only (D51): a coloured bar and no checkbox, so it
/// never looks like a task or a ghost. A click shows its details in a
/// popover and selects nothing; it can't be dragged, and no key reaches it.
struct EventView: View {
    enum Style {
        /// One line in a month cell or the week's all-day band, with its start time.
        case line
        /// A block at its time and length on the week's timeline.
        case block
    }

    let onDay: EventOnDay
    let style: Style
    let events: EventsModel
    @State private var showsDetails = false

    var body: some View {
        let event = onDay.event
        let color = EventColor.color(event.color)
        HStack(alignment: style == .block ? .top : .center, spacing: 4) {
            RoundedRectangle(cornerRadius: 1.5)
                .fill(color)
                .frame(width: 3)
                .frame(maxHeight: style == .block ? .infinity : 13)
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 4) {
                    if style == .line, let start = EventText.start(onDay) {
                        Text(start)
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                    Text(event.title)
                        .font(.caption)
                        .lineLimit(1)
                }
                if style == .block, let start = EventText.start(onDay) {
                    Text(start).font(.caption2.monospacedDigit()).foregroundStyle(.secondary).lineLimit(1)
                }
            }
            .padding(.top, style == .block ? 2 : 0)
            Spacer(minLength: 0)
        }
        .padding(.leading, style == .block ? 0 : 2)
        .padding(.trailing, 4)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background {
            if style == .block { color.opacity(0.16).clipShape(.rect(cornerRadius: 4)) }
        }
        .contentShape(.rect)
        .help("\(EventText.span(event)) \(event.title)")
        .onTapGesture { showsDetails = true }
        .popover(isPresented: $showsDetails, arrowEdge: .bottom) {
            EventDetails(event: event, calendar: events.calendar(event.calendarId))
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(EventText.spoken(event, calendar: events.calendar(event.calendarId)))
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { showsDetails = true }
    }
}

/// D51's read-only popover: title, time, calendar and location. Calendar.app
/// has no public link to one event, so there's nothing to open.
struct EventDetails: View {
    let event: DeviceEvent
    let calendar: DeviceCalendar?

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                RoundedRectangle(cornerRadius: 1.5)
                    .fill(EventColor.color(event.color))
                    .frame(width: 4, height: 16)
                    .alignmentGuide(.firstTextBaseline) { $0[.bottom] - 3 }
                Text(event.title)
                    .font(.headline)
                    .fixedSize(horizontal: false, vertical: true)
                    .textSelection(.enabled)
            }
            Label(EventText.when(event), systemImage: "clock")
            if let calendar {
                Label {
                    Text(calendar.accountName.isEmpty ? calendar.title : "\(calendar.title) · \(calendar.accountName)")
                } icon: {
                    Image(systemName: "circle.fill").foregroundStyle(EventColor.color(calendar.color))
                }
            }
            if let location = event.location {
                Label(location, systemImage: "mappin.and.ellipse")
                    .textSelection(.enabled)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if event.declined {
                Label("You declined this invitation", systemImage: "xmark.circle")
                    .foregroundStyle(.secondary)
            }
        }
        .font(.callout)
        .padding(14)
        .frame(width: 280, alignment: .leading)
    }
}

/// Today's Schedule strip (D51): today's all-day events as chips, then one
/// line per timed event. An event that has ended is faded. It counts
/// nothing, and has no checkbox: Today's count and the all clear ignore it.
struct ScheduleStrip: View {
    let items: [ScheduleItem]
    let events: EventsModel

    var body: some View {
        let allDay = items.filter(\.onDay.isAllDay)
        let timed = items.filter { !$0.onDay.isAllDay }
        VStack(alignment: .leading, spacing: 4) {
            Text("Schedule")
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(.secondary)
                .accessibilityAddTraits(.isHeader)
            if !allDay.isEmpty {
                FlowLayout(spacing: 6) {
                    ForEach(allDay, id: \.onDay.key) { item in
                        ScheduleChip(item: item, events: events)
                    }
                }
                .padding(.vertical, 2)
            }
            ForEach(timed, id: \.onDay.key) { item in
                ScheduleLine(item: item, events: events)
            }
        }
        .padding(.leading, 26)
        .padding(.top, 2)
        .padding(.bottom, 8)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct ScheduleChip: View {
    let item: ScheduleItem
    let events: EventsModel
    @State private var showsDetails = false

    var body: some View {
        let color = EventColor.color(item.event.color)
        HStack(spacing: 5) {
            Circle().fill(color).frame(width: 6, height: 6)
            Text(item.event.title).lineLimit(1)
        }
        .font(.system(size: 11, weight: .medium))
        .padding(.horizontal, 8)
        .frame(height: 20)
        .background(color.opacity(0.16), in: .capsule)
        .contentShape(.capsule)
        .onTapGesture { showsDetails = true }
        .popover(isPresented: $showsDetails, arrowEdge: .bottom) {
            EventDetails(event: item.event, calendar: events.calendar(item.event.calendarId))
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(EventText.spoken(item.event, calendar: events.calendar(item.event.calendarId)))
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { showsDetails = true }
    }
}

private struct ScheduleLine: View {
    let item: ScheduleItem
    let events: EventsModel
    @State private var showsDetails = false

    var body: some View {
        let event = item.event
        HStack(spacing: 8) {
            RoundedRectangle(cornerRadius: 1.5)
                .fill(EventColor.color(event.color))
                .frame(width: 3, height: 16)
            Text(EventText.span(event))
                .font(.system(size: 11).monospacedDigit())
                .foregroundStyle(.secondary)
                .frame(minWidth: 96, alignment: .leading)
            Text(event.title)
                .font(.system(size: 13))
                .lineLimit(1)
            if let location = event.location {
                Text(location)
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
        }
        .frame(height: 22)
        .opacity(item.ended ? 0.45 : 1)
        .contentShape(.rect)
        .onTapGesture { showsDetails = true }
        .popover(isPresented: $showsDetails, arrowEdge: .bottom) {
            EventDetails(event: event, calendar: events.calendar(event.calendarId))
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(EventText.spoken(event, calendar: events.calendar(event.calendarId), ended: item.ended))
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { showsDetails = true }
    }
}
