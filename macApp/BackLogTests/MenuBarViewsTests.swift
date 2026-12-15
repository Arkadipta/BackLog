import AppKit
import BackLogCore
import Foundation
import SwiftUI
import Testing
@testable import BackLog

/// The menu bar window's views and expanded tasks (2.12), against a real
/// database file.
@MainActor
struct MenuBarViewsTests {
    let data: LocalData
    let models: ReadyModels
    let work: String
    let home: String
    let errands: String

    init() async throws {
        data = try await TestDatabase().open()
        models = ReadyModels(data: data, settings: AppSettings(defaults: scratchDefaults("MenuBarViewsTests")))
        work = try await data.lists.create(name: "Work", color: .sky, icon: nil).id
        home = try await data.lists.create(name: "Home", color: .rose, icon: nil).id
        errands = try await data.contexts.create(name: "errands").id
        _ = try await data.contexts.create(name: "Desk")
        let models = models
        try await eventually { models.lists.lists.count == 3 && models.contexts.summaries.count == 2 }
    }

    private var menuBar: MenuBarModel { models.menuBar }
    private var titles: [String]? { menuBar.sections?.flatMap { $0.tasks.map(\.task.title) } }

    /// Steps forward until `item` shows.
    private func show(_ item: SidebarItem) throws {
        for _ in menuBar.views where menuBar.shown != item { menuBar.step(forward: true) }
        try #require(menuBar.shown == item)
    }

    @discardableResult
    private func add(_ text: String) async throws -> QuickAddModel.Saved {
        models.menuBarQuickAdd.update(text: text)
        return try #require(await models.menuBarQuickAdd.save())
    }

    // MARK: - Stepping

    @Test func steppingGoesThroughTheSidebarsViewsAndWrapsEitherWay() {
        let inbox = models.lists.lists[0]
        #expect(inbox.isInbox)
        let names = ["Today", "Planned", "Calendar", inbox.name, "Work", "Home", "Desk", "errands"]
        var forward: [String] = [], back: [String] = []
        for _ in names {
            forward.append(menuBar.title)
            #expect(models.icon(of: menuBar.shown) != nil)
            menuBar.step(forward: true)
        }
        #expect(forward == names)
        #expect(menuBar.shown == .today)
        for _ in names {
            menuBar.step(forward: false)
            back.append(menuBar.title)
        }
        #expect(back == names.reversed())
        #expect(menuBar.shown == .today)
    }

    @Test func eachViewShowsItsOpenTasks() async throws {
        try await add("Report +work")
        let done = try await add("Sent +work")
        _ = try await data.tasks.complete(taskId: done.taskId, includeSubtasks: false)
        try await add("Stamps tomorrow @errands +home")
        #expect(titles == [])

        try show(.planned)
        try await eventually { titles == ["Stamps"] }
        #expect(menuBar.sections?.map(\.title) == ["Tomorrow"])
        try show(.list(work))
        try await eventually { titles == ["Report"] }
        #expect(menuBar.sections?.map(\.title) == [nil])
        try show(.list(home))
        try await eventually { titles == ["Stamps"] }
        try show(.context(errands))
        try await eventually { titles == ["Stamps"] }
        // It follows later changes, and the main window stays where it was.
        try await add("Parcel")
        try await eventually { titles?.sorted() == ["Parcel", "Stamps"] }
        #expect(models.navigation.selection == .today)
    }

    @Test func openingTheWindowGoesBackToTodayWithEverythingCollapsed() async throws {
        let trip = try await add("Trip +work\n- Flights")
        try show(.list(work))
        menuBar.toggleExpanded(trip.taskId)
        try await eventually { menuBar.checklists[trip.taskId] != nil }

        menuBar.willShow()
        #expect(menuBar.shown == .today)
        #expect(!menuBar.isExpanded(trip.taskId) && menuBar.checklists.isEmpty)
        #expect(models.menuBarQuickAdd.defaults == .quickAdd)
    }

    @Test func aShownListThatsDeletedGivesWayToToday() async throws {
        try show(.list(work))
        _ = try await data.lists.delete(listId: work)
        try await eventually { menuBar.shown == .today }
        #expect(menuBar.title == "Today" && menuBar.sections?.isEmpty == true)
        // A task typed now goes to the default list, and stepping goes on from Today.
        #expect(try await add("Call bank").listId == models.lists.lists[0].id)
        menuBar.step(forward: true)
        #expect(menuBar.shown == .planned)
    }

    // MARK: - Adding to the view

