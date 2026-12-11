import BackLogCore
import Foundation
import Testing
@testable import BackLog

@MainActor
struct AppSettingsTests {
    @Test func settingsSurviveARelaunch() {
        let defaults = scratchDefaults()
        let settings = AppSettings(defaults: defaults)
        #expect(settings.dateOrder == .dayMonth)
        #expect(settings.defaultListId == nil)
        settings.dateOrder = .monthDay
        settings.defaultListId = "work"

        let relaunched = AppSettings(defaults: defaults)
        #expect(relaunched.dateOrder == .monthDay)
        #expect(relaunched.defaultListId == "work")
        relaunched.defaultListId = nil
        #expect(AppSettings(defaults: defaults).defaultListId == nil)
    }

    @Test func theDateOrderReachesTheParser() {
        let settings = AppSettings(defaults: scratchDefaults())
        func month() -> Int32? {
            QuickAddParser.shared.parse(text: "Pay rent 5/12/2027", ctx: settings.quickAddContext(lists: [])).dueDate.map { $0.month.ordinal + 1 }
        }
        #expect(month() == 12)
        settings.dateOrder = .monthDay
        #expect(month() == 5)
    }

    @Test func aDeletedDefaultListFallsBackToTheInbox() async throws {
        let data = try await TestDatabase().open()
        let work = try await data.lists.create(name: "Work", color: .sky, icon: nil).id
        let model = ListsModel(repository: data.lists, navigation: NavigationModel())
        model.start()
        try await eventually { model.lists.count == 2 }

        let settings = AppSettings(defaults: scratchDefaults())
        #expect(settings.defaultList(in: model.lists)?.isInbox == true)
        settings.defaultListId = work
        #expect(settings.defaultList(in: model.lists)?.id == work)
        _ = try await data.lists.delete(listId: work)
        try await eventually { model.lists.count == 1 }
        #expect(settings.defaultList(in: model.lists)?.isInbox == true)
    }
}

@MainActor
struct DateViewsModelTests {
    @Test func countsFollowDatedTasks() async throws {
        let data = try await TestDatabase().open()
        let model = DateViewsModel(repository: data.dates)
        model.start()
        let context = AppSettings(defaults: scratchDefaults()).quickAddContext(lists: [])
        for text in ["Pay rent today", "Call bank tomorrow", "Undated"] {
            let parsed = QuickAddParser.shared.parse(text: text, ctx: context)
            _ = try await data.tasks.createFromQuickAdd(result: parsed, fallbackListId: nil, fallbackDueDate: nil)
        }
        try await eventually { model.todayCount == 1 && model.plannedCount == 2 }
        model.stop()
    }

    /// The shared clock crosses midnight while the models keep running.
    @Test func midnightMovesTasksBetweenGroups() async throws {
        // Local wall times, in whichever zone this Mac is in.
        let calendar = Calendar(identifier: .gregorian)
        func millis(_ day: Int, _ hour: Int, _ minute: Int) throws -> Int64 {
            let date = try #require(calendar.date(from: DateComponents(year: 2026, month: 12, day: day, hour: hour, minute: minute)))
            return Int64(date.timeIntervalSince1970 * 1000)
        }
        func date(_ day: Int32) -> Kotlinx_datetimeLocalDate { Kotlinx_datetimeLocalDate(year: 2026, month: 12, day: day) }

        let clock = ManualClock(epochMillis: try millis(2, 23, 59))
        let data = try await TestDatabase().open(clock: clock)
        let model = DateViewsModel(repository: data.dates)
        model.start()
        let tasks = TasksModel(repository: data.tasks)
        let inbox = try await data.tasks.createFromQuickAdd(
            result: QuickAddParser.shared.parse(text: "Undated", ctx: AppSettings(defaults: scratchDefaults()).quickAddContext(lists: [])),
            fallbackListId: nil, fallbackDueDate: nil
        )
        let listId = try #require(try await first(data.tasks.detail(taskId: inbox.id))).task.listId
        for day: Int32 in [1, 2, 3, 4] {
            await tasks.create(title: "\(day)", listId: listId, dueDate: date(day))
        }
        func titles(_ group: DueGroup, in sections: [DueSection]) -> [String] {
            sections.first { $0.group == group }?.tasks.map(\.task.title) ?? []
        }
        try await eventually { model.plannedCount == 4 }
        #expect(model.currentDate == date(2))
        #expect(titles(.overdue, in: model.today) == ["1"])
        #expect(titles(.today, in: model.today) == ["2"])
        #expect(titles(.tomorrow, in: model.planned) == ["3"])

        clock.set(epochMillis: try millis(3, 0, 0))
        data.dates.timeChanged()
        try await eventually { model.todayCount == 3 && titles(.tomorrow, in: model.planned) == ["4"] }
        #expect(model.currentDate == date(3))
        #expect(titles(.overdue, in: model.today) == ["1", "2"])
        #expect(titles(.today, in: model.today) == ["3"])
        #expect(titles(.overdue, in: model.planned) == ["1", "2"])
        #expect(titles(.today, in: model.planned) == ["3"])
        model.stop()
    }

