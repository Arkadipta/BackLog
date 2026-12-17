import AppKit
import BackLogCore
import SwiftUI

/// Whether the OS lets BackLog read this Mac's calendars (D51).
enum EventAccess: Sendable {
    /// Never asked: turning the setting on asks.
    case notAsked
    case granted
    /// Refused, restricted, or write-only: events disappear quietly, and
    /// Settings links to System Settings. Nothing asks again on its own.
    case refused
}

/// Where device calendar events come from (5.26): EventKit in the app, a
/// fake in tests and previews. Events are read on demand and never stored
/// (D51).
@MainActor
protocol EventSource: AnyObject {
    /// What the OS allows now.
    var access: EventAccess { get }
    /// Asks the OS, which shows its prompt only the first time.
    func requestAccess() async -> EventAccess
    /// The calendars that hold events, for Settings' picker. Empty without access.
    func calendars() -> [DeviceCalendar]
    /// The events that overlap `window`, one per occurrence, read off the
    /// main actor. Empty without access.
    func events(in window: EventWindow) async -> [DeviceEvent]
    /// Called when the OS's events or calendars change.
    var onChange: (@MainActor () -> Void)? { get set }
}

/// No calendars: for a database opened without the system's services.
@MainActor
final class NoEventSource: EventSource {
    var access: EventAccess { .notAsked }
    func requestAccess() async -> EventAccess { .notAsked }
    func calendars() -> [DeviceCalendar] { [] }
    func events(in window: EventWindow) async -> [DeviceEvent] { [] }
    var onChange: (@MainActor () -> Void)?
}

#if DEBUG
/// Events held in memory, for tests and previews. Changing them calls
/// `onChange`, as EventKit's change notification does.
@MainActor
final class FakeEventSource: EventSource {
    var access: EventAccess {
        didSet { onChange?() }
    }
    /// What `requestAccess()` answers, as the user would.
    var answer: EventAccess
    var allCalendars: [DeviceCalendar] {
        didSet { onChange?() }
    }
    var allEvents: [DeviceEvent] {
        didSet { onChange?() }
    }
    var onChange: (@MainActor () -> Void)?
    /// How many times something asked.
    private(set) var requests = 0

    init(access: EventAccess = .granted, answer: EventAccess = .granted, calendars: [DeviceCalendar] = [], events: [DeviceEvent] = []) {
        self.access = access
        self.answer = answer
        allCalendars = calendars
        allEvents = events
    }

    func requestAccess() async -> EventAccess {
        requests += 1
        if access == .notAsked { access = answer }
        return access
    }

    func calendars() -> [DeviceCalendar] { access == .granted ? allCalendars : [] }

    /// Like EventKit: the events that overlap the window. An all-day event is
    /// taken whole; `DeviceEventLayout.days` drops what's outside the range.
    func events(in window: EventWindow) async -> [DeviceEvent] {
        guard access == .granted else { return [] }
        return allEvents.filter { event in
            switch onEnum(of: event.timing) {
            case .allDay: true
            case .timed(let timed):
                timed.startMs < window.endMs && max(timed.endMs, timed.startMs + 1) > window.startMs
            }
        }
    }
}
#endif

// MARK: - Colours

/// An ARGB colour from the OS (D51's one exception to "no hex": it's read at
/// run time, never a constant in code).
enum EventColor {
    /// `color` as ARGB, in sRGB.
    static func argb(_ color: CGColor) -> Int32 {
        let srgb = CGColorSpace(name: CGColorSpace.sRGB)!
        let converted = color.converted(to: srgb, intent: .defaultIntent, options: nil) ?? color
        let parts = converted.components ?? [0, 0, 0, 1]
        let rgb: [CGFloat] = parts.count >= 3 ? Array(parts.prefix(3)) : [parts[0], parts[0], parts[0]]
        let alpha = converted.alpha
        func byte(_ value: CGFloat) -> UInt32 { UInt32((min(max(value, 0), 1) * 255).rounded()) }
        return Int32(bitPattern: byte(alpha) << 24 | byte(rgb[0]) << 16 | byte(rgb[1]) << 8 | byte(rgb[2]))
    }

    static func argb(_ color: NSColor) -> Int32 { argb(color.cgColor) }

    static func color(_ argb: Int32) -> Color {
        let value = UInt32(bitPattern: argb)
        func part(_ shift: UInt32) -> Double { Double((value >> shift) & 0xFF) / 255 }
        return Color(.sRGB, red: part(16), green: part(8), blue: part(0), opacity: part(24))
    }
}
