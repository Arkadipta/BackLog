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
        .sheet(isPresented: $navigation.showsPalette) { PaletteView(models: models) }
        // Writes register their inverses with the window's undo manager (D15),
        // so Edit › Undo names them and text fields keep their own undo.
        .onChange(of: undoManager, initial: true) { _, manager in models.undo.manager = manager }
        .onAppear { navigation.wantsListFocus = true }
        .alert("Couldn’t undo that", isPresented: isPresent($undo.errorMessage), presenting: undo.errorMessage) { _ in
            Button("OK") {}
        } message: { Text($0) }
    }
}

/// The view the sidebar selected. The calendar is task 5.1.
private struct MiddleColumn: View {
    let models: ReadyModels

    var body: some View {
        @Bindable var tasks = models.tasks
        content
            .onChange(of: models.navigation.selection) {
                tasks.endEditing()
                models.navigation.fieldEditor = nil
                models.search.end()
            }
            .toolbar {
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
                    ? "“\(offer.title)” is done, but one of its sub-tasks is still open."
                    : "“\(offer.title)” is done, but \(offer.openCount) of its sub-tasks are still open.")
            }
            .alert("That didn’t work", isPresented: isPresent($tasks.errorMessage), presenting: tasks.errorMessage) { _ in
                Button("OK") {}
            } message: { Text($0) }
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
        case nil:
            placeholder("BackLog", systemImage: "checklist", note: "Choose a list in the sidebar.")
        }
    }

    private func placeholder(_ title: String, systemImage: String, note: String) -> some View {
        ContentUnavailableView(title, systemImage: systemImage, description: Text(note))
            .navigationTitle(title)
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
