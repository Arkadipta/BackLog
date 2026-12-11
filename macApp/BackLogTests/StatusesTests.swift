import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// Task statuses on the Mac (2.10), against a real database file: S and
/// Shift+S, rows and the inspector, a list that uses only TODO and DONE,
/// the list editor's checklist, Settings › Statuses, and undo.
@MainActor
struct StatusesTests {
    let database: TestDatabase
    let data: LocalData
    let models: ReadyModels
    let manager: UndoManager
    /// Uses the default set: TODO, ONGOING, DONE, CANCELLED.
    let work: String
    /// Uses only TODO and DONE.
    let plain: String

    init() async throws {
        database = try TestDatabase()
        data = try await database.open()
        models = ReadyModels(data: data, settings: AppSettings(defaults: scratchDefaults("StatusesTests")))
        manager = UndoManager()
        manager.groupsByEvent = false
        models.undo.manager = manager
        work = try await data.lists.create(name: "Work", color: .sky, icon: nil).id
        plain = try await data.lists.create(name: "Groceries", color: .rose, icon: nil).id
        for id in TaskStatus.companion.NEW_LIST_IDS {
            _ = try await data.statuses.removeFromList(listId: plain, statusId: id)
        }
        models.navigation.go(to: .list(work))
        models.taskList.show(work)
        let models = models
        let (work, plain) = (work, plain)
        try await eventually {
            models.taskList.contents != nil && models.lists.list(plain) != nil
                && models.statuses.usesStatuses(work) && models.statuses.set(ofList: plain).count == 2
                && models.dateViews.currentDate != nil
        }
    }

    // MARK: - Helpers

    private func status(_ name: String) throws -> TaskStatus {
        try #require(models.statuses.statuses.first { $0.name == name })
    }

    @discardableResult
    private func add(_ title: String, to list: String? = nil, due: Kotlinx_datetimeLocalDate? = nil, rrule: String? = nil) async throws -> String {
        let draft = TaskDraft(
            title: title, priority: .none, dueDate: due, dueTime: nil, reminder: nil, rrule: rrule,
            repeatFrom: .due, notesMd: nil
        )
        return try await data.tasks.create(listId: list ?? work, draft: draft).id
    }

    /// The list's rows, open then completed, as a summary each.
    private var shownSummaries: [TaskSummary] {
        models.visibleRows.compactMap { if case .task(let summary) = $0 { summary } else { nil } }
    }

    private func summary(_ title: String) -> TaskSummary? {
        let contents = models.taskList.contents
        return ((contents?.open ?? []) + (contents?.completed ?? [])).first { $0.task.title == title }
    }

    private func isOpen(_ title: String) -> Bool {
        models.taskList.contents?.open.contains { $0.task.title == title } == true
    }

    private func isCompleted(_ title: String) -> Bool {
        models.taskList.contents?.completed.contains { $0.task.title == title } == true
    }

    private func select(_ title: String) throws {
        models.navigation.selectedTaskId = try #require(models.visibleRows.first { $0.item?.title == title }?.id)
    }

    private var selectedTitle: String? { models.selectedRow?.item?.title }

    private func undo() async {
        manager.undo()
        await models.undo.settle()
    }

    // MARK: - Done when: S steps TODO → ONGOING → DONE → CANCELLED → TODO

