import BackLogCore
import SwiftUI

/// Sidebar, middle column, and inspector (spec, Mac app › Three surfaces).
struct MainView: View {
    let models: ReadyModels
    @Environment(\.undoManager) private var undoManager

    var body: some View {
        @Bindable var navigation = models.navigation
        @Bindable var undo = models.undo
        @Bindable var contexts = models.contexts
        NavigationSplitView {
            SidebarView(models: models)
                .navigationSplitViewColumnWidth(min: 180, ideal: 230, max: 340)
        } detail: {
            // On the detail column, where Apple's docs place it inside a
            // split view. On the whole split view, the inspector's width
            // leaked into the sidebar split view's layout, and in a narrow
            // window the task list narrowed, widened and narrowed again as it
            // opened (dogfood.md item 3). The stack keeps each view's title
            // and toolbar items current: without it, they stop updating under
            // the inspector, and every view change adds another Search button.
            NavigationStack {
                MiddleColumn(models: models)
            }
                .inspector(isPresented: $navigation.showsInspector) {
                    InspectorView(models: models)
                        // The handoff's 340 pt (5.12); wider gives long titles and notes room.
                        .inspectorColumnWidth(min: 300, ideal: InspectorView.width, max: 560)
                        .toolbar {
                            ToolbarItem {
                                Button("Inspector", systemImage: "sidebar.right") { navigation.showsInspector.toggle() }
                                    .help("Show or hide the inspector")
                            }
                        }
                }
        }
        .sheet(isPresented: $navigation.showsPalette) { PaletteView(models: models) }
        .sheet(isPresented: $contexts.isCreating) { NewContextSheet(models: models) }
        // Writes register their inverses with the window's undo manager (D15),
        // so Edit › Undo names them and text fields keep their own undo.
        .onChange(of: undoManager, initial: true) { _, manager in models.undo.manager = manager }
        .onAppear { navigation.wantsListFocus = true }
        .alert("Couldn’t undo that", isPresented: isPresent($undo.errorMessage), presenting: undo.errorMessage) { _ in
            Button("OK") {}
        } message: { Text($0) }
        .alert("That didn’t work", isPresented: contextError, presenting: models.contexts.errorMessage) { _ in
            Button("OK") {}
        } message: { Text($0) }
    }

    /// A context write from the main window failed. Settings shows its own.
    private var contextError: Binding<Bool> {
        Binding(
            get: { models.contexts.errorMessage != nil },
            set: { if !$0 { models.contexts.errorMessage = nil } }
        )
    }
}

/// New Context… (5.11): a name, then the context's view. A name that
/// exists, ignoring case, shows that context instead.
private struct NewContextSheet: View {
    let models: ReadyModels
    @State private var name = ""
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("New Context").font(.headline)
            TextField("Name", text: $name, prompt: Text("home, phone, errands…"))
                .textFieldStyle(.roundedBorder)
                .onSubmit(create)
            Text("Give a task a context with @name in its title, or in its inspector.")
                .font(.callout)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            HStack {
                Spacer()
                Button("Cancel", role: .cancel) { dismiss() }
                    .keyboardShortcut(.cancelAction)
                Button("Create", action: create)
                    .keyboardShortcut(.defaultAction)
                    .disabled(name.trimmed.trimmingCharacters(in: ["@"]).isEmpty)
            }
        }
        .padding(20)
        .frame(width: 340)
    }

    private func create() {
        let name = name
        dismiss()
        Task { await models.contexts.create(named: name) }
    }
}

/// The view the sidebar selected.
private struct MiddleColumn: View {
    let models: ReadyModels

