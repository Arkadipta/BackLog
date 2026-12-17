import AppKit
import BackLogCore
import SwiftUI

/// One list: open tasks, the add field, and the Completed group.
struct TaskListView: View {
    let models: ReadyModels
    let list: TaskList

    var body: some View {
        let model = models.taskList
        // The model still holds the last list's contents for an instant.
        let contents = model.contents?.list.id == list.id ? model.contents : nil
        // What the filter (5.13) shows of it.
        let shown = contents == nil ? nil : model.shown
        let openRows = shown == nil ? [] : model.openRows
        let completedRows = shown == nil ? [] : model.completedRows
        let filter = model.filter
        TaskListContainer(models: models, rows: openRows + completedRows) {
            TitleHeader(icon: .list(list), title: list.name, subtitle: subtitle(contents, shown, filter)) { beside in
                if let contents { TitleFilterBar(models: models, contents: contents, beside: beside) }
            }
            // One ForEach for both groups, so a task that closes keeps its
            // identity and glides into Completed as a move (5.3, D42).
            let items = ListItem.items(
                open: openRows, completed: completedRows, empty: emptyState(contents, shown, filter, openRows),
                completedCount: shown?.completed.count ?? 0
            )
            ForEach(items) { item in
                switch item {
                case .row(let row, _):
                    // Under a sort, tasks don't drag (D46).
                    TaskRowView(models: models, row: row).taskListRow(row, movable: model.canDrag(row))
                case .filteredEmpty(let completedMatch):
                    FilteredEmptyRow(completedMatch: completedMatch) { model.setFilter(TaskFilter.companion.NONE) }
                        .plainListRow()
                case .empty(let isEmpty):
                    ListEmptyRow(allClear: models.showsAllClear(.list(list.id)), color: list.color.color, isEmpty: isEmpty)
                        .plainListRow()
                case .add:
                    AddTaskRow(prompt: "Add a task", defaults: .init(listId: list.id), models: models)
                case .completedHeader(let count):
                    CompletedHeader(count: count, model: model)
                }
            }
            .onMove { source, destination in
                // Within its own group only: open or Completed.
                guard let (group, from, to) = ListItem.move(in: items, from: source, to: destination) else { return }
                let rows = group == .open ? openRows : completedRows
                Task { await model.move(in: rows, from: from, to: to) }
            }
        }
        .navigationTitle(list.name)
        .onChange(of: list.id, initial: true) { model.show(list.id) }
        .forgetsAllClear(.list(list.id), hasOpenTasks: !openRows.isEmpty, models: models)
    }

    /// What shows where the open rows would: the filter's or the list's empty state.
    private func emptyState(
        _ contents: ListContents?, _ shown: ListContents?, _ filter: TaskFilter, _ openRows: [TaskRow]
    ) -> ListItem? {
        guard let contents, let shown else { return nil }
        if filter.isOn, shown.open.isEmpty,
           !(filter.asksForClosed(statuses: contents.statuses) && !shown.completed.isEmpty) {
            return .filteredEmpty(completedMatch: !shown.completed.isEmpty)
        }
        if !filter.isOn, openRows.isEmpty, models.tasks.adding != .cursor {
            return .empty(isEmpty: contents.completed.isEmpty)
        }
        return nil
    }

    /// "5 open · 1 done": top-level tasks, cancelled ones counted as done.
    static func counts(_ contents: ListContents) -> String {
        "\(contents.open.count) open · \(contents.completed.count) done"
    }

    /// With a filter on, "1 of 5 open · 0 of 1 done", as on Android.
    static func counts(_ contents: ListContents, shown: ListContents) -> String {
        "\(shown.open.count) of \(contents.open.count) open · \(shown.completed.count) of \(contents.completed.count) done"
    }

    private func subtitle(_ contents: ListContents?, _ shown: ListContents?, _ filter: TaskFilter) -> String {
        guard let contents else { return "" }
        guard filter.isOn, let shown else { return Self.counts(contents) }
        return Self.counts(contents, shown: shown)
    }
}

/// A row of a list's `List` after its title: a task's row in either
/// group, or one of the rows between them.
enum ListItem: Identifiable {
    enum Group { case open, completed }

    case row(TaskRow, Group)
    case filteredEmpty(completedMatch: Bool)
    case empty(isEmpty: Bool)
    case add
    case completedHeader(count: Int)

