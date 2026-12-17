import AppKit
import BackLogCore
import EventKit
import Foundation
import Synchronization
import Testing
@testable import BackLog

/// Device calendar events on the Mac (5.26, D51), against a fake source and a
/// real database. Days are relative to the real today; times are in this
/// Mac's zone, as the app lays events out.
@MainActor
struct DeviceEventsTests {
    let data: LocalData
    let models: ReadyModels
    let source: FakeEventSource
    let clock: ManualEventClock
    let inbox: String
    let today: Int64
    /// A day in today's week that isn't today, so it's in both the month and the week.
    let otherDay: Int64

    static let work = DeviceCalendar(id: "work", title: "Work", accountName: "iCloud", color: EventColor.argb(.systemBlue))
    static let home = DeviceCalendar(id: "home", title: "Home", accountName: "iCloud", color: EventColor.argb(.systemGreen))

    init() async throws {
        data = try await TestDatabase().open()
        source = FakeEventSource(calendars: [Self.work, Self.home])
        clock = ManualEventClock(now: Date())
        let settings = AppSettings(defaults: scratchDefaults("DeviceEventsTests"))
        settings.showsEvents = true
        models = ReadyModels(data: data, settings: settings, eventSource: source, eventClock: clock)
        let models = models
        try await eventually { models.dateViews.currentDate != nil && !models.lists.lists.isEmpty }
        today = try #require(models.dateViews.currentDate).toEpochDays()
        let weekStart = CalendarDays.startOfWeek(today)
        otherDay = today == weekStart + 3 ? weekStart + 2 : weekStart + 3
        inbox = models.lists.lists[0].id
        models.navigation.go(to: .calendar)
        models.calendar.show()
    }

    private var calendar: CalendarModel { models.calendar }

    // MARK: - Helpers

    /// Epoch ms at `hour:minute` on an epoch day, this Mac's time.
    private func ms(_ day: Int64, _ hour: Int, _ minute: Int = 0) -> Int64 {
        let parts = CalendarDays.utc.dateComponents([.year, .month, .day], from: CalendarDays.date(day))
        let date = Calendar.current.date(from: DateComponents(
            year: parts.year, month: parts.month, day: parts.day, hour: hour, minute: minute
        ))!
        return Int64(date.timeIntervalSince1970 * 1000)
    }

    private func timed(
        _ title: String, _ start: Int64, _ end: Int64, calendar: DeviceCalendar = work, reply: EventReply = .none
    ) -> DeviceEvent {
        DeviceEvent.companion.timed(
            id: "\(title)@\(start)", calendarId: calendar.id, title: title, location: nil, color: calendar.color,
            startMs: start, endMs: end, reply: reply
        )
    }

    private func allDay(_ title: String, _ first: Int64, _ last: Int64, calendar: DeviceCalendar = home) -> DeviceEvent {
        DeviceEvent.companion.allDay(
            id: "\(title)@\(first)", calendarId: calendar.id, title: title, location: nil, color: calendar.color,
            first: CalendarDays.local(first), last: CalendarDays.local(last), reply: .none
        )
    }

    @discardableResult
    private func add(_ title: String, on day: Int64, at time: (Int32, Int32)? = nil) async throws -> String {
        let draft = TaskDraft(
            title: title, priority: .none, dueDate: CalendarDays.local(day),
            dueTime: time.map { Kotlinx_datetimeLocalTime(hour: $0.0, minute: $0.1, second: 0, nanosecond: 0) },
            reminder: nil, rrule: nil, repeatFrom: .due, notesMd: nil
        )
        let id = try await data.tasks.create(listId: inbox, draft: draft).id
        try await eventually { calendar.days.contains { $0.entries.contains { $0.task.id == id } } }
        return id
    }

    private func titles(on day: Int64) -> [String] { calendar.events(on: day).map(\.event.title) }

    private var strip: [String] { models.schedule.items.map(\.event.title) }

    // MARK: - The calendar

