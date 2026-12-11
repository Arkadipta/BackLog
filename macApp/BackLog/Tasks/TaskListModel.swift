import BackLogCore
import Foundation
import Observation

/// The list in the middle column.
@MainActor @Observable
final class TaskListModel {
    /// Nil while the list hasn't been read yet, or was deleted.
    private(set) var contents: ListContents?
    /// Whether the Completed group is open, for every list.
    var showsCompleted = false

    @ObservationIgnored private var listId: String?
    /// A task to make visible once the list has been read: see `reveal`.
    @ObservationIgnored private var pendingReveal: Set<String> = []
    private let repository: TaskRepository
    private let tasks: TasksModel
    private var observation: Task<Void, Never>?

    init(repository: TaskRepository, tasks: TasksModel) {
        self.repository = repository
        self.tasks = tasks
    }

    /// Shows this list instead of the last one. Showing it again does nothing.
    func show(_ id: String) {
        guard id != listId else { return }
        stop()
        listId = id
        observation = observe(repository.listContents(listId: id), for: self) { $0.receive($1) }
    }

    /// Opens the Completed group if the task, or the parent of a sub-task,
    /// is in it. Waits for the list to be read if it hasn't been.
    func reveal(_ id: String, parentId: String?) {
        pendingReveal = Set([id, parentId].compactMap(\.self))
        applyReveal()
    }

    private func receive(_ contents: ListContents?) {
        self.contents = contents
        applyReveal()
    }

    private func applyReveal() {
        guard !pendingReveal.isEmpty, let contents else { return }
        let ids = pendingReveal
        if contents.completed.contains(where: { ids.contains($0.task.id) }) {
            showsCompleted = true
        } else if !contents.open.contains(where: { ids.contains($0.task.id) }) {
            // Not here yet, or in another list.
            return
        }
        pendingReveal = []
    }

    func stop() {
        observation?.cancel()
        observation = nil
        listId = nil
        contents = nil
        pendingReveal = []
    }

    var openRows: [TaskRow] {
        guard let contents else { return [] }
        let cursor = tasks.adding == .cursor ? tasks.cursorAnchor : nil
        let rows = TaskRow.rows(for: contents.open, in: tasks, cursor: cursor)
        // An anchor that's gone (undone, or deleted elsewhere) leaves the
        // field at the end, where the next task then goes.
        if cursor != nil, !rows.contains(.addTask) { return rows + [.addTask] }
        return rows
    }

    var completedRows: [TaskRow] {
        guard let contents, showsCompleted else { return [] }
        return TaskRow.rows(for: contents.completed, in: tasks)
    }

    /// Moves a dragged row of the open or the Completed group, with
    /// `onMove`'s offsets into that group's rows. The new order shows at once,
    /// and the Flow confirms it.
    func move(in rows: [TaskRow], from source: IndexSet, to destination: Int) async {
        switch RowMove(rows: rows, from: source, to: destination) {
        case .task(let move):
            let before = contents
            contents = before.map { $0.reordered(by: move.order) }
            let saved = await tasks.reorder(move.id, after: move.afterId)
            // Nothing was written, so the Flow won't emit the old order again.
            if !saved, contents?.list.id == before?.list.id { contents = before }
        case .subtask(let move, let parentId):
            await tasks.moveSubtask(move, of: parentId)
        case nil:
            break
        }
    }
}

extension ListContents {
    /// With one group, the one `order` names, in a new order.
    fileprivate func reordered(by order: [String]) -> ListContents {
        func sorted(_ group: [TaskSummary]) -> [TaskSummary] {
            Set(group.map(\.task.id)) == Set(order) ? group.ordered(by: order, id: \.task.id) : group
        }
        return ListContents(list: list, open: sorted(open), completed: sorted(completed), statuses: statuses)
    }
}
