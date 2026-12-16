import BackLogCore
import Foundation
import Observation

/// What the list editor edits.
struct ListDraft: Equatable {
    var name = ""
    var color: ListColor = .sky
    /// An SF Symbol name; nil is the default symbol.
    var icon: String?
    /// The statuses the list uses besides TODO and DONE (D33). Nil leaves
    /// them as they are, or for a new list the ones every new list gets.
    var statusIds: Set<String>?

    var trimmedName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }
    var isValid: Bool { !trimmedName.isEmpty }
}

extension ListDraft {
    init(_ list: TaskList) {
        self.init(name: list.name, color: list.color, icon: list.icon)
    }
}

/// The lists in the sidebar, and everything that changes them.
@MainActor @Observable
final class ListsModel {
    /// What the editor sheet is for.
    enum Editing: Identifiable, Equatable {
        case new
        case existing(id: String)

        var id: String {
            switch self {
            case .new: "new"
            case .existing(let id): id
            }
        }
    }

    /// Live lists in sidebar order, the Inbox included.
    private(set) var summaries: [ListSummary] = []
    var editing: Editing?
    /// The list whose deletion is waiting for confirmation.
    var pendingDeletion: ListSummary?
    /// A "Delete Completed Tasks" choice that would delete tasks now, waiting
    /// for confirmation (D49).
    var pendingClearing: ClearCompletedRequest?
    /// The last write's failure, shown as an alert.
    var errorMessage: String?

    /// Which statuses each list uses, for the editor. Without it, the
    /// editor has no Statuses section and drafts' `statusIds` are ignored.
    let statuses: StatusesModel?
    private let repository: ListRepository
    private let navigation: NavigationModel
    private let undo: UndoModel?
    /// Runs once a list's "Delete Completed Tasks" setting is saved, so the
    /// tasks the confirmation counted go at once.
    private let sweep: CompletedSweep?
    private var observation: Task<Void, Never>?

    /// Without `undo`, writes can't be undone.
    init(
        repository: ListRepository, navigation: NavigationModel, undo: UndoModel? = nil, statuses: StatusesModel? = nil,
        sweep: CompletedSweep? = nil
    ) {
        self.repository = repository
        self.navigation = navigation
        self.undo = undo
        self.statuses = statuses
        self.sweep = sweep
    }

    func start() {
        guard observation == nil else { return }
        observation = observe(repository.lists(), for: self) { $0.receive($1) }
    }

    func stop() {
        observation?.cancel()
        observation = nil
    }

    var lists: [TaskList] { summaries.map(\.list) }

    func list(_ id: String) -> TaskList? { summaries.first { $0.list.id == id }?.list }

    /// A list deleted here or on another device takes the selection with it.
    /// Only a list that was there before counts: a new one is selected before
    /// its row arrives.
    private func receive(_ new: [ListSummary]) {
        let gone = Set(summaries.map(\.list.id)).subtracting(new.map(\.list.id))
        summaries = new
        if case .list(let id) = navigation.selection, gone.contains(id) { navigation.selection = .today }
        if case .existing(let id) = editing, gone.contains(id) { editing = nil }
        if let pending = pendingDeletion, gone.contains(pending.list.id) { pendingDeletion = nil }
        if let pending = pendingClearing, gone.contains(pending.listId) { pendingClearing = nil }
    }

    // MARK: - Editor

    func startCreating() { editing = .new }

    func startEditing(_ list: TaskList) { editing = .existing(id: list.id) }

    /// A new list starts with the first colour no other list uses.
    var newDraft: ListDraft {
        let used = Set(lists.map(\.color))
        return ListDraft(
            color: ListColor.allCases.first { !used.contains($0) } ?? .sky,
            statusIds: statuses?.chosenIds(forList: nil)
        )
    }

    // MARK: - Writes

    /// Creates the list after the others, and shows it unless `selecting` is
    /// false (quick-add's "Create list"). Returns its id.
    @discardableResult
    func create(_ draft: ListDraft, selecting: Bool = true) async -> String? {
        var id: String?
        await write("New List") {
            let created = try await self.repository.create(name: draft.trimmedName, color: draft.color, icon: draft.icon)
            id = created.id
            var undo = created.undo
            if let chosen = draft.statusIds, let statuses = self.statuses {
                let given = Set(TaskStatus.companion.NEW_LIST_IDS)
                undo = try await statuses.apply(listId: created.id, from: given, to: chosen).then(earlier: undo)
            }
            if selecting { self.navigation.selection = .list(created.id) }
            return undo
        }
        return id
    }

    /// Writes only what differs from the stored list.
    func update(_ id: String, to draft: ListDraft) async {
        guard let list = list(id) else { return }
        await write("Edit List") {
            var undo = UndoSet.companion.EMPTY
            if draft.trimmedName != list.name {
                undo = try await self.repository.rename(listId: id, name: draft.trimmedName).then(earlier: undo)
            }
            if draft.color != list.color {
                undo = try await self.repository.setColor(listId: id, color: draft.color).then(earlier: undo)
            }
            if draft.icon != list.icon {
                undo = try await self.repository.setIcon(listId: id, icon: draft.icon).then(earlier: undo)
            }
            // Taking a status off falls its tasks back; the editor has asked.
            if let chosen = draft.statusIds, let statuses = self.statuses {
                let current = statuses.chosenIds(forList: id)
                undo = try await statuses.apply(listId: id, from: current, to: chosen).then(earlier: undo)
            }
            return undo
        }
    }