    @Test func eventsShowOnTheirDaysInOrderInTheMonthAndTheWeek() async throws {
        let day = otherDay
        source.allEvents = [
            timed("Late", ms(day, 23), ms(day + 1, 1)),
            timed("B", ms(day, 10), ms(day, 11)),
            allDay("Holiday", day, day),
            timed("A", ms(day, 10), ms(day, 10, 30)),
            timed("A", ms(day, 9), ms(day, 9, 30), calendar: Self.home),
        ]
        let expected = ["Holiday", "A", "A", "B", "Late"]
        for mode in [CalendarModel.Mode.month, .week] {
            calendar.mode = mode
            calendar.select(day: day)
            try await eventually { titles(on: day) == expected }
            // The same order as the shared layout gives.
            let shared = DeviceEventLayout.shared.days(
                events: source.allEvents, from: CalendarDays.local(day), to: CalendarDays.local(day), zone: EventsModel.zone
            )
            #expect(shared[0].events.map(\.event.title) == expected)
            // Crossing midnight: on both days, at its real length on each.
            if calendar.range!.contains(day + 1) {
                try await eventually { titles(on: day + 1) == ["Late"] }
                let after = try #require(calendar.events(on: day + 1).first)
                #expect(after.continuesFromPreviousDay && TimelineLayout.span(of: after) == .init(start: 0, end: 60))
            }
            let late = try #require(calendar.events(on: day).last)
            #expect(late.continuesToNextDay && TimelineLayout.span(of: late) == .init(start: 23 * 60, end: 24 * 60))
        }
    }

    @Test func aMultiDayEventShowsOnEachOfItsDays() async throws {
        let start = CalendarDays.startOfWeek(today)
        source.allEvents = [allDay("Conference", start + 1, start + 3)]
        calendar.mode = .week
        try await eventually { titles(on: start + 2) == ["Conference"] }
        #expect(titles(on: start) == [] && titles(on: start + 1) == ["Conference"] && titles(on: start + 3) == ["Conference"])
        #expect(titles(on: start + 4) == [])
    }

    @Test func timedEventsTakeTheirLengthOnTheTimelineBesideTasks() {
        let event = EventOnDay(
            event: timed("Review", 0, 0), date: CalendarDays.local(today), startMinute: 540, endMinute: 600,
            continuesFromPreviousDay: false, continuesToNextDay: false
        )
        let spans = [TimelineLayout.span(of: event), TimelineLayout.span(ofTaskAt: 540), TimelineLayout.span(ofTaskAt: 570), TimelineLayout.span(ofTaskAt: 600)]
        #expect(spans[0] == .init(start: 540, end: 600))
        let slots = TimelineLayout.columns(spans)
        // The hour-long event and the 9:00 task overlap; the 9:30 one fits under
        // the 9:00 task, beside the event; 10:00 is clear of all three.
        #expect(slots.map(\.column) == [0, 1, 1, 0])
        #expect(slots.map(\.of) == [2, 2, 2, 1])
        // An event with no length is drawn long enough to read.
        let instant = EventOnDay(
            event: timed("Ping", 0, 0), date: CalendarDays.local(today), startMinute: 1435, endMinute: 1435,
            continuesFromPreviousDay: false, continuesToNextDay: false
        )
        #expect(TimelineLayout.span(of: instant) == .init(start: 1440 - TimelineLayout.shortestEvent, end: 1440))
    }

    @Test func aFullMonthCellHidesEventsBeforeTasks() async throws {
        for title in ["A", "B"] { try await add(title, on: today) }
        let entries = try #require(calendar.day(today)?.entries)
        // Room for all: tasks, then events.
        #expect(MonthCellLayout.window(entries, events: 2, capacity: 4, selected: nil) == (entries, 2, 0))
        // One short: a "more" row, and an event gives way.
        let short = MonthCellLayout.window(entries, events: 3, capacity: 4, selected: nil)
        #expect(short.entries.count == 2 && short.events == 1 && short.hidden == 2)
        // No room past the tasks: no events, and they're counted in "n more".
        let full = MonthCellLayout.window(entries, events: 3, capacity: 2, selected: entries[1].id)
        #expect(full.entries.map(\.task.title) == ["B"] && full.events == 0 && full.hidden == 4)
    }

    // MARK: - Keys and drops never reach an event

