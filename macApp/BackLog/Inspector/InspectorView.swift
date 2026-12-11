import BackLogCore
import SwiftUI

/// The right-hand panel (spec, Mac app › Three surfaces): the selected task's
/// fields, sub-tasks and notes. While search is open it shows the selected
/// result instead.
struct InspectorView: View {
    let models: ReadyModels

    var body: some View {
        let inspector = models.inspector
        let shownId = models.search.isActive ? models.search.selectedId : models.navigation.selectedTaskId
        Group {
            if let detail = inspector.detail, detail.task.id == shownId {
                InspectorForm(models: models, detail: detail)
                    // Fresh field state for each task.
                    .id(detail.task.id)
            } else {
                ContentUnavailableView("No task selected", systemImage: "sidebar.right")
            }
        }
        .onChange(of: shownId, initial: true) { _, id in inspector.show(id) }
        // Hiding the inspector saves typed notes and stops reading.
        .onDisappear { inspector.show(nil) }
    }
}

private struct InspectorForm: View {
    let models: ReadyModels
    let detail: TaskDetail

    private var task: TaskItem { detail.task }

    var body: some View {
        Form {
            Section {
                TitleField(
                    task: task, color: detail.list?.color.color ?? .secondary, model: models.tasks,
                    cancelled: detail.status.category == .cancelled
                )
                if let parent = detail.parent {
                    LabeledContent("Sub-task of") {
                        Button(parent.title) { models.open(parent) }
                            .buttonStyle(.link)
                            .lineLimit(1)
                    }
                }
            }
            if !task.isSubtask {
                Section {
                    ListPicker(task: task, models: models)
                    // A list that uses only TODO and DONE shows no status UI (D33).
                    if detail.statuses.count > 2 {
                        StatusPicker(detail: detail, model: models.tasks)
                    }
                    PriorityPicker(task: task, model: models.tasks)
                }
                ContextsSection(detail: detail, models: models)
                FieldsSection(detail: detail, model: models.tasks)
                DueSection(task: task, models: models)
                ReminderSection(task: task, model: models.tasks)
                RepeatSection(task: task, models: models)
                SubtasksSection(detail: detail, models: models)
                Section("Notes") {
                    NotesEditor(model: models.inspector)
                }
            }
        }
        .formStyle(.grouped)
    }
}

// MARK: - Title

/// Return or leaving the field saves; Escape puts the title back.
private struct TitleField: View {
    let task: TaskItem
    let color: Color
    let model: TasksModel
    let cancelled: Bool
    @State private var title: String
    @FocusState private var focused: Bool

    init(task: TaskItem, color: Color, model: TasksModel, cancelled: Bool) {
        self.task = task
        self.color = color
        self.model = model
        self.cancelled = cancelled
        _title = State(initialValue: task.title)
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            Checkbox(item: task, color: color, model: model, cancelled: cancelled)
            TextField("Title", text: $title, axis: .vertical)
                .labelsHidden()
                .textFieldStyle(.plain)
                .font(.title3.weight(.semibold))
                .strikethrough(task.isCompleted)
                .focused($focused)
                .onSubmit(save)
                .onExitCommand {
                    title = task.title
                    focused = false
                }
                .onChange(of: focused) { _, isFocused in if !isFocused { save() } }
                .onChange(of: task.title) { _, newTitle in if !focused { title = newTitle } }
                .accessibilityLabel("Title")
        }
    }

    private func save() {
        let title = title
        if title.trimmed.isEmpty { self.title = task.title }
        Task { await model.rename(task, to: title) }
    }
}

// MARK: - List and priority

private struct ListPicker: View {
    let task: TaskItem
    let models: ReadyModels

    var body: some View {
        let selection = Binding(
            get: { task.listId },
            set: { id in Task { await models.tasks.move(task.id, toList: id) } }
        )
        Picker("List", selection: selection) {
            ForEach(models.lists.lists, id: \.id) { list in
                Label(list.name, systemImage: list.symbolName).tag(list.id)
            }
        }
    }
}

/// The list's statuses (D33). A closed one completes the task, an open one
/// reopens it. Sub-tasks have none: their `statuses` is empty.
private struct StatusPicker: View {
    let detail: TaskDetail
    let model: TasksModel

    var body: some View {
        let task = detail.task
        let statuses = detail.statuses
        let selection = Binding(
            get: { detail.status.id },
            set: { id in
                guard id != detail.status.id, let status = statuses.first(where: { $0.id == id }) else { return }
                Task { await model.setStatus(task, to: status) }
            }
        )
        Picker("Status", selection: selection) {
            ForEach(statuses, id: \.id) { status in
                StatusLabel(status: status).tag(status.id)
            }
        }
    }
}