    /// Moves a dragged row, with `List.onMove`'s offsets. The new order shows
    /// at once, and the Flow confirms it.
    func move(from source: IndexSet, to destination: Int) async {
        guard let move = ListMove(ids: summaries.map(\.list.id), from: source, to: destination) else { return }
        let before = summaries
        summaries = move.order.compactMap { id in before.first { $0.list.id == id } }
        let saved = await write("Reorder Lists") {
            try await self.repository.reorder(listId: move.id, afterListId: move.afterId)
        }
        // Nothing was written, so the Flow won't emit the old order again.
        if !saved { summaries = before }
    }

    /// Asks first. The Inbox can't be deleted.
    func requestDeletion(_ summary: ListSummary) {
        guard !summary.list.isInbox else { return }
        pendingDeletion = summary
    }

    /// Deletes the list and its tasks.
    func delete(_ id: String) async {
        await write("Delete List") { try await self.repository.delete(listId: id) }
    }

    // MARK: - Deleting completed tasks (D49)

    /// The list menu's "Delete Completed Tasks" choice. One that would delete
    /// completed tasks now (turning it on, or shortening it) asks first, with
    /// their number; otherwise it's saved at once.
    func chooseClearCompleted(_ period: ClearCompleted?, for list: TaskList) async {
        guard period != list.clearCompleted else { return }
        if let period {
            let count: Int
            do {
                count = Int(try await repository.completedToClear(listId: list.id, period: period))
            } catch {
                errorMessage = error.localizedDescription
                return
            }
            if count > 0 {
                pendingClearing = ClearCompletedRequest(listId: list.id, listName: list.name, period: period, count: count)
                return
            }
        }
        await setClearCompleted(period, listId: list.id)
    }

    /// The confirmation's Delete: saves the setting, and the sweep deletes the tasks it counted.
    func confirmClearing(_ request: ClearCompletedRequest) async {
        pendingClearing = nil
        await setClearCompleted(request.period, listId: request.listId)
    }

    /// Undo puts the setting back, but not tasks the sweep has deleted.
    private func setClearCompleted(_ period: ClearCompleted?, listId: String) async {
        let saved = await write("Delete Completed Tasks Setting") {
            try await self.repository.setClearCompleted(listId: listId, period: period)
        }
        if saved, period != nil { await sweep?.sweep() }
    }

    /// Every write goes through here, and its inverse (D15) goes to Undo
    /// under `name`.
    @discardableResult
    private func write(_ name: String, _ body: () async throws -> UndoSet) async -> Bool {
        do {
            let inverse = try await body()
            undo?.register(inverse, named: name)
            return true
        } catch {
            errorMessage = error.localizedDescription
            return false
        }
    }
}

/// One dragged row's move, from `onMove` offsets to "place after".
struct ListMove: Equatable {
    let id: String
    /// Nil to move to the top.
    let afterId: String?
    let order: [String]

    /// Nil when the move changes nothing.
    init?(ids: [String], from source: IndexSet, to destination: Int) {
        guard source.count == 1, let index = source.first, ids.indices.contains(index),
              (0...ids.count).contains(destination) else { return nil }
        var order = ids
        let moved = order.remove(at: index)
        // `destination` is an offset into the array before the removal.
        let target = destination > index ? destination - 1 : destination
        guard target != index else { return nil }
        order.insert(moved, at: target)
        id = moved
        afterId = target == 0 ? nil : order[target - 1]
        self.order = order
    }
}

/// A list's "Delete Completed Tasks" choice that would delete `count`
/// completed top-level tasks now (D49).
struct ClearCompletedRequest: Identifiable, Equatable {
    let listId: String
    let listName: String
    let period: ClearCompleted
    let count: Int

    var id: String { listId }

    var title: String { "Delete completed tasks after \(period.span)?" }

    var message: String {
        let tasks = count == 1 ? "1 completed task" : "\(count) completed tasks"
        let were = count == 1 ? "was" : "were"
        return "\(tasks) in “\(listName)” \(were) completed more than \(period.span) ago, and will be deleted now. "
            + "From then on, completed tasks are deleted \(period.span) after they’re completed."
    }

    var confirmTitle: String { count == 1 ? "Delete 1 Task" : "Delete \(count) Tasks" }
}

extension ClearCompleted {
    /// The menu's choices, Never first.
    static let choices: [ClearCompleted?] = [nil, .day, .week, .month, .year]

    /// "a day", for sentences.
    var span: String {
        switch self {
        case .day: "a day"
        case .week: "a week"
        case .month: "a month"
        case .year: "a year"
        }
    }

    /// A choice in the list menu: "Never", "After a Day".
    static func menuTitle(_ period: ClearCompleted?) -> String {
        switch period {
        case nil: "Never"
        case .day: "After a Day"
        case .week: "After a Week"
        case .month: "After a Month"
        case .year: "After a Year"
        }
    }
}
