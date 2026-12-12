import BackLogCore
import Foundation
import Observation

/// Which of the sidebar's views the menu bar's window shows, its open tasks,
/// and which of them are expanded (2.12). All of it is apart from the main
/// window, which can show another view with other tasks expanded.
@MainActor @Observable
final class MenuBarModel {
    /// Tasks under a heading, or a list's or a context's with none.
    struct Section: Identifiable {
        let group: DueGroup?
        let tasks: [TaskSummary]

        var id: String { group?.title ?? "" }
    }

    /// The view stepped to. `shown` is what's on screen: this view's list or
    /// context may have gone since.
    private var selection: SidebarItem = .today
    /// The selected list's or context's open tasks; nil until they've been read.
    private var loaded: [TaskSummary]?
    /// The sub-tasks of every expanded task. Missing until they've been read.
    private(set) var checklists: [String: Checklist] = [:]
    /// One per expanded task.
    private var expansions: [String: Task<Void, Never>] = [:]
    @ObservationIgnored private var observation: Task<Void, Never>?

    private let tasks: TaskRepository
    private let contextTasks: ContextRepository
    private let lists: ListsModel
    private let contexts: ContextsModel
    private let dateViews: DateViewsModel
    /// The window's field, which adds to the view that's showing.
    private let quickAdd: QuickAddModel

    init(
        tasks: TaskRepository, contextTasks: ContextRepository, lists: ListsModel, contexts: ContextsModel,
        dateViews: DateViewsModel, quickAdd: QuickAddModel
    ) {
        self.tasks = tasks
        self.contextTasks = contextTasks
        self.lists = lists
        self.contexts = contexts
        self.dateViews = dateViews
        self.quickAdd = quickAdd
    }

    // MARK: - The view

    /// The sidebar's order. The calendar joins once 5.1 builds it.
    var views: [SidebarItem] {
        [.today, .planned] + lists.lists.map { .list($0.id) } + contexts.summaries.map { .context($0.context.id) }
    }

    /// The view on screen: Today if the selected list or context has gone.
    var shown: SidebarItem { views.contains(selection) ? selection : .today }

    /// The view's name, as the sidebar has it.
    var title: String {
        switch shown {
        case .today: "Today"
        case .planned: "Planned"
        case .calendar: "Calendar"
        case .list(let id): lists.list(id)?.name ?? ""
        case .context(let id): contexts.context(id)?.name ?? ""
        }
    }

    /// The view's tasks. Nil while a list or a context hasn't been read yet.
    var sections: [Section]? {
        switch shown {
        case .today: dateViews.today.map { Section(group: $0.group, tasks: $0.tasks) }
        case .planned: dateViews.planned.map { Section(group: $0.group, tasks: $0.tasks) }
        case .calendar: []
        case .list, .context: loaded.map { $0.isEmpty ? [] : [Section(group: nil, tasks: $0)] }
        }
    }

    /// The window is opening: on Today, with everything collapsed.
    func willShow() {
        show(.today)
        for id in expansions.keys { collapse(id) }
    }

    /// The next view in the sidebar's order, or the one before, wrapping at either end.
    func step(forward: Bool) {
        let views = views
        let index = views.firstIndex(of: shown) ?? 0
        show(views[(index + (forward ? 1 : views.count - 1)) % views.count])
    }

    private func show(_ item: SidebarItem) {
        guard item != selection else { return }
        selection = item
        observation?.cancel()
        observation = nil
        loaded = nil
        switch item {
        case .list(let id):
            quickAdd.defaults = .init(listId: id)
            observation = observe(tasks.listContents(listId: id), for: self) { $0.loaded = $1?.open }
        case .context(let id):
            quickAdd.defaults = .init(contextId: id)
            observation = observe(contextTasks.contents(contextId: id), for: self) { $0.loaded = $1?.tasks }
        case .today, .planned, .calendar:
            quickAdd.defaults = .quickAdd
        }
    }

    // MARK: - Sub-tasks

    func isExpanded(_ id: String) -> Bool { expansions[id] != nil }

    func toggleExpanded(_ id: String) {
        if isExpanded(id) { collapse(id) } else { expand(id) }
    }

    private func expand(_ id: String) {
        expansions[id] = observe(tasks.checklist(parentId: id), for: self) { $0.checklists[id] = $1 }
    }

    private func collapse(_ id: String) {
        expansions.removeValue(forKey: id)?.cancel()
        checklists[id] = nil
    }
}
