import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// Every inspector field, written through the models and read back from the
/// database: through the inspector's own Flow, and through a second
/// connection to the same file, which is what a relaunch sees.
@MainActor
struct InspectorTests {
    let database: TestDatabase
    let data: LocalData
    let models: ReadyModels
    let listId: String

    init() async throws {
        database = try TestDatabase()
        data = try await database.open()
        models = ReadyModels(data: data, settings: AppSettings(defaults: scratchDefaults("InspectorTests")))
        listId = try await data.lists.create(name: "Work", color: .sky, icon: nil).id
    }

    private var inspector: InspectorModel { models.inspector }
    private var tasks: TasksModel { models.tasks }

    /// The task the inspector shows.
    private var shown: TaskItem? { inspector.detail?.task }

    private func newTask(_ title: String, due: Kotlinx_datetimeLocalDate? = nil) async throws -> String {
        let draft = TaskDraft(
            title: title, priority: .none, dueDate: due, dueTime: nil, reminder: nil, rrule: nil,
            repeatFrom: .due, notesMd: nil
        )
        return try await data.tasks.create(listId: listId, draft: draft).id
    }

    private func show(_ id: String) async throws {
        inspector.show(id)
        let inspector = inspector
        try await eventually { inspector.detail?.task.id == id }
    }

    /// The task as a relaunched app reads it.
    private func reread(_ id: String) async throws -> TaskDetail {
        let relaunched = try await database.open()
        for await detail in relaunched.tasks.detail(taskId: id) {
            return try #require(detail)
        }
        throw TimedOut()
    }

    private func date(_ year: Int32, _ month: Int32, _ day: Int32) -> Kotlinx_datetimeLocalDate {
        Kotlinx_datetimeLocalDate(year: year, month: month, day: day)
    }

    private func time(_ hour: Int32, _ minute: Int32) -> Kotlinx_datetimeLocalTime {
        Kotlinx_datetimeLocalTime(hour: hour, minute: minute, second: 0, nanosecond: 0)
    }

