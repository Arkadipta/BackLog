import BackLogCore
import Foundation
import Observation

/// This Mac's settings, kept in UserDefaults. They don't sync.
@MainActor @Observable
final class AppSettings {
    private enum Key {
        static let dateOrder = "dateOrder"
        static let defaultListId = "defaultListId"
    }

    @ObservationIgnored private let defaults: UserDefaults

    /// How `5/12` is read.
    var dateOrder: DateOrder {
        didSet { defaults.set(dateOrder == .monthDay ? "monthDay" : "dayMonth", forKey: Key.dateOrder) }
    }

    /// Where quick-add puts a task with no `@list`; nil is the Inbox.
    var defaultListId: String? {
        didSet { defaults.set(defaultListId, forKey: Key.defaultListId) }
    }

    init(defaults: UserDefaults) {
        self.defaults = defaults
        dateOrder = defaults.string(forKey: Key.dateOrder) == "monthDay" ? .monthDay : .dayMonth
        defaultListId = defaults.string(forKey: Key.defaultListId)
    }

    /// The default list, or the Inbox if it was deleted.
    func defaultList(in lists: [TaskList]) -> TaskList? {
        lists.first { $0.id == defaultListId } ?? lists.first(where: \.isInbox)
    }

    /// What the quick-add parser needs besides the text.
    func quickAddContext(lists: [TaskList], literalRanges: [TextSpan] = []) -> QuickAddContext {
        QuickAddContext(
            timeZone: Kotlinx_datetimeTimeZone.companion.currentSystemDefault(),
            dateOrder: dateOrder,
            listNames: lists.map(\.name),
            literalRanges: literalRanges
        )
    }
}
