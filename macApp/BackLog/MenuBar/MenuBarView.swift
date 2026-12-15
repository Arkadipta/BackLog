import AppKit
import BackLogCore
import SwiftUI

/// The menu bar icon, with today's open count beside it (spec, Mac app ›
/// Three surfaces (2)): the tasks the Today view shows, overdue included.
struct MenuBarLabel: View {
    let app: AppModel

    var body: some View {
        let count = app.ready?.dateViews.todayCount ?? 0
        HStack(spacing: 3) {
            Image(systemName: "checklist")
            if count > 0 { Text("\(count)").monospacedDigit() }
        }
        .accessibilityLabel(count == 1 ? "BackLog, 1 task today" : "BackLog, \(count) tasks today")
    }
}

/// The menu bar's window: a quick-add field over one of the sidebar's views,
/// with checkboxes. It opens on Today, and ‹ and › step through the rest (2.12).
struct MenuBarView: View {
    let app: AppModel

    var body: some View {
        if let models = app.ready {
            MenuBarContent(app: app, models: models)
        } else {
            Text("Opening your tasks…")
                .foregroundStyle(.secondary)
                .padding(24)
                .frame(width: MenuBarContent.width)
        }
    }
}

private struct MenuBarContent: View {
    let app: AppModel
    let models: ReadyModels
    @State private var window: NSWindow?
    /// The last view's height, kept while the next one is read, so the window
    /// doesn't shrink and grow again on every step.
    @State private var lastListHeight: CGFloat = 0
    @Environment(\.openSettings) private var openSettings

    static let width: CGFloat = 360
    private static let rowHeight: CGFloat = 36
    private static let subtaskHeight: CGFloat = 30
    private static let headerHeight: CGFloat = 26
    private static let maxListHeight: CGFloat = 420

    var body: some View {
        let menuBar = models.menuBar
        VStack(spacing: 0) {
            QuickAddEditor(model: models.menuBarQuickAdd, metrics: .menuBar, prompt: prompt, onKey: handle)
                .padding(12)
            Divider()
            if let offer = models.tasks.subtaskOffer(on: .menuBar) {
                OfferBanner(offer: offer, tasks: models.tasks)
                Divider()
            }
            header
            if let sections = menuBar.sections {
                Group {
                    if sections.isEmpty { empty } else { list(sections) }
                }
                .onGeometryChange(for: CGFloat.self, of: \.size.height) { lastListHeight = $0 }
            } else {
                Color.clear.frame(height: lastListHeight)
            }
            Divider()
            footer
        }
        .frame(width: Self.width)
        .background(WindowReader { window = $0 })
        .onReceive(NotificationCenter.default.publisher(for: NSWindow.didBecomeKeyNotification)) { note in
            if let window, note.object as? NSWindow === window { opened(window) }
        }
        .onReceive(NotificationCenter.default.publisher(for: NSWindow.didResignKeyNotification)) { note in
            if let window, note.object as? NSWindow === window { closed() }
        }
    }

    /// The view's icon and name, and the buttons that step to its neighbours.
    private var header: some View {
        HStack(spacing: 2) {
            if let icon = models.icon(of: models.menuBar.shown) {
                Image(systemName: icon.symbol)
                    .foregroundStyle(icon.color)
                    .frame(width: 24)
                    .accessibilityHidden(true)
            }
            Text(models.menuBar.title)
                .font(.headline)
                .lineLimit(1)
                .accessibilityAddTraits(.isHeader)
            Spacer(minLength: 8)
            stepButton("Previous View", "chevron.left", key: "[", forward: false)
            stepButton("Next View", "chevron.right", key: "]", forward: true)
        }
        .padding(.horizontal, 10)
        .padding(.top, 8)
        .padding(.bottom, 4)
    }

    /// The keys are Cmd+[ and Cmd+], Back and Forward elsewhere on the Mac:
    /// the field has the keyboard, so a plain key or an arrow would be its own.
    private func stepButton(_ title: String, _ symbol: String, key: Character, forward: Bool) -> some View {
        Button { models.menuBar.step(forward: forward) } label: {
            Image(systemName: symbol)
                .font(.system(size: 12, weight: .semibold))
                .frame(width: 26, height: 22)
                .contentShape(.rect)
        }
        .buttonStyle(.borderless)
        .keyboardShortcut(KeyEquivalent(key), modifiers: .command)
        .help("\(title) (⌘\(String(key)))")
        .accessibilityLabel(title)
    }

    /// Says where a task goes when the view decides it; else a quick-add hint.
    private var prompt: String? {
        switch models.menuBar.shown {
        case .list: "Add a task to \(models.menuBar.title)"
        case .context: "Add a task with @\(models.menuBar.title)"
        case .today, .planned, .calendar: nil
        }
    }