    var id: String {
        switch self {
        case .row(let row, _): row.id
        case .filteredEmpty: "list:filtered-empty"
        case .empty: "list:empty"
        case .add: "list:add"
        case .completedHeader: "list:completed"
        }
    }

    static func items(open: [TaskRow], completed: [TaskRow], empty: ListItem?, completedCount: Int) -> [ListItem] {
        var items = open.map { ListItem.row($0, .open) }
        if let empty { items.append(empty) }
        items.append(.add)
        if completedCount > 0 {
            items.append(.completedHeader(count: completedCount))
            items += completed.map { .row($0, .completed) }
        }
        return items
    }

    /// `onMove`'s offsets into `items` as offsets into one group's rows, or
    /// nil if the drop isn't among the dragged row's own group.
    static func move(
        in items: [ListItem], from source: IndexSet, to destination: Int
    ) -> (group: Group, from: IndexSet, to: Int)? {
        guard source.count == 1, let index = source.first, items.indices.contains(index),
              case .row(_, let group) = items[index] else { return nil }
        let members = items.indices.filter { if case .row(_, group) = items[$0] { true } else { false } }
        guard let first = members.first, let last = members.last, (first...(last + 1)).contains(destination) else {
            return nil
        }
        return (group, [index - first], destination - first)
    }
}

/// Today or Planned: tasks grouped by due date (D10).
struct DateTasksView: View {
    enum Kind {
        case today, planned

        var title: String { self == .today ? "Today" : "Planned" }
    }

    let kind: Kind
    let models: ReadyModels

    var body: some View {
        let dateViews = models.dateViews
        let sections = kind == .today ? dateViews.today : dateViews.planned
        // With tasks closed from their rows still in place (D42).
        let shown = kind == .today ? dateViews.shownToday : dateViews.shownPlanned
        let groups = shown.map { (group: $0.key, rows: TaskRow.rows(for: $0.items, in: models.tasks)) }
        TaskListContainer(models: models, rows: groups.flatMap(\.rows)) {
            TitleHeader(icon: kind == .today ? .today : .planned, title: kind.title, subtitle: subtitle(sections))
            // Today's events, above Overdue and Today (D51). Planned has none.
            if kind == .today, !models.schedule.items.isEmpty {
                ScheduleStrip(items: models.schedule.items, events: models.events).plainListRow()
            }
            ForEach(groups, id: \.group) { group in
                Section {
                    ForEach(group.rows) { row in
                        TaskRowView(models: models, row: row, showsList: true).taskListRow(row)
                    }
                } header: {
                    SectionHeading(
                        title: group.group.title,
                        count: sections.first { $0.group == group.group }?.tasks.count ?? 0
                    )
                }
            }
            AddTaskRow(prompt: "Add a task due today", defaults: .init(dueToday: true), models: models)
        }
        .overlay {
            if shown.isEmpty {
                if models.showsAllClear(item) {
                    AllClearView(color: (kind == .today ? ViewIcon.today : .planned).color)
                } else {
                    ContentUnavailableView(
                        kind == .today ? "Nothing due today" : "Nothing planned",
                        systemImage: kind == .today ? "sun.max" : "calendar.badge.clock",
                        description: Text("Tasks with a due date appear here.")
                    )
                    .allowsHitTesting(false)
                }
            }
        }
        .navigationTitle(kind.title)
        .forgetsAllClear(item, hasOpenTasks: !shown.isEmpty, models: models)
    }

    private var item: SidebarItem { kind == .today ? .today : .planned }

    /// Today: the date and how many are open. Planned: "5 tasks across 3 lists".
    private func subtitle(_ sections: [DueSection]) -> String {
        let tasks = sections.flatMap(\.tasks)
        switch kind {
        case .today:
            let date = models.dateViews.currentDate.map {
                $0.utc.formatted(Date.FormatStyle(timeZone: .gmt).weekday(.wide).day().month(.wide))
            }
            return [date, "\(tasks.count) open"].compactMap(\.self).joined(separator: " · ")
        case .planned:
            let lists = Set(tasks.map(\.task.listId)).count
            return "\(tasks.count) \(tasks.count == 1 ? "task" : "tasks") across \(lists) \(lists == 1 ? "list" : "lists")"
        }
    }
}

