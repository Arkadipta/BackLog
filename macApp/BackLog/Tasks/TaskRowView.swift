import BackLogCore
import SwiftUI

/// A task's or sub-task's row: 44 pt high, highlighted on hover (spec, Visual design).
struct TaskRowView: View {
    let models: ReadyModels
    let row: TaskRow
    /// Today and Planned say which list each task is in.
    var showsList = false
    @State private var hovering = false

    var body: some View {
        switch row {
        case .task(let summary): task(summary)
        case .subtask(let item, _): subtask(item)
        case .addSubtask(let parentId):
            AddField(prompt: "Add a sub-task", target: .subtask(of: parentId), model: models.tasks) { title in
                await models.tasks.createSubtask(of: parentId, title: title)
            }
            .padding(.leading, Self.subtaskIndent + RowBackground.inset)
            .rowHeight()
        case .addTask:
            // N's field, just below the selected task, lined up with the checkboxes.
            AddField(prompt: "Add a task", target: .cursor, model: models.tasks) { title in
                guard let listId = models.taskList.contents?.list.id else { return }
                await models.tasks.createAtCursor(title: title, listId: listId)
            }
            .padding(.leading, 28)
            .rowHeight()
        }
    }

    /// One step in from the parent's checkbox.
    private static let subtaskIndent: CGFloat = 44

