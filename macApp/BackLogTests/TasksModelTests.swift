import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// Every row action, against a real database file.
@MainActor
struct TasksModelTests {
    let database: TestDatabase
    let data: LocalData
    let model: TasksModel
    let list: TaskListModel
    let listId: String

    init() async throws {
        database = try TestDatabase()
        data = try await database.open()
        model = TasksModel(repository: data.tasks)
        list = TaskListModel(repository: data.tasks, tasks: model)
        listId = try await data.lists.create(name: "Work", color: .sky, icon: nil).id
        list.show(listId)
        let list = list
        try await eventually { list.contents != nil }
    }

    private var openTitles: [String] { list.contents?.open.map(\.task.title) ?? [] }
    private var completedTitles: [String] { list.contents?.completed.map(\.task.title) ?? [] }

    private func add(_ titles: String...) async throws {
        for title in titles { await model.create(title: title, listId: listId) }
        let last = titles.last ?? ""
        try await eventually { openTitles.last == last }
    }

    private func task(_ title: String) throws -> TaskItem {
        let all = (list.contents?.open ?? []) + (list.contents?.completed ?? [])
        return try #require(all.first { $0.task.title == title }).task
    }

    /// Adds sub-tasks to the task, and leaves it expanded.
    private func addSubtasks(_ titles: String..., to parent: TaskItem) async throws {
        model.startAddingSubtask(to: parent.id)
        for title in titles { await model.createSubtask(of: parent.id, title: title) }
        let count = titles.count
        try await eventually { model.checklists[parent.id]?.items.count == count }
    }

    private func subtasks(_ parent: TaskItem) -> [String] { model.checklists[parent.id]?.items.map(\.title) ?? [] }

    @Test func addingPutsTrimmedTitlesAtTheEndAndIgnoresBlankOnes() async throws {
        try await add("A", "B")
        await model.create(title: "  C  ", listId: listId)
        await model.create(title: "   ", listId: listId)
        try await eventually { openTitles == ["A", "B", "C"] }
        #expect(model.errorMessage == nil)
    }

    @Test func completingMovesATaskToTheCompletedGroupAndBack() async throws {
        try await add("A", "B")
        await model.setCompleted(try task("A"), true)
        try await eventually { openTitles == ["B"] && completedTitles == ["A"] }
        #expect(model.subtaskOffer == nil)
        #expect(list.completedRows.isEmpty)
        list.showsCompleted = true
        #expect(list.completedRows.map(\.item?.title) == ["A"])
        await model.setCompleted(try task("A"), false)
        try await eventually { openTitles == ["A", "B"] && completedTitles.isEmpty }
    }

    @Test func renamingKeepsTheOldTitleWhenBlank() async throws {
        try await add("A")
        await model.rename(try task("A"), to: " Alpha ")
        try await eventually { openTitles == ["Alpha"] }
        await model.rename(try task("Alpha"), to: "  ")
        #expect(model.errorMessage == nil)
        #expect(openTitles == ["Alpha"])
    }

    @Test func deletingATaskDeletesItsSubtasksAndCollapsesIt() async throws {
        try await add("A", "B")
        let a = try task("A")
        try await addSubtasks("one", to: a)
        await model.delete(a.id)
        try await eventually { openTitles == ["B"] }
        #expect(!model.isExpanded(a.id))
        #expect(model.adding == nil)
    }

    @Test func draggingReordersAndSurvivesARelaunch() async throws {
        try await add("A", "B", "C")
        await list.move(in: list.openRows, from: [2], to: 0)
        // Shown before the Flow confirms it.
        #expect(openTitles == ["C", "A", "B"])

        let data = try await database.open()
        let relaunched = TaskListModel(repository: data.tasks, tasks: TasksModel(repository: data.tasks))
        relaunched.show(listId)
        try await eventually { relaunched.contents?.open.map(\.task.title) == ["C", "A", "B"] }
    }

    @Test func aMoveOfATaskDeletedMeanwhileShowsAnError() async throws {
        try await add("A", "B")
        let rows = list.openRows
        // Deleted after the drag started, so the write is refused.
        await model.delete(try task("B").id)
        try await eventually { openTitles == ["A"] }
        await list.move(in: rows, from: [1], to: 0)
        #expect(model.errorMessage != nil)
        #expect(openTitles == ["A"])
    }

    @Test func subtasksAreAddedTickedRenamedAndReordered() async throws {
        try await add("A")
        let a = try task("A")
        try await addSubtasks("one", "two", "three", to: a)
        #expect(subtasks(a) == ["one", "two", "three"])
        #expect(list.openRows.map(\.item?.title) == ["A", "one", "two", "three", nil])

        let one = try #require(model.checklists[a.id]?.items.first)
        await model.setCompleted(one, true)
        try await eventually { list.contents?.open.first?.progress == SubtaskProgress(done: 1, total: 3) }
        // It stays in place, ticked.
        #expect(model.checklists[a.id]?.items.map(\.isCompleted) == [true, false, false])

        await model.rename(one, to: "uno")
        try await eventually { subtasks(a) == ["uno", "two", "three"] }

        await list.move(in: list.openRows, from: [3], to: 1)
        #expect(subtasks(a) == ["three", "uno", "two"])
        model.collapse(a.id)
        #expect(list.openRows.map(\.item?.title) == ["A"])
        model.expand(a.id)
        try await eventually { subtasks(a) == ["three", "uno", "two"] }

        await model.delete(one.id)
        try await eventually { subtasks(a) == ["three", "two"] }
    }

