import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// The calendar (5.1): its days, selection, keys, drops and the menu bar's
/// calendar, against a real database file. Days are relative to the real
/// today, which the shared core reads from the system.
@MainActor
struct CalendarTests {
    let data: LocalData
    let models: ReadyModels
    let manager: UndoManager
    let inbox: String
    let today: Int64

    init() async throws {
        data = try await TestDatabase().open()
        models = ReadyModels(data: data, settings: AppSettings(defaults: scratchDefaults("CalendarTests")))
        manager = UndoManager()
        manager.groupsByEvent = false
        models.undo.manager = manager
        let models = models
        try await eventually { models.dateViews.currentDate != nil && !models.lists.lists.isEmpty }
        today = try #require(models.dateViews.currentDate).toEpochDays()
        inbox = models.lists.lists[0].id
        models.navigation.go(to: .calendar)
        // The calendar view does this when it appears.
        models.calendar.show()
    }

    private var calendar: CalendarModel { models.calendar }

    @discardableResult
    private func add(
        _ title: String, on day: Int64, at time: (Int32, Int32)? = nil, rrule: String? = nil
    ) async throws -> String {
        let draft = TaskDraft(
            title: title, priority: .none, dueDate: CalendarDays.local(day),
            dueTime: time.map { Kotlinx_datetimeLocalTime(hour: $0.0, minute: $0.1, second: 0, nanosecond: 0) },
            reminder: nil, rrule: rrule, repeatFrom: .due, notesMd: nil
        )
        let id = try await data.tasks.create(listId: inbox, draft: draft).id
        try await eventually { calendar.days.contains { $0.entries.contains { $0.task.id == id } } }
        return id
    }

    private func titles(on day: Int64) -> [String] {
        calendar.day(day)?.entries.map { ($0.isGhost ? "~" : "") + $0.task.title } ?? []
    }

