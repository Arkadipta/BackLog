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

/// The menu bar's window: a quick-add field over Today, with checkboxes.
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
    @Environment(\.openSettings) private var openSettings

    static let width: CGFloat = 360
    private static let rowHeight: CGFloat = 36
    private static let headerHeight: CGFloat = 26
    private static let maxListHeight: CGFloat = 420

    var body: some View {
        let sections = models.dateViews.today
        VStack(spacing: 0) {
            QuickAddEditor(model: models.menuBarQuickAdd, metrics: .menuBar, onKey: handle)
                .padding(12)
            Divider()
            if let offer = models.tasks.subtaskOffer(on: .menuBar) {
                OfferBanner(offer: offer, tasks: models.tasks)
                Divider()
            }
            if sections.isEmpty {
                Label("Nothing due today", systemImage: "sun.max")
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 20)
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(sections, id: \.group) { section in
                            Text(section.group.title)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                                .padding(.horizontal, 14)
                                .frame(height: Self.headerHeight, alignment: .bottomLeading)
                            ForEach(section.tasks, id: \.task.id) { summary in
                                MenuBarTaskRow(item: summary.task, status: summary.status, models: models) { open(summary.task) }
                                    .frame(height: Self.rowHeight)
                            }
                        }
                    }
                    .padding(.bottom, 6)
                }
                .scrollBounceBehavior(.basedOnSize)
                .frame(height: listHeight(sections))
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

    /// Tall enough for every row, up to a limit; then it scrolls.
    private func listHeight(_ sections: [DueSection]) -> CGFloat {
        let rows = sections.reduce(0) { $0 + $1.tasks.count }
        let height = CGFloat(rows) * Self.rowHeight + CGFloat(sections.count) * Self.headerHeight + 6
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

    /// The window opened: the keyboard goes to the field.
    private func opened(_ window: NSWindow) {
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

/// A Today task: tick it, or click it to open it in the main window.
private struct MenuBarTaskRow: View {
    let item: TaskItem
    let status: TaskStatus
    let models: ReadyModels
    let open: () -> Void
    @State private var hovering = false

    var body: some View {
        let list = models.lists.list(item.listId)
        HStack(spacing: 6) {
            Checkbox(item: item, color: list?.color.color ?? .secondary, model: models.tasks, surface: .menuBar)
            Button(action: open) {
                HStack(spacing: 8) {
                    Text(item.title)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if let list {
                        Text(list.name)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    if status.showsOnRow {
                        StatusChip(status: status)
                    }
                    RepeatMark(item: item)
                    if showsDue {
                        DueChip(item: item, today: models.dateViews.currentDate)
                    }
                    PriorityMark(priority: item.priority)
                }
                .frame(maxHeight: .infinity)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .help("Open in BackLog")
        }
        .padding(.horizontal, 8)
        .background(.primary.opacity(hovering ? 0.06 : 0), in: .rect(cornerRadius: 6))
        .padding(.horizontal, 6)
        .onHover { hovering = $0 }
    }

    /// Every row is due today or earlier, so "Today" alone says nothing; a
    /// time or an earlier day does.
    private var showsDue: Bool {
        guard let date = item.dueDate, let today = models.dateViews.currentDate else { return false }
        return item.dueTime != nil || date.toEpochDays() < today.toEpochDays()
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
