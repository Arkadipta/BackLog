import BackLogCore
import SwiftUI

/// The right-hand panel (spec, Mac app › Three surfaces), as the handoff
/// draws it (5.12): the status and list pop-up buttons, the title, the 2×2
/// property tiles, contexts and fields, sub-tasks, notes and Mark Done.
/// While search is open it shows the selected result instead.
struct InspectorView: View {
    /// The handoff's width.
    nonisolated static let width: CGFloat = 340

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

    static let padding: CGFloat = 16
    static let spacing: CGFloat = 14

    var body: some View {
        VStack(spacing: 0) {
            InspectorHeader(models: models, detail: detail)
                .padding(.horizontal, Self.padding)
                .padding(.top, 8)
                .padding(.bottom, 6)
            GeometryReader { proxy in
                ScrollView {
                    // Notes take what's left of the panel's height, as the
                    // mockup has them, and the panel scrolls past that.
                    FillingStack(spacing: Self.spacing, minHeight: proxy.size.height - 2 * 8) {
                        VStack(alignment: .leading, spacing: 4) {
                            TitleField(
                                task: task, color: detail.list?.color.color ?? .secondary, model: models.tasks,
                                category: detail.status.category
                            )
                            if let parent = detail.parent {
                                ParentLink(parent: parent, models: models)
                            }
                        }
                        if !task.isSubtask {
                            PropertyTiles(task: task, models: models)
                            TagRows(detail: detail, models: models)
                            SubtasksBox(detail: detail, models: models)
                            NotesBox(model: models.inspector)
                                .layoutValue(key: FillsHeight.self, value: true)
                        }
                    }
                    .padding(.horizontal, Self.padding)
                    .padding(.vertical, 8)
                }
                .scrollEdgeEffectStyle(.soft, for: .vertical)
            }
            MarkDoneButton(task: task, models: models)
                .padding(.horizontal, Self.padding)
                .padding(.top, 8)
                .padding(.bottom, Self.padding)
        }
    }
}

// MARK: - Header

/// The status and list pop-up buttons, and the "…" menu.
private struct InspectorHeader: View {
    let models: ReadyModels
    let detail: TaskDetail

    var body: some View {
        HStack(spacing: 8) {
            // A list that uses only TODO and DONE shows no status UI (D33),
            // and a sub-task's `statuses` is empty: it has only the checkbox.
            if detail.statuses.count > 2 {
                StatusMenu(detail: detail, models: models)
            }
            ListMenu(task: detail.task, list: detail.list, models: models)
            Spacer(minLength: 0)
            MoreMenu(task: detail.task, models: models)
        }
        .frame(height: 34)
    }
}

/// The list's statuses, grouped by category, the current one ticked (D33).
/// A closed one completes the task and an open one reopens it, as S does.
struct StatusMenu: View {
    let detail: TaskDetail
    let models: ReadyModels
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let current = detail.status
        let tint = current.category == .open ? Color.primary : current.category.tint.chipText(scheme)
        Menu {
            ForEach(Self.groups(detail.statuses), id: \.category) { group in
                Section(group.category.title) {
                    ForEach(group.statuses, id: \.id) { status in
                        Toggle(isOn: Binding(get: { status.id == current.id }, set: { _ in set(status) })) {
                            Label(status.name, systemImage: status.category.symbol)
                        }
                    }
                }
            }
        } label: {
            HStack(spacing: 6) {
                StatusGlyph(category: current.category, size: 14)
                Text(current.name)
                    .fontWeight(.semibold)
                    .foregroundStyle(tint)
                    .lineLimit(1)
            }
        }
        .menuIndicator(.visible)
        .buttonStyle(.glass)
        .fixedSize()
        .help("Status (S and ⇧S step through them)")
        .accessibilityLabel("Status")
        .accessibilityValue(current.name)
    }

    private func set(_ status: TaskStatus) {
        guard status.id != detail.status.id else { return }
        let task = detail.task
        let models = models
        Task { await models.tasks.setStatus(task, to: status) }
    }

    struct CategoryGroup {
        let category: StatusCategory
        let statuses: [TaskStatus]
    }

    /// Runs of one category, in the list's order, which D33 keeps grouped.
    static func groups(_ statuses: [TaskStatus]) -> [CategoryGroup] {
        var groups: [CategoryGroup] = []
        for status in statuses {
            if let last = groups.last, last.category == status.category {
                groups[groups.count - 1] = CategoryGroup(category: last.category, statuses: last.statuses + [status])
            } else {
                groups.append(CategoryGroup(category: status.category, statuses: [status]))
            }
        }
        return groups
    }
}

/// The task's list, and every list to move it to. A sub-task moves with its
/// parent, so its button only says where it is.
private struct ListMenu: View {
    let task: TaskItem
    let list: TaskList?
    let models: ReadyModels

