import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// What the main window's keys do, through the commands they run, against a
/// real database file.
@MainActor
struct CommandsTests {
    let database: TestDatabase
    let data: LocalData
    let models: ReadyModels
    let manager: UndoManager
    let work: String

    init() async throws {
        database = try TestDatabase()
        data = try await database.open()
        models = ReadyModels(data: data, settings: AppSettings(defaults: scratchDefaults("CommandsTests")))
        manager = UndoManager()
        manager.groupsByEvent = false
        models.undo.manager = manager
        work = try await data.lists.create(name: "Work", color: .sky, icon: nil).id
        models.navigation.go(to: .list(work))
        // The list view does this when it appears.
        models.taskList.show(work)
        let models = models
        try await eventually { models.taskList.contents != nil && models.lists.list(work) != nil }
    }

    private var titles: [String] { models.visibleRows.map { $0.item?.title ?? "+" } }

    private func add(_ titles: String...) async throws {
        for title in titles { await models.tasks.create(title: title, listId: work) }
        let last = titles.last
        try await eventually { self.titles.last == last }
    }

    private func select(_ title: String) throws {
        models.navigation.selectedTaskId = try #require(models.visibleRows.first { $0.item?.title == title }?.id)
    }

    private var selectedTitle: String? { models.selectedRow?.item?.title }

    @Test func jAndKMoveTheSelectionAndStopAtTheEnds() async throws {
        try await add("A", "B", "C")
        models.moveSelection(by: 1)
        #expect(selectedTitle == "A")
        models.moveSelection(by: 1)
        models.moveSelection(by: 1)
        models.moveSelection(by: 1)
        #expect(selectedTitle == "C")
        models.moveSelection(by: -1)
        #expect(selectedTitle == "B")
    }

    @Test func newTaskGoesAtTheCursorInTypingOrder() async throws {
        try await add("A", "B")
        try select("A")
        models.perform(.newTask)
        #expect(models.tasks.adding == .cursor)
        #expect(titles == ["A", "+", "B"], "the field opens under A")
        let field = models.addField
        field.defaults = .init(listId: work, atCursor: true)
        for title in ["A1", "A2"] {
            field.update(text: title)
            await field.addFromRow()
        }
        try await eventually { titles == ["A", "A1", "A2", "+", "B"] }
        #expect(manager.undoActionName == "New Task")
        manager.undo()
        await models.undo.settle()
        // A2 was the anchor, so the field goes to the end.
        try await eventually { titles == ["A", "A1", "B", "+"] }

        // Nothing selected: the field at the end.
        models.tasks.endEditing()
        models.navigation.selectedTaskId = nil
        models.perform(.newTask)
        #expect(models.tasks.adding == .task)
    }

    @Test func spaceCompletesAndTheSelectionMovesOn() async throws {
        try await add("A", "B", "C")
        try select("B")
        models.perform(.complete)
        try await eventually { titles == ["A", "C"] }
        // The list view applies the pending selection when its rows change.
        let pending = try #require(models.navigation.selectionAfterRemoval)
        #expect(pending.removed != pending.next)
        #expect(models.visibleRows.first { $0.id == pending.next }?.item?.title == "C")
        #expect(manager.undoActionName == "Complete")
        models.perform(.undo)
        await models.undo.settle()
        try await eventually { titles == ["A", "B", "C"] }
    }

    @Test func tabIndentsAndShiftTabOutdents() async throws {
        try await add("A", "B")
        try select("B")
        models.perform(.indent)
        try await eventually { titles == ["A", "B", "+"] }
        #expect(models.tasks.isExpanded(try #require(models.visibleRows.first?.id)))
        #expect(selectedTitle == "B", "the sub-task stays selected")
        models.perform(.outdent)
        try await eventually { titles == ["A", "+", "B"] }
    }

    @Test func aRefusedIndentSaysWhy() async throws {
        try await add("A", "B")
        try select("A")
        models.perform(.indent)
        try await eventually { models.navigation.notice != nil }
        #expect(models.navigation.notice == IndentRefusal.nothingAbove.message)

        let b = try #require(models.visibleRows.last?.item)
        await models.tasks.setNotes(b.id, "Some notes")
        try select("B")
        models.perform(.indent)
        try await eventually { models.navigation.notice == IndentRefusal.hasNotes.message }
    }

