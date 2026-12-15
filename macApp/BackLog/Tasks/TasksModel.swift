import BackLogCore
import Foundation
import Observation
import SwiftUI

/// Everything that changes a task, and the state of task rows that isn't
/// stored: which are expanded, and which title is being edited. Lists, Today
/// and Planned share it.
@MainActor @Observable
final class TasksModel {
    /// A task was completed while it had open sub-tasks (spec, Integrity rules).
    struct SubtaskOffer: Equatable {
        let taskId: String
        /// Where the task was ticked, and so where the question shows.
        let surface: Surface
        let title: String
        let openCount: Int
        /// The completion's inverse. It goes to Undo once the offer is
        /// answered, joined with the sub-tasks' if they're completed too.
        let undo: UndoSet
        /// The undo step's name: "Complete", or "Set Status" when a status
        /// closed the task (2.10).
        var undoName = "Complete"
        /// Closed by a Cancelled status, so the question says "cancelled".
        var cancelled = false

        /// "done" or "cancelled", for the question.
        var closedWord: String { cancelled ? "cancelled" : "done" }
    }

    /// The last write's failure, shown as an alert.
    var errorMessage: String?
    /// Shown as a question; nil once it's answered or dismissed.
    var subtaskOffer: SubtaskOffer?
    /// The offer whose completion isn't on the undo stack yet.
    @ObservationIgnored private var unansweredOffer: SubtaskOffer?
    /// The task or sub-task whose title is a text field.
    var renamingId: String?
    /// Where the inline add field is open.
    var adding: AddTarget? {
        didSet { if adding != oldValue { addingChanged?() } }
    }
    /// Another add field opened, or none: `ReadyModels` clears the task add
    /// fields' text, which belongs to the field it was typed in.
    @ObservationIgnored var addingChanged: (() -> Void)?
    /// With `adding == .cursor`, the task the next new one goes after. Each
    /// new task becomes the next one's anchor, so they stay in typing order.
    private(set) var cursorAnchor: String?

    /// The main window, or the menu bar's window.
    enum Surface: Equatable {
        case main
        case menuBar
    }

    /// The offer that `surface` shows, if any.
    func subtaskOffer(on surface: Surface) -> SubtaskOffer? {
        subtaskOffer?.surface == surface ? subtaskOffer : nil
    }

    /// What the inline add field adds.
    enum AddTarget: Hashable {
        /// A task, at the end of whichever list or view is showing.
        case task
        /// A task, just after `cursorAnchor`: N with a task selected.
        case cursor
        /// A sub-task of this task.
        case subtask(of: String)
        /// A sub-task of this task, from the inspector's checklist.
        case inspectorSubtask(of: String)
    }

    /// Tasks closed from a row, whose rows wait before they move (D42).
    let closing = ClosingTasks()

    /// The sub-tasks of every expanded task. Missing until they've been read.
    private(set) var checklists: [String: Checklist] = [:]
    /// One per expanded task.
    private var expansions: [String: Task<Void, Never>] = [:]

    private let repository: TaskRepository
    /// For the context view's add field, which attaches its context.
    private let contexts: ContextRepository?
    private let undo: UndoModel?

    /// Without `undo`, writes can't be undone.
    init(repository: TaskRepository, contexts: ContextRepository? = nil, undo: UndoModel? = nil) {
        self.repository = repository
        self.contexts = contexts
        self.undo = undo
    }

    // MARK: - Row state

    func isExpanded(_ id: String) -> Bool { expansions[id] != nil }

    func expand(_ id: String) {
        guard expansions[id] == nil else { return }
        expansions[id] = observe(repository.checklist(parentId: id), for: self) { model, checklist in
            // The sub-tasks open on a spring once they're read (5.3); later changes are the list's own.
            if model.checklists[id] == nil {
                withAnimation(Motion.rowChange) { model.checklists[id] = checklist }
            } else {
                model.checklists[id] = checklist
            }
        }
    }

    func collapse(_ id: String) {
        expansions.removeValue(forKey: id)?.cancel()
        checklists[id] = nil
        if adding == .subtask(of: id) { adding = nil }
    }

