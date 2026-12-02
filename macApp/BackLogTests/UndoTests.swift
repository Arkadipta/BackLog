import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// Undo and redo through `UndoManager` (D15), against a real database file.
/// Each test compares everything the app can read before, after undo and
/// after redo: every list with its count and every live task with every field.
@MainActor
struct UndoTests {
    let database: TestDatabase
    let data: LocalData
    let models: ReadyModels
    /// Held here: `UndoModel` keeps it weakly, as it does the window's.
    let manager: UndoManager
    let work: String
    let home: String

    init() async throws {
        database = try TestDatabase()
        data = try await database.open()
        models = ReadyModels(data: data, settings: AppSettings(defaults: scratchDefaults("UndoTests")))
        manager = UndoManager()
        manager.groupsByEvent = false
        models.undo.manager = manager
        work = try await data.lists.create(name: "Work", color: .sky, icon: nil).id
        home = try await data.lists.create(name: "Home", color: .rose, icon: nil).id
    }

    /// Everything a relaunch would show, from a second connection to the file.
    private struct Snapshot: Equatable {
        let lists: [ListSummary]
        let tasks: [TaskItem]
    }

    private func snapshot() async throws -> Snapshot {
        let other = try await database.open()
        var lists: [ListSummary] = []
        for await value in other.lists.lists() { lists = value; break }
        var tasks: [TaskItem] = []
        for await value in other.tasks.allTasks() { tasks = value; break }
        return Snapshot(lists: lists, tasks: tasks)
    }

    private func add(_ title: String, to listId: String) async throws -> String {
        try #require(await models.tasks.create(title: title, listId: listId))
    }

    /// Runs `write` as a fresh undo step, then checks that Undo gives back
    /// the state before it and Redo the state after it, twice over.
    private func checkUndoable(_ name: String, _ write: () async throws -> Void) async throws {
        manager.removeAllActions()
        let before = try await snapshot()
        try await write()
        let after = try await snapshot()
        #expect(before != after, "\(name) changed nothing")
        #expect(manager.canUndo)
        #expect(manager.undoActionName == name)

        for _ in 0..<2 {
            manager.undo()
            await models.undo.settle()
            #expect(try await snapshot() == before, "undo \(name)")
            #expect(manager.redoActionName == name)

            manager.redo()
            await models.undo.settle()
            #expect(try await snapshot() == after, "redo \(name)")
            #expect(manager.undoActionName == name)
        }
        #expect(models.undo.errorMessage == nil)
        #expect(models.tasks.errorMessage == nil)
    }

    @Test func completeUndoesAndRedoes() async throws {
        let a = try await add("A", to: work)
        _ = try await add("B", to: work)
        let item = try await detail(a)
        try await checkUndoable("Complete") { await models.tasks.setCompleted(item, true) }
    }

    @Test func completingARepeatingTaskUndoesItsNextInstanceToo() async throws {
        let a = try await add("Water plants", to: work)
        let rule = try RepeatRule.companion.parse(text: "FREQ=DAILY")
        await models.tasks.setRepeat(try await detail(a), rule: rule, from: .due, today: Kotlinx_datetimeLocalDate(year: 2027, month: 3, day: 1))
        let item = try await detail(a)
        try await checkUndoable("Complete") { await models.tasks.setCompleted(item, true) }
    }

    @Test func completingWithTheSubtaskOfferIsOneStep() async throws {
        let a = try await add("A", to: work)
        await models.tasks.createSubtask(of: a, title: "one")
        await models.tasks.createSubtask(of: a, title: "two")
        let item = try await detail(a)
        try await checkUndoable("Complete") {
            await models.tasks.setCompleted(item, true)
            let offer = try #require(models.tasks.subtaskOffer)
            await models.tasks.accept(offer)
        }
        // Declining leaves the completion alone as the step.
        let b = try await add("B", to: work)
        await models.tasks.createSubtask(of: b, title: "three")
        manager.removeAllActions()
        let before = try await snapshot()
        await models.tasks.setCompleted(try await detail(b), true)
        #expect(!manager.canUndo, "waits for the answer")
        let offer = try #require(models.tasks.subtaskOffer)
        models.tasks.respond(to: offer, completingSubtasks: false)
        models.tasks.dismissOffer()
        try await Task.sleep(for: .milliseconds(50))
        #expect(manager.undoActionName == "Complete")
        manager.undo()
        #expect(!manager.canUndo, "one step, registered once")
        await models.undo.settle()
        #expect(try await snapshot() == before)
    }