private struct PriorityPicker: View {
    let task: TaskItem
    let model: TasksModel

    var body: some View {
        let selection = Binding(
            get: { task.priority },
            set: { priority in Task { await model.setPriority(task.id, priority) } }
        )
        Picker("Priority", selection: selection) {
            Text("None").tag(Priority.none)
            Text("Low").tag(Priority.low)
            Text("Medium").tag(Priority.medium)
            Text("High").tag(Priority.high)
        }
    }
}

// MARK: - Due date

private struct DueSection: View {
    let task: TaskItem
    let models: ReadyModels

    private var tasks: TasksModel { models.tasks }

    var body: some View {
        Section("Due") {
            Toggle("Due date", isOn: hasDate)
            if let date = task.dueDate {
                DatePicker("Date", selection: dateBinding(date), displayedComponents: .date)
                Toggle("Time", isOn: hasTime(date))
                if let time = task.dueTime {
                    DatePicker("At", selection: timeBinding(date, time), displayedComponents: .hourAndMinute)
                }
            }
        }
    }

    /// On means today.
    private var hasDate: Binding<Bool> {
        Binding(get: { task.dueDate != nil }, set: { on in
            let today = models.dateViews.currentDate
            Task { await tasks.setDue(task.id, date: on ? today : nil, time: nil) }
        })
    }

    private func dateBinding(_ date: Kotlinx_datetimeLocalDate) -> Binding<Date> {
        Binding(get: { PickerDates.date(date) }, set: { picked in
            let newDate = PickerDates.localDate(picked)
            guard newDate != date else { return }
            Task { await tasks.setDue(task.id, date: newDate, time: task.dueTime) }
        })
    }

    /// On means 09:00, quick-add's `morning`.
    private func hasTime(_ date: Kotlinx_datetimeLocalDate) -> Binding<Bool> {
        Binding(get: { task.dueTime != nil }, set: { on in
            let time = on ? Kotlinx_datetimeLocalTime(hour: 9, minute: 0, second: 0, nanosecond: 0) : nil
            Task { await tasks.setDue(task.id, date: date, time: time) }
        })
    }

    private func timeBinding(_ date: Kotlinx_datetimeLocalDate, _ time: Kotlinx_datetimeLocalTime) -> Binding<Date> {
        Binding(get: { PickerDates.date(time) }, set: { picked in
            let newTime = PickerDates.localTime(picked)
            guard newTime != time else { return }
            Task { await tasks.setDue(task.id, date: date, time: newTime) }
        })
    }
}

// MARK: - Sub-tasks

private struct SubtasksSection: View {
    let detail: TaskDetail
    let models: ReadyModels

    var body: some View {
        let id = detail.task.id
        Section {
            ForEach(detail.checklist.items, id: \.id) { item in
                SubtaskLine(item: item, color: detail.list?.color.color ?? .secondary, model: models.tasks)
            }
            AddField(prompt: "Add a sub-task", target: .inspectorSubtask(of: id), model: models.tasks) { title in
                await models.tasks.createSubtask(of: id, title: title)
            }
        } header: {
            HStack {
                Text("Sub-tasks")
                Spacer()
                if let progress = detail.checklist.progress {
                    Text("\(progress.done)/\(progress.total)").monospacedDigit()
                }
            }
        }
    }
}

/// A checkbox, a title that saves on Return or when left, and a delete button.
private struct SubtaskLine: View {
    let item: TaskItem
    let color: Color
    let model: TasksModel
    @State private var title: String
    @State private var hovering = false
    @FocusState private var focused: Bool

    init(item: TaskItem, color: Color, model: TasksModel) {
        self.item = item
        self.color = color
        self.model = model
        _title = State(initialValue: item.title)
    }

    var body: some View {
        HStack(spacing: 6) {
            Checkbox(item: item, color: color, model: model)
            TextField("Sub-task", text: $title)
                .labelsHidden()
                .textFieldStyle(.plain)
                .strikethrough(item.isCompleted)
                .foregroundStyle(item.isCompleted ? .secondary : .primary)
                .focused($focused)
                .onSubmit(save)
                .onExitCommand {
                    title = item.title
                    focused = false
                }
                .onChange(of: focused) { _, isFocused in if !isFocused { save() } }
                .onChange(of: item.title) { _, newTitle in if !focused { title = newTitle } }
            Button {
                Task { await model.delete(item.id) }
            } label: {
                Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
            .opacity(hovering || focused ? 1 : 0)
            .help("Delete Sub-task")
            .accessibilityLabel("Delete “\(item.title)”")
        }
        .onHover { hovering = $0 }
    }

    private func save() {
        if title.trimmed.isEmpty { title = item.title }
        let title = title
        Task { await model.rename(item, to: title) }
    }
}
