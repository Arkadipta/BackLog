import BackLogCore
import Foundation
import Observation

/// The calendar in the middle column (5.1): a month grid or a week, the day
/// and the task selected in it, and the tasks of the days on screen.
///
/// Days are epoch days (`LocalDate.toEpochDays()`), so stepping is plain
/// arithmetic and never passes through a time zone: due dates float (D6).
@MainActor @Observable
final class CalendarModel {
    enum Mode: String, CaseIterable, Identifiable {
        case month, week

        var id: String { rawValue }
        var title: String { self == .month ? "Month" : "Week" }
    }

    /// Month or week; kept across launches.
    var mode: Mode {
        didSet {
            defaults.set(mode.rawValue, forKey: Key.mode)
            refresh()
        }
    }

    /// Whether completed tasks show; kept across launches.
    var showsCompleted: Bool {
        didSet {
            defaults.set(showsCompleted, forKey: Key.showsCompleted)
            refresh()
        }
    }

    /// The day the keys act on. Nil until the calendar is first shown, when
    /// it becomes today.
    private(set) var selectedDay: Int64?
    /// The selected task on that day: a task's id, or a ghost's entry id.
    /// The main window's selection holds the same task while it's real, so
    /// the inspector and the task commands follow it.
    private(set) var selectedEntryId: String?

    /// The days on screen, once read. They can lag a step behind `range` for
    /// an instant after it moves.
    private(set) var days: [CalendarDay] = []
    /// The days read before `days`, so a month sliding out keeps its tasks (5.3).
    @ObservationIgnored private var previousDays: [CalendarDay] = []

    /// The days `days` covers, once read: the month grid shows these, so a
    /// new month slides in with its tasks already there (5.3).
    var loadedRange: ClosedRange<Int64>? {
        guard let first = days.first?.date.toEpochDays(), let last = days.last?.date.toEpochDays() else { return nil }
        return first...last
    }

    /// Device events on the days on screen (5.26, D51), by `DeviceEventLayout`.
    /// Apart from `days`: nothing that walks a day's entries (keys, drops,
    /// `visibleRows`) can reach one.
    private(set) var eventDays: [EventDay] = []
    /// The events read before `eventDays`, as with `previousDays`.
    @ObservationIgnored private var previousEventDays: [EventDay] = []
    /// The range `eventDays` was read for, or is being read for.
    @ObservationIgnored private var eventRange: ClosedRange<Int64>?
    @ObservationIgnored private var eventRead: Task<Void, Never>?

    private let repository: DateViewRepository
    private let dateViews: DateViewsModel
    private let events: EventsModel?
    private let navigation: NavigationModel
    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private var observation: Task<Void, Never>?
    /// What `observation` reads, so the same range isn't read twice.
    @ObservationIgnored private var observed: (range: ClosedRange<Int64>, completed: Bool)?

    private enum Key {
        static let mode = "calendarMode"
        static let showsCompleted = "calendarShowsCompleted"
    }

    init(
        repository: DateViewRepository, dateViews: DateViewsModel, navigation: NavigationModel, defaults: UserDefaults,
        events: EventsModel? = nil
    ) {
        self.repository = repository
        self.dateViews = dateViews
        self.navigation = navigation
        self.defaults = defaults
        self.events = events
        mode = defaults.string(forKey: Key.mode).flatMap(Mode.init) ?? .month
        showsCompleted = defaults.bool(forKey: Key.showsCompleted)
        events?.whenChanged { [weak self] in self?.reloadEvents() }
        dateViews.whenTimeChanges { [weak self] in self?.reloadEvents() }
    }

    // MARK: - What's on screen

    /// Today, as the shared core has it (D10).
    var today: Int64? { dateViews.currentDate?.toEpochDays() }

    /// The days the grid or the week shows: whole weeks around the selected
    /// day's month, or the selected day's week.
    var range: ClosedRange<Int64>? {
        guard let day = selectedDay else { return nil }
        switch mode {
        case .week:
            let start = CalendarDays.startOfWeek(day)
            return start...(start + 6)
        case .month:
            let first = CalendarDays.firstOfMonth(day)
            let last = CalendarDays.lastOfMonth(day)
            return CalendarDays.startOfWeek(first)...(CalendarDays.startOfWeek(last) + 6)
        }
    }

    /// The day's tasks, if it's on screen.
    func day(_ epochDay: Int64) -> CalendarDay? {
        Self.day(epochDay, in: days) ?? Self.day(epochDay, in: previousDays)
    }

    /// The events on a day, if it's on screen, in D51's order.
    func events(on epochDay: Int64) -> [EventOnDay] {
        (Self.eventDay(epochDay, in: eventDays) ?? Self.eventDay(epochDay, in: previousEventDays))?.events ?? []
    }

    private static func eventDay(_ epochDay: Int64, in days: [EventDay]) -> EventDay? {
        guard let first = days.first?.date.toEpochDays() else { return nil }
        let index = Int(epochDay - first)
        return days.indices.contains(index) ? days[index] : nil
    }