    @Test func cmdUpAndDownReorderWithinTheGroup() async throws {
        try await add("A", "B", "C")
        try select("C")
        models.perform(.moveUp)
        try await eventually { titles == ["A", "C", "B"] }
        models.perform(.moveUp)
        try await eventually { titles == ["C", "A", "B"] }
        models.perform(.moveUp)
        models.perform(.moveDown)
        try await eventually { titles == ["A", "C", "B"] }
        models.perform(.moveDown)
        try await eventually { titles == ["A", "B", "C"] }
        #expect(selectedTitle == "C")
    }

    @Test func subtasksReorderWithinTheirChecklist() async throws {
        try await add("A")
        let a = try #require(models.visibleRows.first?.item)
        models.tasks.startAddingSubtask(to: a.id)
        for title in ["one", "two"] { await models.tasks.createSubtask(of: a.id, title: title) }
        try await eventually { titles == ["A", "one", "two", "+"] }
        try select("two")
        models.perform(.moveUp)
        try await eventually { titles == ["A", "two", "one", "+"] }
    }

    @Test func cmdBackspaceDeletesUndoablyAndSelectsTheNextRow() async throws {
        try await add("A", "B")
        try select("A")
        models.perform(.delete)
        try await eventually { titles == ["B"] }
        #expect(models.navigation.selectionAfterRemoval.map(\.next) == models.visibleRows.first?.id)
        #expect(manager.undoActionName == "Delete")
        models.perform(.undo)
        await models.undo.settle()
        try await eventually { titles == ["A", "B"] }
        models.perform(.redo)
        await models.undo.settle()
        try await eventually { titles == ["B"] }
    }

    @Test func fieldKeysOpenAPopoverAndApplyIt() async throws {
        try await add("A")
        try select("A")
        let task = try #require(models.selectedRow?.item)
        for kind in FieldKind.allCases {
            models.perform(.field(kind))
            #expect(models.navigation.fieldEditor == FieldEditor(kind: kind, taskId: task.id))
        }
        let home = try await data.lists.create(name: "Home", color: .rose, icon: nil).id
        try await eventually { models.lists.list(home) != nil }
        for (text, kind) in [("tomorrow 5pm", FieldKind.due), ("30m", .reminder), ("every mon", .repeats), ("high", .priority)] {
            let current = try await detail(task.id)
            guard case .value(let fragment, _) = models.parse(text, as: kind, for: current) else {
                Issue.record("\(text)")
                continue
            }
            await models.apply(fragment, to: current)
        }
        let done = try await detail(task.id)
        #expect(done.dueTime?.hour == 17)
        #expect(done.reminder is ReminderBeforeDue)
        #expect(done.rrule?.hasPrefix("FREQ=WEEKLY;BYDAY=MO") == true)
        #expect(done.priority == .high)
        guard case .value(let move, _) = models.parse("hom", as: .list, for: done) else {
            Issue.record("no list")
            return
        }
        await models.apply(move, to: done)
        try await eventually { titles.isEmpty }
        #expect(try await detail(task.id).listId == home)
        #expect(manager.undoActionName == "Move to List")
    }

    @Test func subtasksHaveNoFieldPopovers() async throws {
        try await add("A")
        let a = try #require(models.visibleRows.first?.item)
        models.tasks.startAddingSubtask(to: a.id)
        await models.tasks.createSubtask(of: a.id, title: "one")
        try await eventually { titles == ["A", "one", "+"] }
        try select("one")
        models.perform(.field(.due))
        #expect(models.navigation.fieldEditor == nil)
        #expect(models.navigation.notice != nil)
        #expect(!models.canPerform(.indent))
        #expect(models.canPerform(.outdent))
    }

    @Test func goShowsTheSidebarItemWithTheKeyboardInTheList() {
        models.perform(.go(.planned))
        #expect(models.navigation.selection == .planned)
        #expect(models.navigation.wantsListFocus)
        #expect(!models.canPerform(.moveUp), "Planned is in date order")
    }

    @Test func thePaletteFindsTasksAndRunsThem() async throws {
        try await add("Call bank", "Buy milk")
        models.palette.start()
        try await eventually { models.palette.tasks.count == 2 }
        models.palette.query = "cbnk"
        let first = try #require(models.paletteItems.first)
        guard case .task(let task) = first else {
            Issue.record("\(first.id)")
            return
        }
        #expect(task.title == "Call bank")
        models.navigation.showsPalette = true
        models.run(first)
        #expect(!models.navigation.showsPalette)
        #expect(models.navigation.selectedTaskId == task.id)
        models.palette.stop()
    }

    private func detail(_ id: String) async throws -> TaskItem {
        for await detail in data.tasks.detail(taskId: id) {
            return try #require(detail).task
        }
        throw TimedOut()
    }
}