    private func due(_ id: String) async throws -> (day: Int64, minutes: Int?) {
        let task = try #require(try await first(data.tasks.detail(taskId: id))).task
        let time = task.dueTime.map { Int($0.hour) * 60 + Int($0.minute) }
        return (try #require(task.dueDate).toEpochDays(), time)
    }

    private var selectedTitle: String? { calendar.selectedEntry?.task.title }

    // MARK: - What's on screen

    @Test func theMonthShowsWholeWeeksAroundTodaysMonthAndTheWeekItsWeek() throws {
        calendar.mode = .month
        let month = try #require(calendar.range)
        #expect(month.contains(CalendarDays.firstOfMonth(today)))
        #expect(month.contains(CalendarDays.lastOfMonth(today)))
        #expect((month.count) % 7 == 0)
        #expect(CalendarDays.startOfWeek(month.lowerBound) == month.lowerBound)
        calendar.mode = .week
        let week = try #require(calendar.range)
        #expect(week.count == 7 && week.contains(today))
        #expect(week.lowerBound == CalendarDays.startOfWeek(today))
    }

    @Test func modeAndCompletedTasksAreKeptAcrossLaunches() async throws {
        let defaults = scratchDefaults()
        let first = CalendarModel(repository: data.dates, dateViews: models.dateViews, navigation: models.navigation, defaults: defaults)
        #expect(first.mode == .month && !first.showsCompleted)
        first.mode = .week
        first.showsCompleted = true
        let second = CalendarModel(repository: data.dates, dateViews: models.dateViews, navigation: models.navigation, defaults: defaults)
        #expect(second.mode == .week && second.showsCompleted)
    }

    @Test func completedTasksShowOnlyWithTheToggle() async throws {
        let id = try await add("Done", on: today)
        _ = try await data.tasks.complete(taskId: id, includeSubtasks: false)
        try await eventually { titles(on: today).isEmpty }
        models.perform(.calendarCompleted)
        #expect(calendar.showsCompleted)
        try await eventually { titles(on: today) == ["Done"] }
        #expect(models.title(of: .calendarCompleted) == "Hide Completed Tasks")
    }

    @Test func ghostsAreFaintCopiesThatCantBeMovedOrChanged() async throws {
        try await add("Daily", on: today, rrule: "FREQ=DAILY")
        try await eventually { titles(on: today + 1) == ["~Daily"] }
        calendar.select(day: today + 1)
        #expect(calendar.selectedEntry?.isGhost == true)
        // A ghost isn't a row: the task commands have nothing to act on.
        #expect(models.navigation.selectedTaskId == nil)
        #expect(!models.canPerform(.complete))
        calendar.moveSelectedTask(byDays: 1, tasks: models.tasks)
        #expect(models.navigation.notice?.contains("future repeat") == true)
        let ghost = try #require(calendar.selectedEntry)
        #expect(!calendar.drop(ghost.id, on: today + 3, tasks: models.tasks))
    }

    // MARK: - Dragging

    @Test func aDropReschedulesTheTaskKeepingItsTimeAndUndoes() async throws {
        let id = try await add("Dentist", on: today, at: (9, 30))
        #expect(calendar.drop(id, on: today + 2, tasks: models.tasks))
        try await eventually { titles(on: today + 2) == ["Dentist"] }
        #expect(try await due(id) == (today + 2, 570))
        #expect(manager.undoActionName == "Reschedule")
        // The task stays selected, on its new day.
        #expect(calendar.selectedDay == today + 2 && selectedTitle == "Dentist")
        #expect(models.navigation.selectedTaskId == id)

        manager.undo()
        await models.undo.settle()
        try await eventually { titles(on: today) == ["Dentist"] }
        #expect(try await due(id) == (today, 570))
    }

    @Test func aDropOnTheTimelineSetsTheTimeAndOnTheBandMakesItAllDay() async throws {
        let id = try await add("Call", on: today)
        let three = Kotlinx_datetimeLocalTime(hour: 15, minute: 0, second: 0, nanosecond: 0)
        calendar.drop(id, on: today + 1, time: three, tasks: models.tasks)
        try await eventually { calendar.day(today + 1)?.timed.map(\.task.title) == ["Call"] }
        #expect(try await due(id) == (today + 1, 900))
        calendar.drop(id, on: today + 1, allDay: true, tasks: models.tasks)
        try await eventually { calendar.day(today + 1)?.allDay.map(\.task.title) == ["Call"] }
        #expect(try await due(id) == (today + 1, nil))
        #expect(manager.undoActionName == "Reschedule")
        // Text dragged in from another app isn't a task here.
        #expect(!calendar.drop("not a task", on: today, tasks: models.tasks))
    }

    @Test func timelineDropsGoToTheQuarterHourUnderThePointer() {
        let hour = 44.0
        #expect(TimelineDropMinutes.at(0) == 0)
        #expect(TimelineDropMinutes.at(hour * 9.6) == 9 * 60 + 30)
        #expect(TimelineDropMinutes.at(hour * 30) == 23 * 60 + 45)
        #expect(TimelineDropMinutes.at(-5) == 0)
    }

    // MARK: - Keys

    @Test func arrowsMoveBetweenDaysAndTGoesBackToToday() async throws {
        try await add("Tomorrow", on: today + 1)
        calendar.select(day: today)
        calendar.moveSelection(byDays: 1)
        #expect(calendar.selectedDay == today + 1)
        // A day's first task is selected with it.
        #expect(selectedTitle == "Tomorrow")
        calendar.moveSelection(byDays: 7)
        #expect(calendar.selectedDay == today + 8 && calendar.selectedEntry == nil)
        calendar.moveSelection(byDays: -7)
        calendar.moveSelection(byDays: -1)
        #expect(calendar.selectedDay == today)
        calendar.page(forward: true)
        #expect(calendar.selectedDay == CalendarDays.addingMonths(1, to: today))
        calendar.goToToday()
        #expect(calendar.selectedDay == today)
    }

    @Test func jAndKStepThroughADaysTasks() async throws {
        try await add("Late", on: today, at: (18, 0))
        try await add("All day", on: today)
        try await add("Early", on: today, at: (8, 0))
        calendar.select(day: today)
        #expect(titles(on: today) == ["All day", "Early", "Late"])
        #expect(selectedTitle == "All day")
        calendar.moveEntrySelection(by: 1)
        calendar.moveEntrySelection(by: 1)
        calendar.moveEntrySelection(by: 1)
        #expect(selectedTitle == "Late", "stops at the end")
        calendar.moveEntrySelection(by: -1)
        #expect(selectedTitle == "Early")
        #expect(models.selectedRow?.item?.title == "Early", "the task commands act on it")
    }

    @Test func optionArrowsMoveTheSelectedTaskADayAndTheSelectionFollows() async throws {
        let id = try await add("Gym", on: today, at: (7, 0))
        calendar.select(day: today)
        calendar.moveSelectedTask(byDays: 1, tasks: models.tasks)
        #expect(calendar.selectedDay == today + 1)
        try await eventually { titles(on: today + 1) == ["Gym"] }
        #expect(selectedTitle == "Gym")
        calendar.moveSelectedTask(byDays: 1, tasks: models.tasks)
        try await eventually { titles(on: today + 2) == ["Gym"] }
        calendar.moveSelectedTask(byDays: -1, tasks: models.tasks)
        try await eventually { titles(on: today + 1) == ["Gym"] }
        #expect(try await due(id) == (today + 1, 420))
        #expect(selectedTitle == "Gym")
        #expect(manager.undoActionName == "Reschedule")
    }

    @Test func spaceCompletesTheSelectedTaskAndTheSelectionMovesOn() async throws {
        try await add("A", on: today)
        try await add("B", on: today)
        calendar.select(day: today)
        #expect(selectedTitle == "A")
        models.perform(.complete)
        try await eventually { titles(on: today) == ["B"] }
        #expect(selectedTitle == "B")
        #expect(manager.undoActionName == "Complete")
    }

    @Test func taskKeysThatNeedAListSayWhy() async throws {
        try await add("A", on: today)
        calendar.select(day: today)
        #expect(!models.canPerform(.newTask))
        #expect(!models.canPerform(.moveUp))
        #expect(models.canPerform(.field(.due)))
        models.perform(.moveDown)
        #expect(models.navigation.notice?.contains("Option-Left") == true)
    }

    @Test func monthAndWeekCommandsApplyOnlyInTheCalendar() {
        #expect(models.canPerform(.calendarMode(.week)))
        models.perform(.calendarMode(.week))
        #expect(calendar.mode == .week)
        models.perform(.calendarMode(.month))
        #expect(calendar.mode == .month)
        models.navigation.go(to: .today)
        #expect(!models.canPerform(.calendarMode(.week)))
    }

    // MARK: - The menu bar's calendar

    @Test func theMenuBarsCalendarShowsTheNextDaysWithGhosts() async throws {
        try await add("Bins", on: today + 1, rrule: "FREQ=WEEKLY")
        try await add("Lunch", on: today, at: (12, 30))
        try await add("Far off", on: today + 10)
        let menuBar = models.menuBar
        #expect(menuBar.views.prefix(3) == [.today, .planned, .calendar])
        menuBar.step(forward: true)
        menuBar.step(forward: true)
        #expect(menuBar.shown == .calendar && menuBar.title == "Calendar")
        try await eventually { menuBar.sections?.count == 2 }
        let sections = try #require(menuBar.sections)
        #expect(sections.map(\.title) == ["Today", "Tomorrow"])
        #expect(sections.map { $0.tasks.map(\.task.title) } == [["Lunch"], ["Bins"]])
        // The weekly ghost is 8 days on, past the window.
        #expect(sections.allSatisfy { $0.ghostIds.isEmpty })
    }

    @Test func theMenuBarsCalendarMarksGhosts() async throws {
        let id = try await add("Pills", on: today, rrule: "FREQ=DAILY")
        let menuBar = models.menuBar
        menuBar.step(forward: true)
        menuBar.step(forward: true)
        try await eventually { menuBar.sections?.count == MenuBarModel.upcomingDays }
        let sections = try #require(menuBar.sections)
        #expect(sections[0].ghostIds.isEmpty)
        #expect(sections[1...].allSatisfy { $0.ghostIds == [id] })
    }

    // MARK: - Layout

    @Test func dayArithmeticFollowsTheFirstWeekdayButNoZone() throws {
        // Thursday 1 January 1970 is epoch day 0.
        #expect(CalendarDays.weekday(0) == 5)
        #expect(CalendarDays.weekday(-1) == 4)
        #expect(CalendarDays.startOfWeek(0, firstWeekday: 2) == -3, "Monday 29 December")
        #expect(CalendarDays.startOfWeek(0, firstWeekday: 1) == -4, "Sunday 28 December")
        let jan31 = CalendarDays.day(try #require(CalendarDays.utc.date(from: DateComponents(year: 2027, month: 1, day: 31))))
        let feb28 = CalendarDays.addingMonths(1, to: jan31)
        #expect(CalendarDays.dayOfMonth(feb28) == 28)
        #expect(CalendarDays.lastOfMonth(jan31) == jan31)
        #expect(CalendarDays.firstOfMonth(feb28) == jan31 + 1)
        #expect(CalendarDays.local(jan31).toEpochDays() == jan31)
    }

    @Test func overlappingTimedTasksSitSideBySide() {
        let slots = TimelineLayout.columns([540, 540, 555, 600, 660].map(TimelineLayout.span(ofTaskAt:)))
        #expect(slots.map(\.column) == [0, 1, 2, 0, 0])
        #expect(slots.map(\.of) == [3, 3, 3, 1, 1])
    }

    @Test func aFullMonthCellKeepsTheSelectedTaskInView() async throws {
        for title in ["A", "B", "C", "D", "E"] { try await add(title, on: today) }
        let entries = try #require(calendar.day(today)?.entries)
        let first = MonthCellLayout.window(entries, capacity: 3, selected: nil)
        #expect(first.entries.map(\.task.title) == ["A", "B"] && first.hidden == 3)
        let last = MonthCellLayout.window(entries, capacity: 3, selected: entries[4].id)
        #expect(last.entries.map(\.task.title) == ["D", "E"])
        #expect(MonthCellLayout.window(entries, capacity: 5, selected: nil).hidden == 0)
    }
}

/// The first value a Flow emits.
@MainActor
private func first<Value>(_ flow: SkieSwiftOptionalFlow<Value>) async throws -> Value? {
    for await value in flow { return value }
    return nil
}