    var body: some View {
        Menu {
            ListChoices(task: task, models: models)
        } label: {
            HStack(spacing: 5) {
                if let list { ListIcon(list: list, size: 12) }
                Text(list?.name ?? "List").lineLimit(1)
            }
        }
        .menuIndicator(task.isSubtask ? .hidden : .visible)
        .buttonStyle(.glass)
        .fixedSize()
        .disabled(task.isSubtask)
        .help(task.isSubtask ? "A sub-task moves with its parent." : "Move to another list (M)")
        .accessibilityLabel("List")
        .accessibilityValue(list?.name ?? "")
    }
}

/// Every list, the task's ticked; choosing another moves the task there.
private struct ListChoices: View {
    let task: TaskItem
    let models: ReadyModels

    var body: some View {
        ForEach(models.lists.lists, id: \.id) { list in
            Toggle(isOn: Binding(get: { list.id == task.listId }, set: { _ in move(to: list) })) {
                Label(list.name, systemImage: list.symbolName)
            }
        }
    }

    private func move(to list: TaskList) {
        guard list.id != task.listId else { return }
        let task = task
        let models = models
        Task { await models.apply(.list(list), to: task) }
    }
}

/// Move to List and Delete. No Duplicate (D43).
private struct MoreMenu: View {
    let task: TaskItem
    let models: ReadyModels

    var body: some View {
        Menu {
            if !task.isSubtask {
                Menu("Move to List") { ListChoices(task: task, models: models) }
                Divider()
            }
            // The menu bar's Delete has ⌘⌫. A key here would also take it
            // from text fields, where it deletes text.
            Button("Delete", role: .destructive) { models.perform(.delete, on: task) }
        } label: {
            Image(systemName: "ellipsis")
        }
        .menuIndicator(.hidden)
        .buttonStyle(.glass)
        .buttonBorderShape(.circle)
        .fixedSize()
        .help("More")
        .accessibilityLabel("More")
    }
}

// MARK: - Title

/// The checkbox (the status's 20 pt glyph) and the title, 20 pt bold.
/// Return or leaving the field saves; Escape puts the title back.
private struct TitleField: View {
    let task: TaskItem
    let color: Color
    let model: TasksModel
    let category: StatusCategory
    @State private var title: String
    @FocusState private var focused: Bool