    var body: some View {
        @Bindable var tasks = models.tasks
        content
            .modifier(ToolbarBackground())
            .onChange(of: models.navigation.selection) {
                tasks.endEditing()
                models.navigation.fieldEditor = nil
                models.search.end()
            }
            .toolbar {
                if !titleInContent { titleIcon }
                // Without the title, nothing else pushes the items to the trailing edge.
                if titleInContent { ToolbarSpacer(.flexible) }
                // One glass group (D43). Filter and Sort (5.20) only on a list's screen.
                ToolbarItemGroup {
                    if models.canFilter {
                        FilterButton(models: models)
                        SortButton(models: models)
                    }
                    Button("Calendar", systemImage: "calendar") { models.perform(.go(.calendar)) }
                        .help("Calendar (⌘3)")
                }
                ToolbarSpacer(.fixed)
                ToolbarItem {
                    ToolbarSearchField(models: models)
                }
                // The inspector's toggle comes next, in its own glass.
                ToolbarSpacer(.fixed)
            }
            // The list views show their title in the content (5.11).
            .toolbar(removing: titleInContent ? .title : nil)
            .overlay(alignment: .bottom) { NoticeView(navigation: models.navigation) }
            .confirmationDialog(
                "Complete the sub-tasks too?",
                isPresented: Binding(
                    get: { tasks.subtaskOffer(on: .main) != nil },
                    set: { if !$0 { tasks.dismissOffer() } }
                ),
                presenting: tasks.subtaskOffer(on: .main)
            ) { offer in
                Button(offer.openCount == 1 ? "Complete Sub-task" : "Complete \(offer.openCount) Sub-tasks") {
                    tasks.respond(to: offer, completingSubtasks: true)
                }
                Button("Leave Open", role: .cancel) { tasks.respond(to: offer, completingSubtasks: false) }
            } message: { offer in
                Text(offer.openCount == 1
                    ? "“\(offer.title)” is \(offer.closedWord), but one of its sub-tasks is still open."
                    : "“\(offer.title)” is \(offer.closedWord), but \(offer.openCount) of its sub-tasks are still open.")
            }
            .alert("That didn’t work", isPresented: isPresent($tasks.errorMessage), presenting: tasks.errorMessage) { _ in
                Button("OK") {}
            } message: { Text($0) }
    }

    /// Whether the content draws the view's title: a list, Today, Planned
    /// and a context do; search and the calendar leave it to the toolbar.
    private var titleInContent: Bool {
        guard !models.search.isActive else { return false }
        switch models.navigation.selection {
        case .today, .planned, .list, .context: return true
        case .calendar, nil: return false
        }
    }

    /// The view's icon, left of its title: `navigationTitle` takes only
    /// text. Off the glass, which would make it look like a button.
    @ToolbarContentBuilder
    private var titleIcon: some ToolbarContent {
        ToolbarItem(placement: .navigation) { TitleIcon(models: models) }
            .sharedBackgroundVisibility(.hidden)
    }

    @ViewBuilder
    private var content: some View {
        if models.search.isActive {
            SearchView(models: models)
        } else {
            selectedView
        }
    }

    @ViewBuilder
    private var selectedView: some View {
        switch models.navigation.selection {
        case .today:
            DateTasksView(kind: .today, models: models)
        case .planned:
            DateTasksView(kind: .planned, models: models)
        case .calendar:
            CalendarView(models: models)
        case .list(let id):
            if let list = models.lists.list(id) {
                TaskListView(models: models, list: list)
                    // A list starts at its top, with its own add field.
                    .id(id)
            } else {
                Color.clear
            }
        case .context(let id):
            if let context = models.contexts.context(id) {
                ContextTasksView(models: models, context: context).id(id)
            } else {
                Color.clear
            }
        case nil:
            placeholder("BackLog", systemImage: "checklist", note: "Choose a list in the sidebar.")
        }
    }

    private func placeholder(_ title: String, systemImage: String, note: String) -> some View {
        ContentUnavailableView(title, systemImage: systemImage, description: Text(note))
            .navigationTitle(title)
    }
}

/// The toolbar's Filter button (5.13, D43): on a list's screen only, filled
/// with the accent colour while a filter is on. It opens the popover, as
/// ⇧⌘F does.
private struct FilterButton: View {
    let models: ReadyModels

    var body: some View {
        @Bindable var navigation = models.navigation
        let filter = models.taskList.filter
        Button {
            navigation.showsFilter.toggle()
        } label: {
            Label("Filter", systemImage: "line.3.horizontal.decrease")
        }
        .tint(filter.isOn ? Color.accentColor : nil)
        .buttonStyle(FilterButtonStyle(isOn: filter.isOn))
        .help(filter.isOn ? "Filter: on (⇧⌘F)" : "Filter (⇧⌘F)")
        .accessibilityValue(filter.isOn ? (filter.groupsOn == 1 ? "1 group on" : "\(filter.groupsOn) groups on") : "Off")
        .popover(isPresented: $navigation.showsFilter, arrowEdge: .bottom) {
            if let contents = models.taskList.contents {
                FilterPopover(models: models, contents: contents)
            }
        }
    }
}

/// The toolbar's plain look, or with a filter on, the icon on an accent disc.
private struct FilterButtonStyle: PrimitiveButtonStyle {
    let isOn: Bool

