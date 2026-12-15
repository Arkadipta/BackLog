import BackLogCore
import Foundation
import Observation

/// Contexts (D31): the sidebar's Contexts section, the context view that's
/// showing, and every write that changes a context or a task's contexts.
@MainActor @Observable
final class ContextsModel {
    /// Live contexts by name, ignoring case, each with its counts.
    private(set) var summaries: [ContextSummary] = []
    /// The context view's tasks. Nil while it hasn't been read yet, or the
    /// context is gone.
    private(set) var contents: ContextContents?
    /// A rename onto another context's name, waiting for "Merge".
    var pendingMerge: PendingMerge?
    /// The context whose deletion is waiting for confirmation.
    var pendingDeletion: ContextSummary?
    /// The last failure of a write from the main window, shown as an alert there.
    var errorMessage: String?
    /// The last failure of a rename or deletion, which Settings shows.
    var settingsError: String?

    /// Renaming `context` to `name` would make it one with `existing` (D31).
    struct PendingMerge: Equatable, Identifiable {
        let context: ContextItem
        let name: String
        let existing: ContextItem

        var id: String { context.id }
    }

    @ObservationIgnored private var shownId: String?
    /// Where the selection goes when a merge takes its context away.
    @ObservationIgnored private var mergedInto: [String: String] = [:]
    private let repository: ContextRepository
    private let navigation: NavigationModel
    private let undo: UndoModel?
    private var observation: Task<Void, Never>?
    private var contentsObservation: Task<Void, Never>?

    init(repository: ContextRepository, navigation: NavigationModel, undo: UndoModel? = nil) {
        self.repository = repository
        self.navigation = navigation
        self.undo = undo
    }

    func start() {
        guard observation == nil else { return }
        observation = observe(repository.contexts(), for: self) { $0.receive($1) }
    }

    func stop() {
        observation?.cancel()
        observation = nil
        showContents(nil)
    }

    /// What quick-add and the inspector suggest after `@`, in sidebar order.
    var names: [String] { summaries.map(\.context.name) }

    func context(_ id: String) -> ContextItem? { summaries.first { $0.context.id == id }?.context }

    /// A context deleted or merged away, here or on another device, takes
    /// the selection with it: to the context it merged into, or to Today.
    private func receive(_ new: [ContextSummary]) {
        let ids = Set(new.map(\.context.id))
        let gone = Set(summaries.map(\.context.id)).subtracting(ids)
        summaries = new
        if case .context(let id) = navigation.selection, gone.contains(id) {
            if let survivor = mergedInto[id], ids.contains(survivor) {
                navigation.selection = .context(survivor)
            } else {
                navigation.selection = .today
            }
        }
        if let pending = pendingDeletion, gone.contains(pending.context.id) { pendingDeletion = nil }
        if let pending = pendingMerge, gone.contains(pending.context.id) || gone.contains(pending.existing.id) {
            pendingMerge = nil
        }
    }

    // MARK: - The context view

    /// Tasks closed from a row of the context's view wait there (D42).
    @ObservationIgnored var closing: ClosingTasks?
    @ObservationIgnored private var previousTasks: [TaskSummary] = []

    /// The context's open tasks as shown: one closed from its row stays
    /// where it was until its time is up (D42). Nil until read.
    var shownTasks: [TaskSummary]? {
        guard let contents else { return nil }
        let ids = closing?.ids(on: .main, screen: .context(contents.context.id)) ?? []
        let shown = Lingering.rows(open: contents.tasks, closed: [], previous: previousTasks, closing: ids) { $0.task.id }.open
        previousTasks = shown
        return shown
    }

    /// A context view went away. Only its own context stops: the next
    /// view, of another context, may have started before this one left.
    func stopShowing(_ id: String) {
        if shownId == id { showContents(nil) }
    }

