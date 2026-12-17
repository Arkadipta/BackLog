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
        static let syncFolderBookmark = "syncFolderBookmark"
        static let syncTransport = "syncTransport"
        static let dockIcon = "dockIcon"
        static let listFilters = "listFilters"
        static let listSorts = "listSorts"
        static let allClear = "allClear"
        static let showsEvents = "showsEvents"
        static let hidesEndedEvents = "hidesEndedEvents"
        static let hidesDeclinedEvents = "hidesDeclinedEvents"
        static let hiddenCalendarIds = "hiddenCalendarIds"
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

    /// The Syncthing folder (6.3), as a security-scoped bookmark, so the
    /// sandbox lets BackLog back in after a relaunch. Kept while syncing
    /// through the Worker, so switching back needs no picking.
    var syncFolderBookmark: Data? {
        didSet { defaults.set(syncFolderBookmark, forKey: Key.syncFolderBookmark) }
    }

    /// The transport this Mac syncs through (6.3): `cloudflare` or
    /// `syncthing`, as `SyncTransportKind` names them; nil when not syncing.
    /// A Mac paired before 6.3 has only `syncWorkerUrl`, which means Cloudflare.
    var syncTransport: String? {
        didSet { defaults.set(syncTransport, forKey: Key.syncTransport) }
    }

    /// When BackLog has a Dock icon (D35).
    var dockIcon: DockIcon {
        didSet { defaults.set(dockIcon.rawValue, forKey: Key.dockIcon) }
    }

    /// Each list's filter (5.13, D43), by list id, as `TaskFilter.encode`
    /// wrote it. A list without one isn't here. Kept per profile, as every
    /// setting is, and never synced.
    private(set) var listFilters: [String: String] {
        didSet { defaults.set(listFilters, forKey: Key.listFilters) }
    }

    /// The list's filter as stored: it may still name a status the list no
    /// longer uses, or a deleted context (`TaskFilter.within` drops those).
    func filter(forList id: String) -> TaskFilter {
        TaskFilter.companion.decode(text: listFilters[id])
    }

    /// Keeps `filter` for the list; one that's off is removed.
    func setFilter(_ filter: TaskFilter, forList id: String) {
        listFilters[id] = filter.isOn ? filter.encode() : nil
    }

    /// Each list's sort (5.20, D46), by list id, as `TaskSort.encode` wrote
    /// it, next to the filters. A list in manual order isn't here. Kept per
    /// profile and never synced.
    private(set) var listSorts: [String: String] {
        didSet { defaults.set(listSorts, forKey: Key.listSorts) }
    }

    /// The list's sort; anything unreadable is Manual.
    func sort(forList id: String) -> TaskSort {
        TaskSort.companion.decode(text: listSorts[id])
    }

    /// Keeps `sort` for the list; Manual is removed.
    func setSort(_ sort: TaskSort, forList id: String) {
        listSorts[id] = sort.isManual ? nil : sort.encode()
    }

    /// Show calendar events (D51, 5.26): this Mac's own calendars' events in
    /// the calendar and Today's strip. Off until turned on in Settings.
    var showsEvents: Bool {
        didSet { defaults.set(showsEvents, forKey: Key.showsEvents) }
    }

    /// Today's strip drops a timed event once it ends, instead of fading it (D51).
    var hidesEndedEvents: Bool {
        didSet { defaults.set(hidesEndedEvents, forKey: Key.hidesEndedEvents) }
    }

    /// Events you've declined don't show anywhere (D51).
    var hidesDeclinedEvents: Bool {
        didSet { defaults.set(hidesDeclinedEvents, forKey: Key.hidesDeclinedEvents) }
    }

    /// The calendars turned off in Settings, by the OS's id. The hidden ones
    /// are kept, not the shown, so a calendar added later shows (D51).
    var hiddenCalendarIds: Set<String> {
        didSet { defaults.set(hiddenCalendarIds.sorted(), forKey: Key.hiddenCalendarIds) }
    }

    /// Whether `screen` may show the all clear now (D42): once a day for
    /// each view, counted on this Mac. Claiming it uses today's turn.
    func claimAllClear(screen: String, today: Kotlinx_datetimeLocalDate) -> Bool {
        guard let record = AllClearRecord.claim(
            defaults.string(forKey: Key.allClear), screen: screen, today: today.description()
        ) else { return false }
        defaults.set(record, forKey: Key.allClear)
        return true
    }

    init(defaults: UserDefaults) {
        self.defaults = defaults
        listFilters = defaults.dictionary(forKey: Key.listFilters) as? [String: String] ?? [:]
        listSorts = defaults.dictionary(forKey: Key.listSorts) as? [String: String] ?? [:]
        showsEvents = defaults.bool(forKey: Key.showsEvents)
        hidesEndedEvents = defaults.bool(forKey: Key.hidesEndedEvents)
        hidesDeclinedEvents = defaults.bool(forKey: Key.hidesDeclinedEvents)
        hiddenCalendarIds = Set(defaults.stringArray(forKey: Key.hiddenCalendarIds) ?? [])
        dockIcon = defaults.string(forKey: Key.dockIcon).flatMap(DockIcon.init) ?? .always
        syncWorkerUrl = defaults.string(forKey: Key.syncWorkerUrl)
        syncFolderBookmark = defaults.data(forKey: Key.syncFolderBookmark)
        syncTransport = defaults.string(forKey: Key.syncTransport)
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