    @Test func jAndKStepOverEventsAndKeysOnADayOfOnlyEventsDoNothing() async throws {
        let a = try await add("A", on: today, at: (9, 0))
        try await add("B", on: today, at: (10, 0))
        source.allEvents = [
            timed("Standup", ms(today, 9, 30), ms(today, 9, 45)),
            allDay("Holiday", today, today),
            timed("Lunch", ms(otherDay, 12), ms(otherDay, 13)),
        ]
        try await eventually { titles(on: today).count == 2 && titles(on: otherDay) == ["Lunch"] }
        calendar.select(day: today)
        #expect(calendar.selectedEntry?.task.title == "A")
        calendar.moveEntrySelection(by: 1)
        #expect(calendar.selectedEntry?.task.title == "B")
        calendar.moveEntrySelection(by: 1)
        #expect(calendar.selectedEntry?.task.title == "B")
        calendar.moveEntrySelection(by: -2)
        #expect(calendar.selectedEntry?.task.title == "A")
        #expect(models.visibleRows.map { $0.item?.title } == ["A", "B"])

        // A day that holds only an event: nothing is selected, and the task keys do nothing.
        calendar.select(day: otherDay)
        #expect(calendar.selectedEntry == nil && models.navigation.selectedTaskId == nil)
        #expect(models.visibleRows.isEmpty)
        calendar.moveEntrySelection(by: 1)
        #expect(calendar.selectedEntry == nil)
        for command: Command in [.complete, .field(.due), .field(.reminder), .status(forward: true), .delete] {
            models.perform(command)
        }
        calendar.moveSelectedTask(byDays: 1, tasks: models.tasks)
        #expect(models.navigation.fieldEditor == nil)
        try await Task.sleep(for: .milliseconds(100))
        let task = try #require(try await first(data.tasks.detail(taskId: a))).task
        #expect(!task.isCompleted && task.dueDate?.toEpochDays() == today)
        #expect(titles(on: otherDay) == ["Lunch"])
    }

    @Test func aDropOnADayWithEventsReschedulesOntoThatDay() async throws {
        let id = try await add("Dentist", on: today, at: (9, 30))
        source.allEvents = [timed("Meeting", ms(otherDay, 9), ms(otherDay, 10)), allDay("Trip", otherDay, otherDay)]
        try await eventually { titles(on: otherDay).count == 2 }
        #expect(calendar.drop(id, on: otherDay, tasks: models.tasks))
        try await eventually { calendar.day(otherDay)?.entries.map(\.task.title) == ["Dentist"] }
        let task = try #require(try await first(data.tasks.detail(taskId: id))).task
        #expect(task.dueDate?.toEpochDays() == otherDay && task.dueTime?.hour == 9)
        #expect(titles(on: otherDay).count == 2)
    }

    // MARK: - Today's strip

    @Test func todaysStripShowsTheScheduleAndCountsNothing() async throws {
        try await add("Pay rent", on: today)
        try await eventually { models.dateViews.todayCount == 1 }
        let todayItems = models.dateViews.today
        clock.set(Date(timeIntervalSince1970: TimeInterval(ms(today, 12)) / 1000))
        source.allEvents = [
            timed("Lunch", ms(today, 12, 30), ms(today, 13, 30), calendar: Self.home),
            timed("Standup", ms(today, 9, 30), ms(today, 9, 45)),
            allDay("Birthday", today, today),
            allDay("Trip", today + 1, today + 2),
            timed("Tomorrow's", ms(today + 1, 9), ms(today + 1, 10)),
        ]
        let expected = DeviceEventLayout.shared.schedule(
            events: source.allEvents, today: CalendarDays.local(today), nowMs: ms(today, 12), zone: EventsModel.zone,
            hideEnded: false
        )
        try await eventually { strip == ["Birthday", "Standup", "Lunch"] }
        #expect(models.schedule.items.map(\.onDay.key) == expected.items.map(\.onDay.key))
        #expect(models.schedule.items.map(\.ended) == [false, true, false])
        // Events count nowhere: Today's count, the sidebar tile and the menu bar read these.
        #expect(models.dateViews.todayCount == 1)
        #expect(models.dateViews.today == todayItems)
        #expect(models.visibleRows.isEmpty || models.visibleRows.allSatisfy { $0.item != nil })
    }

    @Test func anEventFadesWhenTheClockPassesItsEndOrLeavesWithHideEnded() async throws {
        clock.set(Date(timeIntervalSince1970: TimeInterval(ms(today, 10)) / 1000))
        source.allEvents = [
            timed("Standup", ms(today, 10), ms(today, 10, 30)),
            timed("Review", ms(today, 11), ms(today, 12)),
        ]
        try await eventually { strip == ["Standup", "Review"] }
        #expect(models.schedule.items.map(\.ended) == [false, false])
        // The timer is set for the next start or end: no polling.
        #expect(models.schedule.nextChange.map(TodaySchedule.ms) == ms(today, 10, 30))
        clock.set(Date(timeIntervalSince1970: TimeInterval(ms(today, 10, 31)) / 1000))
        try await eventually { models.schedule.items.map(\.ended) == [true, false] }
        // Review's start comes next (D53); the strip doesn't draw it.
        #expect(models.schedule.nextChange.map(TodaySchedule.ms) == ms(today, 11))
        clock.set(Date(timeIntervalSince1970: TimeInterval(ms(today, 11)) / 1000))
        try await eventually { models.schedule.nextChange.map(TodaySchedule.ms) == ms(today, 12) }
        #expect(models.schedule.items.map(\.ended) == [true, false])
        // With "Hide events that have ended", it leaves the strip instead.
        models.events.setHidesEnded(true)
        try await eventually { strip == ["Review"] }
        clock.set(Date(timeIntervalSince1970: TimeInterval(ms(today, 12)) / 1000))
        try await eventually { strip.isEmpty }
        // The calendar still shows the whole day (D51).
        calendar.select(day: today)
        try await eventually { titles(on: today) == ["Standup", "Review"] }
    }

