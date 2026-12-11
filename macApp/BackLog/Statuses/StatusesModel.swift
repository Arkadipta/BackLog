import BackLogCore
import Foundation
import Observation

/// Task statuses (D33, 2.10): the global list, which statuses each list
/// uses, and the writes Settings › Statuses makes. A task's own status is
/// set through `TasksModel.setStatus`, like every other task write.
@MainActor @Observable
final class StatusesModel {
    /// Live statuses in order, TODO and DONE included.
    private(set) var statuses: [TaskStatus] = []
    /// Each live list's statuses, in order: TODO and DONE plus the ones it uses.
    private(set) var sets: [String: [TaskStatus]] = [:]
    /// The status whose deletion is waiting for confirmation, with how many tasks fall back.
    var pendingDeletion: PendingDeletion?
    /// The last failure of a write from Settings, shown in its footer.
    var settingsError: String?

    struct PendingDeletion: Identifiable, Equatable {
        let status: TaskStatus
        let taskCount: Int

        var id: String { status.id }

        var message: String {
            switch taskCount {
            case 0: "No task has it. Lists that use it stop using it."
            case 1: "One task has it. It becomes TODO if it’s open, or DONE if it’s closed."
            default: "\(taskCount) tasks have it. Open ones become TODO and closed ones DONE."
            }
        }
    }

    private let repository: StatusRepository
    private let undo: UndoModel?
    private var observations: [Task<Void, Never>] = []

    /// Without `undo`, writes can't be undone.
    init(repository: StatusRepository, undo: UndoModel? = nil) {
        self.repository = repository
        self.undo = undo
    }

    func start() {
        guard observations.isEmpty else { return }
        observations = [
            observe(repository.statuses(), for: self) { $0.statuses = $1 },
            observe(repository.listStatusSets(), for: self) { $0.sets = $1 },
        ]
    }

    func stop() {
        observations.forEach { $0.cancel() }
        observations = []
    }

    // MARK: - Reading

    /// The statuses a list uses, in order; empty until it's been read.
    func set(ofList id: String) -> [TaskStatus] { sets[id] ?? [] }

    /// Whether the list shows status UI: it uses more than TODO and DONE (D33).
    func usesStatuses(_ listId: String) -> Bool { set(ofList: listId).count > 2 }

    /// The live statuses by category, in category order, each group in the
    /// global order. Categories without a status are left out.
    var groups: [(category: StatusCategory, statuses: [TaskStatus])] {
        StatusCategory.allCases.compactMap { category in
            let members = statuses.filter { $0.category == category }
            return members.isEmpty ? nil : (category, members)
        }
    }

    /// S and Shift+S (2.10): the status after (or before) `current` in the
    /// list's `set`, wrapping at either end. Nil when there's nothing to step to.
    static func step(from current: TaskStatus, in set: [TaskStatus], forward: Bool) -> TaskStatus? {
        guard set.count > 1 else { return nil }
        guard let index = set.firstIndex(where: { $0.id == current.id }) else {
            return forward ? set.first : set.last
        }
        let next = (index + (forward ? 1 : -1) + set.count) % set.count
        return set[next]
    }

    // MARK: - Settings › Statuses

    /// Makes a status at the end of its category. A blank name makes none.
    @discardableResult
    func create(name: String, category: StatusCategory) async -> Bool {
        let name = name.trimmed
        guard !name.isEmpty else { return false }
        return await write("New Status") { try await self.repository.create(name: name, category: category).undo }
    }

    /// A blank name, or the same one, changes nothing.
    func rename(_ status: TaskStatus, to name: String) async {
        let name = name.trimmed
        guard !name.isEmpty, name != status.name else { return }
        await write("Rename Status") { try await self.repository.rename(statusId: status.id, name: name) }
    }

