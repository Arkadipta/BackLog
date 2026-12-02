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
            AddTaskRow(prompt: "Add a task", models: models) { title in
                await models.tasks.create(title: title, listId: list.id)
            }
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
            AddTaskRow(prompt: "Add a task due today", models: models, add: addDueToday)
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

    private func addDueToday(_ title: String) async {
        guard let date = models.dateViews.currentDate,
              let list = models.settings.defaultList(in: models.lists.lists) else { return }
        await models.tasks.create(title: title, listId: list.id, dueDate: date)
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

/// What every task list shares: the selection, the row menu, and renaming on
/// double-click or Return.
private struct TaskListContainer<Content: View>: View {
    let models: ReadyModels
    let rows: [TaskRow]
    @ViewBuilder let content: Content

    var body: some View {
        @Bindable var navigation = models.navigation
        let tasks = models.tasks
        ScrollViewReader { proxy in
            List(selection: $navigation.selectedTaskId) {
                content
            }
            .listStyle(.inset)
            .environment(\.defaultMinListRowHeight, 44)
            .contextMenu(forSelectionType: String.self) { ids in
                if let row = row(ids) { menu(for: row) }
            } primaryAction: { ids in
                if let item = row(ids)?.item { tasks.renamingId = item.id }
            }
            // A task opened from search scrolls into view once its row exists.
            .onChange(of: rows.map(\.id), initial: true) { _, ids in
                guard let id = navigation.revealTaskId, ids.contains(id) else { return }
                navigation.revealTaskId = nil
                proxy.scrollTo(id, anchor: .center)
            }
        }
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

/// The inline add button at the end of a list.
private struct AddTaskRow: View {
    let prompt: String
    let models: ReadyModels
    let add: (String) async -> Void

    var body: some View {
        AddField(prompt: prompt, target: .task, model: models.tasks, add: add)
            // Under the rows' checkboxes: their padding, triangle and space.
            .padding(.leading, 28)
            .frame(height: 44)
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
