import BackLogCore
import Foundation
import Observation

/// Everything that changes a task, and the state of task rows that isn't
/// stored: which are expanded, and which title is being edited. Lists, Today
/// and Planned share it.
@MainActor @Observable
final class TasksModel {
    /// A task was completed while it had open sub-tasks (spec, Integrity rules).
    struct SubtaskOffer: Equatable {
        let taskId: String
        let title: String
        let openCount: Int
    }

    /// The last write's failure, shown as an alert.
    var errorMessage: String?
    /// Shown as a question; nil when it's answered.
    var subtaskOffer: SubtaskOffer?
    /// The task or sub-task whose title is a text field.
    var renamingId: String?
    /// Where the inline add field is open.
    var adding: AddTarget?

    /// What the inline add field adds.
    enum AddTarget: Hashable {
        /// A task, in whichever list or view is showing.
        case task
        /// A sub-task of this task.
        case subtask(of: String)
        /// A sub-task of this task, from the inspector's checklist.
        case inspectorSubtask(of: String)
    }

    /// The sub-tasks of every expanded task. Missing until they've been read.
    private(set) var checklists: [String: Checklist] = [:]
    /// One per expanded task.
    private var expansions: [String: Task<Void, Never>] = [:]

    private let repository: TaskRepository

    init(repository: TaskRepository) {
        self.repository = repository
    }

    // MARK: - Row state

    func isExpanded(_ id: String) -> Bool { expansions[id] != nil }

    func expand(_ id: String) {
        guard expansions[id] == nil else { return }
        expansions[id] = observe(repository.checklist(parentId: id), for: self) { $0.checklists[id] = $1 }
    }

    func collapse(_ id: String) {
        expansions.removeValue(forKey: id)?.cancel()
        checklists[id] = nil
        if adding == .subtask(of: id) { adding = nil }
    }

    func toggleExpanded(_ id: String) {
        if isExpanded(id) { collapse(id) } else { expand(id) }
    }

    /// Opens the task and puts the cursor in its "Add a sub-task" field.
    func startAddingSubtask(to id: String) {
        expand(id)
        adding = .subtask(of: id)
    }

    /// Another list or view is showing, so the old one's fields close.
    func endEditing() {
        renamingId = nil
        adding = nil
    }

    // MARK: - Writes

    /// Adds the task at the end of the list. A blank title adds nothing.
    func create(title: String, listId: String, dueDate: Kotlinx_datetimeLocalDate? = nil) async {
        let title = title.trimmed
        guard !title.isEmpty else { return }
        let draft = TaskDraft(
            title: title, priority: .none, dueDate: dueDate, dueTime: nil, reminder: nil, rrule: nil,
            repeatFrom: .due, notesMd: nil
        )
        await write { try await self.repository.create(listId: listId, draft: draft).undo }
    }

    func createSubtask(of id: String, title: String) async {
        let title = title.trimmed
        guard !title.isEmpty else { return }
        await write { try await self.repository.createSubtask(parentId: id, title: title).undo }
    }

    /// A blank title keeps the old one.
    func rename(_ task: TaskItem, to title: String) async {
        let title = title.trimmed
        guard !title.isEmpty, title != task.title else { return }
        await write { try await self.repository.setTitle(taskId: task.id, title: title) }
    }

    func setCompleted(_ task: TaskItem, _ completed: Bool) async {
        if completed { await complete(task) } else { await uncomplete(task) }
    }

    private func complete(_ task: TaskItem) async {
        await write {
            let completion = try await self.repository.complete(taskId: task.id, includeSubtasks: false)
            let open = completion.openSubtaskIds.count
            if open > 0 {
                self.subtaskOffer = SubtaskOffer(taskId: task.id, title: task.title, openCount: open)
            }
            return completion.undo
        }
    }

    private func uncomplete(_ task: TaskItem) async {
        await write { try await self.repository.uncomplete(taskId: task.id) }
    }

    /// Completes the offer's sub-tasks too. The task itself is already done.
    func accept(_ offer: SubtaskOffer) async {
        subtaskOffer = nil
        await write { try await self.repository.complete(taskId: offer.taskId, includeSubtasks: true).undo }
    }