    private func first(_ flow: SkieSwiftOptionalFlow<TaskDetail>) async throws -> TaskDetail? {
        for await value in flow { return value }
        return nil
    }
}

@MainActor
struct AppModelTests {
    /// The test host must never open the real database.
    @Test func hostedTestsDontOpenTheDatabase() {
        #expect(AppEnvironment.current.opensDatabaseAtLaunch == false)
    }

    private func app(directory: URL, test: String = #function) -> AppModel {
        AppModel(environment: AppEnvironment(
            defaults: scratchDefaults(test), databaseDirectory: directory, opensDatabaseAtLaunch: false
        ))
    }

    @Test func openingMakesTheModels() async throws {
        let app = app(directory: try TestDatabase().directory.appending(path: "new"))
        #expect(app.ready == nil)
        await app.open()
        let ready = try #require(app.ready)
        try await eventually { ready.lists.lists.map(\.name) == ["Inbox"] }
        #expect(ready.navigation.selection == .today)
    }

    /// The menu bar can't observe the models itself, so `MenuStore` follows them.
    @Test func theMenuStateFollowsTheModels() async throws {
        let app = app(directory: try TestDatabase().directory.appending(path: "new"))
        #expect(app.menu.state.titles.isEmpty)
        await app.open()
        let ready = try #require(app.ready)
        try await eventually { app.menu.state.enabled.contains(.go(.today)) }
        try await eventually { app.menu.state.lists.count == 1 }
        #expect(!app.menu.state.enabled.contains(.delete), "nothing is selected")

        await ready.lists.create(ListDraft(name: "Work", color: .sky, icon: nil))
        try await eventually { app.menu.state.lists.count == 2 }
        let work = try #require(ready.lists.lists.last)
        #expect(app.menu.state.titles[.go(.list(work.id))] == "Go to Work")
        ready.navigation.showsInspector = true
        try await eventually { app.menu.state.titles[.toggleInspector] == "Hide Inspector" }
    }

    @Test func choosingAnotherViewDropsTheSelectedTask() {
        let navigation = NavigationModel()
        navigation.selectedTaskId = "task"
        navigation.selection = .today
        #expect(navigation.selectedTaskId == "task")
        navigation.selection = .planned
        #expect(navigation.selectedTaskId == nil)
    }

    @Test func aDatabaseThatWontOpenSaysWhyAndCanBeRetried() async throws {
        // A file where the directory should go.
        let directory = try TestDatabase().directory.appending(path: "blocked")
        try Data().write(to: directory)
        let app = app(directory: directory)
        await app.open()
        guard case .failed(let message) = app.phase else {
            Issue.record("expected a failure")
            return
        }
        #expect(!message.isEmpty)

        try FileManager.default.removeItem(at: directory)
        await app.open()
        #expect(app.ready != nil)
    }
}