    @Test func sStepsThroughTheDefaultSetAndEachStepIsUndone() async throws {
        #expect(models.statuses.set(ofList: work).map(\.name) == ["TODO", "ONGOING", "DONE", "CANCELLED"])
        try await add("Write report")
        try await add("Call bank")
        try await eventually { summary("Call bank") != nil }
        try select("Write report")
        #expect(models.title(of: .status(forward: true)) == "Next Status: ONGOING")
        #expect(models.title(of: .status(forward: false)) == "Previous Status: CANCELLED")

        let steps: [(name: String, closed: Bool)] = [("ONGOING", false), ("DONE", true), ("CANCELLED", true), ("TODO", false)]
        for step in steps {
            models.perform(.status(forward: true))
            try await eventually { summary("Write report")?.status.name == step.name }
            // Each closed step leaves the open group, and each open step comes back.
            #expect(isCompleted("Write report") == step.closed, "\(step.name)")
            #expect(isOpen("Write report") == !step.closed, "\(step.name)")
            #expect(summary("Write report")?.task.isCompleted == step.closed)
            // It stays selected, in the Completed group if it's closed, so the next S goes on from it.
            #expect(selectedTitle == "Write report", "\(step.name)")
            #expect(manager.undoActionName == "Set Status")
        }
        #expect(models.taskList.showsCompleted)
        #expect(summary("Call bank")?.status.name == "TODO", "the other task is untouched")

        // Every step is one undo step, back through the same statuses.
        for name in ["CANCELLED", "DONE", "ONGOING", "TODO"] {
            await undo()
            try await eventually { summary("Write report")?.status.name == name }
        }
        #expect(isOpen("Write report"))
        #expect(!manager.canUndo)

        // Shift+S goes the other way, wrapping from TODO to CANCELLED.
        models.perform(.status(forward: false))
        try await eventually { summary("Write report")?.status.name == "CANCELLED" }
        #expect(isCompleted("Write report"))
    }

    @Test func aCancelledTaskShowsItsChipAndACrossAndTheInspectorPicksAny() async throws {
        let id = try await add("Old idea")
        try await eventually { summary("Old idea") != nil }
        let row = try #require(summary("Old idea"))
        #expect(!row.status.showsOnRow, "TODO shows no chip")

        models.inspector.show(id)
        let inspector = models.inspector
        try await eventually { inspector.detail?.task.id == id }
        #expect(inspector.detail?.statuses.map(\.name) == ["TODO", "ONGOING", "DONE", "CANCELLED"])
        await models.tasks.setStatus(row.task, to: try status("CANCELLED"))
        try await eventually { summary("Old idea")?.status.name == "CANCELLED" && inspector.detail?.status.name == "CANCELLED" }
        #expect(summary("Old idea")?.status.showsOnRow == true)
        #expect(summary("Old idea")?.task.isCompleted == true)
        #expect(manager.undoActionName == "Set Status")
        await undo()
        try await eventually { summary("Old idea")?.status.name == "TODO" && summary("Old idea")?.task.isCompleted == false }
    }

    // MARK: - Done when: cancelling a recurring task creates its next instance

    @Test func cancellingARecurringTaskCreatesItsNextInstance() async throws {
        let due = Kotlinx_datetimeLocalDate(year: 2026, month: 12, day: 14)
        try await add("Water plants", due: due, rrule: "FREQ=WEEKLY")
        try await eventually { summary("Water plants") != nil }
        try select("Water plants")
        // Shift+S from TODO wraps to CANCELLED.
        models.perform(.status(forward: false))
        try await eventually { models.taskList.contents?.open.count == 1 && models.taskList.contents?.completed.count == 1 }
        let cancelled = try #require(models.taskList.contents?.completed.first)
        let next = try #require(models.taskList.contents?.open.first)
        #expect(cancelled.status.name == "CANCELLED")
        #expect(cancelled.task.title == "Water plants")
        #expect(next.task.title == "Water plants")
        #expect(next.status.name == "TODO", "the next one starts as TODO (D33)")
        #expect(next.task.dueDate == Kotlinx_datetimeLocalDate(year: 2026, month: 12, day: 21))
        #expect(next.task.seriesId == cancelled.task.seriesId || next.task.seriesId == cancelled.task.id)

        // Undo takes the next instance away too (D15).
        await undo()
        try await eventually { models.taskList.contents?.open.count == 1 && models.taskList.contents?.completed.isEmpty == true }
        #expect(models.taskList.contents?.open.first?.task.id == cancelled.task.id)
    }

    @Test func closingATaskWithOpenSubtasksAsksAndOneUndoCoversBoth() async throws {
        let id = try await add("Trip")
        _ = try await data.tasks.createSubtask(parentId: id, title: "Pack")
        try await eventually { summary("Trip")?.progress?.total == 1 }
        try select("Trip")
        models.perform(.status(forward: false))
        let tasks = models.tasks
        try await eventually { tasks.subtaskOffer != nil }
        let offer = try #require(tasks.subtaskOffer)
        #expect(offer.closedWord == "cancelled")
        #expect(offer.undoName == "Set Status")
        await tasks.accept(offer)
        try await eventually { summary("Trip")?.progress?.done == 1 }
        #expect(manager.undoActionName == "Set Status")
        await undo()
        try await eventually { summary("Trip")?.task.isCompleted == false && summary("Trip")?.progress?.done == 0 }
        #expect(!manager.canUndo, "one step")
    }

