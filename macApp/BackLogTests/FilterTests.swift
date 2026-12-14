import AppKit
import BackLogCore
import Foundation
import SwiftUI
import Testing
@testable import BackLog

/// A list's filter on the Mac (5.13): the shared rules through
/// `TaskListModel`, kept per list, the commands, and the popover's previews.
@MainActor
struct FilterTests {
    private func open(_ name: String, in models: ReadyModels) async throws -> ListContents {
        try await eventually { models.lists.lists.count == PreviewData.lists.count && !models.contexts.summaries.isEmpty }
        let list = try #require(models.lists.lists.first { $0.name == name })
        models.perform(.go(.list(list.id)))
        models.taskList.show(list.id)
        try await eventually { models.taskList.contents?.list.id == list.id && models.dateViews.filterDays != nil }
        return try #require(models.taskList.contents)
    }

    private func status(_ name: String, in contents: ListContents) throws -> String {
        try #require(contents.statuses.first { $0.name == name }).id
    }

    private func titles(_ rows: [TaskRow]) -> [String] {
        rows.compactMap { if case .task(let summary) = $0 { summary.task.title } else { nil } }
    }

    /// Sets a filter as "Show N tasks" does, checks N against the rows
    /// shown, leaves the list and comes back to the same filter, then resets it.
    @Test func setsAFilterKeepsItForTheListAndResetsIt() async throws {
        let models = try await PreviewModels.make()
        let inbox = try await open("Inbox", in: models)
        let all = titles(models.taskList.openRows)
        #expect(all.count == 6)
        #expect(!models.taskList.filter.isOn)

        let home = try #require(models.contexts.summaries.first { $0.context.name == "home" }).context.id
        let filter = TaskFilter(statusIds: [], due: nil, contextIds: [home], priority: .high)
        let count = models.taskList.shownCount(for: filter)
        models.taskList.setFilter(filter)
        #expect(models.taskList.filter == filter)
        #expect(titles(models.taskList.openRows) == ["Pay rent"])
        #expect(count == titles(models.taskList.openRows).count)
        #expect(TaskListView.counts(inbox, shown: try #require(models.taskList.shown)) == "1 of 6 open · 0 of 2 done")
        #expect(models.settings.listFilters[inbox.list.id] == filter.encode())
        // J and K, and what the commands act on, are the rows shown.
        #expect(models.visibleRows.compactMap(\.item?.title) == ["Pay rent"])

        // Another list has its own (none); back here, the same filter.
        let work = try await open("Work", in: models)
        #expect(!models.taskList.filter.isOn)
        #expect(titles(models.taskList.openRows).count == work.open.count)
        _ = try await open("Inbox", in: models)
        #expect(models.taskList.filter == filter)
        #expect(titles(models.taskList.openRows) == ["Pay rent"])

        // A model on the same defaults (the next launch) reads it back.
        #expect(AppSettings(defaults: models.settings.defaults).filter(forList: inbox.list.id) == filter)

        // Reset, then Show: the filter comes off, and isn't kept.
        #expect(models.canPerform(.clearFilter))
        models.perform(.clearFilter)
        #expect(!models.taskList.filter.isOn)
        #expect(titles(models.taskList.openRows) == all)
        #expect(models.settings.listFilters[inbox.list.id] == nil)
        #expect(!models.canPerform(.clearFilter))
    }

    /// Two statuses, four, and twelve: the Status group (and the quick
    /// chips) are absent for TODO + DONE, and in category order otherwise.
    @Test func theStatusGroupFollowsTheList() async throws {
        let models = try await PreviewModels.make()
        let personal = try await open("Personal", in: models)
        #expect(personal.statuses.count == 2)
        #expect(!personal.usesStatuses)

        let inbox = try await open("Inbox", in: models)
        #expect(inbox.usesStatuses)
        #expect(inbox.statusesByCategory.map(\.name) == ["TODO", "ONGOING", "WAITING", "DONE", "CANCELLED"])

        let work = try await open("Work", in: models)
        #expect(work.statuses.count == 12)
        let categories = work.statusesByCategory.map(\.category)
        let order = StatusCategory.allCases
        #expect(categories == categories.sorted { order.firstIndex(of: $0)! < order.firstIndex(of: $1)! })

        // A quick chip chooses its status alone, and again goes back to All.
        let review = try status("REVIEW", in: work)
        models.taskList.setFilter(models.taskList.filter.withQuickStatus(statusId: review))
        #expect(titles(models.taskList.openRows) == ["Review the pull request"])
        models.taskList.setFilter(models.taskList.filter.withQuickStatus(statusId: review))
        #expect(!models.taskList.filter.isOn)
    }

    /// A closed status opens the Completed group, whose tasks it's for, and
    /// counts them; a filter that leaves no open rows is what the list shows.
    @Test func aClosedStatusOpensTheCompletedGroup() async throws {
        let models = try await PreviewModels.make()
        let inbox = try await open("Inbox", in: models)
        #expect(!models.taskList.showsCompleted)
        let cancelled = TaskFilter(statusIds: [try status("CANCELLED", in: inbox)], due: nil, contextIds: [], priority: nil)
        #expect(models.taskList.shownCount(for: cancelled) == 1)
        models.taskList.setFilter(cancelled)
        #expect(models.taskList.showsCompleted)
        #expect(models.taskList.openRows.isEmpty)
        #expect(titles(models.taskList.completedRows) == ["Old idea"])
    }

