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

    /// The window's width; its content is never wider (5.28).
    static let width: CGFloat = 360

    var body: some View {
        if let models = app.ready {
            MenuBarContent(app: app, models: models)
        } else {
            Text("Opening your tasks…")
                .foregroundStyle(.secondary)
                .padding(24)
                .frame(width: Self.width)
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
    /// The list's height, set apart from the rows' own changes so that it
    /// never animates (5.17); the view it was set for; and a smaller height
    /// waiting for the rows to finish moving.
    @State private var listHeight: CGFloat?
    @State private var listHeightView: SidebarItem?
    @State private var shrinking: Task<Void, Never>?
    @Environment(\.openSettings) private var openSettings

    static let width = MenuBarView.width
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
                        if let items = menuBar.checklists[summary.task.id]?.items, !items.isEmpty {
                            subtasks(items, of: summary.task.id)
                        }
                    }
                }
            }
            .padding(.bottom, 6)
        }
        .scrollBounceBehavior(.basedOnSize)
        // A scroller only where the list can scroll, so it doesn't flash
        // while sub-tasks open in a short list (5.17).
        .scrollIndicators(rowsHeight(sections) > Self.maxListHeight ? .visible : .never)
        // The window changes height in one step, and only the rows inside it
        // move (5.17): a window resized on every frame of the spring
        // stutters, and the rows outgrow the list while it does, so the
        // scroller flashes.
        .frame(height: listHeight ?? min(rowsHeight(sections), Self.maxListHeight))
        .onChange(of: min(rowsHeight(sections), Self.maxListHeight), initial: true) { _, height in
            setListHeight(height)
        }
        // Each view starts at its top.
        .id(menuBar.shown)
    }

    /// Grows the list at once, so rows have room to move into; shrinks it
    /// once they've moved out (`MenuBarListHeight`). The window animates a
    /// size change made in an animated transaction, so the height is set in
    /// one of its own.
    private func setListHeight(_ height: CGFloat) {
        shrinking?.cancel()
        shrinking = nil
        let view = models.menuBar.shown
        let change = MenuBarListHeight.change(
            // As `Motion.rowChange` reads it, so the rows and the window agree.
            from: listHeight, to: height, sameView: listHeightView == view, reduced: Motion.isReduced
        )
        listHeightView = view
        func apply() {
            var instant = Transaction(animation: nil)
            instant.disablesAnimations = true
            withTransaction(instant) { listHeight = height }
        }
        switch change {
        case .none: break
        case .now: apply()
        case .afterRowsSettle:
            shrinking = Task {
                try? await Task.sleep(for: Motion.placementSettle)
                if !Task.isCancelled { apply() }
            }
        }
    }

    /// An expanded task's sub-tasks, opening and closing on the height
    /// spring (D42): their block unfolds from the task's row and pushes the
    /// rows under it down, rather than fading in under them, and folds back
    /// up while `MenuBarModel.collapsing` keeps it.
    private func subtasks(_ items: [TaskItem], of id: String) -> some View {
        let height = CGFloat(items.count) * Self.subtaskHeight
        return VStack(spacing: 0) {
            ForEach(items, id: \.id) { item in
                MenuBarSubtaskRow(item: item, models: models) { open(item) }
                    .frame(height: Self.subtaskHeight)
            }
        }
        .modifier(Unfolding(fraction: models.menuBar.collapsing.contains(id) ? 0 : 1, height: height))
        .transition(.modifier(active: Unfolding(fraction: 0, height: height), identity: Unfolding(fraction: 1, height: height)))
    }

    /// Every row's height: the list's height until it reaches the limit,
    /// then it scrolls.
    private func rowsHeight(_ sections: [MenuBarModel.Section]) -> CGFloat {
        let tasks = sections.flatMap(\.tasks)
        let subtasks = tasks.reduce(0) { $0 + models.menuBar.openSubtasks($1.task.id).count }
        let headers = sections.count { $0.title != nil }
        return CGFloat(tasks.count) * Self.rowHeight + CGFloat(subtasks) * Self.subtaskHeight
            + CGFloat(headers) * Self.headerHeight + 6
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
struct MenuBarTaskRow: View {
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
                        .frame(minWidth: Self.titleMinWidth, maxWidth: .infinity, alignment: .leading)
                    // As in the main window, the chips give way in steps once
                    // the title is down to its minimum, and the due date stays
                    // (5.19). The list's name is one of the steps (5.28), shown
                    // whole or not at all: as a plain `Text` beside the title it
                    // took its full width ahead of the title, the title's
                    // minimum then pushed the row past the window, and the
                    // window's content grew with it, cutting off every row's
                    // ends.
                    ViewThatFits(in: .horizontal) {
                        if let list = shownList {
                            trailing(.all, list: list)
                            trailing(.noHints, list: list)
                            trailing(.essentials, list: list)
                        } else {
                            trailing(.all)
                            trailing(.noHints)
                        }
                        trailing(.essentials)
                        trailing(.statusAndDue)
                        trailing(.dueOnly)
                    }
                    .layoutPriority(1)
                }
            }
        }
        .opacity(isGhost ? 0.5 : models.tasks.closing.isHidden(item.id) ? 0 : 1)
        .modifier(MenuBarRowBackground())
    }

    /// What a title keeps before the chips start to give way.
    static let titleMinWidth: CGFloat = 90

    /// The list's name, if this view shows it, then the chips `fit` allows.
    private func trailing(_ fit: RowChips.Fit, list: TaskList? = nil) -> some View {
        HStack(spacing: 8) {
            if let list {
                Text(list.name)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            chips(fit)
        }
        .fixedSize()
    }

    /// The status, the notes mark and fields (D47), repeat, due and
    /// priority, as `fit` allows.
    func chips(_ fit: RowChips.Fit) -> some View {
        HStack(spacing: 8) {
            if fit.status, summary.status.showsOnRow {
                StatusChip(status: summary.status)
            }
            // Before the due date, as in the main window (D47).
            if fit.hints {
                NotesMark(item: item)
                FieldsChip(fields: summary.fields)
            }
            if fit.repeats { RepeatMark(item: item) }
            if models.menuBar.shown == .calendar {
                // The heading says the day.
                if let time = item.dueTime {
                    Text(DueLabel.text(time)).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                }
            } else if showsDue {
                DueChip(item: item, today: models.dateViews.currentDate)
            }
            if fit.priority { PriorityMark(priority: item.priority) }
        }
        .fixedSize()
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

    /// The task's list, which a list's own rows needn't say.
    private var shownList: TaskList? {
        if case .list = models.menuBar.shown { nil } else { models.lists.list(item.listId) }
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

/// When the menu bar's list takes a new height (5.17). Rows move on the
/// placement spring, so a list that grows does it at once, giving them room,
/// and one that shrinks waits until they've moved out (a task's sub-tasks
/// folded away, a closed task gone), or the rows under them would be cut
/// off. Stepping to another view, and Reduce Motion, change it at once.
enum MenuBarListHeight: Equatable {
    case none, now, afterRowsSettle

    static func change(from old: CGFloat?, to new: CGFloat, sameView: Bool, reduced: Bool) -> Self {
        guard let old, sameView, !reduced else { return old == new ? .none : .now }
        if new == old { return .none }
        return new > old ? .now : .afterRowsSettle
    }
}

/// Rows shown `fraction` of their `height` from the top, the rest cut off.
/// Fully open it sets no height, so the transition's resting state doesn't
/// hold the rows open while they fold.
private struct Unfolding: ViewModifier, Animatable {
    var fraction: Double
    let height: CGFloat

    nonisolated var animatableData: Double {
        get { fraction }
        set { fraction = newValue }
    }

    func body(content: Content) -> some View {
        content
            .frame(height: fraction < 1 ? height * max(0, fraction) : nil, alignment: .top)
            .clipped()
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
