import BackLogCore
import Foundation
import Testing
import UserNotifications
@testable import BackLog

/// Notification Centre, as far as the scheduler can see it.
@MainActor
final class FakeNotifications: NotificationScheduling {
    /// Waiting to fire, by id.
    var pending: [String: PlannedReminder] = [:]
    /// On screen.
    var delivered: Set<String> = []
    var authorizationRequests = 0
    /// Every reminder scheduled, in order.
    var log: [String] = []
    /// Scheduling fails, as it does before notifications are allowed.
    var refusing = false
    /// The answer to the permission request, once `answer()` is called.
    private var answer: CheckedContinuation<Bool, Never>?

    struct NotAllowed: Error {}

    func requestAuthorization() async -> Bool {
        authorizationRequests += 1
        guard refusing else { return true }
        return await withCheckedContinuation { answer = $0 }
    }

    /// The user answers macOS's request.
    func answer(allowing: Bool) {
        refusing = !allowing
        answer?.resume(returning: allowing)
        answer = nil
    }
    func pendingIds() async -> [String] { Array(pending.keys) }
    func deliveredIds() async -> [String] { Array(delivered) }

    func remove(_ ids: [String]) async {
        for id in ids {
            pending[id] = nil
            delivered.remove(id)
        }
    }

    func removeDelivered(_ ids: [String]) async { delivered.subtract(ids) }

    func schedule(_ reminder: PlannedReminder) async throws {
        if refusing { throw NotAllowed() }
        pending[reminder.notificationId] = reminder
        log.append(reminder.notificationId)
    }

    /// The reminder fired: it moves from waiting to on screen.
    func fire(_ id: String) {
        pending[id] = nil
        delivered.insert(id)
    }
}

/// Reminders as notifications (2.6), against a real database file.
@MainActor
struct RemindersTests {
    let database: TestDatabase
    let data: LocalData
    let models: ReadyModels
    let notifications = FakeNotifications()
    let manager: UndoManager

    init() async throws {
        database = try TestDatabase()
        data = try await database.open()
        models = ReadyModels(
            data: data, settings: AppSettings(defaults: scratchDefaults("RemindersTests")), notifications: notifications
        )
        manager = UndoManager()
        manager.groupsByEvent = false
        models.undo.manager = manager
    }

    private static func millis(_ date: Date) -> Int64 { Int64(date.timeIntervalSince1970 * 1000) }

    /// A task with an absolute reminder `minutes` from now.
    private func task(_ title: String, remindIn minutes: Double) async throws -> String {
        let inbox = try await data.lists.create(name: title + " list", color: .sky, icon: nil).id
        let draft = TaskDraft(
            title: title, priority: .none, dueDate: nil, dueTime: nil,
            reminder: ReminderSpecAt(atMillis: Self.millis(.now.addingTimeInterval(minutes * 60))),
            rrule: nil, repeatFrom: .due, notesMd: nil
        )
        return try await data.tasks.create(listId: inbox, draft: draft).id
    }