    private var empty: some View {
        let shown = models.menuBar.shown
        let text = switch shown {
        case .today: "Nothing due today"
        case .planned: "Nothing planned"
        case .calendar: "Nothing in the next \(MenuBarModel.upcomingDays) days"
        case .list, .context: "No open tasks"
        }
        return Label(text, systemImage: models.icon(of: shown)?.symbol ?? "checklist")
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 20)
    }

    private func list(_ sections: [MenuBarModel.Section]) -> some View {
        let menuBar = models.menuBar
        return ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(sections) { section in
                    if let title = section.title {
                        Text(title)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 14)
                            .frame(height: Self.headerHeight, alignment: .bottomLeading)
                    }
                    ForEach(section.tasks, id: \.task.id) { summary in
                        MenuBarTaskRow(summary: summary, isGhost: section.ghostIds.contains(summary.task.id), models: models) {
                            open(summary.task)
                        }
                        .frame(height: Self.rowHeight)
                        ForEach(menuBar.checklists[summary.task.id]?.items ?? [], id: \.id) { item in
                            MenuBarSubtaskRow(item: item, models: models) { open(item) }
                                .frame(height: Self.subtaskHeight)
                        }
                    }
                }
            }
            .padding(.bottom, 6)
        }
        .scrollBounceBehavior(.basedOnSize)
        .frame(height: listHeight(sections))
        // Each view starts at its top.
        .id(menuBar.shown)
    }

    /// Tall enough for every row, up to a limit; then it scrolls.
    private func listHeight(_ sections: [MenuBarModel.Section]) -> CGFloat {
        let tasks = sections.flatMap(\.tasks)
        let subtasks = tasks.reduce(0) { $0 + (models.menuBar.checklists[$1.task.id]?.items.count ?? 0) }
        let headers = sections.count { $0.title != nil }
        let height = CGFloat(tasks.count) * Self.rowHeight + CGFloat(subtasks) * Self.subtaskHeight
            + CGFloat(headers) * Self.headerHeight + 6
        return min(height, Self.maxListHeight)
    }

    private var footer: some View {
        HStack(spacing: 4) {
            Button("Open BackLog") {
                close()
                app.showMainWindow()
            }
            Spacer()
            Button("Settings", systemImage: "gearshape") {
                close()
                app.activate()
                openSettings()
            }
            .labelStyle(.iconOnly)
            .help("Settings")
            Button("Quit BackLog", systemImage: "power") { NSApp.terminate(nil) }
                .labelStyle(.iconOnly)
                .help("Quit BackLog")
        }
        .buttonStyle(.borderless)
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
    }

    // MARK: - Showing and closing

    /// The window opened: on Today, with the keyboard in the field.
    private func opened(_ window: NSWindow) {
        models.menuBar.willShow()
        models.menuBarQuickAdd.willShow()
        if let field = window.initialFirstResponder { window.makeFirstResponder(field) }
    }

    /// The window closed, or another window took the keyboard. The text
    /// waits a minute, as it does in the panel; an unanswered sub-task offer
    /// leaves the sub-tasks open.
    private func closed() {
        models.menuBarQuickAdd.dismiss()
        if models.tasks.subtaskOffer(on: .menuBar) != nil { models.tasks.dismissOffer() }
    }

    private func close() {
        window?.close()
    }

    private func open(_ task: TaskItem) {
        close()
        app.showMainWindow()
        models.open(task)
    }

    /// The quick-add keys, as in the panel (spec, Quick-add panel keys).
    private func handle(_ key: QuickAddKey) {
        let model = models.menuBarQuickAdd
        switch key {
        case .cancel:
            close()
        case .newLine:
            break
        case .createList:
            Task { await model.createList() }
        case .submit(let how):
            Task {
                switch await model.submit(how) {
                case .stay: break
                case .close: close()
                case .show(let saved):
                    app.showMainWindow()
                    models.open(taskId: saved.taskId, listId: saved.listId, parentId: nil)
                    close()
                }
            }
        }
    }
}

/// A task: tick it, show its sub-tasks, or click it to open it in the main window.
private struct MenuBarTaskRow: View {
    let summary: TaskSummary
    /// A future repeat in the calendar (D26): faint, and it can't be ticked.
    var isGhost = false
    let models: ReadyModels
    let open: () -> Void

    private var item: TaskItem { summary.task }
    private var closing: Closing? { models.tasks.closing.closing(item.id) }

