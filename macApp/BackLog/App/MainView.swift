import SwiftUI

/// Sidebar, middle column, and inspector (spec, Mac app › Three surfaces).
struct MainView: View {
    let models: ReadyModels
    @Environment(\.undoManager) private var undoManager

    var body: some View {
        @Bindable var navigation = models.navigation
        @Bindable var undo = models.undo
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
                        // Wide enough by default for the notes preview to sit beside the editor.
                        .inspectorColumnWidth(min: 260, ideal: 420, max: 720)
                        .toolbar {
                            ToolbarItem {
                                Button("Inspector", systemImage: "sidebar.right") { navigation.showsInspector.toggle() }
                                    .help("Show or hide the inspector")
                            }
                        }
                }
        }
        .sheet(isPresented: $navigation.showsPalette) { PaletteView(models: models) }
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

/// The view the sidebar selected. The calendar is task 5.1.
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
                titleIcon
                ToolbarItem {
                    Button("Search", systemImage: "magnifyingglass") { models.search.begin() }
                        .help("Search all lists (⌘F)")
                }
            }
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

    /// The view's icon, left of its title: `navigationTitle` takes only text
    /// on macOS 14. macOS 26 would put it on glass, like a button.
    @ToolbarContentBuilder
    private var titleIcon: some ToolbarContent {
        if #available(macOS 26.0, *) {
            ToolbarItem(placement: .navigation) { TitleIcon(models: models) }
                .sharedBackgroundVisibility(.hidden)
        } else {
            ToolbarItem(placement: .navigation) { TitleIcon(models: models) }
        }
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
            placeholder("Calendar", systemImage: "calendar", note: "The calendar comes in a later version.")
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

/// The toolbar's band, shown in every view (dogfood.md item 7). Left to
/// itself, macOS 26 and later leave it off over a list scrolled to the top in
/// the key window, but draw it over Today's and Planned's pinned headers, over
/// the calendar's placeholder and in every inactive window. The hard top edge
/// effect draws it always.
private struct ToolbarBackground: ViewModifier {
    func body(content: Content) -> some View {
        if #available(macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.hard, for: .top)
        } else {
            content
        }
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
