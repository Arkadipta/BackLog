import Foundation
import Observation

/// A row of the sidebar.
enum SidebarItem: Hashable {
    case today
    case planned
    case calendar
    case list(String)
    /// A context's view (D31).
    case context(String)
}

/// A D, R, E, P, M or C popover, on a task's row.
struct FieldEditor: Identifiable, Equatable {
    let kind: FieldKind
    let taskId: String

    var id: String { kind.rawValue + ":" + taskId }
}

/// What the main window shows.
@MainActor @Observable
final class NavigationModel {
    /// Nil only while the sidebar has no selection.
    var selection: SidebarItem? = .today {
        didSet {
            if selection != oldValue {
                selectedTaskId = nil
                allClear = nil
            }
        }
    }
    /// The view showing the all clear (D42), until it's left or gets a task.
    var allClear: SidebarItem?
    /// The selected row of the middle column: a task or a sub-task.
    var selectedTaskId: String?
    var showsInspector = false
    /// The sidebar's Lists | Contexts picker (5.11).
    var sidebarSection = SidebarSection.lists
    /// A row to scroll to once it's shown; the task list clears it.
    var revealTaskId: String?

    /// The open field popover, if any.
    var fieldEditor: FieldEditor?
    /// Cmd+K.
    var showsPalette = false
    /// The list's filter popover, from the toolbar or ⇧⌘F (5.13).
    var showsFilter = false
    /// Set to put the keyboard focus in the task list, which clears it once
    /// it has. The keys of the main window act there.
    var wantsListFocus = false
    /// Where the selection goes once a completed, deleted or moved task
    /// leaves the list. The task list applies it at its next change of rows.
    @ObservationIgnored var selectionAfterRemoval: (removed: String, next: String)?
    /// A short message under the task list, such as why Tab didn't indent.
    private(set) var notice: String?

    @ObservationIgnored private var noticeTimer: Task<Void, Never>?

    /// Shows the sidebar item, with the keyboard in its task list.
    func go(to item: SidebarItem) {
        selection = item
        wantsListFocus = true
    }

    /// Shows `text` for a few seconds.
    func show(notice text: String) {
        notice = text
        noticeTimer?.cancel()
        noticeTimer = Task { [weak self] in
            try? await Task.sleep(for: .seconds(4))
            guard !Task.isCancelled else { return }
            self?.notice = nil
        }
    }

    func clearNotice() {
        noticeTimer?.cancel()
        notice = nil
    }
}
