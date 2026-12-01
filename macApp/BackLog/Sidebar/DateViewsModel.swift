import AppKit
import BackLogCore
import Observation

/// Today and Planned. So far only the sidebar's counts; 2.2 adds the rows.
@MainActor @Observable
final class DateViewsModel {
    private(set) var todayCount = 0
    private(set) var plannedCount = 0

    private let repository: DateViewRepository
    private var observations: [Task<Void, Never>] = []
    private var tokens: [(NotificationCenter, NSObjectProtocol)] = []

    init(repository: DateViewRepository) {
        self.repository = repository
    }

    func start() {
        guard observations.isEmpty else { return }
        observations = [
            observe(repository.todayCount(), for: self) { $0.todayCount = $1.intValue },
            observe(repository.planned(), for: self) { $0.plannedCount = $1.reduce(0) { $0 + $1.tasks.count } },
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
