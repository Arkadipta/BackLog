import BackLogCore
import Foundation
import Observation
import SwiftUI

/// Which of the sidebar's views the menu bar's window shows, its open tasks,
/// and which of them are expanded (2.12). All of it is apart from the main
/// window, which can show another view with other tasks expanded.
@MainActor @Observable
final class MenuBarModel {
    /// Tasks under a heading, or a list's or a context's with none.
    struct Section: Identifiable {
        let title: String?
        let tasks: [TaskSummary]
        /// The calendar's ghosts among `tasks` (D26): faint, with no checkbox.
        var ghostIds: Set<String> = []

        var id: String { title ?? "" }

        init(group: DueGroup?, tasks: [TaskSummary]) {
            title = group?.title
            self.tasks = tasks
        }

        init(title: String?, tasks: [TaskSummary], ghostIds: Set<String>) {
            self.title = title
            self.tasks = tasks
            self.ghostIds = ghostIds
        }

        /// A day of the calendar: its open tasks and ghosts, all-day first.
        init(day: CalendarDay, today: Int64) {
            title = Self.title(of: day.date.toEpochDays(), today: today)
            let entries = day.entries.filter { !$0.task.isCompleted }
            tasks = entries.map(\.summary)
            ghostIds = Set(entries.filter(\.isGhost).map(\.task.id))
        }

        /// "Today", "Tomorrow", then "Wednesday 16 December".
        static func title(of day: Int64, today: Int64) -> String {
            switch day - today {
            case 0: "Today"
            case 1: "Tomorrow"
            default: CalendarDays.date(day).formatted(Date.FormatStyle(timeZone: .gmt).weekday(.wide).day().month(.wide))
            }
        }
    }

    /// How many days the calendar shows, from today.
    static let upcomingDays = 7

    /// The view stepped to. `shown` is what's on screen: this view's list or
    /// context may have gone since.
    private var selection: SidebarItem = .today
    /// The selected list's or context's open tasks; nil until they've been read.
    private var loaded: [TaskSummary]?
    /// The calendar's next days, from today; nil until they've been read.
    private var calendarDays: [CalendarDay]?
    /// The sub-tasks of every expanded task. Missing until they've been read.
    private(set) var checklists: [String: Checklist] = [:]
    /// One per expanded task.
    private var expansions: [String: Task<Void, Never>] = [:]
    @ObservationIgnored private var observation: Task<Void, Never>?

    private let tasks: TaskRepository
    private let contextTasks: ContextRepository
    private let dates: DateViewRepository
    private let lists: ListsModel
    private let contexts: ContextsModel
    private let dateViews: DateViewsModel
    /// The window's field, which adds to the view that's showing.
    private let quickAdd: QuickAddModel

    init(
        tasks: TaskRepository, contextTasks: ContextRepository, dates: DateViewRepository, lists: ListsModel,
        contexts: ContextsModel, dateViews: DateViewsModel, quickAdd: QuickAddModel
    ) {
        self.tasks = tasks
        self.contextTasks = contextTasks
        self.dates = dates
        self.lists = lists
        self.contexts = contexts
        self.dateViews = dateViews
        self.quickAdd = quickAdd
    }

    // MARK: - The view

    /// The sidebar's order.
    var views: [SidebarItem] {
        [.today, .planned, .calendar] + lists.lists.map { .list($0.id) } + contexts.summaries.map { .context($0.context.id) }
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

    /// Tasks closed from a row here wait in place (D42), as in the main window.
    @ObservationIgnored var closing: ClosingTasks?
    @ObservationIgnored private var previous: (view: SidebarItem, sections: [Section])?

    /// The view's tasks, with a task closed from its row here still where
    /// it was until its time is up (D42). Nil while a list or a context
    /// hasn't been read yet.
    var sections: [Section]? {
        guard let current = loadedSections else { return nil }
        let view = shown
        let ids = closing?.ids(on: .menuBar, screen: view) ?? []
        let before = previous?.view == view ? previous?.sections ?? [] : []
        // Each day's ghosts stay its own: a ghost's id is its series and date.
        var ghosts: [String: Set<String>] = [:]
        for section in before + current { ghosts[section.title ?? "", default: []].formUnion(section.ghostIds) }
        let placed = Lingering.sections(
            current.map { (key: $0.title ?? "", items: $0.tasks) },
            previous: before.map { (key: $0.title ?? "", items: $0.tasks) }, closing: ids
        ) { $0.task.id }
        let titled = Set(current.compactMap(\.title) + before.compactMap(\.title))
        let sections = placed.map {
            Section(title: titled.contains($0.key) ? $0.key : nil, tasks: $0.items, ghostIds: ghosts[$0.key] ?? [])
        }
        previous = (view, sections)
        return sections
    }

    private var loadedSections: [Section]? {
        switch shown {
        case .today: dateViews.today.map { Section(group: $0.group, tasks: $0.tasks) }
        case .planned: dateViews.planned.map { Section(group: $0.group, tasks: $0.tasks) }
        case .calendar:
            calendarSections
        case .list, .context: loaded.map { $0.isEmpty ? [] : [Section(group: nil, tasks: $0)] }
        }
    }

    /// The next days that have open tasks or ghosts; nil until they've been read.
    private var calendarSections: [Section]? {
        guard let calendarDays else { return nil }
        guard let today = calendarDays.first?.date.toEpochDays() else { return [] }
        return calendarDays
            .map { Section(day: $0, today: today) }
            .filter { !$0.tasks.isEmpty }
    }

    /// The window is opening: on Today, with everything collapsed.
    func willShow() {
        show(.today)
        for id in Set(expansions.keys).union(collapsing) { collapse(id, animated: false) }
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
        calendarDays = nil
        switch item {
        case .list(let id):
            quickAdd.defaults = .init(listId: id)
            observation = observe(tasks.listContents(listId: id), for: self) { _ = $0.sections; $0.loaded = $1?.open }
        case .context(let id):
            quickAdd.defaults = .init(contextId: id)
            observation = observe(contextTasks.contents(contextId: id), for: self) { _ = $0.sections; $0.loaded = $1?.tasks }
        case .calendar:
            quickAdd.defaults = .quickAdd
            observation = observe(dates.upcoming(days: Int32(Self.upcomingDays), showCompleted: false), for: self) {
                _ = $0.sections
                $0.calendarDays = $1
            }
        case .today, .planned:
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