    @Test func aTaskGoesToTheShownListOrGetsTheShownContext() async throws {
        let inbox = models.lists.lists[0].id
        #expect(try await add("From Today").listId == inbox)
        try show(.planned)
        #expect(try await add("From Planned").listId == inbox)

        try show(.list(work))
        #expect(try await add("Report").listId == work)
        // A typed list wins.
        #expect(try await add("Dishes +home").listId == home)
        try await eventually { titles == ["Report"] }

        try show(.context(errands))
        #expect(try await add("Stamps").listId == inbox)
        try await eventually { titles == ["Stamps"] }

        menuBar.willShow()
        #expect(try await add("From Today again").listId == inbox)
        try show(.context(errands))
        try await eventually { titles == ["Stamps"] }
    }

    // MARK: - Sub-tasks

    @Test func expandingShowsSubtasksThatCanBeTicked() async throws {
        let trip = try await add("Trip +work\n- Flights\n- Hotel")
        try show(.list(work))
        try await eventually { titles == ["Trip"] }
        #expect(menuBar.sections?.first?.tasks.first?.progress?.total == 2)
        #expect(!menuBar.isExpanded(trip.taskId))

        menuBar.toggleExpanded(trip.taskId)
        try await eventually { menuBar.checklists[trip.taskId]?.items.map(\.title) == ["Flights", "Hotel"] }
        // Only here, not in the main window.
        #expect(!models.tasks.isExpanded(trip.taskId))

        let flights = try #require(menuBar.checklists[trip.taskId]?.items.first)
        await models.tasks.setCompleted(flights, true, on: .menuBar)
        try await eventually { menuBar.checklists[trip.taskId]?.items.map(\.isCompleted) == [true, false] }
        #expect(models.tasks.subtaskOffer == nil)
        try await eventually { menuBar.sections?.first?.tasks.first?.progress?.done == 1 }

        menuBar.toggleExpanded(trip.taskId)
        // The rows fold away, then go (5.17); the list's height leaves them out at once.
        #expect(!menuBar.isExpanded(trip.taskId) && menuBar.collapsing == [trip.taskId])
        #expect(menuBar.openSubtasks(trip.taskId).isEmpty && menuBar.checklists[trip.taskId] != nil)
        try await eventually { menuBar.checklists.isEmpty && menuBar.collapsing.isEmpty }
    }

    /// Expanding again while the rows fold keeps them; with Reduce Motion
    /// they go at once (5.17).
    @Test func rowsFoldingAwayCanBeExpandedAgain() async throws {
        let trip = try await add("Trip +work\n- Flights\n- Hotel")
        try show(.list(work))
        try await eventually { titles == ["Trip"] }
        menuBar.toggleExpanded(trip.taskId)
        try await eventually { menuBar.openSubtasks(trip.taskId).count == 2 }

        menuBar.toggleExpanded(trip.taskId)
        menuBar.toggleExpanded(trip.taskId)
        #expect(menuBar.isExpanded(trip.taskId) && menuBar.collapsing.isEmpty)
        // The first collapse's time comes and goes.
        try await Task.sleep(for: Motion.placementSettle + .milliseconds(300))
        #expect(menuBar.openSubtasks(trip.taskId).count == 2)

        Motion.forcedReduced = true
        defer { Motion.forcedReduced = false }
        menuBar.toggleExpanded(trip.taskId)
        #expect(menuBar.checklists.isEmpty && menuBar.collapsing.isEmpty)
    }

    /// The window changes height in one step, never animated: at once to
    /// make room, and only after the rows have moved out to shrink, unless
    /// it's another view or Reduce Motion is on (5.17).
    @Test func theListGrowsAtOnceAndShrinksOnceTheRowsHaveMoved() {
        typealias Height = MenuBarListHeight
        #expect(Height.change(from: nil, to: 120, sameView: false, reduced: false) == .now)
        #expect(Height.change(from: 120, to: 420, sameView: true, reduced: false) == .now)
        #expect(Height.change(from: 420, to: 120, sameView: true, reduced: false) == .afterRowsSettle)
        #expect(Height.change(from: 420, to: 420, sameView: true, reduced: false) == .none)
        // Another view replaces the rows rather than moving them.
        #expect(Height.change(from: 420, to: 120, sameView: false, reduced: false) == .now)
        // Reduce Motion: rows change at once, and so does the window.
        #expect(Height.change(from: 420, to: 120, sameView: true, reduced: true) == .now)
        // The spring has come to rest by then (within half a point over 300).
        let settle = Motion.placementSettle / .seconds(1)
        #expect(300 * (1 + 20 * settle) * exp(-20 * settle) < 0.5)
    }
}