/// A context's view (D31): its open top-level tasks across every list, in
/// the sidebar's list order, each row saying its list. The add field gives
/// the new task this context.
struct ContextTasksView: View {
    let models: ReadyModels
    let context: ContextItem

    var body: some View {
        let model = models.contexts
        let contents = model.contents?.context.id == context.id ? model.contents : nil
        // With tasks closed from their rows still in place (D42).
        let shown = contents == nil ? [] : model.shownTasks ?? []
        let rows = TaskRow.rows(for: shown, in: models.tasks)
        TaskListContainer(models: models, rows: rows) {
            TitleHeader(
                icon: .context, title: "@" + context.name,
                subtitle: contents.map { "\($0.tasks.count) open · across all lists" } ?? ""
            )
            ForEach(rows) { row in
                TaskRowView(models: models, row: row, showsList: true).taskListRow(row)
            }
            AddTaskRow(prompt: "Add a task with @\(context.name)", defaults: .init(contextId: context.id), models: models)
        }
        .overlay {
            if contents != nil, shown.isEmpty {
                if models.showsAllClear(.context(context.id)) {
                    AllClearView(color: .context)
                } else {
                    ContentUnavailableView(
                        "No open tasks", systemImage: "at",
                        description: Text("Tasks with @\(context.name) appear here, from every list.")
                    )
                    .allowsHitTesting(false)
                }
            }
        }
        .navigationTitle("@" + context.name)
        .forgetsAllClear(.context(context.id), hasOpenTasks: !shown.isEmpty, models: models)
        .onChange(of: context.id, initial: true) { model.showContents(context.id) }
        .onDisappear { model.stopShowing(context.id) }
    }
}

extension DueGroup {
    var title: String {
        switch self {
        case .overdue: "Overdue"
        case .today: "Today"
        case .tomorrow: "Tomorrow"
        case .thisWeek: "This Week"
        case .later: "Later"
        }
    }
}

/// What every task list shares: the selection, the row menu, renaming on
/// double-click or Return, and the main window's keys (spec, Main window keys).
private struct TaskListContainer<Content: View>: View {
    let models: ReadyModels
    let rows: [TaskRow]
    @ViewBuilder let content: Content
    @FocusState private var focused: Bool

    var body: some View {
        @Bindable var navigation = models.navigation
        let tasks = models.tasks
        ScrollViewReader { proxy in
            List(selection: $navigation.selectedTaskId) {
                content
            }
            .listStyle(.inset)
            .environment(\.defaultMinListRowHeight, 40)
            .focused($focused)
            .onKeyPress(phases: .down, action: handle)
            .contextMenu(forSelectionType: String.self) { ids in
                if let row = row(ids) { menu(for: row) }
            } primaryAction: { ids in
                if let item = row(ids)?.item { tasks.renamingId = item.id }
            }
            .onChange(of: rows.map(\.id), initial: true) { _, ids in
                // A task opened from search scrolls into view once its row exists.
                if let id = navigation.revealTaskId, ids.contains(id) {
                    navigation.revealTaskId = nil
                    proxy.scrollTo(id, anchor: .center)
                }
                selectNeighbourIfGone(ids)
            }
            // J and K, and Cmd+Up and Down, keep the selection in view.
            .onChange(of: navigation.selectedTaskId) { _, id in
                if let id { proxy.scrollTo(id) }
            }
        }
        .onChange(of: navigation.wantsListFocus, initial: true) { takeFocusIfWanted() }
        // Once a field or popover closes, the keys work on the list again.
        .onChange(of: tasks.adding) { _, adding in if adding == nil { navigation.wantsListFocus = true } }
        .onChange(of: tasks.renamingId) { _, id in if id == nil { navigation.wantsListFocus = true } }
    }

    private func takeFocusIfWanted() {
        guard models.navigation.wantsListFocus else { return }
        models.navigation.wantsListFocus = false
        focused = true
    }

    private func selectNeighbourIfGone(_ ids: [String]) {
        let navigation = models.navigation
        guard let pending = navigation.selectionAfterRemoval else { return }
        guard !ids.contains(pending.removed) else { return }
        navigation.selectionAfterRemoval = nil
        if navigation.selectedTaskId == pending.removed || navigation.selectedTaskId == nil, ids.contains(pending.next) {
            navigation.selectedTaskId = pending.next
        }
    }