    @Test func completingAParentOffersItsOpenSubtasks() async throws {
        try await add("A")
        let a = try task("A")
        try await addSubtasks("one", "two", "three", to: a)
        let one = try #require(model.checklists[a.id]?.items.first)
        await model.setCompleted(one, true)
        await model.setCompleted(a, true)
        let offer = try #require(model.subtaskOffer)
        #expect((offer.taskId, offer.title, offer.openCount) == (a.id, "A", 2))
        // Left alone unless the offer is taken.
        try await eventually { completedTitles == ["A"] }
        #expect(list.contents?.completed.first?.progress == SubtaskProgress(done: 1, total: 3))

        await model.accept(offer)
        #expect(model.subtaskOffer == nil)
        try await eventually { list.contents?.completed.first?.progress == SubtaskProgress(done: 3, total: 3) }
    }

    @Test func switchingListsShowsOnlyTheNewOnesTasks() async throws {
        try await add("A")
        let other = try await data.lists.create(name: "Home", color: .rose, icon: nil).id
        await model.create(title: "H", listId: other)
        list.show(other)
        #expect(list.contents == nil)
        try await eventually { openTitles == ["H"] }
        list.show(listId)
        try await eventually { openTitles == ["A"] }
    }
}

struct RowMoveTests {
    private static func item(_ id: String, parent: String? = nil) -> TaskItem {
        TaskItem(
            id: id, listId: "l", parentId: parent, title: id, notesMd: nil, priority: .none, dueDate: nil, dueTime: nil,
            reminder: nil, rrule: nil, repeatFrom: .due, seriesId: nil, completedAt: nil, sortKey: id
        )
    }

    private static let todo = TaskStatus(id: "todo", name: "TODO", category: .open, sortKey: "a0")

    /// a, [a1, a2, add], b, c
    private let rows: [TaskRow] = [
        .task(TaskSummary(task: item("a"), progress: nil, contexts: [], fields: [], status: Self.todo)),
        .subtask(item("a1", parent: "a"), parentId: "a"),
        .subtask(item("a2", parent: "a"), parentId: "a"),
        .addSubtask(parentId: "a"),
        .task(TaskSummary(task: item("b"), progress: nil, contexts: [], fields: [], status: Self.todo)),
        .task(TaskSummary(task: item("c"), progress: nil, contexts: [], fields: [], status: Self.todo)),
    ]

    /// A drop anywhere among a's sub-tasks goes right after a.
    @Test(arguments: [(5, 0, nil, "cab"), (5, 1, "a", "acb"), (5, 2, "a", "acb"), (5, 4, "a", "acb"), (0, 5, "b", "bac"), (0, 6, "c", "bca")])
    func tasks(source: Int, destination: Int, after: String?, order: String) throws {
        guard case .task(let move) = RowMove(rows: rows, from: [source], to: destination) else {
            Issue.record("not a task move")
            return
        }
        #expect(move.afterId == after)
        #expect(move.order.joined() == order)
    }

    @Test func dropsThatChangeNothing() {
        #expect(RowMove(rows: rows, from: [0], to: 3) == nil)
        #expect(RowMove(rows: rows, from: [4], to: 2) == nil)
        #expect(RowMove(rows: rows, from: [3], to: 0) == nil)
        #expect(RowMove(rows: rows, from: [1], to: 2) == nil)
    }

    @Test func subtasksStayInTheirChecklist() {
        for destination in [3, 4] {
            guard case .subtask(let move, "a") = RowMove(rows: rows, from: [1], to: destination) else {
                Issue.record("not a sub-task move")
                return
            }
            #expect(move.order == ["a2", "a1"])
            #expect(move.afterId == "a2")
        }
        guard case .subtask(let move, "a") = RowMove(rows: rows, from: [2], to: 1) else {
            Issue.record("not a sub-task move")
            return
        }
        #expect(move.afterId == nil)
        for destination in [0, 5, 6] {
            #expect(RowMove(rows: rows, from: [1], to: destination) == nil)
        }
    }
}

struct DueLabelTests {
    private let today = Kotlinx_datetimeLocalDate(year: 2026, month: 12, day: 2)

    private func label(_ y: Int32, _ m: Int32, _ d: Int32, at time: (Int32, Int32)? = nil) -> DueLabel {
        DueLabel(
            date: Kotlinx_datetimeLocalDate(year: y, month: m, day: d),
            time: time.map { Kotlinx_datetimeLocalTime(hour: $0.0, minute: $0.1, second: 0, nanosecond: 0) },
            today: today, locale: Locale(identifier: "en_GB")
        )
    }

    @Test func relativeDaysThenWeekdaysThenDates() {
        #expect(label(2026, 12, 1).text == "Yesterday")
        #expect(label(2026, 12, 2).text == "Today")
        #expect(label(2026, 12, 3).text == "Tomorrow")
        #expect(label(2026, 12, 4).text == "Fri")
        #expect(label(2026, 12, 8).text == "Tue")
        #expect(label(2026, 12, 9).text == "9 Dec")
        #expect(label(2026, 11, 28).text == "28 Nov")
        #expect(label(2027, 1, 5).text == "5 Jan 2027")
    }

    @Test func timesAndOverdue() {
        #expect(label(2026, 12, 2, at: (17, 0)).text == "Today 17:00")
        #expect(label(2026, 12, 2, at: (0, 5)).text == "Today 00:05")
        #expect(label(2026, 12, 1).isOverdue)
        // Overdue goes by date only (D10).
        #expect(!label(2026, 12, 2, at: (0, 5)).isOverdue)
        #expect(label(2026, 12, 2).isToday)
        #expect(!label(2026, 12, 3).isToday)
    }
}