    /// Moves a dragged status within its category's group, with `onMove`'s
    /// offsets into that group. The groups stay together, so a status moved
    /// first in its group goes just after the previous group's last.
    func move(in category: StatusCategory, from source: IndexSet, to destination: Int) async {
        let group = statuses.filter { $0.category == category }
        guard let move = ListMove(ids: group.map(\.id), from: source, to: destination) else { return }
        let before = statuses
        let afterId: String?
        if let after = move.afterId {
            afterId = after
        } else {
            // First in its group: after whatever comes before the group's first, the mover aside.
            let others = before.filter { $0.id != move.id }
            let firstOfGroup = others.firstIndex { $0.category == category }
            afterId = firstOfGroup.flatMap { $0 > 0 ? others[$0 - 1].id : nil }
        }
        // Show the new order at once; the Flow confirms it.
        var order = before.filter { $0.id != move.id }
        if let moved = before.first(where: { $0.id == move.id }) {
            let index = afterId.flatMap { id in order.firstIndex { $0.id == id }.map { $0 + 1 } } ?? 0
            order.insert(moved, at: index)
        }
        statuses = order
        let saved = await write("Reorder Statuses") {
            try await self.repository.reorder(statusId: move.id, afterStatusId: afterId)
        }
        // Nothing was written, so the Flow won't emit the old order again.
        if !saved { statuses = before }
    }

    /// Moves a status one place up or down within its group (the rows' menu).
    func move(_ status: TaskStatus, by offset: Int) async {
        let group = statuses.filter { $0.category == status.category }
        guard let index = group.firstIndex(where: { $0.id == status.id }) else { return }
        let target = index + offset
        guard group.indices.contains(target) else { return }
        await move(in: status.category, from: [index], to: offset > 0 ? target + 1 : target)
    }

    /// Counts the tasks that would fall back, then asks. TODO and DONE can't be deleted.
    func requestDeletion(_ status: TaskStatus) async {
        guard !status.isBuiltIn else { return }
        do {
            let count = try await repository.tasksUsing(statusId: status.id)
            pendingDeletion = PendingDeletion(status: status, taskCount: count.intValue)
        } catch {
            settingsError = error.localizedDescription
        }
    }

    /// Deletes it: its tasks fall back and every list stops using it, in one step.
    func delete(_ id: String) async {
        pendingDeletion = nil
        await write("Delete Status") { try await self.repository.delete(statusId: id) }
    }

    // MARK: - A list's statuses (the list editor)

    /// The statuses a list's editor starts with, besides TODO and DONE: the
    /// list's own, or for a new list the ones every new list gets.
    func chosenIds(forList id: String?) -> Set<String> {
        guard let id else {
            let live = Set(statuses.map(\.id))
            return Set(TaskStatus.companion.NEW_LIST_IDS.filter { live.contains($0) })
        }
        return Set(set(ofList: id).filter { !$0.isBuiltIn }.map(\.id))
    }

    /// How many of the list's tasks fall back if it stops using `removed`.
    func fallbackCount(listId: String, removing removed: Set<String>) async throws -> Int {
        var count = 0
        for id in removed {
            count += try await repository.tasksUsingInList(listId: listId, statusId: id).intValue
        }
        return count
    }

    /// Writes the change from `current` to `chosen` for the list, and returns
    /// its inverse, for the caller's undo step. Removals fall tasks back.
    func apply(listId: String, from current: Set<String>, to chosen: Set<String>) async throws -> UndoSet {
        var undo = UndoSet.companion.EMPTY
        // In the global order, so the writes are the same every time.
        let order = statuses.map(\.id)
        for id in order where chosen.contains(id) && !current.contains(id) {
            undo = try await repository.addToList(listId: listId, statusId: id).then(earlier: undo)
        }
        for id in order where current.contains(id) && !chosen.contains(id) {
            undo = try await repository.removeFromList(listId: listId, statusId: id).then(earlier: undo)
        }
        return undo
    }

    /// Every write from Settings goes through here, and its inverse (D15)
    /// goes to the main window's Undo under `name`.
    @discardableResult
    private func write(_ name: String, _ body: () async throws -> UndoSet) async -> Bool {
        do {
            let inverse = try await body()
            undo?.register(inverse, named: name)
            settingsError = nil
            return true
        } catch {
            settingsError = error.localizedDescription
            return false
        }
    }
}