    /// The keys without Cmd. Those with it are menu items, so they also work
    /// from the inspector and show in the menu bar.
    private func handle(_ press: KeyPress) -> KeyPress.Result {
        // Typing in a row's title or add field is typing.
        if NSApp.keyWindow?.firstResponder is NSText { return .ignored }
        let modifiers = press.modifiers.intersection([.command, .control, .option])
        // Shift+Tab arrives as a back-tab character.
        if press.key == .tab || press.characters == "\u{19}" {
            guard modifiers.isEmpty else { return .ignored }
            let back = press.modifiers.contains(.shift) || press.characters == "\u{19}"
            return run(back ? .outdent : .indent)
        }
        guard modifiers.isEmpty else { return .ignored }
        if press.key == .space { return run(.complete) }
        switch press.characters.lowercased() {
        case "n": return run(.newTask)
        case "j": models.moveSelection(by: 1); return .handled
        case "k": models.moveSelection(by: -1); return .handled
        case "d": return run(.field(.due))
        case "r": return run(.field(.reminder))
        case "e": return run(.field(.repeats))
        case "p": return run(.field(.priority))
        case "m": return run(.field(.list))
        case "c": return run(.field(.contexts))
        case "s": return run(.status(forward: !press.modifiers.contains(.shift)))
        default: return .ignored
        }
    }

    /// Handled even when it doesn't apply, so the letter doesn't jump the
    /// selection to a title starting with it.
    private func run(_ command: Command) -> KeyPress.Result {
        models.perform(command)
        return .handled
    }

    private func row(_ ids: Set<String>) -> TaskRow? {
        guard ids.count == 1, let id = ids.first else { return nil }
        return rows.first { $0.id == id }
    }

    @ViewBuilder
    private func menu(for row: TaskRow) -> some View {
        if let item = row.item {
            let closed = item.isCompleted || models.tasks.closing.closing(item.id) != nil
            Button(closed ? "Mark as Not Done" : "Complete") {
                // A task's row waits before it moves (D42); a sub-task stays in its checklist.
                let origin = if case .task = row { models.rowOrigin } else { TasksModel.RowOrigin?.none }
                Task { await models.tasks.setCompleted(item, !closed, row: origin) }
            }
            Button("Rename") { models.tasks.renamingId = item.id }
            if case .task = row {
                Button("Add Sub-task") { models.tasks.startAddingSubtask(to: item.id) }
            }
            Divider()
            Button("Delete", role: .destructive) { Task { await models.tasks.delete(item.id) } }
        }
    }
}

/// The inline add field at the end of a list, or of Today or Planned.
private struct AddTaskRow: View {
    let prompt: String
    let defaults: QuickAddModel.Defaults
    let models: ReadyModels

    var body: some View {
        TaskAddField(prompt: prompt, target: .task, defaults: defaults, models: models, showsHint: true)
            // Under the rows' checkboxes: their padding, triangle and space.
            .padding(.leading, 28)
            .rowHeight()
            .plainListRow()
    }
}

private struct CompletedHeader: View {
    let count: Int
    let model: TaskListModel

    var body: some View {
        Button {
            withAnimation(Motion.rowChange) { model.showsCompleted.toggle() }
        } label: {
            HStack(spacing: 6) {
                Image(systemName: "chevron.right")
                    .font(.system(size: 10, weight: .semibold))
                    .rotationEffect(.degrees(model.showsCompleted ? 90 : 0))
                    .frame(width: 16)
                Text("Completed").font(.system(size: 12, weight: .semibold))
                RollingCount(count).font(.system(size: 12))
                Spacer(minLength: 0)
            }
            .foregroundStyle(.secondary)
            .padding(.horizontal, 4)
            .padding(.top, 10)
            .frame(height: 40)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Completed, \(count)")
        .accessibilityValue(model.showsCompleted ? "Expanded" : "Collapsed")
        .plainListRow()
    }
}

extension View {
    /// The all clear stays until the view is left, which `NavigationModel`
    /// sees, or gets a task (D42).
    fileprivate func forgetsAllClear(_ item: SidebarItem, hasOpenTasks: Bool, models: ReadyModels) -> some View {
        onChange(of: hasOpenTasks) { _, has in
            if has, models.navigation.allClear == item { models.navigation.allClear = nil }
        }
    }

