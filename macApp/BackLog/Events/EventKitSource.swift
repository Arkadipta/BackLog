import BackLogCore
import EventKit
import Foundation

/// This Mac's calendars, through EventKit (5.26, D51): read-only, full
/// access to events, and nothing else. The sandbox needs the calendars
/// entitlement and Info.plist's `NSCalendarsFullAccessUsageDescription`.
///
/// Events access returns only `EKEvent`s, so a BackLog task that reached
/// Reminders through CalDAV never shows here as well (D51).
@MainActor
final class EventKitSource: EventSource {
    private let reader = EventKitReader()
    var onChange: (@MainActor () -> Void)?
    private var token: NSObjectProtocol?

    init() {
        // Posted for any change to the store: an event added in Calendar.app,
        // a calendar turned off, a sync with an account.
        token = NotificationCenter.default.addObserver(
            forName: .EKEventStoreChanged, object: reader.store, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.onChange?() }
        }
    }

    var access: EventAccess {
        switch EKEventStore.authorizationStatus(for: .event) {
        case .fullAccess: .granted
        case .notDetermined: .notAsked
        // Denied, restricted, or write-only, which can't read.
        default: .refused
        }
    }

    func requestAccess() async -> EventAccess {
        guard access == .notAsked else { return access }
        let reader = reader
        _ = try? await reader.requestAccess()
        // A store made before the grant sees no calendars until it's reset.
        reader.store.reset()
        return access
    }

    func calendars() -> [DeviceCalendar] {
        guard access == .granted else { return [] }
        return reader.store.calendars(for: .event).map { calendar in
            DeviceCalendar(
                id: calendar.calendarIdentifier, title: calendar.title,
                accountName: calendar.source?.title ?? "", color: EventColor.argb(calendar.cgColor)
            )
        }
    }

    func events(in window: EventWindow) async -> [DeviceEvent] {
        guard access == .granted else { return [] }
        let reader = reader
        return await Task.detached(priority: .userInitiated) { reader.events(in: window) }.value
    }
}

/// The store, used off the main actor for reads. `EKEventStore` is safe to
/// read from any thread; one store serves the app.
private final class EventKitReader: @unchecked Sendable {
    let store = EKEventStore()

    func requestAccess() async throws -> Bool {
        try await store.requestFullAccessToEvents()
    }

    func events(in window: EventWindow) -> [DeviceEvent] {
        let start = Date(timeIntervalSince1970: TimeInterval(window.startMs) / 1000)
        let end = Date(timeIntervalSince1970: TimeInterval(window.endMs) / 1000)
        let predicate = store.predicateForEvents(withStart: start, end: end, calendars: nil)
        return store.events(matching: predicate).map(EventKitConversion.event)
    }
}

/// An `EKEvent` as a `DeviceEvent`.
enum EventKitConversion {
    static func event(_ event: EKEvent) -> DeviceEvent {
        let startMs = Int64((event.startDate.timeIntervalSince1970 * 1000).rounded())
        let endMs = Int64((event.endDate.timeIntervalSince1970 * 1000).rounded())
        // Unique per occurrence: a repeating event's occurrences share its identifier.
        let id = "\(event.eventIdentifier ?? event.calendarItemIdentifier)@\(startMs)"
        let calendar = event.calendar
        let title = event.title?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let location = event.location?.trimmingCharacters(in: .whitespacesAndNewlines)
        let color = calendar.map { EventColor.argb($0.cgColor) } ?? EventColor.argb(.systemGray)
        let reply = Self.reply(event.attendees?.first(where: \.isCurrentUser)?.participantStatus)
        if event.isAllDay {
            var days = Calendar(identifier: .gregorian)
            // An all-day event floats: EventKit gives its midnights in this Mac's zone.
            days.timeZone = event.timeZone ?? .current
            let (first, last) = allDayDates(start: event.startDate, end: event.endDate, in: days)
            return DeviceEvent.companion.allDay(
                id: id, calendarId: calendar?.calendarIdentifier ?? "", title: title.isEmpty ? "New Event" : title,
                location: location?.isEmpty == false ? location : nil, color: color, first: first, last: last,
                reply: reply
            )
        }
        return DeviceEvent.companion.timed(
            id: id, calendarId: calendar?.calendarIdentifier ?? "", title: title.isEmpty ? "New Event" : title,
            location: location?.isEmpty == false ? location : nil, color: color, startMs: startMs, endMs: endMs,
            reply: reply
        )
    }

    /// Your reply to an invitation (D53), from your own attendee's status:
    /// pending is an invitation not yet answered. Anything else, and an event
    /// with no current user among its attendees, is none.
    static func reply(_ status: EKParticipantStatus?) -> EventReply {
        switch status {
        case .accepted: .accepted
        case .tentative: .tentative
        case .pending: .needsAction
        case .declined: .declined
        default: .none
        }
    }

    /// An all-day event's first and last dates, both included. EventKit ends
    /// one at 23:59:59 on its last day; a second taken off the end gives that
    /// day whether the end is that or the next midnight.
    static func allDayDates(
        start: Date, end: Date, in calendar: Calendar
    ) -> (first: Kotlinx_datetimeLocalDate, last: Kotlinx_datetimeLocalDate) {
        func date(_ date: Date) -> Kotlinx_datetimeLocalDate {
            let parts = calendar.dateComponents([.year, .month, .day], from: date)
            return Kotlinx_datetimeLocalDate(year: Int32(parts.year!), month: Int32(parts.month!), day: Int32(parts.day!))
        }
        let first = date(start)
        let last = date(max(start, end.addingTimeInterval(-1)))
        return (first, last)
    }
}