    // MARK: - The settings

    @Test func noEventShowsWithTheSettingOffOrAccessRefused() async throws {
        source.allEvents = [timed("Standup", ms(today, 9), ms(today, 9, 30)), allDay("Holiday", today, today)]
        calendar.select(day: today)
        try await eventually { titles(on: today).count == 2 && strip.count == 2 }

        await models.events.setShowsEvents(false)
        try await eventually { titles(on: today).isEmpty && strip.isEmpty }
        await models.events.setShowsEvents(true)
        try await eventually { titles(on: today).count == 2 && strip.count == 2 }

        // Revoked in System Settings: they disappear quietly, and nothing asks again.
        source.access = .refused
        try await eventually { titles(on: today).isEmpty && strip.isEmpty }
        #expect(models.events.access == .refused && models.events.calendars.isEmpty && source.requests == 0)
    }

    @Test func turningTheSettingOnAsksOnceAndARefusalShowsNothing() async throws {
        let source = FakeEventSource(access: .notAsked, answer: .refused, calendars: [Self.work])
        source.allEvents = [timed("Standup", ms(today, 9), ms(today, 9, 30))]
        let settings = AppSettings(defaults: scratchDefaults())
        let events = EventsModel(source: source, settings: settings)
        #expect(await events.events(from: today, to: today, zone: EventsModel.zone).isEmpty)
        await events.setShowsEvents(true)
        #expect(source.requests == 1 && events.access == .refused && !events.isShowing)
        #expect(await events.events(from: today, to: today, zone: EventsModel.zone).isEmpty)
        await events.setShowsEvents(false)
        await events.setShowsEvents(true)
        #expect(source.requests == 1)

        let granted = FakeEventSource(access: .notAsked, answer: .granted, calendars: [Self.work])
        granted.allEvents = source.allEvents
        let allowed = EventsModel(source: granted, settings: settings)
        await allowed.setShowsEvents(true)
        #expect(allowed.isShowing && allowed.calendars.map(\.id) == ["work"])
        #expect(await allowed.events(from: today, to: today, zone: EventsModel.zone).map(\.title) == ["Standup"])
    }

    @Test func aHiddenCalendarsEventsGoAndADeclinedOneShowsUntilHidden() async throws {
        source.allEvents = [
            timed("Standup", ms(today, 9), ms(today, 9, 30)),
            timed("Optional", ms(today, 11), ms(today, 12), calendar: Self.home, reply: .declined),
            allDay("Gardening", today, today),
        ]
        calendar.select(day: today)
        try await eventually { titles(on: today) == ["Gardening", "Standup", "Optional"] && strip.count == 3 }

        models.events.setHidesDeclined(true)
        try await eventually { titles(on: today) == ["Gardening", "Standup"] && strip == ["Gardening", "Standup"] }
        models.events.setHidesDeclined(false)

        models.events.setHidden(Self.home.id, true)
        try await eventually { titles(on: today) == ["Standup"] && strip == ["Standup"] }
        #expect(models.settings.hiddenCalendarIds == [Self.home.id])
        // A calendar added later shows: only the hidden ones are kept (D51).
        let later = DeviceCalendar(id: "later", title: "Later", accountName: "Google", color: Self.work.color)
        source.allCalendars.append(later)
        source.allEvents.append(timed("New", ms(today, 15), ms(today, 16), calendar: later))
        try await eventually { titles(on: today) == ["Standup", "New"] }
        #expect(models.events.calendarsByAccount.map(\.account) == ["Google", "iCloud"])
        models.events.setHidden(Self.home.id, false)
        try await eventually { titles(on: today).count == 4 }
    }

    // MARK: - Reading EventKit, and VoiceOver