    private static func day(_ epochDay: Int64, in days: [CalendarDay]) -> CalendarDay? {
        guard let first = days.first?.date.toEpochDays() else { return nil }
        let index = Int(epochDay - first)
        return days.indices.contains(index) ? days[index] : nil
    }

    /// The selected task, if it's on the selected day.
    var selectedEntry: CalendarEntry? {
        guard let selectedDay, let id = selectedEntryId else { return nil }
        return day(selectedDay)?.entries.first { $0.id == id }
    }

    /// "December 2026", or the week's span, as the window's subtitle.
    var title: String {
        guard let range else { return "" }
        let style = Date.FormatStyle(timeZone: .gmt)
        switch mode {
        case .month:
            return CalendarDays.date(CalendarDays.firstOfMonth(range.lowerBound + 7)).formatted(style.month(.wide).year())
        case .week:
            let start = CalendarDays.date(range.lowerBound)
            let end = CalendarDays.date(range.upperBound)
            return (start..<end.addingTimeInterval(1)).formatted(.interval.day().month(.abbreviated).year())
        }
    }

    // MARK: - Showing

    /// The calendar is on screen. The first time, it opens on today.
    func show() {
        if selectedDay == nil, let today { selectedDay = today }
        refresh()
    }

    /// The calendar has left the screen.
    func stop() {
        observation?.cancel()
        observation = nil
        observed = nil
        eventRead?.cancel()
        eventRead = nil
        eventRange = nil
    }

    /// Reads the days on screen, if they're not what's being read already.
    /// Today's date isn't known for a moment after launch; `onDateKnown` calls
    /// again once it is.
    func refresh() {
        if selectedDay == nil, let today { selectedDay = today }
        guard let range else { return }
        if eventRange != range { readEvents(range) }
        if let observed, observed.range == range, observed.completed == showsCompleted { return }
        observation?.cancel()
        observed = (range, showsCompleted)
        observation = observe(
            repository.calendarRange(
                from: CalendarDays.local(range.lowerBound), to: CalendarDays.local(range.upperBound),
                showCompleted: showsCompleted
            ),
            for: self
        ) { $0.receive($1) }
    }

    /// The events again, for the same days: they changed, or a setting, the
    /// date or the zone did. Only while the calendar is on screen.
    private func reloadEvents() {
        guard observed != nil, let range else { return }
        readEvents(range)
    }

    private func readEvents(_ range: ClosedRange<Int64>) {
        eventRange = range
        eventRead?.cancel()
        guard let events else { return }
        let zone = EventsModel.zone
        eventRead = Task { [weak self] in
            let read = await events.events(from: range.lowerBound, to: range.upperBound, zone: zone)
            guard let self, !Task.isCancelled else { return }
            previousEventDays = eventDays
            eventDays = DeviceEventLayout.shared.days(
                events: read, from: CalendarDays.local(range.lowerBound), to: CalendarDays.local(range.upperBound), zone: zone
            )
        }
    }

    private func receive(_ days: [CalendarDay]) {
        let index = selectedIndex
        previousDays = self.days
        self.days = days
        keepSelection(near: index)
    }

    // MARK: - Selection

    /// Selects a day, and its first task, or what `entryId` names.
    func select(day: Int64, entry entryId: String? = nil) {
        selectedDay = day
        selectedEntryId = entryId ?? self.day(day)?.entries.first?.id
        syncNavigation()
        refresh()
    }

    /// Arrows: days left and right, weeks up and down.
    func moveSelection(byDays offset: Int64) {
        guard let selectedDay else { return }
        select(day: selectedDay + offset)
    }

    /// T: today, with its first task.
    func goToToday() {
        guard let today else { return }
        select(day: today)
    }

    /// Page Up and Down, and the toolbar's arrows: the same day a month or a
    /// week on, or the month's last day when it's shorter.
    func page(forward: Bool) {
        guard let selectedDay else { return }
        switch mode {
        case .week:
            select(day: selectedDay + (forward ? 7 : -7))
        case .month:
            select(day: CalendarDays.addingMonths(forward ? 1 : -1, to: selectedDay))
        }
    }

    /// J and K: the next or previous task of the selected day. Stops at either end.
    func moveEntrySelection(by offset: Int) {
        guard let selectedDay, let entries = day(selectedDay)?.entries, !entries.isEmpty else { return }
        let index = entries.firstIndex { $0.id == selectedEntryId }.map { $0 + offset } ?? (offset > 0 ? 0 : entries.count - 1)
        selectedEntryId = entries[min(max(index, 0), entries.count - 1)].id
        syncNavigation()
    }

    /// The main window's selection follows a real task; a ghost has none.
    private func syncNavigation() {
        let entry = selectedEntry
        navigation.selectedTaskId = entry?.isGhost == false ? entry?.task.id : nil
        navigation.selectionAfterRemoval = nil
    }