    func makeBody(configuration: Configuration) -> some View {
        if isOn {
            Button(action: configuration.trigger) {
                Image(systemName: "line.3.horizontal.decrease")
                    .foregroundStyle(.white)
                    .frame(width: 30, height: 24)
                    .background(Color.accentColor, in: .capsule)
            }
            .buttonStyle(.plain)
        } else {
            Button(configuration)
        }
    }
}

/// Decorative: the title beside it says the same.
private struct TitleIcon: View {
    let models: ReadyModels

    var body: some View {
        if let icon = models.viewIcon {
            Image(systemName: icon.symbol)
                .font(.system(size: 16, weight: .medium))
                .foregroundStyle(icon.color)
                .accessibilityHidden(true)
        }
    }
}

/// The toolbar's search field (5.11): ⌘F or a click opens search in the
/// middle column, and typing searches. Up and Down move the selection in the
/// results, Return opens the selected one in its list, and Escape (or ×)
/// goes back to the view search replaced. Outside search it shows its key.
private struct ToolbarSearchField: View {
    let models: ReadyModels
    @FocusState private var focused: Bool

    var body: some View {
        let search = models.search
        HStack(spacing: 6) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
            TextField("Search", text: text, prompt: Text("Search"))
                .textFieldStyle(.plain)
                .labelsHidden()
                .focused($focused)
                .onSubmit(openSelected)
                .onKeyPress(.downArrow) { search.moveSelection(by: 1); return .handled }
                .onKeyPress(.upArrow) { search.moveSelection(by: -1); return .handled }
                .onExitCommand(perform: end)
                .accessibilityLabel("Search titles and notes")
            if search.isActive {
                Button(action: end) {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .help("Close search (esc)")
                .accessibilityLabel("Close search")
            } else if !focused {
                Text("⌘F")
                    .font(.system(size: 11))
                    .foregroundStyle(.tertiary)
                    .accessibilityHidden(true)
            }
        }
        .padding(.horizontal, 10)
        .frame(width: 210, height: 28)
        .onChange(of: search.focusRequest) { focused = true }
        .onChange(of: focused) { _, isFocused in
            if isFocused, !search.isActive { search.begin() }
        }
        .onChange(of: search.isActive) { _, active in
            if !active { focused = false }
        }
    }

    /// The query shows only while search is open; it's kept for next time.
    private var text: Binding<String> {
        let search = models.search
        return Binding(
            get: { search.isActive ? search.query : "" },
            set: { text in
                if !search.isActive { search.begin() }
                search.query = text
            }
        )
    }

    private func openSelected() {
        guard let hit = models.search.selectedHit else { return }
        models.open(hit.task)
    }

    private func end() {
        models.search.end()
        models.navigation.wantsListFocus = true
    }
}

/// The toolbar's band, shown in every view (dogfood.md item 7). Left to
/// itself, macOS 26 and later leave it off over a list scrolled to the top in
/// the key window, but draw it over Today's and Planned's pinned headers, over
/// the calendar and in every inactive window. The hard top edge
/// effect draws it always.
private struct ToolbarBackground: ViewModifier {
    func body(content: Content) -> some View {
        content.scrollEdgeEffectStyle(.hard, for: .top)
    }
}

/// Why a key did nothing, for a few seconds.
private struct NoticeView: View {
    let navigation: NavigationModel

    var body: some View {
        if let notice = navigation.notice {
            Text(notice)
                .font(.callout)
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(.regularMaterial, in: .capsule)
                .overlay(Capsule().strokeBorder(.separator))
                .padding(.bottom, 16)
                .onTapGesture { navigation.clearNotice() }
                .transition(.opacity)
                .accessibilityAddTraits(.updatesFrequently)
        }
    }
}

#if DEBUG
/// The main window's previews (5.11), on `PreviewModels`' seeded database.
/// `MainWindowTests` draws the same ones.
enum MainWindowPreviewKind: String, CaseIterable {
    /// The Inbox with "Hello Test Task." selected, as the handoff draws it.
    case list
    /// Planned, grouped by date, each row with its list.
    case planned
    /// A list with no tasks.
    case emptyList
    /// 300 lists and 50 contexts: the sidebar shows its search.
    case manyLists
    /// The same, on the Contexts side, with a context shown.
    case manyContexts
    /// Search's results, with the field in the toolbar.
    case search
    /// The calendar, which keeps the toolbar's title, with the fake events (5.26).
    case calendar
    /// The calendar's week: events on the timeline beside timed tasks (5.26).
    case calendarWeek
    /// Today, with the Schedule strip above its tasks (5.26).
    case today
    /// The Inbox with Priority: High on and the filter popover open (5.13).
    case filterPopover
    /// Work, 12 statuses, with the popover open: the Status group wraps.
    case filterManyStatuses
    /// Personal, TODO and DONE only, with the popover open: no Status group.
    case filterTwoStatuses
    /// Work filtered by status, priority and context: quick chips and capsules.
    case filtered
    /// Personal filtered to nothing: the row that offers to clear it.
    case filteredToNothing
    /// The Inbox sorted by title, A–Z (5.20): the Sort button lit and its capsule.
    case sorted
    /// Work filtered by priority and sorted by due date: both capsules.
    case sortedAndFiltered
}

