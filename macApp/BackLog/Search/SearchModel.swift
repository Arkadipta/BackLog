import BackLogCore
import Foundation
import Observation

/// Full-text search across every list (spec, Features › Tasks; D9). While
/// it's active, the middle column shows its results in place of the
/// sidebar's view.
@MainActor @Observable
final class SearchModel {
    private(set) var isActive = false
    /// Changing it searches again.
    var query = "" {
        didSet { if query != oldValue { run() } }
    }
    /// Best first, as the shared core ranks them (D9).
    private(set) var hits: [SearchHit] = []
    var selectedId: String?
    /// Bumped by Cmd+F, so the field takes focus even when search is already open.
    private(set) var focusRequest = 0

    private var observation: Task<Void, Never>?
    private let repository: TaskRepository

    init(repository: TaskRepository) {
        self.repository = repository
    }

    /// Cmd+F: opens search, or puts the cursor back in its field.
    func begin() {
        isActive = true
        focusRequest += 1
    }

    /// Escape, or opening a result. The query stays for next time.
    func end() {
        isActive = false
    }

    var selectedHit: SearchHit? {
        hits.first { $0.task.id == selectedId }
    }

    /// Up and Down in the field. Stops at either end.
    func moveSelection(by offset: Int) {
        guard !hits.isEmpty else { return }
        let index = hits.firstIndex { $0.task.id == selectedId }.map { $0 + offset } ?? (offset > 0 ? 0 : hits.count - 1)
        selectedId = hits[min(max(index, 0), hits.count - 1)].task.id
    }

    private func run() {
        observation?.cancel()
        observation = observe(repository.search(text: query), for: self) { $0.receive($1) }
    }

    private func receive(_ hits: [SearchHit]) {
        self.hits = hits
        // Keep the selection while it's still a result; otherwise the best one.
        if !hits.contains(where: { $0.task.id == selectedId }) {
            selectedId = hits.first?.task.id
        }
    }
}