    /// Shows this context's tasks instead of the last one's. Showing it again does nothing.
    func showContents(_ id: String?) {
        guard id != shownId else { return }
        contentsObservation?.cancel()
        contentsObservation = nil
        shownId = id
        contents = nil
        previousTasks = []
        guard let id else { return }
        contentsObservation = observe(repository.contents(contextId: id), for: self) { model, contents in
            guard contents == nil || contents?.context.id == model.shownId else { return }
            // What was shown, even if nothing drew it, so a closing row keeps its place (D42).
            _ = model.shownTasks
            model.contents = contents
        }
    }

    // MARK: - New Context (5.11)

    /// The New Context dialog is open.
    var isCreating = false

    func startCreating() { isCreating = true }

    /// Shows the context named `name` (a leading `@` dropped), ignoring case,
    /// making it first if there's none. Nothing happens for an empty name.
    func create(named name: String) async {
        var clean = name.trimmed
        if clean.hasPrefix("@") { clean = String(clean.dropFirst()).trimmed }
        guard !clean.isEmpty else { return }
        if let existing = summaries.first(where: { $0.context.name.caseInsensitiveCompare(clean) == .orderedSame }) {
            return navigation.go(to: .context(existing.context.id))
        }
        var id: String?
        await write("New Context") {
            let created = try await self.repository.create(name: clean)
            id = created.id
            return created.undo
        }
        if let id { navigation.go(to: .context(id)) }
    }

    // MARK: - A task's contexts

    /// Attaches the context named `name`, ignoring case, creating it if
    /// there's none (quick-add's `@name`).
    func attach(named name: String, to taskId: String) async {
        let name = name.trimmed
        guard !name.isEmpty else { return }
        await write("Add Context") { try await self.repository.attachNamed(taskId: taskId, name: name).undo }
    }

    func detach(_ contextId: String, from taskId: String) async {
        await write("Remove Context") { try await self.repository.detach(taskId: taskId, contextId: contextId) }
    }

    // MARK: - Renaming and deleting (Settings)

    /// Renames the context. Onto another context's name, it asks first
    /// (`pendingMerge`); `merge` says yes. Returns false when nothing changed.
    @discardableResult
    func rename(_ context: ContextItem, to name: String, merge: Bool = false) async -> Bool {
        let name = name.trimmed
        guard !name.isEmpty, name != context.name else { return false }
        var renamed = false
        await write(merge ? "Merge Contexts" : "Rename Context", fromSettings: true) {
            let result = try await self.repository.rename(contextId: context.id, name: name, merge: merge)
            switch onEnum(of: result) {
            case .renamed(let done):
                renamed = true
                if done.contextId != context.id { self.mergedInto[context.id] = done.contextId }
                // The other one goes when the lower id survives it.
                if let other = self.pendingMerge?.existing, other.id != done.contextId {
                    self.mergedInto[other.id] = done.contextId
                }
                return done.undo
            case .nameTaken(let taken):
                self.pendingMerge = PendingMerge(context: context, name: name, existing: taken.existing)
                return UndoSet.companion.EMPTY
            }
        }
        return renamed
    }

    /// "Merge" in the question `rename` asked.
    func confirmMerge(_ pending: PendingMerge) async {
        await rename(pending.context, to: pending.name, merge: true)
        pendingMerge = nil
    }

    func requestDeletion(_ summary: ContextSummary) { pendingDeletion = summary }

    /// Deletes the context and takes it off its tasks, which stay.
    func delete(_ id: String) async {
        await write("Delete Context", fromSettings: true) { try await self.repository.delete(contextId: id) }
    }

    /// Every write goes through here, and its inverse (D15) goes to Undo
    /// under `name`.
    private func write(_ name: String, fromSettings: Bool = false, _ body: () async throws -> UndoSet) async {
        if fromSettings { settingsError = nil }
        do {
            undo?.register(try await body(), named: name)
        } catch {
            if fromSettings { settingsError = error.localizedDescription } else { errorMessage = error.localizedDescription }
        }
    }
}

extension ContextSummary {
    /// What the Settings dialog says deleting it does.
    var deletionMessage: String {
        let count = Int(taskCount)
        switch count {
        case 0: return "No task has it."
        case 1: return "One task loses it. The task stays."
        default: return "\(count) tasks lose it. The tasks stay."
        }
    }
}
