import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// A list's sort on the Mac (5.20, D46): the shared rules through
/// `TaskListModel`, kept per list, and dragging off while it's on.
@MainActor
struct SortTests {
    /// A list whose tasks were made, edited and closed a few ms apart, so
    /// each date sort has one answer:
    /// - made in the order banana, Échalote, apple, Cherry, date, fig, Grape;
    /// - then apple's priority, banana's priority, Grape done, fig done,
    ///   apple done and reopened;
    /// - due: Cherry yesterday all day, apple yesterday at 9:00, banana in
    ///   2 days, date in 5, the rest undated.
    private func seedSortingList(in models: ReadyModels) async throws -> String {
        let data = models.data
        let list = try await data.lists.create(name: "Sorting", color: .teal, icon: nil).id
        let tasks: [(String, Kotlinx_datetimeLocalDate?, Kotlinx_datetimeLocalTime?)] = [
            ("banana", PreviewData.day(2), nil),
            ("Échalote", nil, nil),
            ("apple", PreviewData.day(-1), PreviewData.time(9, 0)),
            ("Cherry", PreviewData.day(-1), nil),
            ("date", PreviewData.day(5), nil),
            ("fig", nil, nil),
            ("Grape", nil, nil),
        ]
        var ids: [String: String] = [:]
        for (title, due, time) in tasks {
            let draft = TaskDraft(
                title: title, priority: .none, dueDate: due, dueTime: time, reminder: nil, rrule: nil,
                repeatFrom: .due, notesMd: nil
            )
            ids[title] = try await data.tasks.create(listId: list, draft: draft).id
            try await tick()
        }
        _ = try await data.tasks.setPriority(taskId: ids["apple"]!, priority: .high)
        try await tick()
        _ = try await data.tasks.setPriority(taskId: ids["banana"]!, priority: .low)
        try await tick()
        _ = try await data.tasks.complete(taskId: ids["Grape"]!, includeSubtasks: false)
        try await tick()
        _ = try await data.tasks.complete(taskId: ids["fig"]!, includeSubtasks: false)
        try await tick()
        _ = try await data.tasks.complete(taskId: ids["apple"]!, includeSubtasks: false)
        try await tick()
        _ = try await data.tasks.uncomplete(taskId: ids["apple"]!)
        return list
    }

    /// Stamps are in ms; a few between writes keeps their order unambiguous.
    private func tick() async throws { try await Task.sleep(for: .milliseconds(5)) }

    private func open(_ id: String, in models: ReadyModels, count: Int? = nil) async throws {
        models.perform(.go(.list(id)))
        models.taskList.show(id)
        try await eventually {
            guard let contents = models.taskList.contents, contents.list.id == id, models.dateViews.filterDays != nil
            else { return false }
            return count.map { contents.open.count + contents.completed.count == $0 } ?? true
        }
    }

    private func titles(_ rows: [TaskRow]) -> [String] {
        rows.compactMap { if case .task(let summary) = $0 { summary.task.title } else { nil } }
    }

    /// Each sort's default direction, then reversed: (open, completed).
    private static let expected: [SortBy: (first: ([String], [String]), reversed: ([String], [String]))] = [
        .manual: (
            (["banana", "Échalote", "apple", "Cherry", "date"], ["fig", "Grape"]),
            (["banana", "Échalote", "apple", "Cherry", "date"], ["fig", "Grape"])
        ),
        // Newest first, then oldest first.
        .created: (
            (["date", "Cherry", "apple", "Échalote", "banana"], ["Grape", "fig"]),
            (["banana", "Échalote", "apple", "Cherry", "date"], ["fig", "Grape"])
        ),
        .modified: (
            (["apple", "banana", "date", "Cherry", "Échalote"], ["fig", "Grape"]),
            (["Échalote", "Cherry", "date", "banana", "apple"], ["Grape", "fig"])
        ),
        // A task whose status never changed counts from when it was made.
        .statusChanged: (
            (["apple", "date", "Cherry", "Échalote", "banana"], ["fig", "Grape"]),
            (["banana", "Échalote", "Cherry", "date", "apple"], ["Grape", "fig"])
        ),
        // Case and accents ignored: É sorts as E.
        .title: (
            (["apple", "banana", "Cherry", "date", "Échalote"], ["fig", "Grape"]),
            (["Échalote", "date", "Cherry", "banana", "apple"], ["Grape", "fig"])
        ),
        // All day before timed within a day; undated last either way, in the list's order.
        .dueDate: (
            (["Cherry", "apple", "banana", "date", "Échalote"], ["fig", "Grape"]),
            (["date", "banana", "apple", "Cherry", "Échalote"], ["fig", "Grape"])
        ),
    ]