    /// A status the list no longer uses, or a context that's gone, drops
    /// out as the filter is read, so nothing is hidden for a reason the
    /// popover can't show.
    @Test func goneStatusesAndContextsDropOut() async throws {
        let models = try await PreviewModels.make()
        let inbox = try await open("Inbox", in: models)
        models.settings.setFilter(
            TaskFilter(statusIds: ["no-such-status"], due: nil, contextIds: ["no-such-context"], priority: nil),
            forList: inbox.list.id
        )
        #expect(!models.taskList.filter.isOn)
        #expect(titles(models.taskList.openRows).count == inbox.open.count)
    }

    /// ⌘↑ with a filter on steps among the rows shown; the hidden ones keep
    /// their places (D41).
    @Test func movingAFilteredRowKeepsHiddenRowsInPlace() async throws {
        let models = try await PreviewModels.make()
        let inbox = try await open("Inbox", in: models)
        #expect(inbox.open.map(\.task.title) == ["Help", "Hello Test Task.", "Do laundry", "Sync from android", "Pay rent", "Ship the redesign"])
        let home = try #require(models.contexts.summaries.first { $0.context.name == "home" }).context.id
        models.taskList.setFilter(TaskFilter(statusIds: [], due: nil, contextIds: [home], priority: nil))
        #expect(titles(models.taskList.openRows) == ["Do laundry", "Pay rent"])

        let payRent = try #require(inbox.open.first { $0.task.title == "Pay rent" }).task.id
        models.navigation.selectedTaskId = payRent
        #expect(models.canPerform(.moveUp))
        models.perform(.moveUp)
        try await eventually { models.taskList.contents?.open.map(\.task.title).firstIndex(of: "Pay rent") == 2 }
        #expect(models.taskList.contents?.open.map(\.task.title) == [
            "Help", "Hello Test Task.", "Pay rent", "Do laundry", "Sync from android", "Ship the redesign",
        ])
        #expect(titles(models.taskList.openRows) == ["Pay rent", "Do laundry"])
    }

    /// ⇧⌘F and Clear Filter are menu items; lists have a filter, and Today,
    /// Planned and contexts don't (D43).
    @Test func filterIsACommandOnListsOnly() async throws {
        let models = try await PreviewModels.make()
        _ = try await open("Inbox", in: models)
        #expect(Command.all.contains(.filter) && Command.all.contains(.clearFilter))
        #expect(Command.filter.shortcut == "⇧⌘F")
        #expect(models.title(of: .filter) == "Filter…")
        #expect(models.canPerform(.filter))
        models.perform(.filter)
        #expect(models.navigation.showsFilter)
        models.navigation.showsFilter = false

        for item in [SidebarItem.today, .planned, .calendar] {
            models.perform(.go(item))
            #expect(!models.canPerform(.filter))
            models.perform(.filter)
            #expect(!models.navigation.showsFilter)
        }
        let home = try #require(models.contexts.summaries.first { $0.context.name == "home" }).context.id
        models.perform(.go(.context(home)))
        #expect(!models.canPerform(.filter))
        _ = try await open("Inbox", in: models)
        models.search.begin()
        #expect(!models.canPerform(.filter))
    }

    /// The popover's previews draw in a window, in light and dark. With
    /// `BACKLOG_PREVIEWS` set, they're saved as PNGs (see `ComponentsTests`).
    @Test(arguments: FilterPopoverPreviewKind.allCases)
    func popoverPreviewsDraw(_ kind: FilterPopoverPreviewKind) async throws {
        let models = try await PreviewModels.make()
        let loaded = try #require(await PreviewModels.load(kind, in: models))
        #expect(loaded.contents.usesStatuses == (kind != .twoStatuses))
        for dark in [false, true] {
            let window = NSWindow(
                contentRect: CGRect(x: 0, y: 0, width: FilterPopover.width, height: 480),
                styleMask: [.titled, .fullSizeContentView], backing: .buffered, defer: false
            )
            window.appearance = NSAppearance(named: dark ? .darkAqua : .aqua)
            window.isReleasedWhenClosed = false
            let host = NSHostingController(rootView: FilterPopover(
                models: models, contents: loaded.contents, draft: loaded.draft, query: kind == .contextSearch ? "e" : ""
            ).background(.background))
            host.sizingOptions = [.preferredContentSize]
            window.contentViewController = host
            window.orderFront(nil)
            try await Task.sleep(for: .seconds(0.5))
            let view = try #require(window.contentView)
            let rep = try #require(view.bitmapImageRepForCachingDisplay(in: view.bounds))
            view.cacheDisplay(in: view.bounds, to: rep)
            window.close()
            #expect(rep.pixelsWide >= Int(FilterPopover.width))
            #expect(rep.pixelsHigh > 200)

            if ProcessInfo.processInfo.environment["BACKLOG_PREVIEWS"] != nil {
                let folder = URL.temporaryDirectory.appending(path: "BackLogPreviews", directoryHint: .isDirectory)
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                let png = try #require(rep.representation(using: .png, properties: [:]))
                try png.write(to: folder.appending(path: "FilterPopover-\(kind.rawValue)-\(dark ? "dark" : "light").png"))
            }
        }
    }
}