    @Test func eventKitsParticipantStatusGivesTheReply() {
        let expected: [(EKParticipantStatus?, EventReply)] = [
            (.accepted, .accepted), (.tentative, .tentative), (.pending, .needsAction), (.declined, .declined),
            (.unknown, .none), (.delegated, .none), (.completed, .none), (.inProcess, .none), (nil, .none),
        ]
        for (status, reply) in expected {
            #expect(EventKitConversion.reply(status) == reply, "\(String(describing: status?.rawValue))")
        }
        #expect(timed("Optional", 0, 1, reply: .declined).declined)
        #expect(!timed("Maybe", 0, 1, reply: .tentative).declined)
    }

    @Test func eventKitsAllDayEndGivesTheLastDayEitherWay() throws {
        var days = Calendar(identifier: .gregorian)
        days.timeZone = TimeZone(identifier: "America/Los_Angeles")!
        let start = days.date(from: DateComponents(year: 2026, month: 12, day: 17))!
        func dates(_ end: Date) -> String {
            let (first, last) = EventKitConversion.allDayDates(start: start, end: end, in: days)
            return "\(first)…\(last)"
        }
        // EventKit's: the last day at 23:59:59.
        #expect(dates(days.date(from: DateComponents(year: 2026, month: 12, day: 17, hour: 23, minute: 59, second: 59))!) == "2026-12-17…2026-12-17")
        // The next midnight, as iCalendar has it.
        #expect(dates(days.date(from: DateComponents(year: 2026, month: 12, day: 18))!) == "2026-12-17…2026-12-17")
        #expect(dates(days.date(from: DateComponents(year: 2026, month: 12, day: 19, hour: 23, minute: 59, second: 59))!) == "2026-12-17…2026-12-19")
        // An end before the start is a one-day event.
        #expect(dates(start.addingTimeInterval(-60)) == "2026-12-17…2026-12-17")
    }

    @Test func coloursComeFromTheOSAsARGB() {
        let argb = EventColor.argb(CGColor(srgbRed: 1, green: 0.5, blue: 0, alpha: 1))
        #expect(UInt32(bitPattern: argb) == 0xFFFF_8000)
        #expect(EventColor.argb(CGColor(gray: 0, alpha: 0.5)) == Int32(bitPattern: 0x8000_0000))
    }

    @Test func voiceOverReadsAnEventAsAnEvent() {
        let zone = TimeZone(identifier: "Europe/London")!
        var days = Calendar(identifier: .gregorian)
        days.timeZone = zone
        let start = days.date(from: DateComponents(year: 2026, month: 12, day: 17, hour: 10))!
        let ms = Int64(start.timeIntervalSince1970 * 1000)
        let event = timed("Standup", ms, ms + 30 * 60_000)
        let locale = Locale(identifier: "en_GB")
        #expect(EventText.spoken(event, calendar: Self.work, locale: locale, zone: zone) == "Event, Standup, 10:00 to 10:30, Work")
        #expect(EventText.spoken(allDay("Holiday", today, today), calendar: Self.home) == "Event, Holiday, all day, Home")
    }
}

/// A clock the test moves. `sleep(until:)` returns once it's moved to or past the time.
final class ManualEventClock: EventClock {
    private struct State {
        var now: Date
        var sleepers: [UUID: (until: Date, resume: CheckedContinuation<Void, Error>)] = [:]
    }

    private let state: Mutex<State>

    init(now: Date) { state = Mutex(State(now: now)) }

    var now: Date { state.withLock { $0.now } }

    /// Moves the clock, waking the sleepers whose time has come.
    func set(_ date: Date) {
        let due = state.withLock { state in
            state.now = date
            let due = state.sleepers.filter { $0.value.until <= date }
            for id in due.keys { state.sleepers[id] = nil }
            return due.values.map(\.resume)
        }
        due.forEach { $0.resume() }
    }

    func sleep(until date: Date) async throws {
        let id = UUID()
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (resume: CheckedContinuation<Void, Error>) in
                let ready = state.withLock { state in
                    if state.now >= date { return true }
                    state.sleepers[id] = (date, resume)
                    return false
                }
                if ready { resume.resume() }
            }
        } onCancel: {
            state.withLock { $0.sleepers.removeValue(forKey: id) }?.resume.resume(throwing: CancellationError())
        }
    }
}

/// The first value a Flow emits.
@MainActor
private func first<Value>(_ flow: SkieSwiftOptionalFlow<Value>) async throws -> Value? {
    for await value in flow { return value }
    return nil
}
