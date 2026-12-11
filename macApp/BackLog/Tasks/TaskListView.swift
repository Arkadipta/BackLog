import BackLogCore
import SwiftUI

/// One list: open tasks, the add field, and the Completed group.
struct TaskListView: View {
    let models: ReadyModels
    let list: TaskList

    var body: some View {
        let model = models.taskList
        // The model still holds the last list's contents for an instant.
        let isCurrent = model.contents?.list.id == list.id
        let openRows = isCurrent ? model.openRows : []
        let completedRows = isCurrent ? model.completedRows : []
        TaskListContainer(models: models, rows: openRows + completedRows) {
            ForEach(openRows) { row in
                TaskRowView(models: models, row: row).taskListRow(row)
            }
            .onMove { source, destination in
                Task { await model.move(in: openRows, from: source, to: destination) }
            }
            AddTaskRow(prompt: "Add a task", defaults: .init(listId: list.id), models: models)
            if isCurrent, let completed = model.contents?.completed, !completed.isEmpty {
                CompletedHeader(count: completed.count, model: model)
                ForEach(completedRows) { row in
                    TaskRowView(models: models, row: row).taskListRow(row)
                }
                .onMove { source, destination in
                    Task { await model.move(in: completedRows, from: source, to: destination) }
                }
            }
        }
        .navigationTitle(list.name)
        .onChange(of: list.id, initial: true) { model.show(list.id) }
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
        let groups = sections.map { (group: $0.group, rows: TaskRow.rows(for: $0.tasks, in: models.tasks)) }
        TaskListContainer(models: models, rows: groups.flatMap(\.rows)) {
            ForEach(groups, id: \.group) { group, rows in
                Section(group.title) {
                    ForEach(rows) { row in
                        TaskRowView(models: models, row: row, showsList: true).taskListRow(row)
                    }
                }
            }
            AddTaskRow(prompt: "Add a task due today", defaults: .init(dueToday: true), models: models)
        }
        .overlay {
            if sections.isEmpty {
                ContentUnavailableView(
                    kind == .today ? "Nothing due today" : "Nothing planned",
                    systemImage: kind == .today ? "sun.max" : "calendar.badge.clock",
                    description: Text("Tasks with a due date appear here.")
                )
                .allowsHitTesting(false)
            }
        }
        .navigationTitle(kind.title)
        .navigationSubtitle(subtitle)
    }

    private var subtitle: String {
        guard kind == .today, let date = models.dateViews.currentDate else { return "" }
        return date.utc.formatted(Date.FormatStyle(timeZone: .gmt).weekday(.wide).day().month(.wide))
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
        let rows = TaskRow.rows(for: contents?.tasks ?? [], in: models.tasks)
        TaskListContainer(models: models, rows: rows) {
            ForEach(rows) { row in
                TaskRowView(models: models, row: row, showsList: true).taskListRow(row)
            }
            AddTaskRow(prompt: "Add a task with @\(context.name)", defaults: .init(contextId: context.id), models: models)
        }
        .overlay {
            if let contents, contents.tasks.isEmpty {
                ContentUnavailableView(
                    "No open tasks", systemImage: "at",
                    description: Text("Tasks with @\(context.name) appear here, from every list.")
                )
                .allowsHitTesting(false)
            }
        }
        .navigationTitle("@" + context.name)
        .navigationSubtitle("Context")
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
            .environment(\.defaultMinListRowHeight, 44)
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
            Button(item.isCompleted ? "Mark as Not Done" : "Complete") {
                Task { await models.tasks.setCompleted(item, !item.isCompleted) }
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
        TaskAddField(prompt: prompt, target: .task, defaults: defaults, models: models)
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
        Button { model.showsCompleted.toggle() } label: {
            HStack(spacing: 8) {
                Image(systemName: "chevron.right")
                    .font(.system(size: 10, weight: .semibold))
                    .rotationEffect(.degrees(model.showsCompleted ? 90 : 0))
                    .frame(width: 16)
                Text("Completed").font(.subheadline.weight(.semibold))
                Text(count, format: .number).font(.subheadline.monospacedDigit())
                Spacer(minLength: 0)
            }
            .foregroundStyle(.secondary)
            .padding(.horizontal, 4)
            .frame(height: 44)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Completed, \(count)")
        .accessibilityValue(model.showsCompleted ? "Expanded" : "Collapsed")
        .plainListRow()
    }
}

extension View {
    /// A row of the list itself, not of a task: it can't be selected or dragged.
    fileprivate func plainListRow() -> some View {
        selectionDisabled()
            .moveDisabled(true)
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets(top: 0, leading: 8, bottom: 0, trailing: 8))
    }

    fileprivate func taskListRow(_ row: TaskRow) -> some View {
        selectionDisabled(row.item == nil)
            .moveDisabled(row.item == nil)
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets(top: 0, leading: 8, bottom: 0, trailing: 8))
    }
}