    /// A row of the list itself, not of a task: it can't be selected or dragged.
    fileprivate func plainListRow() -> some View {
        selectionDisabled()
            .moveDisabled(true)
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets(top: 0, leading: 8, bottom: 0, trailing: 8))
    }

    fileprivate func taskListRow(_ row: TaskRow, movable: Bool = true) -> some View {
        selectionDisabled(row.item == nil)
            .moveDisabled(row.item == nil || !movable)
            .listRowSeparator(.hidden)
            // The handoff's 2 pt between rows, so a selected row's edge stands clear.
            .listRowInsets(EdgeInsets(top: 1, leading: 8, bottom: 1, trailing: 8))
    }
}

/// The view's title in the content (5.11): its icon and name at 28 pt bold,
/// and a line of counts under it. It's the list's first row, so it scrolls
/// with the tasks, and it tells the list's table to leave selected rows to
/// `TaskRowView`, which draws the handoff's selection.
private struct TitleHeader<Accessory: View>: View {
    let icon: ViewIcon
    let title: String
    let subtitle: String
    /// A list's quick chips and filter capsules (5.13): right of the title
    /// (`true`) when they fit there at their full width, else under it.
    @ViewBuilder var accessory: (_ beside: Bool) -> Accessory

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .center, spacing: 16) {
                heading
                Spacer(minLength: 0)
                accessory(true).fixedSize().padding(.bottom, 6)
            }
            VStack(alignment: .leading, spacing: 10) {
                heading
                accessory(false).padding(.leading, 34)
            }
        }
        .padding(.leading, 6)
        .padding(.top, 4)
        .padding(.bottom, 10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(NoTableHighlight())
        .plainListRow()
    }

    private var heading: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 10) {
                Image(systemName: icon.symbol)
                    .font(.system(size: 21, weight: .medium))
                    .foregroundStyle(icon.color)
                    .frame(width: 24)
                    .accessibilityHidden(true)
                Text(title)
                    .font(.system(size: 28, weight: .bold))
                    .kerning(-0.3)
                    .lineLimit(2)
                    .accessibilityAddTraits(.isHeader)
            }
            RollingText(subtitle)
                .font(.system(size: 12).monospacedDigit())
                .foregroundStyle(.secondary)
                .padding(.leading, 34)
        }
    }
}

extension TitleHeader where Accessory == EmptyView {
    init(icon: ViewIcon, title: String, subtitle: String) {
        self.init(icon: icon, title: title, subtitle: subtitle) { _ in EmptyView() }
    }
}

/// Today's and Planned's date headings, with their counts.
private struct SectionHeading: View {
    let title: String
    let count: Int

    var body: some View {
        HStack(spacing: 8) {
            Text(title).fontWeight(.bold)
            RollingCount(count)
        }
        .font(.system(size: 12))
        .foregroundStyle(.secondary)
        .padding(.leading, 26)
        .padding(.top, 4)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }
}

/// Finds the `NSTableView` behind the SwiftUI `List` it's in and turns off
/// its selection highlight. Selection, keys and drags work as before; the
/// rows draw the selected style themselves. SwiftUI has no modifier for it
/// on the Mac (checked in Xcode 27.2's SDK).
///
/// It also sets up drag to reorder's lift and sliding neighbours (5.3,
/// `LiftedDrag`), on the same table.
private struct NoTableHighlight: NSViewRepresentable {
    @Environment(\.reducedMotion) private var reduced

    func makeNSView(context: NSViewRepresentableContext<Self>) -> NSView { Probe() }

    func updateNSView(_ view: NSView, context: NSViewRepresentableContext<Self>) {
        guard let probe = view as? Probe else { return }
        probe.reduced = reduced
        probe.apply()
    }

    final class Probe: NSView {
        var reduced = false

        override func viewDidMoveToWindow() {
            super.viewDidMoveToWindow()
            apply()
        }

        func apply() {
            var view = superview
            while let current = view, !(current is NSTableView) { view = current.superview }
            guard let table = view as? NSTableView else { return }
            if table.selectionHighlightStyle != .none { table.selectionHighlightStyle = .none }
            LiftedDrag.install(on: table, reduced: reduced)
        }
    }
}
