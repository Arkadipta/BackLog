import SwiftUI

/// Sidebar, middle column, and inspector (spec, Mac app › Three surfaces).
struct MainView: View {
    let models: ReadyModels

    var body: some View {
        @Bindable var navigation = models.navigation
        NavigationSplitView {
            SidebarView(models: models)
                .navigationSplitViewColumnWidth(min: 180, ideal: 230, max: 340)
        } detail: {
            MiddleColumn(models: models)
        }
        .inspector(isPresented: $navigation.showsInspector) {
            // The inspector is task 2.3.
            ContentUnavailableView("No task selected", systemImage: "sidebar.right")
                .inspectorColumnWidth(min: 240, ideal: 300, max: 460)
                .toolbar {
                    ToolbarItem {
                        Button("Inspector", systemImage: "sidebar.right") { navigation.showsInspector.toggle() }
                            .help("Show or hide the inspector")
                    }
                }
        }
    }
}

/// The view the sidebar selected. The calendar is task 5.1.
private struct MiddleColumn: View {
    let models: ReadyModels

    var body: some View {
        @Bindable var tasks = models.tasks
        content
            .onChange(of: models.navigation.selection) { tasks.endEditing() }
            .confirmationDialog(
                "Complete the sub-tasks too?",
                isPresented: isPresent($tasks.subtaskOffer),
                presenting: tasks.subtaskOffer
            ) { offer in
                Button(offer.openCount == 1 ? "Complete Sub-task" : "Complete \(offer.openCount) Sub-tasks") {
                    Task { await tasks.accept(offer) }
                }
                Button("Leave Open", role: .cancel) {}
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