    // MARK: - Done when: a TODO + DONE list looks exactly as before

    @Test func aTodoAndDoneListShowsNoStatusUI() async throws {
        models.navigation.go(to: .list(plain))
        models.taskList.show(plain)
        let open = try await add("Milk", to: plain)
        let closed = try await add("Bread", to: plain)
        _ = try await data.tasks.complete(taskId: closed, includeSubtasks: false)
        models.taskList.showsCompleted = true
        let taskList = models.taskList
        try await eventually { taskList.contents?.list.id == plain && taskList.contents?.completed.count == 1 && taskList.contents?.open.count == 1 }
        #expect(taskList.contents?.statuses.count == 2)
        #expect(shownSummaries.count == 2)
        #expect(shownSummaries.allSatisfy { !$0.status.showsOnRow }, "no chip, open or completed")

        // No picker in the inspector.
        models.inspector.show(open)
        let inspector = models.inspector
        try await eventually { inspector.detail?.task.id == open }
        #expect(inspector.detail?.statuses.count == 2)

        // S and Shift+S aren't offered, and pressing them only says why.
        try select("Milk")
        #expect(!models.canPerform(.status(forward: true)))
        #expect(!models.canPerform(.status(forward: false)))
        #expect(models.title(of: .status(forward: true)) == "Next Status")
        #expect(!models.paletteItems.contains { if case .command(.status, _) = $0 { true } else { false } })
        #expect(!MenuState(models).enabled.contains(.status(forward: true)))
        models.perform(.status(forward: true))
        #expect(models.navigation.notice?.contains("uses only TODO and DONE") == true)
        try await Task.sleep(for: .milliseconds(100))
        #expect(!manager.canUndo, "nothing was written")
        #expect(summary("Milk")?.task.isCompleted == false)

        // The same in Today, beside a task from a list that does use statuses.
        let today = try #require(models.dateViews.currentDate)
        let milk = try await add("Milk today", to: plain, due: today)
        let report = try await add("Report today", due: today)
        _ = try await data.tasks.setStatus(taskId: report, statusId: try status("ONGOING").id)
        models.navigation.go(to: .today)
        let dateViews = models.dateViews
        try await eventually { dateViews.today.flatMap(\.tasks).contains { $0.status.name == "ONGOING" } }
        let rows = dateViews.today.flatMap(\.tasks)
        #expect(rows.count == 2)
        #expect(rows.first { $0.task.id == milk }?.status.showsOnRow == false)
        #expect(rows.first { $0.task.id == report }?.status.showsOnRow == true)
    }

    @Test func aSubtaskHasNoStatus() async throws {
        let id = try await add("Trip")
        let pack = try await data.tasks.createSubtask(parentId: id, title: "Pack").id
        models.tasks.expand(id)
        try await eventually { models.visibleRows.contains { $0.id == pack } }
        models.navigation.selectedTaskId = pack
        #expect(!models.canPerform(.status(forward: true)))
        models.perform(.status(forward: true))
        #expect(models.navigation.notice?.contains("sub-task has only its checkbox") == true)

        models.inspector.show(pack)
        let inspector = models.inspector
        try await eventually { inspector.detail?.task.id == pack }
        #expect(inspector.detail?.statuses.isEmpty == true, "no picker")
    }

    // MARK: - In Today, a closed step moves the selection on, as Space does

    @Test func inTodayAClosedStepMovesTheSelectionOn() async throws {
        let today = try #require(models.dateViews.currentDate)
        try await add("First", due: today)
        try await add("Second", due: today)
        models.navigation.go(to: .today)
        let dateViews = models.dateViews
        try await eventually { dateViews.today.flatMap(\.tasks).count == 2 }
        try select("First")
        models.perform(.status(forward: true))
        try await eventually { dateViews.today.flatMap(\.tasks).first?.status.name == "ONGOING" }
        #expect(selectedTitle == "First")
        models.perform(.status(forward: true))
        // The task list moves the selection once the row has gone, as it does for Space.
        let second = try #require(dateViews.today.flatMap(\.tasks).last?.task.id)
        #expect(models.navigation.selectionAfterRemoval?.next == second)
        try await eventually { dateViews.today.flatMap(\.tasks).map(\.task.title) == ["Second"] }
    }