extension PreviewModels {
    /// Shows the preview's view once its data is in.
    static func show(_ kind: MainWindowPreviewKind, in models: ReadyModels) async {
        switch kind {
        case .list:
            for _ in 0..<200 where models.lists.lists.isEmpty { try? await Task.sleep(for: .milliseconds(10)) }
            if case .list = models.navigation.selection {} else if let inbox = models.lists.lists.first(where: \.isInbox) {
                models.navigation.go(to: .list(inbox.id))
            }
            for _ in 0..<200 where models.taskList.contents == nil { try? await Task.sleep(for: .milliseconds(10)) }
            models.navigation.selectedTaskId = models.taskList.contents?.open
                .first { $0.task.title == "Hello Test Task." }?.task.id
            models.navigation.showsInspector = true
        case .planned:
            models.navigation.go(to: .planned)
        case .emptyList:
            for _ in 0..<200 where models.lists.lists.count < PreviewData.lists.count {
                try? await Task.sleep(for: .milliseconds(10))
            }
            if let wishlist = models.lists.lists.first(where: { $0.name == "Wishlist" }) {
                models.navigation.go(to: .list(wishlist.id))
            }
        case .search:
            models.search.begin()
            models.search.query = "re"
        case .calendar:
            models.calendar.mode = .month
            models.navigation.go(to: .calendar)
        case .calendarWeek:
            await addTimedTasks(to: models)
            models.calendar.mode = .week
            models.navigation.go(to: .calendar)
        case .today:
            models.navigation.go(to: .today)
        case .filterPopover, .filterManyStatuses, .filterTwoStatuses, .filtered, .filteredToNothing:
            await showFiltered(kind, in: models)
        case .sorted, .sortedAndFiltered:
            await showSorted(kind, in: models)
        case .manyLists, .manyContexts:
            try? await addMany(to: models)
            if kind == .manyContexts, let context = models.contexts.summaries.first(where: { $0.context.name == "home" }) {
                models.navigation.go(to: .context(context.context.id))
            } else {
                models.navigation.go(to: .planned)
            }
        }
    }

    /// A list with a filter on, and for some kinds its popover open.
    private static func showFiltered(_ kind: MainWindowPreviewKind, in models: ReadyModels) async {
        for _ in 0..<200 where models.lists.lists.count < PreviewData.lists.count || models.contexts.summaries.isEmpty {
            try? await Task.sleep(for: .milliseconds(10))
        }
        let name = switch kind {
        case .filterPopover: "Inbox"
        case .filterManyStatuses, .filtered: "Work"
        default: "Personal"
        }
        guard let list = models.lists.lists.first(where: { $0.name == name }) else { return }
        models.navigation.go(to: .list(list.id))
        models.taskList.show(list.id)
        for _ in 0..<200 where models.taskList.contents?.list.id != list.id || models.dateViews.filterDays == nil {
            try? await Task.sleep(for: .milliseconds(10))
        }
        guard let contents = models.taskList.contents else { return }
        func statuses(_ names: String...) -> Set<String> {
            Set(contents.statuses.filter { names.contains($0.name) }.map(\.id))
        }
        func contexts(_ names: String...) -> Set<String> {
            Set(models.contexts.summaries.filter { names.contains($0.context.name) }.map(\.context.id))
        }
        let filter = switch kind {
        case .filterPopover:
            TaskFilter(statusIds: [], due: nil, contextIds: [], priority: .high)
        case .filtered:
            TaskFilter(statusIds: statuses("ONGOING", "REVIEW", "BLOCKED"), due: nil, contextIds: contexts("office"), priority: .high)
        case .filteredToNothing:
            TaskFilter(statusIds: [], due: .overdue, contextIds: contexts("home"), priority: nil)
        default:
            TaskFilter.companion.NONE
        }
        models.taskList.setFilter(filter)
        switch kind {
        case .filterPopover, .filterManyStatuses, .filterTwoStatuses: models.navigation.showsFilter = true
        default: break
        }
    }

