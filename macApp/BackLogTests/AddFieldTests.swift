import AppKit
import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// The task add fields read quick-add (2.8): the end-of-list field, N's field
/// at the cursor, and Today's and Planned's, each with its defaults.
@MainActor
struct AddFieldTests {
    let database: TestDatabase
    let data: LocalData
    let models: ReadyModels
    let settings: AppSettings
    let manager: UndoManager
    let work: String
    let home: String

    init() async throws {
        database = try TestDatabase()
        data = try await database.open()
        settings = AppSettings(defaults: scratchDefaults("AddFieldTests"))
        models = ReadyModels(data: data, settings: settings)
        manager = UndoManager()
        manager.groupsByEvent = false
        models.undo.manager = manager
        work = try await data.lists.create(name: "Work", color: .sky, icon: nil).id
        home = try await data.lists.create(name: "Home", color: .rose, icon: nil).id
        models.navigation.go(to: .list(work))
        models.taskList.show(work)
        let models = models
        let work = work
        try await eventually { models.taskList.contents != nil && models.lists.lists.count == 3 && models.lists.list(work) != nil }
    }

    private var field: QuickAddModel { models.addField }

    /// What a field shows, typed and then Return.
    private func add(_ text: String) async {
        field.update(text: text)
        await field.addFromRow()
    }

    private var titles: [String] { models.visibleRows.map { $0.item?.title ?? "+" } }