    init(task: TaskItem, color: Color, model: TasksModel, category: StatusCategory) {
        self.task = task
        self.color = color
        self.model = model
        self.category = category
        _title = State(initialValue: task.title)
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            Checkbox(item: task, color: color, model: model, category: category, size: StatusGlyph.inspector)
            TextField("Title", text: $title, axis: .vertical)
                .labelsHidden()
                .textFieldStyle(.plain)
                .font(.system(size: 20, weight: .bold))
                .strikethrough(task.isCompleted)
                .foregroundStyle(task.isCompleted ? .secondary : .primary)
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

/// A sub-task's parent, which opens it.
private struct ParentLink: View {
    let parent: TaskItem
    let models: ReadyModels

    var body: some View {
        HStack(spacing: 4) {
            Text("Sub-task of")
                .foregroundStyle(.secondary)
            Button(parent.title) { models.open(parent) }
                .buttonStyle(.link)
                .lineLimit(1)
        }
        .font(.callout)
        .padding(.leading, StatusGlyph.inspector + 12)
    }
}

// MARK: - Sub-tasks

/// The sub-tasks, one level only, with the add field under them.
private struct SubtasksBox: View {
    let detail: TaskDetail
    let models: ReadyModels

    var body: some View {
        let id = detail.task.id
        InspectorBox {
            HStack {
                InspectorHeading("Sub-tasks")
                Spacer()
                if let progress = detail.checklist.progress {
                    RollingText("\(progress.done)/\(progress.total)")
                        .font(.system(size: 12).monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }
            VStack(alignment: .leading, spacing: 2) {
                ForEach(detail.checklist.items, id: \.id) { item in
                    SubtaskLine(item: item, color: detail.list?.color.color ?? .secondary, model: models.tasks)
                }
                AddField(prompt: "Add a sub-task", target: .inspectorSubtask(of: id), model: models.tasks) { title in
                    await models.tasks.createSubtask(of: id, title: title)
                }
            }
            // The checkboxes and the plus line up with the heading.
            .padding(.leading, -4)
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

// MARK: - Mark Done

/// The prominent glass button at the bottom: ⌘↩, the menu bar's Complete
/// (D43), which reopens a closed task.
private struct MarkDoneButton: View {
    let task: TaskItem
    let models: ReadyModels

    var body: some View {
        let closed = task.isCompleted
        Button {
            models.perform(.complete, on: task)
        } label: {
            HStack(spacing: 8) {
                Image(systemName: closed ? "arrow.uturn.backward" : "checkmark")
                    .fontWeight(.semibold)
                Text(closed ? "Mark Not Done" : "Mark Done")
                    .fontWeight(.semibold)
                Text("⌘↩")
                    .opacity(0.75)
                    .accessibilityHidden(true)
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(.glassProminent)
        .controlSize(.large)
        .help(closed ? "Mark as not done (⌘↩)" : "Complete (⌘↩)")
    }
}

// MARK: - Layout

/// A rounded group in the panel: the sub-tasks and the notes.
struct InspectorBox<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 8) { content }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .background(.quinary.opacity(0.7), in: .rect(cornerRadius: 12))
    }
}

/// A group's name: "Sub-tasks", "Notes".
struct InspectorHeading: View {
    let text: String

    init(_ text: String) { self.text = text }

    var body: some View {
        Text(text)
            .font(.system(size: 12, weight: .semibold))
            .foregroundStyle(.secondary)
            .accessibilityAddTraits(.isHeader)
    }
}

/// Marks the subview of a `FillingStack` that takes the spare height.
struct FillsHeight: LayoutValueKey {
    static let defaultValue = false
}

/// A vertical stack, full width, at least `minHeight` tall: the subview
/// marked `FillsHeight` gets whatever the others leave. In a scroll view,
/// where nothing is offered a height, a `VStack` can't do that.
struct FillingStack: Layout {
    var spacing: CGFloat
    var minHeight: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? InspectorView.width
        return CGSize(width: width, height: max(natural(width: width, subviews).total, minHeight))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let (heights, total) = natural(width: bounds.width, subviews)
        let spare = max(0, bounds.height - total)
        var y = bounds.minY
        for (index, subview) in subviews.enumerated() {
            let height = heights[index] + (subview[FillsHeight.self] ? spare : 0)
            subview.place(
                at: CGPoint(x: bounds.minX, y: y), anchor: .topLeading,
                proposal: ProposedViewSize(width: bounds.width, height: height)
            )
            y += height + spacing
        }
    }

    private func natural(width: CGFloat, _ subviews: Subviews) -> (heights: [CGFloat], total: CGFloat) {
        let heights = subviews.map { $0.sizeThatFits(ProposedViewSize(width: width, height: nil)).height }
        return (heights, heights.reduce(0, +) + spacing * CGFloat(max(0, subviews.count - 1)))
    }
}

// MARK: - Previews

#if DEBUG
/// The inspector's previews (5.12), on `PreviewModels`' seeded database.
/// `InspectorPreviewTests` draws the same ones.
enum InspectorPreviewKind: String, CaseIterable {
    /// Every property set: status, due, reminder, priority, repeat,
    /// contexts, fields, sub-tasks and notes.
    case everything
    /// Nothing set, in a list that uses only TODO and DONE: no status button.
    case nothing
    /// A sub-task: its title, its parent and Mark Done.
    case subtask
    /// A task in Work, which uses 12 statuses.
    case manyStatuses
    /// A done task: Mark Not Done.
    case done
}

extension PreviewModels {
    /// Selects the preview's task, with the inspector open, once its data is in.
    static func show(_ kind: InspectorPreviewKind, in models: ReadyModels) async {
        let title = switch kind {
        case .everything: PreviewData.everythingTitle
        case .nothing: PreviewData.plainTitle
        case .subtask: "Step 1"
        case .manyStatuses: "Fix the build"
        case .done: "Book flights"
        }
        for _ in 0..<300 where models.lists.lists.count < PreviewData.lists.count {
            try? await Task.sleep(for: .milliseconds(10))
        }
        guard let hit = try? await find(title, in: models) else { return }
        models.open(taskId: hit.id, listId: hit.listId, parentId: hit.parentId)
        if kind == .done { models.taskList.showsCompleted = true }
        // What `InspectorView` does once it's on screen; tests have no screen.
        models.inspector.show(hit.id)
        for _ in 0..<300 where models.inspector.detail?.task.id != hit.id {
            try? await Task.sleep(for: .milliseconds(10))
        }
    }

    private static func find(_ title: String, in models: ReadyModels) async throws -> TaskItem? {
        for await hits in models.data.tasks.search(text: title) {
            return hits.first { $0.task.title == title }?.task
        }
        return nil
    }
}

struct InspectorPreview: View {
    let kind: InspectorPreviewKind

    var body: some View {
        WithPreviewModels { models in
            InspectorView(models: models)
                .task { await PreviewModels.show(kind, in: models) }
        }
        .frame(width: InspectorView.width, height: 760)
    }
}

#Preview("Inspector: every property") { InspectorPreview(kind: .everything) }
#Preview("Inspector: nothing set") { InspectorPreview(kind: .nothing) }
#Preview("Inspector: a sub-task") { InspectorPreview(kind: .subtask) }
#Preview("Inspector: 12 statuses") { InspectorPreview(kind: .manyStatuses) }
#Preview("Inspector: done") { InspectorPreview(kind: .done) }
#endif
