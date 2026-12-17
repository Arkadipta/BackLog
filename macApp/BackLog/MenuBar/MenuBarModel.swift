import BackLogCore
import Foundation
import Observation
import SwiftUI

/// Which view the menu bar's window shows (Today, Planned or a list, D52),
/// its open tasks, and which of them are expanded (2.12). All of it is apart
/// from the main window, which can show another view with other tasks
/// expanded.
@MainActor @Observable
final class MenuBarModel {
    /// Tasks under a heading, or a list's with none.
    struct Section: Identifiable {
        let title: String?
        let tasks: [TaskSummary]

        var id: String { title ?? "" }

        init(group: DueGroup?, tasks: [TaskSummary]) {
            title = group?.title
            self.tasks = tasks
        }

        init(title: String?, tasks: [TaskSummary]) {
            self.title = title
            self.tasks = tasks
        }
    }

    /// The view stepped to. `shown` is what's on screen: this view's list
    /// may have gone since.
    private var selection: SidebarItem = .today
    /// The selected list's open tasks; nil until they've been read.
    private var loaded: [TaskSummary]?
    /// The sub-tasks of every expanded task. Missing until they've been read.
    private(set) var checklists: [String: Checklist] = [:]
    /// One per expanded task.
    private var expansions: [String: Task<Void, Never>] = [:]
    @ObservationIgnored private var observation: Task<Void, Never>?

    private let tasks: TaskRepository
    private let lists: ListsModel
    private let dateViews: DateViewsModel
    /// The window's field, which adds to the view that's showing.
    private let quickAdd: QuickAddModel

    init(tasks: TaskRepository, lists: ListsModel, dateViews: DateViewsModel, quickAdd: QuickAddModel) {
        self.tasks = tasks
        self.lists = lists
        self.dateViews = dateViews
        self.quickAdd = quickAdd
    }

    // MARK: - The view

    /// Today, Planned, then the lists in the sidebar's order (D52): not the
    /// calendar or the contexts.
    var views: [SidebarItem] {
        [.today, .planned] + lists.lists.map { .list($0.id) }
    }

    /// The view on screen: Today if the selected list has gone.
    var shown: SidebarItem { views.contains(selection) ? selection : .today }

    /// The view's name, as the sidebar has it.
    var title: String {
        switch shown {
        case .today: "Today"
        case .planned: "Planned"
        case .list(let id): lists.list(id)?.name ?? ""
        // Never shown (`views`).
        case .calendar, .context: ""
        }
    }

    /// Tasks closed from a row here wait in place (D42), as in the main window.
    @ObservationIgnored var closing: ClosingTasks?
    @ObservationIgnored private var previous: (view: SidebarItem, sections: [Section])?

    /// The view's tasks, with a task closed from its row here still where
    /// it was until its time is up (D42). Nil while a list hasn't been read
    /// yet.
    var sections: [Section]? {
        guard let current = loadedSections else { return nil }
        let view = shown
        let ids = closing?.ids(on: .menuBar, screen: view) ?? []
        let before = previous?.view == view ? previous?.sections ?? [] : []
        let placed = Lingering.sections(
            current.map { (key: $0.title ?? "", items: $0.tasks) },
            previous: before.map { (key: $0.title ?? "", items: $0.tasks) }, closing: ids
        ) { $0.task.id }
        let titled = Set(current.compactMap(\.title) + before.compactMap(\.title))
        let sections = placed.map {
            Section(title: titled.contains($0.key) ? $0.key : nil, tasks: $0.items)
        }
        previous = (view, sections)
        return sections
    }

    private var loadedSections: [Section]? {
        switch shown {
        case .today: dateViews.today.map { Section(group: $0.group, tasks: $0.tasks) }
        case .planned: dateViews.planned.map { Section(group: $0.group, tasks: $0.tasks) }
        case .list: loaded.map { $0.isEmpty ? [] : [Section(group: nil, tasks: $0)] }
        // Never shown (`views`).
        case .calendar, .context: []
        }
    }

    /// The window is opening: on Today, with everything collapsed.
    func willShow() {
        show(.today)
        for id in Set(expansions.keys).union(collapsing) { collapse(id, animated: false) }
    }

    /// The next view, or the one before, wrapping at either end.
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
        // A list's view files into it; Today and Planned file as quick-add
        // does, and nothing presets a context (D52).
        if case .list(let id) = item {
            quickAdd.defaults = .init(listId: id)
            observation = observe(tasks.listContents(listId: id), for: self) { _ = $0.sections; $0.loaded = $1?.open }
        } else {
            quickAdd.defaults = .quickAdd
        }
    }

    // MARK: - Sub-tasks

    /// Tasks whose sub-tasks are folding away (5.17). Their rows stay, drawn
    /// folding, until the spring has settled; they no longer count towards
    /// the list's height, so the window shrinks as they finish.
    private(set) var collapsing: Set<String> = []
    /// Each collapse's turn, so one undone by expanding again doesn't take
    /// the rows away when its time is up.
    @ObservationIgnored private var collapseTurns: [String: Int] = [:]

    func isExpanded(_ id: String) -> Bool { expansions[id] != nil }

    /// The sub-tasks the list shows open: an expanded task's, once read.
    func openSubtasks(_ id: String) -> [TaskItem] {
        collapsing.contains(id) ? [] : checklists[id]?.items ?? []
    }

    func toggleExpanded(_ id: String) {
        if isExpanded(id) {
            collapse(id, animated: true)
        } else {
            withAnimation(Motion.rowChange) { expand(id) }
        }
    }

    private func expand(_ id: String) {
        collapsing.remove(id)
        collapseTurns[id, default: 0] += 1
        expansions[id] = observe(tasks.checklist(parentId: id), for: self) { model, checklist in
            if model.checklists[id] == nil {
                withAnimation(Motion.rowChange) { model.checklists[id] = checklist }
            } else {
                model.checklists[id] = checklist
            }
        }
    }

    /// Animated, the rows fold away and go once the spring has settled;
    /// otherwise, and with Reduce Motion, they go at once.
    private func collapse(_ id: String, animated: Bool) {
        collapseTurns[id, default: 0] += 1
        guard animated, checklists[id] != nil, let animation = Motion.rowChange else {
            withAnimation(animated ? Motion.rowChange : nil) {
                expansions.removeValue(forKey: id)?.cancel()
                collapsing.remove(id)
                checklists[id] = nil
            }
            return
        }
        let turn = collapseTurns[id]
        withAnimation(animation) {
            expansions.removeValue(forKey: id)?.cancel()
            _ = collapsing.insert(id)
        }
        Task { [weak self] in
            try? await Task.sleep(for: Motion.placementSettle)
            guard let self, collapseTurns[id] == turn else { return }
            collapsing.remove(id)
            checklists[id] = nil
        }
    }
}
