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
    var selection: SidebarItem? = .today {
        didSet { if selection != oldValue { selectedTaskId = nil } }
    }
    /// The selected row of the middle column: a task or a sub-task.
    var selectedTaskId: String?
    var showsInspector = false
    /// A row to scroll to once it's shown; the task list clears it.
    var revealTaskId: String?
}
