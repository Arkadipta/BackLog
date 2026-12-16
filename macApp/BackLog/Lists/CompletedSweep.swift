import BackLogCore
import Foundation
import os

/// Deletes each list's old completed tasks, by its "Delete Completed Tasks"
/// setting (D49, 5.22). The sweep itself is shared
/// (`TaskRepository.sweepCompleted`); this says when it runs: when the
/// database opens, at midnight, after each sync (`SyncModel.onCycle`), and
/// when a list's setting changes. A sweep with nothing to do writes nothing.
@MainActor
final class CompletedSweep {
    private let repository: TaskRepository
    private let dates: DateViewRepository
    private var observation: Task<Void, Never>?
    private let log = Logger(subsystem: "com.backlog.app", category: "lists")

    init(repository: TaskRepository, dates: DateViewRepository) {
        self.repository = repository
        self.dates = dates
    }

    /// Sweeps now, and again at each midnight (D10's date ticker).
    func start() {
        guard observation == nil else { return }
        // The date emits when collected, then on each new day.
        observation = observe(dates.currentDate, for: self) { sweep, _ in
            Task { await sweep.sweep() }
        }
    }

    func stop() {
        observation?.cancel()
        observation = nil
    }

    /// The number of top-level tasks deleted. A failure is logged: there's
    /// nobody to tell, and the next sweep tries again.
    @discardableResult
    func sweep() async -> Int {
        do {
            let swept = Int(try await repository.sweepCompleted())
            if swept > 0 { log.info("Deleted \(swept) old completed tasks") }
            return swept
        } catch {
            log.error("Deleting old completed tasks failed: \(error.localizedDescription, privacy: .public)")
            return 0
        }
    }
}
