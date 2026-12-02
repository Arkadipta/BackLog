import BackLogCore
import Foundation
import Observation

/// Feeds every write's inverse change set (D15) to the main window's
/// `UndoManager`, under a name the Edit menu shows ("Undo Complete").
///
/// Applying a set is async, but `UndoManager` wants the redo registered while
/// the undo runs. So each step registers its opposite at once, holding the
/// task that applies it; that task's result is the set the opposite applies.
/// Steps run one at a time, in the order they were asked for.
@MainActor @Observable
final class UndoModel {
    /// The last undo or redo's failure, shown as an alert.
    var errorMessage: String?

    /// The main window's, once it's shown. Writes made with no manager (the
    /// window closed) can't be undone.
    @ObservationIgnored weak var manager: UndoManager?

    private let repository: UndoRepository
    /// The step applied last, which the next one waits for.
    @ObservationIgnored private var tail: Task<Void, Never>?

    init(repository: UndoRepository) {
        self.repository = repository
    }

    /// Makes `set` the next thing Undo undoes. An empty set registers nothing.
    func register(_ set: UndoSet, named name: String) {
        guard !set.isEmpty else { return }
        register(Task { set }, named: name)
    }

    /// Waits for every undo and redo asked for so far to be written.
    func settle() async {
        await tail?.value
    }

    /// `pending` yields the set this step applies; nil if the step before it failed.
    private func register(_ pending: Task<UndoSet?, Never>, named name: String) {
        guard let manager else { return }
        // Its own step, even when two writes finish in one pass of the run
        // loop. Inside an undo or redo the manager's group is already open.
        let grouping = manager.groupingLevel == 0
        if grouping { manager.beginUndoGrouping() }
        manager.registerUndo(withTarget: self) { model in
            MainActor.assumeIsolated {
                // Inside the handler, so this registers the opposite step.
                model.register(model.apply(pending), named: name)
            }
        }
        manager.setActionName(name)
        if grouping { manager.endUndoGrouping() }
    }

    private func apply(_ pending: Task<UndoSet?, Never>) -> Task<UndoSet?, Never> {
        let previous = tail
        let repository = repository
        let step = Task { @MainActor [weak self] () -> UndoSet? in
            await previous?.value
            guard let set = await pending.value else { return nil }
            do {
                return try await repository.undo(set: set)
            } catch {
                self?.errorMessage = error.localizedDescription
                return nil
            }
        }
        tail = Task { _ = await step.value }
        return step
    }
}