    /// Every sort both ways on a seeded list, through the rows the list
    /// shows; then away to another list and back, and a new launch.
    @Test func eachSortOrdersTheListAndIsKeptForIt() async throws {
        let models = try await PreviewModels.make()
        let list = try await seedSortingList(in: models)
        try await open(list, in: models, count: 7)
        models.taskList.showsCompleted = true
        #expect(models.taskList.sort.isManual)

        for by in SortBy.allCases {
            let expected = try #require(Self.expected[by])
            let sort = TaskSort.companion.of(by: by)
            models.taskList.setSort(sort)
            #expect(models.taskList.sort == sort)
            #expect(titles(models.taskList.openRows) == expected.first.0, "\(by.label), \(sort.directionLabel ?? "")")
            #expect(titles(models.taskList.completedRows) == expected.first.1, "\(by.label), \(sort.directionLabel ?? "")")
            // J and K go down the rows in the sort's order.
            #expect(models.visibleRows.compactMap(\.item?.title) == expected.first.0 + expected.first.1)

            models.taskList.setSort(sort.reversed())
            #expect(titles(models.taskList.openRows) == expected.reversed.0, "\(by.label), \(sort.reversed().directionLabel ?? "")")
            #expect(titles(models.taskList.completedRows) == expected.reversed.1, "\(by.label), \(sort.reversed().directionLabel ?? "")")
        }

        // Kept for this list only, as `TaskSort.encode` writes it; Manual isn't kept.
        let byTitle = TaskSort.companion.of(by: .title).reversed()
        models.taskList.setSort(byTitle)
        #expect(models.settings.listSorts[list] == "title:desc")
        #expect(models.taskList.shown?.list.id == list)
        let inbox = try #require(models.lists.lists.first { $0.isInbox }).id
        try await open(inbox, in: models)
        #expect(models.taskList.sort.isManual)
        try await open(list, in: models, count: 7)
        #expect(models.taskList.sort == byTitle)
        #expect(titles(models.taskList.openRows) == ["Échalote", "date", "Cherry", "banana", "apple"])
        #expect(AppSettings(defaults: models.settings.defaults).sort(forList: list) == byTitle)

        // The capsule's words, and × (Manual) takes it off.
        #expect(models.taskList.sort.summary == "Sort: Title, Z–A")
        models.taskList.setSort(TaskSort.companion.MANUAL)
        #expect(models.settings.listSorts[list] == nil)
        #expect(models.taskList.sort.summary == nil)
        #expect(titles(models.taskList.openRows) == ["banana", "Échalote", "apple", "Cherry", "date"])
    }

    /// The filter picks the rows, then the sort orders them, and the counts
    /// don't change with the sort.
    @Test func theSortOrdersWhatTheFilterKeeps() async throws {
        let models = try await PreviewModels.make()
        let list = try await seedSortingList(in: models)
        try await open(list, in: models, count: 7)
        models.taskList.setFilter(TaskFilter(statusIds: [], due: .overdue, contextIds: [], priority: nil))
        #expect(titles(models.taskList.openRows) == ["apple", "Cherry"])
        models.taskList.setSort(TaskSort.companion.of(by: .title).reversed())
        #expect(titles(models.taskList.openRows) == ["Cherry", "apple"])
        let contents = try #require(models.taskList.contents)
        #expect(TaskListView.counts(contents, shown: try #require(models.taskList.shown)) == "2 of 5 open · 0 of 2 done")
    }