    private func task(_ summary: TaskSummary) -> some View {
        let item = summary.task
        return HStack(spacing: 8) {
            disclosure(item, hasSubtasks: summary.progress != nil)
            Checkbox(item: item, color: color(of: item), model: models.tasks)
            VStack(alignment: .leading, spacing: 1) {
                TaskTitle(item: item, model: models.tasks)
                if showsList, let list = models.lists.list(item.listId) {
                    Label(list.name, systemImage: list.symbolName)
                        .labelStyle(.titleAndIcon)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 8)
            if let progress = summary.progress {
                Label("\(progress.done)/\(progress.total)", systemImage: "checklist")
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
                    .accessibilityLabel("\(progress.done) of \(progress.total) sub-tasks done")
            }
            DueChip(item: item, today: models.dateViews.currentDate)
            PriorityMark(priority: item.priority)
        }
        .modifier(RowBackground(hovering: $hovering))
        .popover(item: fieldEditor(for: item.id), arrowEdge: .bottom) { editor in
            FieldPopover(kind: editor.kind, task: item, models: models)
        }
    }

    /// The D/R/E/P/M popover, when it's open on this task.
    private func fieldEditor(for id: String) -> Binding<FieldEditor?> {
        let navigation = models.navigation
        return Binding(
            get: { navigation.fieldEditor?.taskId == id ? navigation.fieldEditor : nil },
            set: { editor in
                if editor == nil, navigation.fieldEditor?.taskId == id {
                    navigation.fieldEditor = nil
                    navigation.wantsListFocus = true
                } else if let editor {
                    navigation.fieldEditor = editor
                }
            }
        )
    }

    private func subtask(_ item: TaskItem) -> some View {
        HStack(spacing: 8) {
            Checkbox(item: item, color: color(of: item), model: models.tasks)
            TaskTitle(item: item, model: models.tasks)
            Spacer(minLength: 8)
        }
        .padding(.leading, Self.subtaskIndent)
        .modifier(RowBackground(hovering: $hovering))
    }

    /// A task without sub-tasks shows its triangle only on hover, to add the first one.
    private func disclosure(_ item: TaskItem, hasSubtasks: Bool) -> some View {
        let expanded = models.tasks.isExpanded(item.id)
        return Button { models.tasks.toggleExpanded(item.id) } label: {
            Image(systemName: "chevron.right")
                .font(.system(size: 10, weight: .semibold))
                .foregroundStyle(.secondary)
                .rotationEffect(.degrees(expanded ? 90 : 0))
                .frame(width: 16, height: 28)
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .opacity(hasSubtasks || expanded || hovering ? 1 : 0)
        .accessibilityLabel(expanded ? "Hide sub-tasks" : "Show sub-tasks")
    }

    private func color(of item: TaskItem) -> Color {
        models.lists.list(item.listId)?.color.color ?? .secondary
    }
}

private struct RowBackground: ViewModifier {
    static let inset: CGFloat = 4
    @Binding var hovering: Bool

    func body(content: Content) -> some View {
        content
            .frame(maxWidth: .infinity, alignment: .leading)
            .rowHeight()
            .padding(.horizontal, Self.inset)
            .background(.primary.opacity(hovering ? 0.06 : 0), in: .rect(cornerRadius: 6))
            .contentShape(.rect)
            .onHover { hovering = $0 }
    }
}

/// A circle in the list's colour, filled when done.
struct Checkbox: View {
    let item: TaskItem
    let color: Color
    let model: TasksModel
    var surface: TasksModel.Surface = .main
    /// Increased on a selected row, whose accent background would hide colours.
    @Environment(\.backgroundProminence) private var prominence

    var body: some View {
        Button {
            Task { await model.setCompleted(item, !item.isCompleted, on: surface) }
        } label: {
            Image(systemName: item.isCompleted ? "checkmark.circle.fill" : "circle")
                .font(.system(size: 17))
                .foregroundStyle(prominence == .increased ? .white : color)
                .frame(width: 24, height: 28)
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(item.isCompleted ? "Mark “\(item.title)” as not done" : "Complete “\(item.title)”")
    }
}

/// The title, or a field while it's being renamed.
private struct TaskTitle: View {
    let item: TaskItem
    let model: TasksModel

    var body: some View {
        if model.renamingId == item.id {
            RenameField(item: item, model: model)
        } else {
            Text(item.title)
                .lineLimit(1)
                .strikethrough(item.isCompleted)
                .foregroundStyle(item.isCompleted ? .secondary : .primary)
                .help(item.title)
        }
    }
}

/// Return or clicking elsewhere saves; Escape keeps the old title.
private struct RenameField: View {
    let item: TaskItem
    let model: TasksModel
    @State private var title: String
    @FocusState private var focused: Bool

    init(item: TaskItem, model: TasksModel) {
        self.item = item
        self.model = model
        _title = State(initialValue: item.title)
    }

    var body: some View {
        TextField("Title", text: $title, axis: .vertical)
            .textFieldStyle(.plain)
            .rowField()
            .focused($focused)
            .onAppear { focused = true }
            // Return in the list opens this field while the list is still
            // handling the key, and the list keeps the keyboard; ask again.
            .task {
                try? await Task.sleep(for: .milliseconds(50))
                if model.renamingId == item.id { focused = true }
            }
            .onSubmit { finish(saving: true) }
            .onExitCommand { finish(saving: false) }
            .onChange(of: focused) { _, isFocused in
                if !isFocused { finish(saving: true) }
            }
    }

    /// Saving ends the focus too, so only the first call counts.
    private func finish(saving: Bool) {
        guard model.renamingId == item.id else { return }
        model.renamingId = nil
        if saving {
            let title = title
            Task { await model.rename(item, to: title) }
        }
    }
}

struct DueChip: View {
    let item: TaskItem
    let today: Kotlinx_datetimeLocalDate?
    @Environment(\.backgroundProminence) private var prominence

    var body: some View {
        if let date = item.dueDate, let today {
            let label = DueLabel(date: date, time: item.dueTime, today: today)
            let tint = tint(label)
            Text(label.text)
                .font(.caption.monospacedDigit())
                .foregroundStyle(tint)
                .lineLimit(1)
                .fixedSize()
                .padding(.horizontal, 8)
                .padding(.vertical, 3)
                .background(tint.opacity(0.12), in: .capsule)
                .accessibilityLabel(label.isOverdue && !item.isCompleted ? "Overdue, \(label.text)" : "Due \(label.text)")
        }
    }

    private func tint(_ label: DueLabel) -> Color {
        if prominence == .increased { return .white }
        if item.isCompleted { return .secondary }
        return label.isOverdue ? .red : label.isToday ? .accentColor : .secondary
    }
}

/// `!`, `!!` or `!!!`, as quick-add writes them.
struct PriorityMark: View {
    let priority: Priority
    @Environment(\.backgroundProminence) private var prominence

    var body: some View {
        switch priority {
        case .none: EmptyView()
        case .low: mark("exclamationmark", .blue, "Low priority")
        case .medium: mark("exclamationmark.2", .orange, "Medium priority")
        case .high: mark("exclamationmark.3", .red, "High priority")
        }
    }

    private func mark(_ symbol: String, _ color: Color, _ label: String) -> some View {
        Image(systemName: symbol)
            .font(.system(size: 12, weight: .bold))
            .foregroundStyle(prominence == .increased ? .white : color)
            .help(label)
            .accessibilityLabel(label)
    }
}

/// A button that turns into a text field. Return adds and stays open for the
/// next one; Escape, or leaving it empty, closes it.
struct AddField: View {
    let prompt: String
    let target: TasksModel.AddTarget
    let model: TasksModel
    let add: (String) async -> Void
    @State private var title = ""
    @FocusState private var focused: Bool

    var body: some View {
        HStack(spacing: 8) {
            if model.adding == target {
                icon
                // The prompt is the placeholder, never a label: inside the
                // inspector's Form a titled field puts its title on the left
                // and the text on the right (dogfood.md item 6).
                TextField(prompt, text: $title, prompt: Text(prompt), axis: .vertical)
                    .labelsHidden()
                    .textFieldStyle(.plain)
                    .rowField()
                    .focused($focused)
                    .onAppear { focused = true }
                    .onSubmit(submit)
                    .onExitCommand(perform: close)
                    .onChange(of: focused) { _, isFocused in
                        // Keep text the user clicked away from; they haven't said to add it.
                        if !isFocused, title.trimmed.isEmpty { close() }
                    }
            } else {
                Button { model.adding = target } label: {
                    HStack(spacing: 8) {
                        icon
                        Text(prompt)
                        Spacer(minLength: 0)
                    }
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .foregroundStyle(.secondary)
            }
        }
    }

    private var icon: some View {
        Image(systemName: "plus")
            .font(.system(size: 13, weight: .medium))
            .foregroundStyle(.secondary)
            .frame(width: 24, height: 28)
    }

    private func submit() {
        guard !title.trimmed.isEmpty else { return close() }
        let title = title
        self.title = ""
        Task { await add(title) }
        // Return ends editing in a text field, and the next task starts right away.
        focused = true
    }

    private func close() {
        title = ""
        if model.adding == target { model.adding = nil }
    }
}

extension View {
    /// 44 pt (spec, Visual design), or taller while a field in the row wraps.
    func rowHeight() -> some View {
        padding(.vertical, 6).frame(minHeight: 44)
    }
}

private extension View {
    /// A row's text field: as wide as the row, wrapping long text onto more
    /// lines so the caret stays in view (dogfood.md item 5). It can't scroll
    /// sideways instead: inside a `List`, SwiftUI makes a field's cell
    /// truncate, which turns AppKit's horizontal scrolling off. Use it with
    /// `axis: .vertical`; past five lines the field scrolls.
    func rowField() -> some View {
        lineLimit(1...5).frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)
    }
}