    var body: some View {
        let list = models.lists.list(item.listId)
        HStack(spacing: 2) {
            if isGhost {
                Color.clear.frame(width: MenuBarRowBackground.disclosureWidth, height: 1)
                Image(systemName: "circle.dashed")
                    .font(.system(size: 17))
                    .foregroundStyle(list?.color.color ?? .secondary)
                    .frame(width: 24, height: 28)
                    .help("A future repeat")
                    .accessibilityLabel("Future repeat")
            } else {
                disclosure
                Checkbox(
                    item: item, color: list?.color.color ?? .secondary, model: models.tasks, surface: .menuBar,
                    category: summary.status.category, row: .init(screen: models.menuBar.shown)
                )
            }
            OpenButton(action: open) {
                HStack(spacing: 8) {
                    Text(item.title)
                        .lineLimit(1)
                        // Closed from here a moment ago: it waits, drawn done (D42).
                        .struckThrough(closing != nil)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if showsList, let list {
                        Text(list.name)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    if summary.status.showsOnRow {
                        StatusChip(status: summary.status)
                    }
                    RepeatMark(item: item)
                    if models.menuBar.shown == .calendar {
                        // The heading says the day.
                        if let time = item.dueTime {
                            Text(DueLabel.text(time)).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                        }
                    } else if showsDue {
                        DueChip(item: item, today: models.dateViews.currentDate)
                    }
                    PriorityMark(priority: item.priority)
                }
            }
        }
        .opacity(isGhost ? 0.5 : models.tasks.closing.isHidden(item.id) ? 0 : 1)
        .modifier(MenuBarRowBackground())
    }

    /// Only a task with sub-tasks has one; the others keep its room, so the
    /// checkboxes line up.
    @ViewBuilder
    private var disclosure: some View {
        if summary.progress != nil {
            let expanded = models.menuBar.isExpanded(item.id)
            Button { models.menuBar.toggleExpanded(item.id) } label: {
                Image(systemName: "chevron.right")
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundStyle(.secondary)
                    .rotationEffect(.degrees(expanded ? 90 : 0))
                    .frame(width: MenuBarRowBackground.disclosureWidth, height: 28)
                    .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .help(expanded ? "Hide sub-tasks" : "Show sub-tasks")
            .accessibilityLabel(expanded ? "Hide sub-tasks" : "Show sub-tasks")
        } else {
            Color.clear.frame(width: MenuBarRowBackground.disclosureWidth, height: 1)
        }
    }

    /// A list's own rows needn't say it.
    private var showsList: Bool {
        if case .list = models.menuBar.shown { false } else { true }
    }

    /// In Today every row is due today or earlier, so "Today" alone says
    /// nothing; a time or an earlier day does.
    private var showsDue: Bool {
        guard models.menuBar.shown == .today else { return true }
        guard let date = item.dueDate, let today = models.dateViews.currentDate else { return false }
        return item.dueTime != nil || date.toEpochDays() < today.toEpochDays()
    }
}

/// A sub-task under its expanded task, one step in from the task's checkbox.
private struct MenuBarSubtaskRow: View {
    let item: TaskItem
    let models: ReadyModels
    let open: () -> Void

    var body: some View {
        HStack(spacing: 2) {
            Checkbox(
                item: item, color: models.lists.list(item.listId)?.color.color ?? .secondary, model: models.tasks,
                surface: .menuBar
            )
            OpenButton(action: open) {
                Text(item.title)
                    .lineLimit(1)
                    .struckThrough(item.isCompleted)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .padding(.leading, MenuBarRowBackground.disclosureWidth + 26)
        .modifier(MenuBarRowBackground())
    }
}

/// The rest of a row, which opens the task in the main window.
private struct OpenButton<Label: View>: View {
    let action: () -> Void
    @ViewBuilder let label: Label

    var body: some View {
        Button(action: action) {
            label
                .padding(.leading, 4)
                .frame(maxHeight: .infinity)
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .help("Open in BackLog")
    }
}

private struct MenuBarRowBackground: ViewModifier {
    static let disclosureWidth: CGFloat = 16
    @State private var hovering = false

    func body(content: Content) -> some View {
        content
            .padding(.leading, 2)
            .padding(.trailing, 8)
            .background(.primary.opacity(hovering ? 0.06 : 0), in: .rect(cornerRadius: 6))
            .padding(.horizontal, 6)
            .onHover { hovering = $0 }
    }
}

/// The sub-task question, inside the menu bar's window.
private struct OfferBanner: View {
    let offer: TasksModel.SubtaskOffer
    let tasks: TasksModel

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(offer.openCount == 1
                ? "“\(offer.title)” is \(offer.closedWord). Complete its open sub-task too?"
                : "“\(offer.title)” is \(offer.closedWord). Complete its \(offer.openCount) open sub-tasks too?")
                .fixedSize(horizontal: false, vertical: true)
            HStack {
                Spacer()
                Button("Leave Open") { tasks.respond(to: offer, completingSubtasks: false) }
                Button(offer.openCount == 1 ? "Complete Sub-task" : "Complete Sub-tasks") {
                    tasks.respond(to: offer, completingSubtasks: true)
                }
                .buttonStyle(.borderedProminent)
            }
            .controlSize(.small)
        }
        .font(.callout)
        .padding(12)
    }
}

/// Reports the window its view is in.
private struct WindowReader: NSViewRepresentable {
    let onWindow: (NSWindow?) -> Void

    func makeNSView(context: NSViewRepresentableContext<Self>) -> ReaderView {
        let view = ReaderView()
        view.onWindow = onWindow
        return view
    }

    func updateNSView(_ view: ReaderView, context: NSViewRepresentableContext<Self>) {
        view.onWindow = onWindow
    }

    final class ReaderView: NSView {
        var onWindow: ((NSWindow?) -> Void)?

        override func viewDidMoveToWindow() {
            super.viewDidMoveToWindow()
            let window = window
            DispatchQueue.main.async { [weak self] in self?.onWindow?(window) }
        }
    }
}
