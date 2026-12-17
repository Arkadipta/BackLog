import AppKit
import BackLogCore
import Observation

/// Today, Planned, and the date they're computed for. The shared core moves
/// all three at midnight (D10).
@MainActor @Observable
final class DateViewsModel {
    private(set) var today: [DueSection] = []
    private(set) var planned: [DueSection] = []
    /// Nil until the first emission, a moment after `start()`.
    private(set) var currentDate: Kotlinx_datetimeLocalDate?
    /// The locale's first weekday, which ends D10's week. Nil until the first emission.
    private(set) var firstDayOfWeek: Kotlinx_datetimeDayOfWeek?

    /// Today and the end of its week, for a list filter's Due group (5.13).
    /// Nil until both have been read.
    var filterDays: FilterDays? {
        guard let currentDate, let firstDayOfWeek else { return nil }
        return FilterDays.companion.of(today: currentDate, firstDayOfWeek: firstDayOfWeek)
    }

    /// Tasks closed from a row of Today or Planned wait there (D42).
    @ObservationIgnored var closing: ClosingTasks?
    @ObservationIgnored private var previous: [SidebarItem: [ShownSection]] = [:]

    /// A date group and its tasks, as the view shows them.
    typealias ShownSection = (key: DueGroup, items: [TaskSummary])

    /// Today's sections as shown: a task closed from its row stays in its
    /// section, where it was, until its time is up (D42).
    var shownToday: [ShownSection] { lingered(today, as: .today) }
    var shownPlanned: [ShownSection] { lingered(planned, as: .planned) }

    private func lingered(_ sections: [DueSection], as item: SidebarItem) -> [ShownSection] {
        let current = sections.map { (key: $0.group, items: $0.tasks) }
        let ids = closing?.ids(on: .main, screen: item) ?? []
        let shown = Lingering.sections(current, previous: previous[item] ?? [], closing: ids) { $0.task.id }
        previous[item] = shown
        return shown
    }

    /// Derived, so a badge always matches its view.
    var todayCount: Int { today.reduce(0) { $0 + $1.tasks.count } }
    var plannedCount: Int { planned.reduce(0) { $0 + $1.tasks.count } }

    /// Called after D10's signals, and when the date is first known or moves
    /// on: device events are laid out again then (D51).
    @ObservationIgnored private var timeListeners: [@MainActor () -> Void] = []

    func whenTimeChanges(_ action: @escaping @MainActor () -> Void) {
        timeListeners.append(action)
    }

    private let repository: DateViewRepository
    private var observations: [Task<Void, Never>] = []
    private var tokens: [(NotificationCenter, NSObjectProtocol)] = []

    init(repository: DateViewRepository) {
        self.repository = repository
    }

    func start() {
        guard observations.isEmpty else { return }
        observations = [
            observe(repository.currentDate, for: self) { model, date in
                let moved = model.currentDate != date
                model.currentDate = date
                if moved { model.timeListeners.forEach { $0() } }
            },
            observe(repository.firstDayOfWeek, for: self) { $0.firstDayOfWeek = $1 },
            // Each keeps what it showed, even if nothing drew it, so a closing row keeps its place (D42).
            observe(repository.today(), for: self) { _ = $0.shownToday; $0.today = $1 },
            observe(repository.planned(), for: self) { _ = $0.shownPlanned; $0.planned = $1 },
        ]
        forwardTimeChanges()
    }

    func stop() {
        observations.forEach { $0.cancel() }
        observations = []
        tokens.forEach { $0.removeObserver($1) }
        tokens = []
    }

    /// The signals that can move today's date or the week (D10).
    private func forwardTimeChanges() {
        let local: [Notification.Name] = [
            .NSSystemTimeZoneDidChange, .NSSystemClockDidChange, .NSCalendarDayChanged,
            NSLocale.currentLocaleDidChangeNotification,
        ]
        let sources = local.map { (NotificationCenter.default, $0) }
            + [(NSWorkspace.shared.notificationCenter, NSWorkspace.didWakeNotification)]
        let repository = repository
        tokens = sources.map { center, name in
            let token = center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                // Foundation caches the zone until told to look again.
                NSTimeZone.resetSystemTimeZone()
                repository.timeChanged()
                MainActor.assumeIsolated { self?.timeListeners.forEach { $0() } }
            }
            return (center, token)
        }
    }
}
