import SwiftUI

@main
struct BackLogApp: App {
    @State private var app = AppModel()

    var body: some Scene {
        Window("BackLog", id: "main") {
            RootView()
                .environment(app)
                .frame(minWidth: 720, minHeight: 420)
        }
        .defaultSize(width: 1080, height: 680)
        .commands {
            SidebarCommands()
            CommandGroup(after: .sidebar) {
                // In place of InspectorCommands, whose shortcut is Ctrl+Cmd+I (spec: Cmd+I).
                Button(app.ready?.navigation.showsInspector == true ? "Hide Inspector" : "Show Inspector") {
                    app.ready?.navigation.showsInspector.toggle()
                }
                .keyboardShortcut("i")
                .disabled(app.ready == nil)
            }
            CommandGroup(after: .textEditing) {
                Button("Search Tasks…") { app.ready?.search.begin() }
                    .keyboardShortcut("f")
                    .disabled(app.ready == nil)
            }
            CommandGroup(replacing: .newItem) {
                Button("New List…") { app.ready?.lists.startCreating() }
                    .keyboardShortcut("n", modifiers: [.command, .shift])
                    .disabled(app.ready == nil)
            }
        }

        Settings {
            SettingsView()
                .environment(app)
        }
    }
}