    /// After the days change. The selected task stays selected while it's
    /// on the selected day. One that a key or a drop is moving there keeps
    /// the selection while the write lands. One that's gone (completed with
    /// completed tasks hidden, deleted, moved elsewhere) gives way to the
    /// task now in its place, or the one before.
    private func keepSelection(near index: Int?) {
        guard let selectedDay, let day = day(selectedDay) else { return }
        if let id = selectedEntryId, day.entries.contains(where: { $0.id == id }) {
            if following?.id == id { following = nil }
            return syncNavigation()
        }
        if let following, following.id == selectedEntryId, following.to == selectedDay { return }
        following = nil
        let entries = day.entries
        selectedEntryId = entries.isEmpty ? nil : entries[min(index ?? 0, entries.count - 1)].id
        syncNavigation()
    }

    /// Where the selected task sits in its day.
    private var selectedIndex: Int? {
        guard let selectedDay, let id = selectedEntryId else { return nil }
        return day(selectedDay)?.entries.firstIndex { $0.id == id }
    }

    /// A task a key or a drop is moving to another day, which the selection follows.
    @ObservationIgnored private var following: (id: String, to: Int64)?

    // MARK: - Rescheduling

    /// Why an entry can't be moved, or nil if it can.
    static func refusal(toMove entry: CalendarEntry) -> String? {
        entry.isGhost ? "A future repeat can’t be moved. It follows the task it repeats." : nil
    }

    /// Option+Left and Right: the selected task a day earlier or later, at
    /// the same time. The selection goes with it.
    func moveSelectedTask(byDays offset: Int64, tasks: TasksModel) {
        guard let entry = selectedEntry, let selectedDay else { return }
        if let refusal = Self.refusal(toMove: entry) { return navigation.show(notice: refusal) }
        let target = selectedDay + offset
        following = (entry.id, target)
        self.selectedDay = target
        // Keep the task selected while its day is read, if the move takes the view along.
        refresh()
        Task { await tasks.reschedule(entry.task.id, to: CalendarDays.local(target), time: nil) }
    }

    /// A task dropped on a day: keeps its time, or takes `time`, or with
    /// `allDay` loses it. Ghosts aren't draggable, but a drop is checked too.
    /// Returns whether the drop was taken.
    @discardableResult
    func drop(_ taskId: String, on epochDay: Int64, time: Kotlinx_datetimeLocalTime? = nil, allDay: Bool = false, tasks: TasksModel) -> Bool {
        guard let entry = days.lazy.flatMap(\.entries).first(where: { $0.id == taskId && !$0.isGhost }) else { return false }
        following = (entry.id, epochDay)
        selectedDay = epochDay
        selectedEntryId = entry.id
        syncNavigation()
        refresh()
        let date = CalendarDays.local(epochDay)
        Task {
            if allDay {
                await tasks.setDue(entry.task.id, date: date, time: nil, undoName: "Reschedule")
            } else {
                await tasks.reschedule(entry.task.id, to: date, time: time)
            }
        }
        return true
    }
}

/// Day arithmetic on epoch days, in the user's calendar settings (first
/// weekday) but never their time zone.
enum CalendarDays {
    /// Gregorian in UTC, where an epoch day's midnight is `86_400 × day`.
    static let utc: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        calendar.firstWeekday = Calendar.autoupdatingCurrent.firstWeekday
        return calendar
    }()

    static func date(_ day: Int64) -> Date { Date(timeIntervalSince1970: TimeInterval(day) * 86_400) }

    static func day(_ date: Date) -> Int64 { Int64((date.timeIntervalSince1970 / 86_400).rounded(.down)) }

    static func local(_ day: Int64) -> Kotlinx_datetimeLocalDate {
        Kotlinx_datetimeLocalDate.companion.fromEpochDays(epochDays: day)
    }

    /// 1 is Sunday, as `Calendar` counts.
    static func weekday(_ day: Int64) -> Int {
        // 1 January 1970 was a Thursday, weekday 5.
        Int(((day + 4) % 7 + 7) % 7) + 1
    }

    /// The first day of the week that holds `day`, by the locale's first weekday (as D10 does).
    static func startOfWeek(_ day: Int64, firstWeekday: Int = Calendar.autoupdatingCurrent.firstWeekday) -> Int64 {
        day - Int64((weekday(day) - firstWeekday + 7) % 7)
    }

    static func dayOfMonth(_ day: Int64) -> Int { utc.component(.day, from: date(day)) }

    static func firstOfMonth(_ day: Int64) -> Int64 { day - Int64(dayOfMonth(day) - 1) }

    static func lastOfMonth(_ day: Int64) -> Int64 {
        let next = utc.date(byAdding: .month, value: 1, to: date(firstOfMonth(day)))!
        return Self.day(next) - 1
    }

    /// The same day `months` on, or that month's last day if it's shorter.
    static func addingMonths(_ months: Int, to day: Int64) -> Int64 {
        Self.day(utc.date(byAdding: .month, value: months, to: date(day))!)
    }

    static func isSameMonth(_ a: Int64, _ b: Int64) -> Bool { firstOfMonth(a) == firstOfMonth(b) }
}
