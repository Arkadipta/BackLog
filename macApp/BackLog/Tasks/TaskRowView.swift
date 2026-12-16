import BackLogCore
import SwiftUI

/// A task's or sub-task's row (5.11): 40 pt high, its status glyph as the
/// checkbox, the title, and its details as chips on the right. The task list
/// draws the selection itself (`isSelected`), as the handoff does: an accent
/// tint with a thin accent edge, not the system's solid highlight.
struct TaskRowView: View {
    let models: ReadyModels
    let row: TaskRow
    /// Today, Planned and a context's view say which list each task is in.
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
            TaskAddField(
                prompt: "Add a task", target: .cursor,
                defaults: .init(listId: models.taskList.contents?.list.id, atCursor: true), models: models
            )
            .padding(.leading, 28)
            .rowHeight()
        }
    }

    /// One step in from the parent's checkbox.
    private static let subtaskIndent: CGFloat = 44

    private var isSelected: Bool { models.navigation.selectedTaskId == row.id }

    private func task(_ summary: TaskSummary) -> some View {
        let item = summary.task
        let closing = models.tasks.closing.closing(item.id)
        return HStack(spacing: 8) {
            disclosure(item, hasSubtasks: summary.progress != nil)
            Checkbox(
                item: item, color: color(of: item), model: models.tasks, category: summary.status.category,
                row: models.rowOrigin
            )
            VStack(alignment: .leading, spacing: 1) {
                TaskTitle(item: item, model: models.tasks, selected: isSelected, closed: item.isCompleted || closing != nil)
                if showsList, let list = models.lists.list(item.listId) {
                    RowListLabel(list: list)
                }
            }
            // The chips give way before the title is cut below this (RowChips).
            .frame(minWidth: RowChips.titleMinWidth, alignment: .leading)
            Spacer(minLength: 8)
            RowChips(summary: summary, today: models.dateViews.currentDate) { context in
                models.navigation.go(to: .context(context.id))
            }
        }
        .modifier(RowBackground(hovering: $hovering, selected: isSelected))
        // With Reduce Motion, a row that waited fades out, moves and fades in (D42).
        .opacity(models.tasks.closing.isHidden(item.id) ? 0 : 1)
        .popover(item: fieldEditor(for: item.id), arrowEdge: .bottom) { editor in
            FieldPopover(kind: editor.kind, task: item, contexts: summary.contexts, models: models)
        }
    }

    /// The D/R/E/P/M/C popover, when it's open on this task.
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
            TaskTitle(item: item, model: models.tasks, selected: isSelected, closed: item.isCompleted)
            Spacer(minLength: 8)
        }
        .padding(.leading, Self.subtaskIndent)
        .modifier(RowBackground(hovering: $hovering, selected: isSelected))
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

/// A task's list under its title, on Today, Planned and a context's view:
/// the list's icon in its colour, and its name.
struct RowListLabel: View {
    let list: TaskList

    var body: some View {
        HStack(spacing: 3) {
            ListIcon(list: list, size: 10)
            Text(list.name).lineLimit(1)
        }
        .font(.system(size: 11))
        .foregroundStyle(.secondary)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("In \(list.name)")
    }
}

/// A task's details, right-aligned on its row, in the handoff's order:
/// status, priority, reminder, sub-tasks, contexts, then the notes mark and
/// fields (D47), repeat, due. The title gives way before them, down to
/// `titleMinWidth`; past that the chips give way in `Fit`'s steps, so the
/// due chip always fits (5.19).
struct RowChips: View {
    let summary: TaskSummary
    let today: Kotlinx_datetimeLocalDate?
    /// A click on a context chip; nil leaves the chips plain.
    var openContext: ((ContextItem) -> Void)?

    /// What a title keeps before the chips start to give way.
    static let titleMinWidth: CGFloat = 120

    /// Which chips show, from all of them to the due date alone. Each step
    /// drops what says least: a context, then D47's hints, then the
    /// reminder, contexts and repeat (the inspector has them all).
    struct Fit: Equatable, CaseIterable {
        var contexts = 2
        var hints = true
        var reminder = true
        var progress = true
        var repeats = true
        var priority = true
        var status = true

