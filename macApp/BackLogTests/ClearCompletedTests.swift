import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// A list's "Delete Completed Tasks" setting (5.22, D49): the choice, its
/// confirmation, and the sweep at launch, at midnight, after a choice and
/// after a sync, on a clock the test moves.
@MainActor
struct ClearCompletedTests {
    let clock: ManualClock
    let data: LocalData
    let sweep: CompletedSweep
    let lists: ListsModel
    let listId: String

    private static let calendar = Calendar(identifier: .gregorian)

    /// Local wall time on a day of December 2026, in whichever zone this Mac is in.
    static func millis(day: Int, hour: Int) throws -> Int64 {
        let date = try #require(calendar.date(from: DateComponents(year: 2026, month: 12, day: day, hour: hour)))
        return Int64(date.timeIntervalSince1970 * 1000)
    }

    init() async throws {
        clock = ManualClock(epochMillis: try Self.millis(day: 2, hour: 12))
        data = try await TestDatabase().open(clock: clock)
        sweep = CompletedSweep(repository: data.tasks, dates: data.dates)
        lists = ListsModel(repository: data.lists, navigation: NavigationModel(), undo: UndoModel(repository: data.undo), sweep: sweep)
        lists.start()
        listId = try await data.lists.create(name: "Groceries", color: .mint, icon: nil).id
        let lists = lists, listId = listId
        try await eventually { lists.list(listId) != nil }
    }

    /// Moves the clock to `hour` on `day`, as the date ticker would see it.
    private func move(day: Int, hour: Int) throws {
        clock.set(epochMillis: try Self.millis(day: day, hour: hour))
        data.dates.timeChanged()
    }

    /// A task in the list, completed now.
    private func completed(_ title: String) async throws -> String {
        let draft = TaskDraft(title: title, priority: .none, dueDate: nil, dueTime: nil, reminder: nil, rrule: nil, repeatFrom: .due, notesMd: nil)
        let id = try await data.tasks.create(listId: listId, draft: draft).id
        _ = try await data.tasks.complete(taskId: id, includeSubtasks: false)
        return id
    }

    /// The list's Completed group, by title.
    private func completedTitles() async throws -> [String] {
        for await contents in data.tasks.listContents(listId: listId) {
            return contents?.completed.map(\.task.title) ?? []
        }
        return []
    }

    private var setting: ClearCompleted? { lists.list(listId)?.clearCompleted }

    @Test func turningItOnAsksWithTheCountThenOnlyOldTasksGoAndTheRestAtMidnight() async throws {
        sweep.start()
        _ = try await completed("Old")
        try move(day: 4, hour: 12)
        _ = try await completed("New")
        let list = try #require(lists.list(listId))

        await lists.chooseClearCompleted(.day, for: list)
        let request = try #require(lists.pendingClearing)
        #expect(request.count == 1)
        #expect(request.period == .day)
        #expect(request.title == "Delete completed tasks after a day?")
        #expect(request.message.hasPrefix("1 completed task in “Groceries” was completed more than a day ago"))
        #expect(request.confirmTitle == "Delete 1 Task")
        #expect(setting == nil, "nothing is saved before the confirmation")
        #expect(try await completedTitles() == ["Old", "New"])

        await lists.confirmClearing(request)
        #expect(lists.pendingClearing == nil)
        let lists = lists, listId = listId
        try await eventually { lists.list(listId)?.clearCompleted == .day }
        #expect(try await completedTitles() == ["New"])

        // "New" was completed at noon on the 4th: a day later, the next midnight's sweep is too soon…
        try move(day: 5, hour: 0)
        try await Task.sleep(for: .milliseconds(200))
        #expect(try await completedTitles() == ["New"])
        // …and the one after takes it.
        try move(day: 6, hour: 0)
        try await eventuallyAsync { try await completedTitles().isEmpty }
        sweep.stop()
    }

    @Test func cancellingTheConfirmationChangesNothing() async throws {
        _ = try await completed("Old")
        try move(day: 10, hour: 12)
        await lists.chooseClearCompleted(.week, for: try #require(lists.list(listId)))
        #expect(lists.pendingClearing?.count == 1)
        lists.pendingClearing = nil
        try await Task.sleep(for: .milliseconds(100))
        #expect(setting == nil)
        #expect(try await completedTitles() == ["Old"])
    }

    @Test func aChoiceThatDeletesNothingNowIsSavedWithoutAsking() async throws {
        _ = try await completed("Recent")
        try move(day: 3, hour: 12)
        await lists.chooseClearCompleted(.week, for: try #require(lists.list(listId)))
        #expect(lists.pendingClearing == nil)
        let lists = lists, listId = listId
        try await eventually { lists.list(listId)?.clearCompleted == .week }

        // Shortening it to a day would delete "Recent", so that asks.
        await lists.chooseClearCompleted(.day, for: try #require(lists.list(listId)))
        #expect(lists.pendingClearing?.count == 1)
        lists.pendingClearing = nil

        // Never deletes nothing, so it never asks.
        await lists.chooseClearCompleted(nil, for: try #require(lists.list(listId)))
        try await eventually { lists.list(listId)?.clearCompleted == nil }
        #expect(lists.pendingClearing == nil)
        #expect(try await completedTitles() == ["Recent"])
    }

    @Test func theSweepRunsAtLaunch() async throws {
        _ = try await completed("Old")
        try move(day: 2 + 31, hour: 12)
        _ = try await data.lists.setClearCompleted(listId: listId, period: .month)
        #expect(try await completedTitles() == ["Old"])
        sweep.start()
        try await eventuallyAsync { try await completedTitles().isEmpty }
        sweep.stop()
    }

    @Test func theSweepRunsAfterASyncCycle() async throws {
        _ = try await completed("Old")
        try move(day: 9, hour: 13)
        _ = try await data.lists.setClearCompleted(listId: listId, period: .week)

        // Nothing listens on port 9, so the cycle runs and fails at once.
        let sync = SyncModel(data: data, settings: AppSettings(defaults: scratchDefaults()), secrets: InMemorySecretStore(), timing: nil)
        let sweep = sweep
        sync.onCycle = { await sweep.sweep() }
        #expect(sync.beginSetup(link: PairingLink(workerUrl: "http://127.0.0.1:9", secret: SyncSecret.companion.generate().encoded).text))
        sync.setup?.check = .connected("http://127.0.0.1:9")
        await sync.finishSetup()
        #expect(sync.isPaired)
        #expect(try await completedTitles() == ["Old"])

        await sync.cycle(force: true)
        #expect(try await completedTitles().isEmpty)
        await sync.unpair()
    }

    @Test func menuTitles() {
        #expect(ClearCompleted.choices.map(ClearCompleted.menuTitle) == [
            "Never", "After a Day", "After a Week", "After a Month", "After a Year",
        ])
    }
}

/// `eventually` for a condition that has to await.
@MainActor
private func eventuallyAsync(_ condition: () async throws -> Bool) async throws {
    for _ in 0..<500 {
        if try await condition() { return }
        try await Task.sleep(for: .milliseconds(10))
    }
    throw TimedOut()
}
