import AppKit
import BackLogCore
import Observation

/// Device calendar events (D51, 5.26): the setting, the OS's permission,
/// the picker's calendars, and reads for the screens that show events. Events
/// are read when a screen asks and kept only by that screen; they never reach
/// the database.
///
/// Screens re-read when `whenChanged` says so: the OS's events or calendars
/// changed, the date or the zone did (D10's signals), access changed, or a
/// setting did.
@MainActor @Observable
final class EventsModel {
    let settings: AppSettings
    private(set) var access: EventAccess
    /// Every calendar the OS has, for Settings. Empty without access.
    private(set) var calendars: [DeviceCalendar] = []
    /// Asking the OS now, which waits for the user's click.
    private(set) var isRequesting = false

    @ObservationIgnored private let source: EventSource
    @ObservationIgnored private var listeners: [@MainActor () -> Void] = []
    @ObservationIgnored private var activation: NSObjectProtocol?

    init(source: EventSource, settings: AppSettings) {
        self.source = source
        self.settings = settings
        access = source.access
        source.onChange = { [weak self] in self?.changed() }
        calendars = source.calendars()
        // Access can be turned off in System Settings while BackLog runs.
        activation = NotificationCenter.default.addObserver(
            forName: NSApplication.didBecomeActiveNotification, object: nil, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.checkAccess() }
        }
    }

    /// Events show: the setting is on and the OS allows it.
    var isShowing: Bool { settings.showsEvents && access == .granted }

    /// The picker's calendars by account, accounts and calendars by name.
    var calendarsByAccount: [(account: String, calendars: [DeviceCalendar])] {
        Dictionary(grouping: calendars, by: \.accountName)
            .map { ($0.key, $0.value.sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }) }
            .sorted { $0.account.localizedStandardCompare($1.account) == .orderedAscending }
    }

    /// The calendar an event belongs to, for its popover and VoiceOver.
    func calendar(_ id: String) -> DeviceCalendar? { calendars.first { $0.id == id } }

    // MARK: - Settings

    /// Turning it on asks the OS the first time (D51).
    func setShowsEvents(_ on: Bool) async {
        settings.showsEvents = on
        if on, source.access == .notAsked {
            isRequesting = true
            _ = await source.requestAccess()
            isRequesting = false
        }
        changed()
    }

    func setHidesEnded(_ on: Bool) {
        settings.hidesEndedEvents = on
        changed()
    }

    func setHidesDeclined(_ on: Bool) {
        settings.hidesDeclinedEvents = on
        changed()
    }

    func isHidden(_ calendarId: String) -> Bool { settings.hiddenCalendarIds.contains(calendarId) }

    func setHidden(_ calendarId: String, _ hidden: Bool) {
        if hidden { settings.hiddenCalendarIds.insert(calendarId) } else { settings.hiddenCalendarIds.remove(calendarId) }
        changed()
    }

    /// Opens Privacy & Security › Calendars, where access is turned back on.
    func openSystemSettings() {
        if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Calendars") {
            NSWorkspace.shared.open(url)
        }
    }

    // MARK: - Reading

    /// The events to show on the days `from...to` (epoch days) in this Mac's
    /// zone: none with the setting off or without access, else those not in
    /// a hidden calendar, and not declined ones if they're hidden.
    func events(from: Int64, to: Int64, zone: String) async -> [DeviceEvent] {
        guard isShowing else { return [] }
        let window = DeviceEventLayout.shared.window(from: CalendarDays.local(from), to: CalendarDays.local(to), zone: zone)
        let read = await source.events(in: window)
        // The setting may have changed during the read.
        guard isShowing else { return [] }
        return DeviceEventLayout.shared.shown(
            events: read, hiddenCalendarIds: settings.hiddenCalendarIds, hideDeclined: settings.hidesDeclinedEvents
        )
    }

    /// The zone events are laid out in: this Mac's, as it is now.
    static var zone: String { TimeZone.current.identifier }

    /// Calls `action` whenever what's shown may have changed.
    func whenChanged(_ action: @escaping @MainActor () -> Void) {
        listeners.append(action)
    }

    /// Something changed: the OS's events, the date or zone, or a setting.
    func changed() {
        access = source.access
        calendars = source.calendars()
        listeners.forEach { $0() }
    }

    private func checkAccess() {
        if source.access != access { changed() }
    }
}

// MARK: - Today's strip

/// Today's Schedule strip (D51): `DeviceEventLayout.schedule` over today's
/// events. A timer at the schedule's next change fades an event as it ends,
/// or drops it with "Hide events that have ended", with no polling. The
/// timer also fires as an event starts (D53), which changes nothing the
/// strip shows: it ignores `inProgress`.
@MainActor @Observable
final class TodaySchedule {
    /// What the strip shows; empty hides it.
    private(set) var items: [ScheduleItem] = []

    @ObservationIgnored private let events: EventsModel
    @ObservationIgnored private let dateViews: DateViewsModel
    @ObservationIgnored private let clock: EventClock
    /// Today's events, as last read.
    @ObservationIgnored private var todays: [DeviceEvent] = []
    @ObservationIgnored private var readDay: Int64?
    @ObservationIgnored private var reading: Task<Void, Never>?
    @ObservationIgnored private var timer: Task<Void, Never>?
    /// When the timer is set for, for tests.
    @ObservationIgnored private(set) var nextChange: Date?

    init(events: EventsModel, dateViews: DateViewsModel, clock: EventClock) {
        self.events = events
        self.dateViews = dateViews
        self.clock = clock
        events.whenChanged { [weak self] in self?.reload() }
        dateViews.whenTimeChanges { [weak self] in self?.reload() }
    }

    /// Reads today's events again, then lays the strip out.
    func reload() {
        reading?.cancel()
        guard let today = dateViews.currentDate?.toEpochDays() else { return }
        let zone = EventsModel.zone
        reading = Task { [weak self, events] in
            let read = await events.events(from: today, to: today, zone: zone)
            guard let self, !Task.isCancelled else { return }
            todays = read
            readDay = today
            update()
        }
    }

    /// Lays the strip out at the clock's time, and sets the timer.
    func update() {
        timer?.cancel()
        timer = nil
        nextChange = nil
        guard let readDay else { return }
        let schedule = DeviceEventLayout.shared.schedule(
            events: todays, today: CalendarDays.local(readDay), nowMs: Self.ms(clock.now),
            zone: EventsModel.zone, hideEnded: events.settings.hidesEndedEvents
        )
        items = schedule.items
        guard let next = schedule.nextChangeMs?.int64Value else { return }
        let at = Date(timeIntervalSince1970: TimeInterval(next) / 1000)
        nextChange = at
        timer = Task { [weak self, clock] in
            do { try await clock.sleep(until: at) } catch { return }
            self?.update()
        }
    }

    static func ms(_ date: Date) -> Int64 { Int64((date.timeIntervalSince1970 * 1000).rounded(.down)) }
}

/// The time Today's strip fades events at. Tests move their own.
protocol EventClock: Sendable {
    var now: Date { get }
    /// Returns at `date`, or throws if cancelled first.
    func sleep(until date: Date) async throws
}

struct SystemEventClock: EventClock {
    var now: Date { Date() }

    func sleep(until date: Date) async throws {
        // Waking from sleep re-reads anyway (D10's signals), so a plain sleep will do.
        try await Task.sleep(for: .seconds(max(date.timeIntervalSinceNow, 0) + 0.05))
    }
}