    @Test func deleteUndoesAndRedoesWithSubtasks() async throws {
        let a = try await add("A", to: work)
        _ = try await add("B", to: work)
        await models.tasks.createSubtask(of: a, title: "one")
        try await checkUndoable("Delete") { await models.tasks.delete(a) }
    }

    @Test func moveToAnotherListUndoesAndRedoes() async throws {
        let a = try await add("A", to: work)
        await models.tasks.createSubtask(of: a, title: "one")
        _ = try await add("H", to: home)
        try await checkUndoable("Move to List") { await models.tasks.move(a, toList: home) }
    }

    @Test func reorderUndoesAndRedoes() async throws {
        _ = try await add("A", to: work)
        _ = try await add("B", to: work)
        let c = try await add("C", to: work)
        try await checkUndoable("Reorder") { _ = await models.tasks.reorder(c, after: nil) }
    }

    @Test func indentAndOutdentUndoAndRedo() async throws {
        let a = try await add("A", to: work)
        let b = try await add("B", to: work)
        _ = try await add("C", to: work)
        try await checkUndoable("Make Sub-task") {
            let refusal = await models.tasks.indent(b)
            #expect(refusal == nil)
        }
        #expect(try await detail(b).parentId == a)
        try await checkUndoable("Make Top-level Task") { await models.tasks.outdent(b) }
    }

    @Test func aRefusedIndentLeavesNothingToUndo() async throws {
        _ = try await add("A", to: work)
        manager.removeAllActions()
        let first = try await add("B", to: home)
        manager.removeAllActions()
        #expect(await models.tasks.indent(first) == .nothingAbove)
        #expect(!manager.canUndo)
    }

    @Test func listDeleteUndoesAndRedoesWithItsTasks() async throws {
        let a = try await add("A", to: work)
        await models.tasks.createSubtask(of: a, title: "one")
        let done = try await add("Done", to: work)
        await models.tasks.setCompleted(try await detail(done), true)
        try await checkUndoable("Delete List") { await models.lists.delete(work) }
    }

    @Test func undoAndRedoKeepTheirOrderWhenPressedQuickly() async throws {
        let a = try await add("A", to: work)
        manager.removeAllActions()
        let before = try await snapshot()
        await models.tasks.rename(try await detail(a), to: "B")
        await models.tasks.rename(try await detail(a), to: "C")
        await models.tasks.rename(try await detail(a), to: "D")
        // No waiting between them: each step waits for the one before.
        manager.undo()
        manager.undo()
        manager.undo()
        await models.undo.settle()
        #expect(try await snapshot() == before)
        manager.redo()
        manager.redo()
        await models.undo.settle()
        #expect(try await detail(a).title == "C")
    }

    @Test func listWritesHaveNamedSteps() async throws {
        await models.lists.create(ListDraft(name: "Errands", color: .mint, icon: nil))
        #expect(manager.undoActionName == "New List")
        var draft = ListDraft(name: "Errands", color: .mint, icon: nil)
        draft.name = "Shopping"
        let id = try #require(models.navigation.selection.flatMap { if case .list(let id) = $0 { id } else { nil } })
        try await eventually { models.lists.list(id) != nil }
        await models.lists.update(id, to: draft)
        #expect(manager.undoActionName == "Edit List")
        #expect(manager.undoMenuItemTitle == "Undo Edit List")
    }

    private func detail(_ id: String) async throws -> TaskItem {
        for await detail in data.tasks.detail(taskId: id) {
            return try #require(detail).task
        }
        throw TimedOut()
    }
}