    /// The disclosure triangle: sub-tasks open and close on a spring, or
    /// crossfade with Reduce Motion (spec, Animated moments).
    func toggleExpanded(_ id: String) {
        withAnimation(Motion.rowChange) {
            if isExpanded(id) { collapse(id) } else { expand(id) }
        }
    }

    /// Opens the task and puts the cursor in its "Add a sub-task" field.
    func startAddingSubtask(to id: String) {
        expand(id)
        adding = .subtask(of: id)
    }

    /// Opens an add field just after the task (N, spec: "new task at the cursor").
    func startAdding(after id: String) {
        cursorAnchor = id
        adding = .cursor
    }

    /// Another list or view is showing, so the old one's fields close.
    func endEditing() {
        renamingId = nil
        adding = nil
    }

    // MARK: - Writes

    /// Adds the task at the end of the list. A blank title adds nothing.
    /// Returns the new task's id. The add fields use `createFromQuickAdd`.
    @discardableResult
    func create(title: String, listId: String, dueDate: Kotlinx_datetimeLocalDate? = nil) async -> String? {
        let title = title.trimmed
        guard !title.isEmpty else { return nil }
        let draft = TaskDraft(
            title: title, priority: .none, dueDate: dueDate, dueTime: nil, reminder: nil, rrule: nil,
            repeatFrom: .due, notesMd: nil
        )
        var id: String?
        await write("New Task") {
            let created = try await self.repository.create(listId: listId, draft: draft)
            id = created.id
            return created.undo
        }
        return id
    }

    /// Creates the task a quick-add describes, with its sub-tasks, as one
    /// "New Task" step. Unlike the other writes, a failure is thrown rather
    /// than shown in the main window, because the field shows it.
    ///
    /// With `atCursor`, the task goes just after `cursorAnchor` and becomes
    /// the next anchor, as `createAtCursor` does (N's field, 2.8). With
    /// `contextId`, it also gets that context, in the same step (a context
    /// view's field, 2.9).
    func createFromQuickAdd(
        _ result: ParseResult, fallbackListId: String?, fallbackDueDate: Kotlinx_datetimeLocalDate? = nil,
        atCursor: Bool = false, contextId: String? = nil
    ) async throws -> String {
        let created = try await repository.createFromQuickAdd(
            result: result, fallbackListId: fallbackListId, fallbackDueDate: fallbackDueDate
        )
        var inverse = created.undo
        // The context may have gone since the view showed; then the task has only what was typed.
        if let contextId, let contexts, let attached = try? await contexts.attach(taskId: created.id, contextId: contextId) {
            inverse = attached.then(earlier: inverse)
        }
        if atCursor, let anchorId = cursorAnchor {
            // The anchor may have gone since N; then the task stays at the end.
            if let placed = try? await repository.reorder(taskId: created.id, afterTaskId: anchorId) {
                inverse = placed.then(earlier: inverse)
            }
        }
        if atCursor { cursorAnchor = created.id }
        undo?.register(inverse, named: "New Task")
        return created.id
    }

    func createSubtask(of id: String, title: String) async {
        let title = title.trimmed
        guard !title.isEmpty else { return }
        await write("New Sub-task") { try await self.repository.createSubtask(parentId: id, title: title).undo }
    }

    /// A blank title keeps the old one.
    func rename(_ task: TaskItem, to title: String) async {
        let title = title.trimmed
        guard !title.isEmpty, title != task.title else { return }
        await write("Rename") { try await self.repository.setTitle(taskId: task.id, title: title) }
    }

    /// - Parameter row: the view whose row closed it, if a row did: the row
    ///   then waits before it moves (D42). Nil for the inspector, a
    ///   notification or the calendar, whose task moves at once.
    func setCompleted(_ task: TaskItem, _ completed: Bool, on surface: Surface = .main, row: RowOrigin? = nil) async {
        if completed {
            if let row, !task.isCompleted { closing.close(task.id, as: .done, on: surface, screen: row.screen) }
            await complete(task, on: surface)
        } else {
            closing.release(task.id)
            await uncomplete(task)
        }
    }