        static let all = Fit()
        static let oneContext = Fit(contexts: 1)
        static let noHints = Fit(contexts: 1, hints: false)
        static let essentials = Fit(contexts: 0, hints: false, reminder: false, repeats: false)
        static let statusAndDue = Fit(contexts: 0, hints: false, reminder: false, progress: false, repeats: false, priority: false)
        static let dueOnly = Fit(
            contexts: 0, hints: false, reminder: false, progress: false, repeats: false, priority: false, status: false
        )
        static let allCases = [all, oneContext, noHints, essentials, statusAndDue, dueOnly]
    }

    var body: some View {
        ViewThatFits(in: .horizontal) {
            chips(.all)
            chips(.oneContext)
            chips(.noHints)
            chips(.essentials)
            chips(.statusAndDue)
            chips(.dueOnly)
        }
        .layoutPriority(1)
    }

    func chips(_ fit: Fit) -> some View {
        let item = summary.task
        return HStack(spacing: 6) {
            if fit.status, summary.status.showsOnRow {
                StatusChip(status: summary.status, closed: item.isCompleted)
            }
            if fit.priority { PriorityMark(priority: item.priority) }
            if fit.reminder { ReminderChip(item: item, today: today) }
            if fit.progress, let progress = summary.progress {
                MetaChip.progress(progress)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel("\(progress.done) of \(progress.total) sub-tasks done")
            }
            if fit.contexts > 0, !summary.contexts.isEmpty {
                RowContexts(contexts: summary.contexts, shown: fit.contexts, open: openContext)
            }
            if fit.hints {
                NotesMark(item: item)
                FieldsChip(fields: summary.fields)
            }
            if fit.repeats { RepeatMark(item: item) }
            DueChip(item: item, today: today)
        }
        .fixedSize()
    }
}

/// A row's contexts (2.9), kept small so the due chip still fits: at most
/// two chips, each cut short if it's long, then a count of the rest. A
/// click shows the context's view.
private struct RowContexts: View {
    let contexts: [ContextItem]
    /// Two, or one on a row short of room.
    var shown = 2
    let open: ((ContextItem) -> Void)?

