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

/// A placeholder for each view until 2.2 (lists, Today, Planned) and 5.1 (Calendar).
private struct MiddleColumn: View {
    let models: ReadyModels

    var body: some View {
        switch models.navigation.selection {
        case .today:
            placeholder("Today", systemImage: "sun.max")
        case .planned:
            placeholder("Planned", systemImage: "calendar.badge.clock")
        case .calendar:
            placeholder("Calendar", systemImage: "calendar", note: "The calendar comes in a later version.")
        case .list(let id):
            if let list = models.lists.list(id) {
                placeholder(list.name, systemImage: list.symbolName)
            } else {
                Color.clear
            }
        case nil:
            placeholder("BackLog", systemImage: "checklist", note: "Choose a list in the sidebar.")
        }
    }

    private func placeholder(_ title: String, systemImage: String, note: String = "Tasks will appear here.") -> some View {
        ContentUnavailableView(title, systemImage: systemImage, description: Text(note))
            .navigationTitle(title)
    }
}