    /// Deletes the task and its sub-tasks.
    func delete(_ id: String) async {
        if await write({ try await self.repository.delete(taskId: id) }) { collapse(id) }
    }

    /// Moves the sub-task to just after another, or to the top. The new order
    /// shows at once, and the Flow confirms it.
    func moveSubtask(_ move: ListMove, of parentId: String) async {
        let before = checklists[parentId]
        if let before { checklists[parentId] = Checklist(items: before.items.ordered(by: move.order, id: \.id)) }
        let saved = await reorder(move.id, after: move.afterId)
        // Nothing was written, so the Flow won't emit the old order again.
        if !saved, isExpanded(parentId) { checklists[parentId] = before }
    }

    /// `TaskListModel` shows a dragged task's new place; this writes it.
    func reorder(_ id: String, after afterId: String?) async -> Bool {
        await write { try await self.repository.reorder(taskId: id, afterTaskId: afterId) }
    }

    // MARK: - Fields (the inspector)

    func setPriority(_ id: String, _ priority: Priority) async {
        await write { try await self.repository.setPriority(taskId: id, priority: priority) }
    }

    /// Sets or clears the due date; a time needs a date. An offset reminder
    /// follows (D7).
    func setDue(_ id: String, date: Kotlinx_datetimeLocalDate?, time: Kotlinx_datetimeLocalTime?) async {
        await write { try await self.repository.setDue(taskId: id, date: date, time: date == nil ? nil : time) }
    }

    /// How a reminder is set (D7), as a Swift value: `ReminderSpec` is a
    /// Kotlin interface, which Swift can't send to an async write.
    enum ReminderChoice: Equatable, Sendable {
        /// A fixed instant, UTC epoch ms.
        case at(millis: Int64)
        /// Before the due time, or before 09:00 on an all-day task.
        case beforeDue(minutes: Int)

        fileprivate var spec: ReminderSpec {
            switch self {
            case .at(let millis): ReminderSpecAt(atMillis: millis)
            case .beforeDue(let minutes): ReminderSpecBeforeDue(minutes: Int32(minutes))
            }
        }
    }

    /// Sets or clears the reminder. The device's zone is stored with it (D6).
    func setReminder(_ id: String, _ reminder: ReminderChoice?) async {
        await write { try await self.repository.setReminder(taskId: id, reminder: reminder?.spec) }
    }

    /// Sets or clears the repeat rule. A task with no due date also gets the
    /// rule's first date from `today`, as quick-add dates `every mon`, in the
    /// same undo step.
    func setRepeat(
        _ task: TaskItem, rule: RepeatRule?, from: RepeatFrom, today: Kotlinx_datetimeLocalDate?
    ) async {
        let id = task.id
        let firstDate = task.dueDate == nil ? today.flatMap { rule?.firstDateFrom(start: $0) } : nil
        await write {
            var dated: UndoSet?
            if let firstDate { dated = try await self.repository.setDue(taskId: id, date: firstDate, time: nil) }
            let repeated = try await self.repository.setRepeat(taskId: id, rrule: rule?.toRRule(), repeatFrom: from)
            return dated.map { repeated.then(earlier: $0) } ?? repeated
        }
    }

    /// Empty text clears the notes.
    func setNotes(_ id: String, _ notes: String) async {
        await write { try await self.repository.setNotes(taskId: id, notesMd: notes.isEmpty ? nil : notes) }
    }

    /// Moves the task, with its sub-tasks, to the end of another list.
    func move(_ id: String, toList listId: String) async {
        await write { try await self.repository.move(taskId: id, listId: listId) }
    }

    /// Every task write goes through here, so 2.4 can hand its inverse (D15)
    /// to `UndoManager` in one place.
    @discardableResult
    private func write(_ body: () async throws -> UndoSet) async -> Bool {
        do {
            _ = try await body()
            return true
        } catch {
            errorMessage = error.localizedDescription
            return false
        }
    }
}

extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}

extension Array {
    /// The elements whose ids are in `order`, in that order.
    func ordered(by order: [String], id: (Element) -> String) -> [Element] {
        let byId = Dictionary(map { (id($0), $0) }) { first, _ in first }
        return order.compactMap { byId[$0] }
    }
}