    private func stored(_ id: String) async throws -> TaskItem {
        for await detail in data.tasks.detail(taskId: id) { return try #require(detail).task }
        throw TimedOut()
    }

    @Test func eachReminderIsScheduledAndFollowsEdits() async throws {
        let call = try await task("Call bank", remindIn: 2)
        let pay = try await task("Pay rent", remindIn: 90)
        let fake = notifications
        try await eventually { fake.pending.count == 2 }
        #expect(fake.authorizationRequests == 1)
        let first = try #require(fake.pending["reminder:\(call)"])
        #expect(first.title == "Call bank")
        #expect(abs(first.fireAtMillis - Self.millis(.now.addingTimeInterval(120))) < 5_000)

        // Moving one reschedules only that one.
        let scheduledBefore = fake.log.count
        let later = Self.millis(.now.addingTimeInterval(3 * 3600))
        _ = try await data.tasks.setReminder(taskId: pay, reminder: ReminderSpecAt(atMillis: later))
        try await eventually { fake.pending["reminder:\(pay)"]?.fireAtMillis == later }
        #expect(fake.log.count == scheduledBefore + 1)

        // Completing or deleting cancels.
        _ = try await data.tasks.complete(taskId: call, includeSubtasks: false)
        try await eventually { fake.pending["reminder:\(call)"] == nil }
        _ = try await data.tasks.delete(taskId: pay)
        try await eventually { fake.pending.isEmpty }
        #expect(fake.authorizationRequests == 1)
    }

    @Test func remindersWaitingForPermissionAreScheduledOnceItsGiven() async throws {
        let fake = FakeNotifications()
        fake.refusing = true
        let scheduler = ReminderScheduler(repository: data.reminders, notifications: fake)
        scheduler.start()
        let first = try await task("Call bank", remindIn: 30)
        try await eventually { fake.authorizationRequests == 1 && scheduler.applied != nil }
        await scheduler.settle()
        #expect(fake.pending.isEmpty)
        #expect(scheduler.hasUnscheduled)

        // Still unanswered: other changes go on being applied meanwhile.
        let second = try await task("Pay rent", remindIn: 60)
        try await Task.sleep(for: .milliseconds(100))
        await scheduler.settle()
        #expect(fake.pending.isEmpty)

        fake.answer(allowing: true)
        try await eventually { fake.pending.count == 2 }
        #expect(Set(fake.pending.keys) == ["reminder:\(first)", "reminder:\(second)"])
        #expect(!scheduler.hasUnscheduled)

        // Allowed later in System Settings instead: the next activation retries.
        fake.refusing = true
        _ = try await data.tasks.setReminder(
            taskId: first, reminder: ReminderSpecAt(atMillis: Self.millis(.now.addingTimeInterval(45 * 60)))
        )
        try await eventually { scheduler.hasUnscheduled }
        // The old request is gone too, so it can't ring at the old time.
        #expect(fake.pending["reminder:\(first)"] == nil)
        fake.refusing = false
        scheduler.retry()
        await scheduler.settle()
        #expect(abs((fake.pending["reminder:\(first)"]?.fireAtMillis ?? 0) - Self.millis(.now.addingTimeInterval(45 * 60))) < 5_000)
        #expect(fake.authorizationRequests == 1)
        scheduler.stop()
    }

    @Test func aLaunchStartsAfreshAndClearsStaleNotifications() async throws {
        let fake = FakeNotifications()
        // Left from the last launch: one waiting for a task deleted since, one
        // on screen for a task completed since, one on screen still open, and
        // something that isn't a reminder.
        let open = try await task("Still open", remindIn: -5)
        fake.pending["reminder:gone"] = PlannedReminder(
            taskId: "gone", title: "Gone", fireAtMillis: Self.millis(.now) + 60_000, dueDate: nil, dueTime: nil,
            listId: nil, seriesKey: nil
        )
        fake.delivered = ["reminder:done", "reminder:\(open)", "other"]
        let upcoming = try await task("Upcoming", remindIn: 30)

        let scheduler = ReminderScheduler(repository: data.reminders, notifications: fake)
        scheduler.start()
        try await eventually { scheduler.applied != nil }
        #expect(Set(fake.pending.keys) == ["reminder:\(upcoming)"])
        #expect(fake.delivered == ["reminder:\(open)", "other"])
        scheduler.stop()
    }

    @Test func aFiredReminderStaysOnScreenUntilItsTaskIsDone() async throws {
        // It fired a minute ago, so it's on screen and nothing waits.
        let id = try await task("Water plants", remindIn: -1)
        let fake = notifications
        let notification = "reminder:\(id)"
        fake.delivered.insert(notification)
        let other = try await task("Something else", remindIn: 60)
        try await eventually { fake.pending.count == 1 }
        #expect(fake.pending[notification] == nil)
        #expect(fake.delivered.contains(notification))

        // Snoozing schedules it again, and takes it off the screen.
        await models.reminders.perform(.snooze(minutes: 10), taskId: id)
        try await eventually { fake.pending[notification] != nil }
        #expect(!fake.delivered.contains(notification))
        let snoozed = try #require(fake.pending[notification])
        #expect(abs(snoozed.fireAtMillis - Self.millis(.now.addingTimeInterval(600))) < 5_000)

        // It fires again; another change leaves it on screen; completing takes it away.
        fake.fire(notification)
        _ = try await data.tasks.setTitle(taskId: other, title: "Something else again")
        try await Task.sleep(for: .milliseconds(100))
        #expect(fake.delivered.contains(notification))
        _ = try await data.tasks.complete(taskId: id, includeSubtasks: false)
        try await eventually { !fake.delivered.contains(notification) }
        #expect(Set(fake.pending.keys) == ["reminder:\(other)"])
    }

    @Test func theButtonsCompleteAndSnooze() async throws {
        let id = try await task("Call bank", remindIn: 2)
        let fake = notifications
        try await eventually { fake.pending["reminder:\(id)"] != nil }

        await models.reminders.perform(.snooze(minutes: 60), taskId: id)
        try await eventually {
            (fake.pending["reminder:\(id)"]?.fireAtMillis ?? 0) > Self.millis(.now.addingTimeInterval(3500))
        }
        // The reminder itself stays as it was set (D24).
        let reminder = try #require(try await stored(id).reminder)
        #expect(abs(reminder.atMillis - Self.millis(.now.addingTimeInterval(120))) < 5_000)

        await models.reminders.perform(.complete, taskId: id)
        try await eventually { fake.pending.isEmpty }
        #expect(try await stored(id).isCompleted)
        // Undoable from the main window.
        #expect(manager.undoActionName == "Complete")

        // A stale notification's buttons do nothing.
        await models.reminders.perform(.snooze(minutes: 10), taskId: id)
        await models.reminders.perform(.complete, taskId: id)
        try await Task.sleep(for: .milliseconds(100))
        #expect(fake.pending.isEmpty)
        #expect(manager.undoActionName == "Complete")
    }

    @Test func aButtonPressedWhileLaunchingWaitsForTheDatabase() async throws {
        let id = try await task("Call bank", remindIn: 2)
        let environment = AppEnvironment(
            defaults: scratchDefaults(), databaseDirectory: database.directory, opensDatabaseAtLaunch: false
        )
        let app = AppModel(environment: environment)
        let pressed = Task { await app.handleReminder(.complete, taskId: id) }
        try await Task.sleep(for: .milliseconds(50))
        #expect(app.ready == nil)
        await app.open()
        await pressed.value
        #expect(try await stored(id).isCompleted)
    }

    @Test func clickingANotificationOpensItsTask() async throws {
        let id = try await task("Call bank", remindIn: 2)
        let environment = AppEnvironment(
            defaults: scratchDefaults(), databaseDirectory: database.directory, opensDatabaseAtLaunch: false
        )
        let app = AppModel(environment: environment)
        var shown = false
        app.openMainWindow = { shown = true }
        await app.open()
        await app.handleReminder(.open, taskId: id)
        let ready = try #require(app.ready)
        #expect(shown)
        #expect(ready.navigation.selectedTaskId == id)
        #expect(ready.navigation.showsInspector)
        #expect(ready.navigation.selection == .list(try await stored(id).listId))
    }

    @Test func actionsAreReadFromTheirIdentifiers() {
        let click = UNNotificationDefaultActionIdentifier
        #expect(ReminderAction(identifier: click, defaultIdentifier: click) == .open)
        #expect(ReminderAction(identifier: "complete", defaultIdentifier: click) == .complete)
        #expect(ReminderAction(identifier: "snooze10", defaultIdentifier: click) == .snooze(minutes: 10))
        #expect(ReminderAction(identifier: "snooze60", defaultIdentifier: click) == .snooze(minutes: 60))
        #expect(ReminderAction(identifier: UNNotificationDismissActionIdentifier, defaultIdentifier: click) == nil)
        #expect(ReminderAction.taskId(fromNotificationId: "reminder:abc") == "abc")
        #expect(ReminderAction.taskId(fromNotificationId: "other") == nil)
    }

    @Test func aRequestFiresAtThePlannedInstantWithItsButtons() throws {
        let fireAt = Date(timeIntervalSince1970: 1_800_000_000)
        let reminder = PlannedReminder(
            taskId: "t1", title: "Call bank", fireAtMillis: Self.millis(fireAt),
            dueDate: PickerDates.localDate(.now), dueTime: Kotlinx_datetimeLocalTime(hour: 17, minute: 0, second: 0, nanosecond: 0),
            listId: nil, seriesKey: nil
        )
        let request = SystemNotifications.request(for: reminder)
        #expect(request.identifier == "reminder:t1")
        #expect(request.content.title == "Call bank")
        #expect(request.content.body.hasPrefix("Due today "))
        #expect(request.content.categoryIdentifier == SystemNotifications.categoryId)
        #expect(request.content.userInfo[SystemNotifications.taskIdKey] as? String == "t1")
        let trigger = try #require(request.trigger as? UNCalendarNotificationTrigger)
        #expect(!trigger.repeats)
        // Pinned to UTC, so whatever zone the Mac moves to, it's the same instant.
        #expect(trigger.dateComponents.timeZone == .gmt)
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = .gmt
        #expect(utc.date(from: trigger.dateComponents) == fireAt)
    }
}
