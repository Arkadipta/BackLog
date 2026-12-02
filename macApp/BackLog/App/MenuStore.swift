import AppKit
import Combine
import Foundation
import Observation

/// What the menus show now: each command's title and whether it applies,
/// and the lists Cmd+4 to Cmd+9 go to.
struct MenuState: Equatable {
    var titles: [Command: String] = [:]
    var enabled: Set<Command> = []
    var lists: [Command] = []

    @MainActor
    init(_ models: ReadyModels?) {
        guard let models else { return }
        lists = models.lists.lists.prefix(6).map { .go(.list($0.id)) }
        let context = models.commandContext
        for command in Command.all + lists {
            titles[command] = models.title(of: command, in: context)
            if models.canPerform(command, in: context) { enabled.insert(command) }
        }
    }
}

/// Keeps `MenuState` current for the menu bar. SwiftUI doesn't redraw a
/// `Commands` body, or the views in it, when an `@Observable` model changes,
/// but it does follow an `ObservableObject`. This recomputes the state
/// whenever anything it read changes.
@MainActor
final class MenuStore: ObservableObject {
    @Published private(set) var state = MenuState(nil)
    private var scheduled = false

    func track(_ app: AppModel) {
        scheduled = false
        let next = withObservationTracking {
            MenuState(app.ready)
        } onChange: { [weak self] in
            // Called before the change lands; read again once it has.
            Task { @MainActor in self?.schedule(app) }
        }
        guard next != state else { return }
        state = next
        // SwiftUI writes a menu's items only when AppKit asks its delegate,
        // which it does on opening the menu but not when looking for a key
        // equivalent. Without this, a shortcut uses whatever the menu held
        // when it was last opened: Cmd+K stays disabled from before the
        // database opened, and Cmd+5 misses a list added since.
        DispatchQueue.main.async { Self.refreshMenus() }
    }

    private static func refreshMenus() {
        for item in NSApp?.mainMenu?.items ?? [] {
            guard let menu = item.submenu else { continue }
            menu.delegate?.menuNeedsUpdate?(menu)
        }
    }

    private func schedule(_ app: AppModel) {
        guard !scheduled else { return }
        scheduled = true
        Task { @MainActor in self.track(app) }
    }
}