    /// Where a row that closed a task is: the main window's view, or the
    /// menu bar's window.
    struct RowOrigin: Equatable {
        var screen: SidebarItem?
    }

    private func complete(_ task: TaskItem, on surface: Surface) async {
        await write("Complete") {
            let completion = try await self.repository.complete(taskId: task.id, includeSubtasks: false)
            return self.offerSubtasks(after: completion, of: task, on: surface)
        }
    }

    /// Sets the task's status (D33): the inspector's picker, and S and
    /// Shift+S. A closed status completes the task, as ticking it does, and
    /// asks about open sub-tasks the same way; an open one reopens it.
    func setStatus(_ task: TaskItem, to status: TaskStatus, on surface: Surface = .main, row: RowOrigin? = nil) async {
        if !status.category.isClosed {
            closing.release(task.id)
        } else if let row, !task.isCompleted {
            closing.close(task.id, as: status.category, on: surface, screen: row.screen)
        }
        await write("Set Status") {
            let completion = try await self.repository.setStatus(taskId: task.id, statusId: status.id)
            return self.offerSubtasks(
                after: completion, of: task, on: surface, undoName: "Set Status", cancelled: status.category == .cancelled
            )
        }
    }

    /// The completion's inverse, or, with open sub-tasks, an empty set and
    /// the question: Undo waits for the answer, so one step covers both writes.
    private func offerSubtasks(
        after completion: Completion, of task: TaskItem, on surface: Surface,
        undoName: String = "Complete", cancelled: Bool = false
    ) -> UndoSet {
        let open = completion.openSubtaskIds.count
        guard open > 0 else { return completion.undo }
        let offer = SubtaskOffer(
            taskId: task.id, surface: surface, title: task.title, openCount: open, undo: completion.undo,
            undoName: undoName, cancelled: cancelled
        )
        subtaskOffer = offer
        unansweredOffer = offer
        return .companion.EMPTY
    }

    private func uncomplete(_ task: TaskItem) async {
        await write("Mark as Not Done") { try await self.repository.uncomplete(taskId: task.id) }
    }

    /// Completes the offer's sub-tasks too. The task itself is already done.
    /// One undo step covers both writes.
    func accept(_ offer: SubtaskOffer) async {
        await completeSubtasks(of: offer, after: answer(offer))
    }

    /// The dialog's answer. It takes the offer at once, so a dismissal that
    /// SwiftUI reports around the button's action can't answer it again.
    func respond(to offer: SubtaskOffer, completingSubtasks: Bool) {
        guard completingSubtasks else { return decline(offer) }
        let completion = answer(offer)
        Task { await completeSubtasks(of: offer, after: completion) }
    }

    private func completeSubtasks(of offer: SubtaskOffer, after completion: UndoSet) async {
        let saved = await write(offer.undoName) {
            try await self.repository.complete(taskId: offer.taskId, includeSubtasks: true).undo.then(earlier: completion)
        }
        if !saved { undo?.register(completion, named: offer.undoName) }
    }

    /// Leaves the sub-tasks open: Undo then undoes the completion alone.
    /// An offer that's already answered is left alone.
    func decline(_ offer: SubtaskOffer) {
        undo?.register(answer(offer), named: offer.undoName)
    }

    /// The dialog went away, by Escape or a button. Declines once the
    /// button's action, if there was one, has run.
    func dismissOffer() {
        guard let offer = subtaskOffer else { return }
        subtaskOffer = nil
        DispatchQueue.main.async { self.decline(offer) }
    }

    /// Closes the offer, and returns its completion's inverse if it hasn't
    /// gone to Undo yet: the first answer gets it.
    private func answer(_ offer: SubtaskOffer) -> UndoSet {
        if subtaskOffer == offer { subtaskOffer = nil }
        guard unansweredOffer == offer else { return .companion.EMPTY }
        unansweredOffer = nil
        return offer.undo
    }

    /// Deletes the task and its sub-tasks.
    func delete(_ id: String) async {
        if await write("Delete", { try await self.repository.delete(taskId: id) }) { collapse(id) }
    }

