import BackLogCore
import Foundation
import Testing
@testable import BackLog

@MainActor
struct ListsModelTests {
    let database: TestDatabase
    let data: LocalData
    let navigation = NavigationModel()
    let model: ListsModel

    init() async throws {
        database = try TestDatabase()
        data = try await database.open()
        model = ListsModel(repository: data.lists, navigation: navigation)
        model.start()
        let model = model
        try await eventually { !model.summaries.isEmpty }
    }

    private func create(_ name: String, color: ListColor = .mint, icon: String? = nil) async throws -> String {
        let draft = ListDraft(name: name, color: color, icon: icon)
        await model.create(draft)
        let name = draft.trimmedName
        try await eventually { model.lists.contains { $0.name == name } }
        return try #require(model.lists.first { $0.name == name }).id
    }

    private var names: [String] { model.lists.map(\.name) }

    @Test func aNewDatabaseHasOnlyTheInbox() {
        #expect(names == ["Inbox"])
        #expect(model.lists[0].isInbox)
        #expect(model.lists[0].symbolName == "tray")
    }

    @Test func creatingAListAddsItLastAndSelectsIt() async throws {
        let id = try await create("  Work ", icon: "briefcase")
        #expect(names == ["Inbox", "Work"])
        #expect(navigation.selection == .list(id))
        #expect(model.list(id)?.color == .mint)
        #expect(model.list(id)?.symbolName == "briefcase")
    }

    @Test func editingChangesNameColourAndIcon() async throws {
        let id = try await create("Work")
        await model.update(id, to: ListDraft(name: "Office", color: .rose, icon: "building.2"))
        try await eventually { model.list(id).map(ListDraft.init) == ListDraft(name: "Office", color: .rose, icon: "building.2") }
        #expect(model.errorMessage == nil)
    }

    @Test func movedListsKeepTheirOrderAfterARelaunch() async throws {
        _ = try await create("A")
        _ = try await create("B")
        _ = try await create("C")
        await model.move(from: [3], to: 0)
        // Shown before the Flow confirms it.
        #expect(names == ["C", "Inbox", "A", "B"])
        await model.move(from: [1], to: 4)
        // The Flow may still be confirming the first move, so wait for the second.
        try await eventually { names == ["C", "A", "B", "Inbox"] }

        let relaunched = ListsModel(repository: try await database.open().lists, navigation: NavigationModel())
        relaunched.start()
        try await eventually { !relaunched.summaries.isEmpty }
        #expect(relaunched.lists.map(\.name) == ["C", "A", "B", "Inbox"])
    }

    @Test func aFailedWriteShowsAnErrorAndRestoresTheOrder() async throws {
        let id = try await create("Work")
        // Deleted behind the model's back, and the model isn't listening.
        model.stop()
        _ = try await data.lists.delete(listId: id)
        await model.move(from: [1], to: 0)
        #expect(model.errorMessage != nil)
        #expect(names == ["Inbox", "Work"])
    }

    @Test func deletingTheSelectedListSelectsToday() async throws {
        let id = try await create("Work")
        let summary = try #require(model.summaries.first { $0.list.id == id })
        model.requestDeletion(summary)
        #expect(model.pendingDeletion?.list.id == id)
        await model.delete(id)
        try await eventually { names == ["Inbox"] }
        #expect(navigation.selection == .today)
        #expect(model.pendingDeletion == nil)
    }

    @Test func theInboxIsProtected() async throws {
        model.requestDeletion(model.summaries[0])
        #expect(model.pendingDeletion == nil)
        await model.delete(model.lists[0].id)
        #expect(model.errorMessage != nil)
        #expect(names == ["Inbox"])
    }

    @Test func openCountsFollowTheTasks() async throws {
        let id = try await create("Work")
        let draft = TaskDraft(title: "Report", priority: .none, dueDate: nil, dueTime: nil, reminder: nil, rrule: nil, repeatFrom: .due, notesMd: nil)
        let task = try await data.tasks.create(listId: id, draft: draft)
        try await eventually { model.summaries.last?.openCount == 1 }
        _ = try await data.tasks.complete(taskId: task.id, includeSubtasks: false)
        try await eventually { model.summaries.last?.openCount == 0 }
    }

    @Test func aNewListStartsWithAnUnusedColour() async throws {
        #expect(model.newDraft.color == .mint)
        _ = try await create("Work", color: .mint)
        #expect(model.newDraft.color == .amber)
    }

    @Test(arguments: [
        (0, 2, "b", ["b", "a", "c"]), (0, 3, "c", ["b", "c", "a"]), (2, 1, "a", ["a", "c", "b"]),
    ])
    func moves(source: Int, destination: Int, after: String, order: [String]) throws {
        let move = try #require(ListMove(ids: ["a", "b", "c"], from: [source], to: destination))
        #expect(move.afterId == after)
        #expect(move.order == order)
    }

    @Test func moveToTopAndMovesThatChangeNothing() {
        let ids = ["a", "b", "c"]
        #expect(ListMove(ids: ids, from: [2], to: 0)?.afterId == nil)
        #expect(ListMove(ids: ids, from: [2], to: 0)?.order == ["c", "a", "b"])
        #expect(ListMove(ids: ids, from: [1], to: 1) == nil)
        #expect(ListMove(ids: ids, from: [1], to: 2) == nil)
        #expect(ListMove(ids: ids, from: [0, 1], to: 3) == nil)
    }

    @Test func everyCuratedIconExists() {
        #expect(ListIcons.all.filter { !ListIcons.exists($0) } == [])
        #expect(Set(ListIcons.all).count == ListIcons.all.count)
    }
}
