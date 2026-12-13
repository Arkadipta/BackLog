import BackLogCore
import Foundation
import Observation

/// This Mac's settings, kept in UserDefaults. They don't sync.
@MainActor @Observable
final class AppSettings {
    private enum Key {
        static let dateOrder = "dateOrder"
        static let defaultListId = "defaultListId"
        static let syncWorkerUrl = "syncWorkerUrl"
        static let dockIcon = "dockIcon"
    }

    /// Where these live; the calendar keeps its month or week there too (5.1).
    @ObservationIgnored let defaults: UserDefaults

    /// How `5/12` is read.
    var dateOrder: DateOrder {
        didSet { defaults.set(dateOrder == .monthDay ? "monthDay" : "dayMonth", forKey: Key.dateOrder) }
    }

    /// Where quick-add puts a task with no `+list`; nil is the Inbox.
    var defaultListId: String? {
        didSet { defaults.set(defaultListId, forKey: Key.defaultListId) }
    }

    /// The sync Worker's address once this Mac is paired (3.5). The secret is
    /// in the Keychain.
    var syncWorkerUrl: String? {
        didSet { defaults.set(syncWorkerUrl, forKey: Key.syncWorkerUrl) }
    }

    /// When BackLog has a Dock icon (D35).
    var dockIcon: DockIcon {
        didSet { defaults.set(dockIcon.rawValue, forKey: Key.dockIcon) }
    }

    init(defaults: UserDefaults) {
        self.defaults = defaults
        dockIcon = defaults.string(forKey: Key.dockIcon).flatMap(DockIcon.init) ?? .always
        syncWorkerUrl = defaults.string(forKey: Key.syncWorkerUrl)
        dateOrder = defaults.string(forKey: Key.dateOrder) == "monthDay" ? .monthDay : .dayMonth
        defaultListId = defaults.string(forKey: Key.defaultListId)
    }

    /// The default list, or the Inbox if it was deleted.
    func defaultList(in lists: [TaskList]) -> TaskList? {
        lists.first { $0.id == defaultListId } ?? lists.first(where: \.isInbox)
    }

    /// What the quick-add parser needs besides the text.
    /// `contextNames` tell an existing context from a new one, for its chip;
    /// saving attaches an existing context of the name either way.
    func quickAddContext(lists: [TaskList], contextNames: [String] = [], literalRanges: [TextSpan] = []) -> QuickAddContext {
        QuickAddContext(
            timeZone: Kotlinx_datetimeTimeZone.companion.currentSystemDefault(),
            dateOrder: dateOrder,
            listNames: lists.map(\.name),
            contextNames: contextNames,
            literalRanges: literalRanges
        )
    }
}
