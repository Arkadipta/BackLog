import BackLogCore
import Foundation

/// One row of a task list: a task, or under an expanded task its sub-tasks
/// and the field that adds one, or the field N opens after a task. The list is
/// flat, because `onMove` needs all the rows it moves among in one `ForEach`.
enum TaskRow: Identifiable, Equatable {
    case task(TaskSummary)
    case subtask(TaskItem, parentId: String)
    case addSubtask(parentId: String)
    /// The add field at the cursor (`TasksModel.AddTarget.cursor`).
    case addTask

    var id: String {
        switch self {
        case .task(let summary): summary.task.id
        case .subtask(let item, _): item.id
        case .addSubtask(let parentId): "add:" + parentId
        case .addTask: "add:cursor"
        }
    }

    /// The task or sub-task this row shows.
    var item: TaskItem? {
        switch self {
        case .task(let summary): summary.task
        case .subtask(let item, _): item
        case .addSubtask, .addTask: nil
        }
    }

    /// - Parameter cursor: the task after whose rows the cursor's add field
    ///   goes, if it's open.
    @MainActor
    static func rows(for tasks: [TaskSummary], in model: TasksModel, cursor: String? = nil) -> [TaskRow] {
        tasks.flatMap { summary -> [TaskRow] in
            let id = summary.task.id
            var rows: [TaskRow] = [.task(summary)]
            if model.isExpanded(id) {
                let items = model.checklists[id]?.items ?? []
                rows += items.map { .subtask($0, parentId: id) } + [.addSubtask(parentId: id)]
            }
            if id == cursor { rows.append(.addTask) }
            return rows
        }
    }
}

/// What dropping a dragged row means.
enum RowMove: Equatable {
    /// A task, among the tasks of its group. A drop inside another task's
    /// sub-tasks goes after that task.
    case task(ListMove)
    /// A sub-task, within its own checklist. It can't leave it.
    case subtask(ListMove, parentId: String)

    /// Nil when the drop changes nothing or isn't allowed.
    init?(rows: [TaskRow], from source: IndexSet, to destination: Int) {
        guard source.count == 1, let index = source.first, rows.indices.contains(index),
              (0...rows.count).contains(destination) else { return nil }
        switch rows[index] {
        case .task:
            guard let move = Self.move(in: rows, from: index, to: destination, among: { if case .task = $0 { true } else { false } })
            else { return nil }
            self = .task(move)
        case .subtask(_, let parentId):
            let siblings = rows.indices.filter { if case .subtask(_, parentId) = rows[$0] { true } else { false } }
            // From just under the parent's row to just under its last sub-task
            // (or under the add field, which comes next).
            guard let first = siblings.first, let last = siblings.last, (first...(last + 2)).contains(destination),
                  let move = Self.move(in: rows, from: index, to: destination, among: {
                      if case .subtask(_, parentId) = $0 { true } else { false }
                  })
            else { return nil }
            self = .subtask(move, parentId: parentId)
        case .addSubtask, .addTask:
            return nil
        }
    }

    /// The same move with only the rows of one kind counted.
    private static func move(
        in rows: [TaskRow], from index: Int, to destination: Int, among matches: (TaskRow) -> Bool
    ) -> ListMove? {
        func count(before end: Int) -> Int { rows[..<end].count(where: matches) }
        return ListMove(
            ids: rows.filter(matches).map(\.id), from: [count(before: index)], to: count(before: destination)
        )
    }
}
