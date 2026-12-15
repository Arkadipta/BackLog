import AppKit
import SwiftUI

@main
struct BackLogApp: App {
    @NSApplicationDelegateAdaptor private var delegate: AppDelegate

    private var app: AppModel { delegate.app }

    var body: some Scene {
        Window("BackLog", id: "main") {
            RootView()
                .environment(app)
                .followsReduceMotion()
                .frame(minWidth: 720, minHeight: 420)
        }
        .defaultSize(width: 1080, height: 680)
        .commands { MainCommands(app: app, store: app.menu) }

        Settings {
            SettingsView()
                .environment(app)
                .followsReduceMotion()
        }

        MenuBarExtra {
            MenuBarView(app: app)
                .followsReduceMotion()
        } label: {
            MenuBarLabel(app: app)
        }
        .menuBarExtraStyle(.window)
    }
}

/// The menu bar's commands (spec, Main window keys). Keys without Cmd (N,
/// which is also ⌘N here, Space, which is also ⌘↩, Tab, D, R, E, P, M, C, S, J, K) are handled by the task list, since a
/// menu key equivalent would take them from text fields too; their items
/// are here without a key, and the palette shows every key.
private struct MainCommands: Commands {
    let app: AppModel
    @ObservedObject var store: MenuStore

    private var models: ReadyModels? { app.ready }
    private var menu: MenuState { store.state }

    var body: some Commands {
        SidebarCommands()
        CommandGroup(after: .sidebar) {
            // In place of InspectorCommands, whose shortcut is Ctrl+Cmd+I (spec: Cmd+I).
            item(.toggleInspector, key: "i")
            Divider()
            item(.calendarMode(.month), key: "m", modifiers: [.command, .control])
            item(.calendarMode(.week), key: "w", modifiers: [.command, .control])
            item(.calendarCompleted, key: "h", modifiers: [.command, .control])
            Divider()
            Button("Command Palette…") { models?.navigation.showsPalette = true }
                .keyboardShortcut("k")
                .disabled(models == nil)
        }
        CommandGroup(after: .textEditing) {
            item(.search, key: "f")
            // A list's filter (5.13, D43).
            item(.filter, key: "f", modifiers: [.command, .shift])
            item(.clearFilter)
        }
        CommandGroup(replacing: .newItem) {
            item(.newTask, key: "n")
            item(.newList, key: "n", modifiers: [.command, .shift])
            item(.newContext)
        }
        CommandMenu("Task") {
            // Space in the list; ⌘↩ anywhere, the inspector's Mark Done (D43).
            // Quick-add's fields take ⌘↩ first, as Add and Show.
            item(.complete, key: .return)
            item(.rename)
            item(.addSubtask)
            Divider()
            ForEach(FieldKind.allCases) { kind in item(.field(kind)) }
            Divider()
            item(.status(forward: true))
            item(.status(forward: false))
            Divider()
            item(.indent)
            item(.outdent)
            // Cmd+Up, Cmd+Down and Cmd+Backspace also edit text, so in a text
            // field they do that instead.
            item(.moveUp, key: .upArrow, text: #selector(NSResponder.moveToBeginningOfDocument(_:)))
            item(.moveDown, key: .downArrow, text: #selector(NSResponder.moveToEndOfDocument(_:)))
            Divider()
            item(.delete, key: .delete, text: #selector(NSResponder.deleteToBeginningOfLine(_:)))
        }
        CommandMenu("Go") {
            item(.go(.today), key: "1")
            item(.go(.planned), key: "2")
            item(.go(.calendar), key: "3")
            if !menu.lists.isEmpty {
                Divider()
                ForEach(Array(menu.lists.enumerated()), id: \.offset) { index, command in
                    item(command, key: KeyEquivalent(Character(String(index + 4))))
                }
            }
        }
    }

    /// A command's menu item, enabled when it applies. With `text`, the key
    /// sends that action instead while a text field is being edited.
    private func item(
        _ command: Command, key: KeyEquivalent? = nil, modifiers: EventModifiers = .command, text: Selector? = nil
    ) -> some View {
        let button = Button(menu.titles[command] ?? "") {
            if let text, let editor = NSApp.keyWindow?.firstResponder as? NSText {
                editor.doCommand(by: text)
            } else {
                models?.perform(command)
            }
        }
        .disabled(!menu.enabled.contains(command))
        return Group {
            if let key { button.keyboardShortcut(key, modifiers: modifiers) } else { button }
        }
    }
}