    @Test func titleListAndPriority() async throws {
        let id = try await newTask("Draft")
        try await show(id)
        let lists = models.lists
        try await eventually { lists.lists.contains { $0.isInbox } }
        let found = lists.lists.first { $0.isInbox }
        let inbox = try #require(found)

        await tasks.rename(try #require(shown), to: "  Final draft ")
        await tasks.move(id, toList: inbox.id)
        await tasks.setPriority(id, .high)
        try await eventually { shown?.title == "Final draft" && shown?.listId == inbox.id && shown?.priority == .high }
        #expect(inspector.detail?.list?.isInbox == true)

        let stored = try await reread(id).task
        #expect(stored.title == "Final draft")
        #expect(stored.listId == inbox.id)
        #expect(stored.priority == .high)
        #expect(tasks.errorMessage == nil)
    }

    @Test func dueDateAndTimeAreSetAndCleared() async throws {
        let id = try await newTask("Dentist")
        try await show(id)

        await tasks.setDue(id, date: date(2027, 1, 29), time: nil)
        try await eventually { shown?.dueDate == date(2027, 1, 29) }
        #expect(shown?.dueTime == nil)

        await tasks.setDue(id, date: date(2027, 1, 29), time: time(17, 30))
        try await eventually { shown?.dueTime == time(17, 30) }
        var stored = try await reread(id).task
        #expect(stored.dueDate == date(2027, 1, 29))
        #expect(stored.dueTime == time(17, 30))

        // Clearing the date clears the time too.
        await tasks.setDue(id, date: nil, time: time(17, 30))
        try await eventually { shown?.dueDate == nil }
        stored = try await reread(id).task
        #expect(stored.dueDate == nil)
        #expect(stored.dueTime == nil)
    }

    @Test func remindersAtATimeAndBeforeDue() async throws {
        let id = try await newTask("Call bank", due: date(2027, 1, 29))
        try await show(id)
        await tasks.setDue(id, date: date(2027, 1, 29), time: time(17, 0))

        // At a fixed time.
        let fixed = PickerDates.millis(PickerDates.instant(on: date(2027, 1, 28), at: time(20, 15)))
        await tasks.setReminder(id, .at(millis: fixed))
        try await eventually { shown?.reminder?.atMillis == fixed }
        #expect(shown?.reminder is ReminderAbsolute)
        #expect(shown?.reminder?.timeZone == TimeZone.current.identifier)
        let storedFixed = try #require(try await reread(id).task.reminder as? ReminderAbsolute)
        #expect(storedFixed.atMillis == fixed)

        // 30 minutes before the due time, following it when it moves (D7).
        await tasks.setReminder(id, .beforeDue(minutes: 30))
        let before = PickerDates.millis(PickerDates.instant(on: date(2027, 1, 29), at: time(16, 30)))
        try await eventually { (shown?.reminder as? ReminderBeforeDue)?.atMillis == before }
        await tasks.setDue(id, date: date(2027, 1, 30), time: time(9, 0))
        let moved = PickerDates.millis(PickerDates.instant(on: date(2027, 1, 30), at: time(8, 30)))
        try await eventually { shown?.reminder?.atMillis == moved }
        let storedOffset = try #require(try await reread(id).task.reminder as? ReminderBeforeDue)
        #expect(storedOffset.minutes == 30)
        #expect(storedOffset.atMillis == moved)

        await tasks.setReminder(id, nil)
        try await eventually { shown?.reminder == nil }
        #expect(try await reread(id).task.reminder == nil)
    }

    @Test func repeatAndWhereItCountsFrom() async throws {
        let id = try await newTask("Water plants", due: date(2027, 1, 29))
        try await show(id)
        let task = try #require(shown)

        let weekly = RepeatPresetWeekly(days: [Weekday.friday.kotlin]).toRule()
        await tasks.setRepeat(task, rule: weekly, from: .due, today: nil)
        try await eventually { shown?.rrule == "FREQ=WEEKLY;BYDAY=FR" }

        let custom = try RepeatDraft(rule: weekly, from: .completion, date: date(2027, 1, 29)).withInterval(3).rule()
        await tasks.setRepeat(try #require(shown), rule: custom, from: .completion, today: nil)
        try await eventually { shown?.repeatFrom == .completion && shown?.rrule == "FREQ=WEEKLY;INTERVAL=3;BYDAY=FR" }
        var stored = try await reread(id).task
        #expect(stored.rrule == "FREQ=WEEKLY;INTERVAL=3;BYDAY=FR")
        #expect(stored.repeatFrom == .completion)
        #expect(stored.seriesId == id)
        // The due date stays as it was.
        #expect(stored.dueDate == date(2027, 1, 29))

        await tasks.setRepeat(try #require(shown), rule: nil, from: .due, today: nil)
        try await eventually { shown?.rrule == nil }
        stored = try await reread(id).task
        #expect(stored.rrule == nil)
    }

    /// As quick-add dates `every mon`: the rule's first date from today.
    @Test func repeatingAnUndatedTaskDatesIt() async throws {
        // Wednesday 2 December 2026.
        let today = date(2026, 12, 2)
        let monday = try await newTask("Standup")
        let daily = try await newTask("Stretch")
        try await show(monday)
        let onMondays = RepeatPresetWeekly(days: [Weekday.monday.kotlin]).toRule()
        await tasks.setRepeat(try #require(shown), rule: onMondays, from: .due, today: today)
        try await eventually { shown?.rrule != nil }
        #expect(shown?.dueDate == date(2026, 12, 7))

        try await show(daily)
        await tasks.setRepeat(try #require(shown), rule: RepeatPresetDaily.shared.toRule(), from: .due, today: today)
        try await eventually { shown?.rrule != nil }
        #expect(shown?.dueDate == today)
        #expect(try await reread(daily).task.dueDate == today)
    }

    @Test func notesSaveAfterAPauseAndBeforeAnotherTaskShows() async throws {
        let first = try await newTask("First")
        let second = try await newTask("Second")
        inspector.notesSaveDelay = .milliseconds(50)
        try await show(first)
        #expect(inspector.notes.isEmpty)

        inspector.editNotes("See [the docs](https://example.com)")
        #expect(inspector.hasUnsavedNotes)
        try await eventually { shown?.notesMd == "See [the docs](https://example.com)" }
        #expect(!inspector.hasUnsavedNotes)

        // Typing, then straight to another task: the typing is still saved.
        inspector.notesSaveDelay = .seconds(60)
        inspector.editNotes("- [ ] milk\n- [x] eggs")
        try await show(second)
        #expect(inspector.notes.isEmpty)

        // Back again, the editor holds what was saved; emptying it clears the notes.
        try await show(first)
        let inspector = inspector
        try await eventually { inspector.notes == "- [ ] milk\n- [x] eggs" }
        #expect(try await reread(first).task.notesMd == "- [ ] milk\n- [x] eggs")
        inspector.editNotes("")
        await inspector.saveNotes()
        try await eventually { shown?.notesMd == nil }
        #expect(try await reread(first).task.notesMd == nil)
    }

    @Test func subtasksFromTheInspector() async throws {
        let id = try await newTask("Trip")
        try await show(id)
        await tasks.createSubtask(of: id, title: "Book flights")
        await tasks.createSubtask(of: id, title: "Book hotel")
        try await eventually { inspector.detail?.checklist.items.map(\.title) == ["Book flights", "Book hotel"] }

        let flights = try #require(inspector.detail?.checklist.items.first)
        await tasks.setCompleted(flights, true)
        await tasks.rename(try #require(inspector.detail?.checklist.items.last), to: "Book the hotel")
        try await eventually { inspector.detail?.checklist.progress?.done == 1 }
        try await eventually { inspector.detail?.checklist.items.last?.title == "Book the hotel" }

        await tasks.delete(flights.id)
        try await eventually { inspector.detail?.checklist.items.map(\.title) == ["Book the hotel"] }
        #expect(try await reread(id).checklist.items.map(\.title) == ["Book the hotel"])

        // A sub-task shows its parent, and has no checklist of its own.
        let sub = try #require(inspector.detail?.checklist.items.first)
        try await show(sub.id)
        #expect(inspector.detail?.parent?.id == id)
        #expect(inspector.detail?.task.isSubtask == true)
    }

    @Test func aDeletedTaskEmptiesTheInspector() async throws {
        let id = try await newTask("Gone")
        try await show(id)
        await tasks.delete(id)
        try await eventually { inspector.detail == nil }
        #expect(inspector.taskId == id)
        inspector.show(nil)
        #expect(inspector.taskId == nil)
    }
}

extension RepeatDraft {
    func withInterval(_ interval: Int) -> RepeatDraft {
        var draft = self
        draft.interval = interval
        return draft
    }
}
