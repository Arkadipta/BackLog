import BackLogCore
import SwiftUI

/// A view's symbol and colour, the same in the sidebar and beside the
/// window's title (2.11).
struct ViewIcon: Equatable {
    let symbol: String
    let color: Color

    static let today = ViewIcon(symbol: "sun.max", color: .accentColor)
    static let planned = ViewIcon(symbol: "calendar.badge.clock", color: .accentColor)
    static let calendar = ViewIcon(symbol: "calendar", color: .accentColor)
    static let context = ViewIcon(symbol: "at", color: QuickAddChip.Tint.context.color)
    static let search = ViewIcon(symbol: "magnifyingglass", color: .secondary)

    static func list(_ list: TaskList) -> ViewIcon {
        ViewIcon(symbol: list.symbolName, color: list.color.color)
    }
}

extension ReadyModels {
    /// The icon of what the middle column shows; nil when it shows nothing.
    var viewIcon: ViewIcon? {
        if search.isActive { return .search }
        switch navigation.selection {
        case .today: return .today
        case .planned: return .planned
        case .calendar: return .calendar
        case .list(let id): return lists.list(id).map(ViewIcon.list)
        case .context(let id): return contexts.context(id) == nil ? nil : .context
        case nil: return nil
        }
    }
}
