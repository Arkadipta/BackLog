import BackLogCore
import Foundation
import Observation

/// The list in the middle column, its filter (5.13) and its sort (5.20).
@MainActor @Observable
final class TaskListModel {
    /// The list as read. Nil while it hasn't been read yet, or was deleted.
    private(set) var contents: ListContents?
    /// Whether the Completed group is open, for every list.
    var showsCompleted = false

    @ObservationIgnored private var listId: String?
    /// The open rows last shown, to put a closing one back where it was (D42).
    @ObservationIgnored private var previousOpen: [TaskSummary] = []
    /// A task to make visible once the list has been read: see `reveal`.
    @ObservationIgnored private var pendingReveal: Set<String> = []
    private let repository: TaskRepository
    private let tasks: TasksModel
    private let settings: AppSettings
    private let dateViews: DateViewsModel
    private let contexts: ContextsModel
    private let navigation: NavigationModel
    private var observation: Task<Void, Never>?

    init(
        repository: TaskRepository, tasks: TasksModel, settings: AppSettings, dateViews: DateViewsModel,
        contexts: ContextsModel, navigation: NavigationModel
    ) {
        self.repository = repository
        self.tasks = tasks
        self.settings = settings
        self.dateViews = dateViews
        self.contexts = contexts
        self.navigation = navigation
    }

    // MARK: - The filter (5.13, D41, D43)

    /// The list's filter, kept per list on this Mac, without statuses the
    /// list no longer uses and contexts that are gone: so it never hides a
    /// task for a reason the popover can't show.
    var filter: TaskFilter {
        guard let contents else { return TaskFilter.companion.NONE }
        return settings.filter(forList: contents.list.id).within(
            statusIds: contents.statuses.map(\.id), contextIds: contexts.summaries.map(\.context.id)
        )
    }

    /// The list as its filter shows it, in its sort's order (D46): what the
    /// rows, the counts and the keys work on. Nil until both the list and
    /// today's date are read.
    var shown: ListContents? {
        guard let contents else { return nil }
        let filter = filter
        guard filter.isOn else { return contents.sorted(sort: sort) }
        guard let days = dateViews.filterDays else { return nil }
        return contents.filtered(filter: filter, days: days).sorted(sort: sort)
    }

    /// Keeps `filter` for the list; `TaskFilter.companion.NONE` takes it
    /// off. A closed status opens the Completed group, which is where its
    /// tasks are (D41).
    func setFilter(_ filter: TaskFilter) {
        guard let contents else { return }
        settings.setFilter(filter, forList: contents.list.id)
        if filter.asksForClosed(statuses: contents.statuses) { showsCompleted = true }
    }

    // MARK: - The sort (5.20, D46)

    /// The list's sort, kept per list on this Mac next to its filter.
    var sort: TaskSort {
        guard let contents else { return TaskSort.companion.MANUAL }
        return settings.sort(forList: contents.list.id)
    }

    /// Keeps `sort` for the list; `TaskSort.companion.MANUAL` takes it off.
    func setSort(_ sort: TaskSort) {
        guard let contents else { return }
        settings.setSort(sort, forList: contents.list.id)
    }

    /// Whether `row` can be dragged to a new place. Under a sort, tasks
    /// can't: their order isn't the list's own. Sub-tasks stay in manual
    /// order (D46), so they still can, within their checklist.
    func canDrag(_ row: TaskRow) -> Bool {
        switch row {
        case .task: sort.allowsDrag
        case .subtask: true
        default: false
        }
    }

    /// "Show N tasks" for `filter`: the rows the list would then show.
    func shownCount(for filter: TaskFilter) -> Int {
        guard let contents, let days = dateViews.filterDays else { return 0 }
        return Int(contents.shownCount(filter: filter, days: days))
    }

    /// The contexts the popover's Context group offers: never every one (D41).
    func contextChoices(for filter: TaskFilter, query: String) -> ContextChoices {
        TaskFilterKt.contextChoices(
            all: contexts.summaries.map(\.context), chosen: filter.contextIds, query: query,
            onList: contents?.contextIds ?? [], limit: 8
        )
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
        // What was shown, even if nothing drew it, so a closing row keeps its place (D42).
        _ = lingered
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
        // The inspector shows it either way; the row may be filtered out.
        if let shown, !(shown.open + shown.completed).contains(where: { ids.contains($0.task.id) }) {
            navigation.show(notice: "The filter hides this task. Clear it to see its row.")
        }
    }

    func stop() {
        observation?.cancel()
        observation = nil
        listId = nil
        contents = nil
        pendingReveal = []
        previousOpen = []
    }

    /// `shown`'s open and completed tasks, with each task closed from its
    /// row still where it was among the open ones until its time is up (D42).
    var lingered: (open: [TaskSummary], completed: [TaskSummary])? {
        guard let shown else { return nil }
        let closing = tasks.closing.ids(on: .main, screen: .list(shown.list.id))
        let rows = Lingering.rows(open: shown.open, closed: shown.completed, previous: previousOpen, closing: closing) {
            $0.task.id
        }
        previousOpen = rows.open
        return (rows.open, rows.closed)
    }

    var openRows: [TaskRow] {
        guard let open = lingered?.open else { return [] }
        let cursor = tasks.adding == .cursor ? tasks.cursorAnchor : nil
        let rows = TaskRow.rows(for: open, in: tasks, cursor: cursor)
        // An anchor that's gone (undone, or deleted elsewhere) leaves the
        // field at the end, where the next task then goes.
        if cursor != nil, !rows.contains(.addTask) { return rows + [.addTask] }
        return rows
    }

    var completedRows: [TaskRow] {
        guard showsCompleted, let completed = lingered?.completed else { return [] }
        return TaskRow.rows(for: completed, in: tasks)
    }

    /// Moves a dragged row of the open or the Completed group, with
    /// `onMove`'s offsets into that group's rows. The new order shows at once,
    /// and the Flow confirms it. With a filter on, the rows it hides keep
    /// their places: the task goes just after the row shown above it (D41).
    func move(in rows: [TaskRow], from source: IndexSet, to destination: Int) async {
        switch RowMove(rows: rows, from: source, to: destination) {
        case .task(let move):
            guard sort.allowsDrag, let before = contents else { return }
            guard let placed = before.taskMove(id: move.id, order: move.order) else {
                // Deleted while it was dragged: the write's refusal says so.
                if before.groupOf(id: move.id) == nil { _ = await tasks.reorder(move.id, after: move.afterId) }
                return
            }
            contents = placed.shown
            let saved = await tasks.reorder(move.id, after: placed.afterId)
            // Nothing was written, so the Flow won't emit the old order again.
            if !saved, contents?.list.id == before.list.id { contents = before }
        case .subtask(let move, let parentId):
            await tasks.moveSubtask(move, of: parentId)
        case nil:
            break
        }
    }
}