    var body: some View {
        HStack(spacing: 6) {
            ForEach(contexts.prefix(shown), id: \.id) { context in
                if let open {
                    Button { open(context) } label: { MetaChip.context(context.name) }
                        .buttonStyle(.plain)
                        .help("Show @\(context.name)")
                } else {
                    MetaChip.context(context.name)
                }
            }
            if contexts.count > shown {
                MetaChip(text: "+\(contexts.count - shown)")
                    .help(contexts.dropFirst(shown).map { "@" + $0.name }.joined(separator: " "))
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Contexts: " + contexts.map(\.name).joined(separator: ", "))
    }
}

/// Hover, and the selection the task list leaves to its rows: the accent at
/// 0.16 with a 1 pt edge at 0.35, in 10 pt corners (the handoff). Rows keep
/// their colours when selected, so the background prominence stays standard.
private struct RowBackground: ViewModifier {
    static let inset: CGFloat = 4
    @Binding var hovering: Bool
    var selected = false

    func body(content: Content) -> some View {
        content
            .environment(\.backgroundProminence, .standard)
            .frame(maxWidth: .infinity, alignment: .leading)
            .rowHeight()
            .padding(.leading, Self.inset)
            .padding(.trailing, 10)
            .background {
                let shape = RoundedRectangle(cornerRadius: 10, style: .continuous)
                if selected {
                    shape.fill(Color.accentColor.opacity(0.16))
                        .overlay { shape.strokeBorder(Color.accentColor.opacity(0.35), lineWidth: 1) }
                } else {
                    shape.fill(.primary.opacity(hovering ? 0.05 : 0))
                }
            }
            .contentShape(.rect)
            .onHover { hovering = $0 }
    }
}

/// The task's status glyph (D43) in the list's colour: a ring while open,
/// the Active and Stalled shapes for those statuses, a filled disc with a
/// tick once done, or with a cross when closed by a Cancelled status.
struct Checkbox: View {
    let item: TaskItem
    let color: Color
    let model: TasksModel
    var surface: TasksModel.Surface = .main
    /// Closed by a Cancelled status (D33): a cross, not a tick.
    var cancelled = false
    /// The task's status category, for the Active and Stalled shapes. Nil
    /// draws only open or done.
    var category: StatusCategory?
    var size: CGFloat = StatusGlyph.row
    /// Where the row is, for a task's row: closing it then waits there
    /// (D42). Nil for a sub-task and the inspector, whose tasks don't move.
    var row: TasksModel.RowOrigin?

    var body: some View {
        Button {
            Task { await model.setCompleted(item, !isClosed, on: surface, row: row) }
        } label: {
            StatusGlyph(category: shown, size: size, tint: color)
                .frame(width: max(24, size + 6), height: 28)
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
        // Where a text's baseline would sit, so it lines up with a title beside it.
        .alignmentGuide(.firstTextBaseline) { $0[VerticalAlignment.center] + size * 0.3 }
        .accessibilityLabel(isClosed ? "Mark “\(item.title)” as not done" : "Complete “\(item.title)”")
        .accessibilityValue(isClosed ? (shown == .cancelled ? "Cancelled" : "Done") : "")
    }

    /// Closed, or closed from its row a moment ago and not yet written.
    private var isClosed: Bool { item.isCompleted || model.closing.closing(item.id) != nil }

    private var shown: StatusCategory {
        if item.isCompleted { return cancelled || category == .cancelled ? .cancelled : .done }
        if let closing = model.closing.closing(item.id) { return closing.category }
        if let category, !category.isClosed { return category }
        return .open
    }
}

/// The title, or a field while it's being renamed. Closing a task sweeps
/// a line through it and greys it (D42).
private struct TaskTitle: View {
    let item: TaskItem
    let model: TasksModel
    var selected = false
    /// Done or cancelled, or closing (D42).
    var closed = false

    var body: some View {
        if model.renamingId == item.id {
            RenameField(item: item, model: model)
        } else {
            Text(item.title)
                .fontWeight(selected ? .medium : nil)
                .lineLimit(1)
                .struckThrough(closed)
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

/// The due date as a chip: today in the accent colour, overdue in red, other
/// days plain. A bell joins it when the reminder rings at the due time.
struct DueChip: View {
    let item: TaskItem
    let today: Kotlinx_datetimeLocalDate?

    var body: some View {
        if let date = item.dueDate, let today {
            let label = DueLabel(date: date, time: item.dueTime, today: today)
            let ringsAtDue = ReminderLabel(item: item, today: today)?.ringsAtDue == true
            MetaChip.due(label, completed: item.isCompleted, bell: ringsAtDue)
                .fixedSize()
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(
                    (label.isOverdue && !item.isCompleted ? "Overdue, \(label.text)" : "Due \(label.text)")
                        + (ringsAtDue ? ", reminder at the due time" : "")
                )
        }
    }
}

/// When an open task's reminder rings, unless that's its due time, which
/// the due chip's bell says.
struct ReminderChip: View {
    let item: TaskItem
    let today: Kotlinx_datetimeLocalDate?

    var body: some View {
        if let today, let label = ReminderLabel(item: item, today: today), !label.ringsAtDue {
            MetaChip.reminder(label.text)
                .fixedSize()
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("Reminder \(label.text)")
        }
    }
}

/// A repeating task's mark (2.11), as a chip with the icon alone. The
/// tooltip says how often.
struct RepeatMark: View {
    let item: TaskItem

    var body: some View {
        if let rule = item.repeatRule {
            MetaChip(text: "", icon: "repeat")
                .help("Repeats: \(rule.describe())")
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("Repeats")
        }
    }
}

/// A task with notes (D47): the icon alone, as the repeat mark is. Notes
/// that are only white space don't count.
struct NotesMark: View {
    let item: TaskItem

    var body: some View {
        if item.hasNotes {
            MetaChip.notes
                .help("Has notes")
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("Has notes")
        }
    }
}

/// A task's `key:value` fields (D47): a tag and how many. The help tag
/// lists them, one a line, as quick-add writes them.
struct FieldsChip: View {
    let fields: [TaskField]

    var body: some View {
        if !fields.isEmpty {
            MetaChip.fields(count: fields.count)
                .fixedSize()
                .help(fields.map { "\($0.key): \($0.value)" }.joined(separator: "\n"))
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(Self.spoken(fields))
        }
    }

    /// "Fields: ticket, BL-42; room, 4.12".
    static func spoken(_ fields: [TaskField]) -> String {
        "Fields: " + fields.map { "\($0.key), \($0.value)" }.joined(separator: "; ")
    }
}

/// High in orange; Medium and Low plain, with quick-add's marks.
struct PriorityMark: View {
    let priority: Priority

    var body: some View {
        if let chip = MetaChip.priority(priority) {
            chip
                .fixedSize()
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("\(chip.text) priority")
        }
    }
}

/// A button that turns into a text field. Return adds and stays open for the
/// next one; Escape, or leaving it empty, closes it. Sub-tasks use it as it
/// is, in plain text (2.8); tasks use `TaskAddField`, which reads quick-add.
struct AddField: View {
    /// The plus, in the checkboxes' column, and the gap after it.
    static let iconWidth: CGFloat = 24
    static let spacing: CGFloat = 8
    static var icon: some View {
        Image(systemName: "plus")
            .font(.system(size: 13, weight: .medium))
            .foregroundStyle(.secondary)
    }

    let prompt: String
    let target: TasksModel.AddTarget
    let model: TasksModel
    let add: (String) async -> Void
    @State private var title = ""
    @FocusState private var focused: Bool

    var body: some View {
        HStack(spacing: Self.spacing) {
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
                AddButton(prompt: prompt) { model.adding = target }
            }
        }
    }

    private var icon: some View {
        Self.icon.frame(width: Self.iconWidth, height: 28)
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

/// A closed add field: the plus and the prompt. The end-of-list field also
/// shows quick-add's syntax, muted, and its key (5.11).
private struct AddButton: View {
    let prompt: String
    var showsHint = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: AddField.spacing) {
                AddField.icon.frame(width: AddField.iconWidth, height: 28)
                Text(prompt)
                if showsHint {
                    // No `due:`: quick-add reads `due:fri` as a field named due (5.14).
                    Text("@context +list fri !high")
                        .font(.system(size: 12).monospaced())
                        .foregroundStyle(.tertiary)
                        .lineLimit(1)
                        .padding(.leading, 4)
                        .accessibilityHidden(true)
                }
                Spacer(minLength: 0)
                if showsHint {
                    Text("⌘N")
                        .font(.system(size: 11))
                        .foregroundStyle(.tertiary)
                        .accessibilityHidden(true)
                }
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .foregroundStyle(.secondary)
        .help(showsHint ? "New task (⌘N). Type @context, +list, a date such as fri, or !high in the title." : "")
    }
}

/// A task add field: the end-of-list field, N's field, and Today's and
/// Planned's (2.8). Open, it's the quick-add editor on one line, with chips,
/// warnings and Create list ⌘L. `defaults` say what the text needn't. One
/// model serves every such field, since only one is open at a time.
struct TaskAddField: View {
    let prompt: String
    let target: TasksModel.AddTarget
    let defaults: QuickAddModel.Defaults
    let models: ReadyModels
    /// The end-of-list field's syntax hint and ⌘N (5.11).
    var showsHint = false

    var body: some View {
        let model = models.addField
        if models.tasks.adding == target {
            QuickAddEditor(model: model, metrics: .row, prompt: prompt, onKey: handle, onBlur: blurred)
                .onChange(of: defaults, initial: true) { model.defaults = defaults }
        } else {
            AddButton(prompt: prompt, showsHint: showsHint) { models.tasks.adding = target }
        }
    }

    private func handle(_ key: QuickAddKey) {
        let model = models.addField
        switch key {
        case .cancel: close()
        // One line: Shift+Return has nothing to start.
        case .newLine: break
        case .createList: Task { await model.createList() }
        // Every Return adds and stays open for the next task, as before 2.8.
        case .submit:
            if model.text.trimmed.isEmpty { return close() }
            Task { await model.addFromRow() }
        }
    }

    /// Clicking away keeps typed text, which nobody said to add; an empty field closes.
    private func blurred() {
        guard models.tasks.adding == target, models.addField.text.trimmed.isEmpty else { return }
        close()
    }

    private func close() {
        if models.tasks.adding == target { models.tasks.adding = nil }
    }
}

extension View {
    /// 40 pt (D43), or taller while a field in the row wraps or a list's
    /// name sits under the title.
    func rowHeight() -> some View {
        padding(.vertical, 5).frame(minHeight: 40)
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