    /// Under a sort, tasks can't be dragged or moved with ⌘↑ and ⌘↓, Tab
    /// says why, and N adds at the end, where the new task shows in the
    /// sort's place. Sub-tasks keep their manual order and still drag.
    @Test func dragIsOffUnderASort() async throws {
        let models = try await PreviewModels.make()
        let list = try await seedSortingList(in: models)
        try await open(list, in: models, count: 7)
        let banana = try #require(models.taskList.contents?.open.first { $0.task.title == "banana" }).task.id
        _ = try await models.data.tasks.createSubtask(parentId: banana, title: "peel")
        _ = try await models.data.tasks.createSubtask(parentId: banana, title: "slice")
        models.tasks.toggleExpanded(banana)
        try await eventually { models.taskList.openRows.contains { if case .subtask = $0 { true } else { false } } }

        let taskRows = models.taskList.openRows.filter { if case .task = $0 { true } else { false } }
        let subtaskRows = models.taskList.openRows.filter { if case .subtask = $0 { true } else { false } }
        #expect(subtaskRows.count == 2)
        // In manual order, everything drags.
        #expect(taskRows.allSatisfy(models.taskList.canDrag))
        #expect(subtaskRows.allSatisfy(models.taskList.canDrag))

        models.taskList.setSort(TaskSort.companion.of(by: .title))
        #expect(!models.taskList.sort.allowsDrag)
        #expect(!taskRows.contains(where: models.taskList.canDrag))
        #expect(subtaskRows.allSatisfy(models.taskList.canDrag))

        // A drop that got through anyway writes nothing.
        let rows = models.taskList.openRows
        let manual = models.taskList.contents?.open.map(\.task.title)
        let first = try #require(rows.firstIndex { if case .task = $0 { true } else { false } })
        await models.taskList.move(in: rows, from: [first], to: rows.count)
        try await Task.sleep(for: .milliseconds(100))
        #expect(models.taskList.contents?.open.map(\.task.title) == manual)

        // ⌘↑ and Tab explain, and change nothing.
        let cherry = try #require(models.taskList.contents?.open.first { $0.task.title == "Cherry" }).task.id
        models.navigation.selectedTaskId = cherry
        models.perform(.moveUp)
        #expect(models.navigation.notice?.contains("sorted by title") == true)
        models.perform(.indent)
        #expect(models.navigation.notice?.contains("make a sub-task") == true)
        try await Task.sleep(for: .milliseconds(100))
        #expect(models.taskList.contents?.open.map(\.task.title) == manual)
        #expect(models.taskList.contents?.open.first { $0.task.id == cherry }?.task.parentId == nil)

        // N with a row selected opens the field at the end, not under the row.
        models.perform(.newTask)
        #expect(models.tasks.adding == .task)
        models.tasks.endEditing()

        // A new task goes at the list's end, and shows where the sort puts it.
        let parsed = QuickAddParser.shared.parse(text: "avocado", ctx: models.settings.quickAddContext(lists: models.lists.lists))
        _ = try await models.tasks.createFromQuickAdd(parsed, fallbackListId: list)
        try await eventually { models.taskList.contents?.open.count == 6 }
        #expect(models.taskList.contents?.open.last?.task.title == "avocado")
        #expect(titles(models.taskList.openRows) == ["apple", "avocado", "banana", "Cherry", "date", "Échalote"])

        // Back to Manual: dragging is on again.
        models.taskList.setSort(TaskSort.companion.MANUAL)
        #expect(taskRows.allSatisfy(models.taskList.canDrag))
    }
}