    /// A list's open top-level tasks, in its order, as a relaunch would read them.
    private func openTasks(_ listId: String) async throws -> [TaskItem] {
        let other = try await database.open()
        for await contents in other.tasks.listContents(listId: listId) { return try #require(contents).open.map(\.task) }
        throw TimedOut()
    }

    /// The one open task titled `title`, in whichever list it is.
    private func stored(titled title: String) async throws -> TaskItem {
        var found: [TaskItem] = []
        for list in models.lists.lists { found += try await openTasks(list.id).filter { $0.title == title } }
        return try #require(found.count == 1 ? found.first : nil, "one task titled \(title)")
    }

    private func id(of title: String) async throws -> String { try await stored(titled: title).id }

    private var inbox: String { models.lists.lists.first(where: \.isInbox)!.id }

    private func date(daysFromToday days: Int) -> Kotlinx_datetimeLocalDate {
        PickerDates.localDate(Calendar.current.date(byAdding: .day, value: days, to: .now)!)
    }

    private static let five = Kotlinx_datetimeLocalTime(hour: 17, minute: 0, second: 0, nanosecond: 0)

    // MARK: - The three fields save the spec's example

    @Test func aListsFieldFilesIntoItsListWithEveryToken() async throws {
        field.defaults = .init(listId: work)
        await add("Call bank tomorrow 5pm !high")
        let task = try await stored(titled: "Call bank")
        #expect(task.listId == work)
        #expect(task.dueDate == date(daysFromToday: 1))
        #expect(task.dueTime == Self.five)
        #expect(task.priority == .high)
        #expect(field.text.isEmpty, "ready for the next task")
        #expect(field.status == nil, "it shows in this list, so there's nothing to say")
        #expect(manager.undoActionName == "New Task")
    }

    @Test func nsFieldAddsAtTheCursorWithEveryToken() async throws {
        for title in ["A", "B"] { await models.tasks.create(title: title, listId: work) }
        try await eventually { titles == ["A", "B"] }
        models.navigation.selectedTaskId = try await id(of: "A")
        models.perform(.newTask)
        #expect(models.tasks.adding == .cursor)
        field.defaults = .init(listId: work, atCursor: true)
        await add("Call bank tomorrow 5pm !high")
        await add("Second")
        try await eventually { titles == ["A", "Call bank", "Second", "+", "B"] }
        let task = try await stored(titled: "Call bank")
        #expect(task.dueDate == date(daysFromToday: 1))
        #expect(task.dueTime == Self.five)
        #expect(task.priority == .high)
        // One undo step per task, placing included. "Second" was the anchor,
        // so the field goes to the end.
        manager.undo()
        await models.undo.settle()
        try await eventually { titles == ["A", "Call bank", "B", "+"] }
    }

    @Test func todaysFieldDatesTodayUnlessADateIsTyped() async throws {
        field.defaults = .init(dueToday: true)
        await add("Water plants")
        let plants = try await stored(titled: "Water plants")
        #expect(plants.dueDate == date(daysFromToday: 0))
        #expect(plants.dueTime == nil)
        #expect(plants.listId == inbox)

        await add("Call bank tomorrow 5pm !high")
        let bank = try await stored(titled: "Call bank")
        #expect(bank.dueDate == date(daysFromToday: 1))
        #expect(bank.dueTime == Self.five)
        #expect(bank.priority == .high)

        // It files into Settings' default list, unless `+list` says otherwise.
        settings.defaultListId = home
        await add("Fix the tap")
        #expect(try await stored(titled: "Fix the tap").listId == home)
        await add("Email boss +work")
        let email = try await stored(titled: "Email boss")
        #expect(email.listId == work)
        #expect(email.dueDate == date(daysFromToday: 0))
    }

    // MARK: - `+other`

    @Test func plusOtherInAListsFieldFilesIntoTheOtherListAndSaysSo() async throws {
        field.defaults = .init(listId: work)
        await add("Fix the tap +home")
        #expect(try await stored(titled: "Fix the tap").listId == home)
        #expect(field.status == .added(title: "Fix the tap", listName: "Home"))
        // Typing clears it.
        field.update(text: "x")
        #expect(field.status == nil)
    }

    @Test func plusOtherInNsFieldGoesToTheEndOfTheOtherListAndKeepsTheCursor() async throws {
        for title in ["A", "B"] { await models.tasks.create(title: title, listId: work) }
        await models.tasks.create(title: "H", listId: home)
        try await eventually { titles == ["A", "B"] }
        models.navigation.selectedTaskId = try await id(of: "A")
        models.perform(.newTask)
        field.defaults = .init(listId: work, atCursor: true)
        await add("Fix the tap +home")
        await add("A1")
        try await eventually { titles == ["A", "A1", "+", "B"] }
        #expect(try await openTasks(home).map(\.title) == ["H", "Fix the tap"])
    }

    // MARK: - Unknown lists

    @Test func anUnknownListOffersCreateListAndOtherwiseStaysInTheFieldsList() async throws {
        field.defaults = .init(listId: work)
        field.update(text: "Renew passport +travel")
        #expect(field.unknownListName == "travel")
        #expect(field.proposedListName == "Travel")
        #expect(field.fallbackList?.id == work, "the offer says it goes to Work")
        await field.addFromRow()
        #expect(try await stored(titled: "Renew passport").listId == work)

        field.update(text: "Pack +travel")
        await field.createList()
        #expect(field.unknownListName == nil)
        await field.addFromRow()
        let lists = models.lists
        try await eventually { lists.lists.contains { $0.name == "Travel" } }
        let travel = try #require(lists.lists.first { $0.name == "Travel" })
        #expect(try await stored(titled: "Pack").listId == travel.id)
        #expect(field.status == .added(title: "Pack", listName: "Travel"))
        #expect(models.navigation.selection == .list(work), "creating the list leaves the view alone")
    }

    // MARK: - One line, and whose text it is

    @Test func aRowFieldIsOneLineAndLeavesCmdWToTheWindow() {
        func key(_ code: UInt16, _ modifiers: NSEvent.ModifierFlags = [], _ chars: String? = nil) -> QuickAddKey? {
            QuickAddKey.action(keyCode: code, modifiers: modifiers, characters: chars, inRow: true)
        }
        #expect(key(13, .command, "w") == nil)
        #expect(key(37, .command, "l") == .createList)
        #expect(key(53) == .cancel)
        #expect(key(36) == .submit(.close))
        #expect(QuickAddField.Metrics.row.inRow)
        #expect(!QuickAddField.Metrics.panel.inRow && !QuickAddField.Metrics.menuBar.inRow)
    }

    @Test func theTextBelongsToTheFieldItWasTypedIn() {
        models.tasks.adding = .task
        field.update(text: "Half typed +ho")
        // Clicking away keeps it while that field stays open.
        #expect(field.text == "Half typed +ho")
        // Another field opening, or the view changing, clears it.
        models.tasks.adding = .cursor
        #expect(field.text.isEmpty)
        field.update(text: "More")
        models.tasks.endEditing()
        #expect(field.text.isEmpty)
        // The panel's text is its own.
        #expect(models.quickAdd !== field)
    }

    @Test func subtaskFieldsStayPlain() async throws {
        await models.tasks.create(title: "Trip", listId: work)
        let trip = try await id(of: "Trip")
        await models.tasks.createSubtask(of: trip, title: "book flights tomorrow !high")
        var items: [TaskItem] = []
        for await checklist in data.tasks.checklist(parentId: trip) { items = checklist.items; break }
        #expect(items.map(\.title) == ["book flights tomorrow !high"])
        #expect(items.first?.dueDate == nil)
        #expect(items.first?.priority == Priority.none)
    }
}