    // MARK: - Done when: removing a status used by a closed task leaves that task closed

    @Test func takingAStatusOffAListAsksWithACountAndClosedTasksStayClosed() async throws {
        let cancelled = try await add("Dropped")
        let ongoing = try await add("Started")
        _ = try await data.tasks.setStatus(taskId: cancelled, statusId: try status("CANCELLED").id)
        _ = try await data.tasks.setStatus(taskId: ongoing, statusId: try status("ONGOING").id)
        try await eventually { summary("Dropped")?.status.name == "CANCELLED" && summary("Started")?.status.name == "ONGOING" }

        let statuses = models.statuses
        #expect(statuses.chosenIds(forList: work) == [try status("ONGOING").id, try status("CANCELLED").id])
        let removed = statuses.chosenIds(forList: work)
        #expect(try await statuses.fallbackCount(listId: work, removing: removed) == 2, "what the editor asks with")
        #expect(try await statuses.fallbackCount(listId: plain, removing: removed) == 0)

        var draft = ListDraft(try #require(models.lists.list(work)))
        draft.statusIds = []
        await models.lists.update(work, to: draft)
        try await eventually { summary("Dropped")?.status.name == "DONE" && summary("Started")?.status.name == "TODO" }
        #expect(summary("Dropped")?.task.isCompleted == true, "a closed task never reopens on its own")
        #expect(summary("Started")?.task.isCompleted == false)
        try await eventually { !statuses.usesStatuses(work) }
        #expect(manager.undoActionName == "Edit List")

        await undo()
        try await eventually { summary("Dropped")?.status.name == "CANCELLED" && summary("Started")?.status.name == "ONGOING" }
        #expect(statuses.usesStatuses(work))
    }

    @Test func deletingAStatusInSettingsAsksWithACountAndClosedTasksStayClosed() async throws {
        let dropped = try await add("Dropped")
        _ = try await data.tasks.setStatus(taskId: dropped, statusId: try status("CANCELLED").id)
        try await eventually { summary("Dropped")?.status.name == "CANCELLED" }
        let statuses = models.statuses

        // TODO and DONE can't be deleted, so nothing asks.
        await statuses.requestDeletion(try status("TODO"))
        #expect(statuses.pendingDeletion == nil)

        await statuses.requestDeletion(try status("CANCELLED"))
        let pending = try #require(statuses.pendingDeletion)
        #expect(pending.taskCount == 1)
        #expect(pending.message.contains("One task has it"))
        await statuses.delete(pending.status.id)
        #expect(statuses.pendingDeletion == nil)
        try await eventually { summary("Dropped")?.status.name == "DONE" && !statuses.statuses.contains { $0.name == "CANCELLED" } }
        #expect(summary("Dropped")?.task.isCompleted == true)
        #expect(statuses.set(ofList: work).map(\.name) == ["TODO", "ONGOING", "DONE"])
        #expect(manager.undoActionName == "Delete Status")

        await undo()
        try await eventually { summary("Dropped")?.status.name == "CANCELLED" }
        #expect(statuses.set(ofList: work).map(\.name) == ["TODO", "ONGOING", "DONE", "CANCELLED"])
    }

    // MARK: - Settings › Statuses

    @Test func settingsAddsToTheEndOfACategoryRenamesAndReordersWithinIt() async throws {
        let statuses = models.statuses
        #expect(statuses.groups.map(\.category) == [.open, .active, .stalled, .done, .cancelled])
        #expect(await statuses.create(name: "  Review ", category: .active))
        try await eventually { statuses.statuses.contains { $0.name == "Review" } }
        #expect(statuses.groups.first { $0.category == .active }?.statuses.map(\.name) == ["ONGOING", "ALMOST", "Review"])
        #expect(manager.undoActionName == "New Status")
        #expect(!(await statuses.create(name: "  ", category: .open)), "a blank name makes none")
        #expect(statuses.set(ofList: work).map(\.name) == ["TODO", "ONGOING", "DONE", "CANCELLED"], "not on any list yet")

        // Dragged first in its group: just after the group before it.
        await statuses.move(in: .active, from: [2], to: 0)
        try await eventually {
            statuses.statuses.map(\.name) == ["TODO", "PLANNING", "Review", "ONGOING", "ALMOST", "WAITING", "DELEGATED", "BLOCKED", "DONE", "CANCELLED"]
        }
        #expect(manager.undoActionName == "Reorder Statuses")
        // The rows' menu: one place down, within the group.
        await statuses.move(try status("Review"), by: 1)
        try await eventually { statuses.groups.first { $0.category == .active }?.statuses.map(\.name) == ["ONGOING", "Review", "ALMOST"] }
        await statuses.move(try status("TODO"), by: -1)
        #expect(statuses.groups.first?.statuses.map(\.name) == ["TODO", "PLANNING"], "already first")

        // TODO can be renamed; a blank name changes nothing.
        await statuses.rename(try status("TODO"), to: "To do")
        try await eventually { statuses.statuses.first?.name == "To do" }
        #expect(manager.undoActionName == "Rename Status")
        await statuses.rename(try status("To do"), to: " ")
        #expect(statuses.statuses.first?.name == "To do")
        await undo()
        try await eventually { statuses.statuses.first?.name == "TODO" }

        // S follows the new order once a list uses the new status.
        _ = try await data.statuses.addToList(listId: work, statusId: try status("Review").id)
        try await eventually { statuses.set(ofList: work).map(\.name) == ["TODO", "ONGOING", "Review", "DONE", "CANCELLED"] }
        try await add("Draft")
        try await eventually { summary("Draft") != nil }
        try select("Draft")
        models.perform(.status(forward: true))
        try await eventually { summary("Draft")?.status.name == "ONGOING" }
        models.perform(.status(forward: true))
        try await eventually { summary("Draft")?.status.name == "Review" }
    }

    // MARK: - The list editor

    @Test func aNewListsEditorStartsWithTheDefaultSetAndSavesAnotherInOneStep() async throws {
        var draft = models.lists.newDraft
        #expect(draft.statusIds == Set(TaskStatus.companion.NEW_LIST_IDS))
        draft.name = "Projects"
        draft.statusIds = [try status("BLOCKED").id, try status("ONGOING").id]
        let id = try #require(await models.lists.create(draft))
        let statuses = models.statuses
        try await eventually { statuses.set(ofList: id).map(\.name) == ["TODO", "ONGOING", "BLOCKED", "DONE"] }
        #expect(manager.undoActionName == "New List")
        await undo()
        try await eventually { models.lists.list(id) == nil }
        #expect(!manager.canUndo, "one step")

        // Quick-add's Create list gives the default set.
        let quick = try #require(await models.lists.create(ListDraft(name: "Errands"), selecting: false))
        try await eventually { statuses.set(ofList: quick).map(\.name) == ["TODO", "ONGOING", "DONE", "CANCELLED"] }
    }

    // MARK: - Keys

    @Test func sAndShiftSClashWithNoOtherKey() {
        let shortcuts = Command.all.compactMap(\.shortcut)
        #expect(Set(shortcuts).count == shortcuts.count, "\(shortcuts)")
        #expect(Command.status(forward: true).shortcut == "S")
        #expect(Command.status(forward: false).shortcut == "⇧S")
        #expect(!FieldKind.allCases.contains { $0.key == "s" })
    }

    @Test func steppingWrapsAtEitherEnd() throws {
        let set = models.statuses.set(ofList: work)
        let names = { (status: TaskStatus?) in status?.name }
        #expect(names(StatusesModel.step(from: set[3], in: set, forward: true)) == "TODO")
        #expect(names(StatusesModel.step(from: set[0], in: set, forward: false)) == "CANCELLED")
        #expect(names(StatusesModel.step(from: try status("BLOCKED"), in: set, forward: true)) == "TODO", "not in the set: the first")
        #expect(StatusesModel.step(from: set[0], in: [set[0]], forward: true) == nil)
    }
}