    /// A list with a sort on, and for one kind a filter too (5.20).
    private static func showSorted(_ kind: MainWindowPreviewKind, in models: ReadyModels) async {
        for _ in 0..<200 where models.lists.lists.count < PreviewData.lists.count {
            try? await Task.sleep(for: .milliseconds(10))
        }
        let name = kind == .sorted ? "Inbox" : "Work"
        guard let list = models.lists.lists.first(where: { $0.name == name }) else { return }
        models.navigation.go(to: .list(list.id))
        models.taskList.show(list.id)
        for _ in 0..<200 where models.taskList.contents?.list.id != list.id || models.dateViews.filterDays == nil {
            try? await Task.sleep(for: .milliseconds(10))
        }
        if kind == .sorted {
            models.taskList.setSort(TaskSort.companion.of(by: .title))
            models.taskList.showsCompleted = true
        } else {
            models.taskList.setSort(TaskSort.companion.of(by: .dueDate))
            models.taskList.setFilter(TaskFilter(statusIds: [], due: nil, contextIds: [], priority: .high))
        }
    }

    /// Timed tasks today and tomorrow, beside the fake events, for the week (5.26).
    private static func addTimedTasks(to models: ReadyModels) async {
        for _ in 0..<200 where models.lists.lists.isEmpty { try? await Task.sleep(for: .milliseconds(10)) }
        guard let inbox = models.lists.lists.first(where: \.isInbox) else { return }
        let tasks: [(String, Kotlinx_datetimeLocalDate, Kotlinx_datetimeLocalTime)] = [
            ("Send the agenda", PreviewData.today, PreviewData.time(9, 30)),
            ("Book a table", PreviewData.today, PreviewData.time(15, 15)),
            ("Pack", PreviewData.day(1), PreviewData.time(8, 0)),
        ]
        for (title, date, time) in tasks {
            _ = try? await models.data.tasks.create(listId: inbox.id, draft: TaskDraft(
                title: title, priority: .none, dueDate: date, dueTime: time, reminder: nil, rrule: nil,
                repeatFrom: .due, notesMd: nil
            ))
        }
    }

    /// Lists and contexts up to 300 and 50, named in order.
    static func addMany(to models: ReadyModels, lists: Int = 300, contexts: Int = 50) async throws {
        for _ in 0..<200 where models.lists.lists.count < PreviewData.lists.count {
            try? await Task.sleep(for: .milliseconds(10))
        }
        let data = models.data
        let colors = ListColor.allCases
        for index in models.lists.lists.count..<lists {
            _ = try await data.lists.create(name: String(format: "Project %03d", index), color: colors[index % colors.count], icon: nil)
        }
        for index in models.contexts.summaries.count..<contexts {
            _ = try await data.contexts.create(name: String(format: "place-%02d", index))
        }
        for _ in 0..<300 where models.lists.lists.count < lists || models.contexts.summaries.count < contexts {
            try? await Task.sleep(for: .milliseconds(10))
        }
    }
}

struct MainWindowPreview: View {
    let kind: MainWindowPreviewKind

    var body: some View {
        WithPreviewModels { models in
            MainView(models: models).task { await PreviewModels.show(kind, in: models) }
        }
        .frame(width: 1280, height: 800)
    }
}

#Preview("Main window: a list") { MainWindowPreview(kind: .list) }
#Preview("Main window: Planned") { MainWindowPreview(kind: .planned) }
#Preview("Main window: an empty list") { MainWindowPreview(kind: .emptyList) }
#Preview("Main window: 300 lists") { MainWindowPreview(kind: .manyLists) }
#Preview("Main window: 50 contexts") { MainWindowPreview(kind: .manyContexts) }
#Preview("Main window: search") { MainWindowPreview(kind: .search) }
#Preview("Main window: calendar") { MainWindowPreview(kind: .calendar) }
#Preview("Main window: week") { MainWindowPreview(kind: .calendarWeek) }
#Preview("Main window: Today") { MainWindowPreview(kind: .today) }
#Preview("Main window: filter popover") { MainWindowPreview(kind: .filterPopover) }
#Preview("Main window: filtered") { MainWindowPreview(kind: .filtered) }
#Preview("Main window: filtered to nothing") { MainWindowPreview(kind: .filteredToNothing) }
#Preview("Main window: sorted") { MainWindowPreview(kind: .sorted) }
#endif