    /// Tab: makes the task the last sub-task of the task above it. Returns
    /// why it can't be, if it can't; then nothing is written.
    func indent(_ id: String) async -> IndentRefusal? {
        var refusal: IndentRefusal?
        await write("Make Sub-task") {
            switch onEnum(of: try await self.repository.indent(taskId: id)) {
            case .indented(let indented):
                self.expand(indented.parentId)
                return indented.undo
            case .refused(let refused):
                refusal = refused.reason
                return .companion.EMPTY
            }
        }
        return refusal
    }

    /// Shift+Tab: makes the sub-task a top-level task, just below its parent.
    func outdent(_ id: String) async {
        await write("Make Top-level Task") { try await self.repository.outdent(taskId: id) }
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
        await write("Reorder") { try await self.repository.reorder(taskId: id, afterTaskId: afterId) }
    }

    // MARK: - Fields (the inspector)

    func setPriority(_ id: String, _ priority: Priority) async {
        await write("Set Priority") { try await self.repository.setPriority(taskId: id, priority: priority) }
    }

    /// Sets or clears the due date; a time needs a date. An offset reminder
    /// follows (D7).
    func setDue(
        _ id: String, date: Kotlinx_datetimeLocalDate?, time: Kotlinx_datetimeLocalTime?, undoName: String = "Set Due Date"
    ) async {
        await write(undoName) {
            try await self.repository.setDue(taskId: id, date: date, time: date == nil ? nil : time)
        }
    }

    /// Moves the task to another day (5.1): a drag in the calendar, or
    /// Option+Left and Right. It keeps its time unless given one.
    func reschedule(_ id: String, to date: Kotlinx_datetimeLocalDate, time: Kotlinx_datetimeLocalTime?) async {
        await write("Reschedule") { try await self.repository.reschedule(taskId: id, date: date, time: time) }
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
        await write("Set Reminder") { try await self.repository.setReminder(taskId: id, reminder: reminder?.spec) }
    }

    /// Sets or clears the repeat rule. A task with no due date also gets the
    /// rule's first date from `today`, as quick-add dates `every mon`, in the
    /// same undo step.
    func setRepeat(
        _ task: TaskItem, rule: RepeatRule?, from: RepeatFrom, today: Kotlinx_datetimeLocalDate?
    ) async {
        let id = task.id
        let firstDate = task.dueDate == nil ? today.flatMap { rule?.firstDateFrom(start: $0) } : nil
        await write("Set Repeat") {
            var dated: UndoSet?
            if let firstDate { dated = try await self.repository.setDue(taskId: id, date: firstDate, time: nil) }
            let repeated = try await self.repository.setRepeat(taskId: id, rrule: rule?.toRRule(), repeatFrom: from)
            return dated.map { repeated.then(earlier: $0) } ?? repeated
        }
    }

    /// Empty text clears the notes.
    func setNotes(_ id: String, _ notes: String) async {
        await write("Edit Notes") { try await self.repository.setNotes(taskId: id, notesMd: notes.isEmpty ? nil : notes) }
    }

    /// Sets a field (D32). An empty value removes it. A new key on a field
    /// that exists renames it, in one step.
    func setField(_ id: String, key: String, value: String, replacing oldKey: String? = nil) async {
        let key = key.trimmed
        guard !key.isEmpty else { return }
        await write(value.trimmed.isEmpty ? "Remove Field" : "Set Field") {
            var undo = UndoSet.companion.EMPTY
            // A live field keeps its key's casing, so a change of case removes it first too.
            if let oldKey, oldKey != key {
                undo = try await self.repository.removeField(taskId: id, key: oldKey)
            }
            return try await self.repository.setField(taskId: id, key: key, value: value).then(earlier: undo)
        }
    }

    func removeField(_ id: String, key: String) async {
        await write("Remove Field") { try await self.repository.removeField(taskId: id, key: key) }
    }

    /// Moves the task, with its sub-tasks, to the end of another list.
    func move(_ id: String, toList listId: String) async {
        await write("Move to List") { try await self.repository.move(taskId: id, listId: listId) }
    }

    /// Every task write goes through here, and its inverse (D15) goes to
    /// Undo under `name`, the menu's "Undo Complete".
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
