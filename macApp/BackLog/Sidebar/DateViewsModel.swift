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

    /// Derived, so a badge always matches its view.
    var todayCount: Int { today.reduce(0) { $0 + $1.tasks.count } }
    var plannedCount: Int { planned.reduce(0) { $0 + $1.tasks.count } }

    private let repository: DateViewRepository
    private var observations: [Task<Void, Never>] = []
    private var tokens: [(NotificationCenter, NSObjectProtocol)] = []

    init(repository: DateViewRepository) {
        self.repository = repository
    }

    func start() {
        guard observations.isEmpty else { return }
        observations = [
            observe(repository.currentDate, for: self) { $0.currentDate = $1 },
            observe(repository.firstDayOfWeek, for: self) { $0.firstDayOfWeek = $1 },
            observe(repository.today(), for: self) { $0.today = $1 },
            observe(repository.planned(), for: self) { $0.planned = $1 },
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
            let token = center.addObserver(forName: name, object: nil, queue: .main) { _ in
                // Foundation caches the zone until told to look again.
                NSTimeZone.resetSystemTimeZone()
                repository.timeChanged()
            }
            return (center, token)
        }
    }
}
