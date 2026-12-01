import Observation

/// A row of the sidebar.
enum SidebarItem: Hashable {
    case today
    case planned
    case calendar
    case list(String)
}

/// What the main window shows.
@MainActor @Observable
final class NavigationModel {
    /// Nil only while the sidebar has no selection.
    var selection: SidebarItem? = .today
    var showsInspector = false
}
