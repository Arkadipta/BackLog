import BackLogCore
import SwiftUI

/// A view's symbol and colour, the same in the sidebar, beside the window's
/// title (2.11) and in the menu bar's window (2.12).
struct ViewIcon: Equatable {
    let symbol: String
    let color: Color

    /// The handoff's tiles: Today blue, Planned purple.
    static let today = ViewIcon(symbol: "sun.max", color: .blue)
    static let planned = ViewIcon(symbol: "calendar.badge.clock", color: .purple)
    static let calendar = ViewIcon(symbol: "calendar", color: .accentColor)
    static let context = ViewIcon(symbol: "at", color: Color.context)
    static let search = ViewIcon(symbol: "magnifyingglass", color: .secondary)

    static func list(_ list: TaskList) -> ViewIcon {
        ViewIcon(symbol: list.symbolName, color: list.color.color)
    }
}

extension ReadyModels {
    /// The icon of what the middle column shows; nil when it shows nothing.
    var viewIcon: ViewIcon? {
        if search.isActive { return .search }
        return navigation.selection.flatMap(icon(of:))
    }

    /// Nil for a list or a context that's gone.
    func icon(of item: SidebarItem) -> ViewIcon? {
        switch item {
        case .today: .today
        case .planned: .planned
        case .calendar: .calendar
        case .list(let id): lists.list(id).map(ViewIcon.list)
        case .context(let id): contexts.context(id) == nil ? nil : .context
        }
    }
}
