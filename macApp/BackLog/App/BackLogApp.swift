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
            InspectorCommands()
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
