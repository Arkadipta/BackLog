import AppKit
import BackLogCore
import Foundation
import SwiftUI
import Testing
@testable import BackLog

/// The main window (5.11): its previews draw in a real window, and the
/// sidebar's search.
@MainActor
struct MainWindowTests {
    /// Each preview draws in a window, in light and dark. With
    /// `BACKLOG_PREVIEWS` set (`TEST_RUNNER_BACKLOG_PREVIEWS=1`), they're saved
    /// as PNGs beside the components' (see `ComponentsTests`).
    @Test(arguments: MainWindowPreviewKind.allCases)
    func previewsDrawInAWindow(_ kind: MainWindowPreviewKind) async throws {
        let models = try await PreviewModels.make()
        await PreviewModels.show(kind, in: models)
        for dark in [false, true] {
            let window = NSWindow(
                contentRect: CGRect(x: 0, y: 0, width: 1280, height: 800),
                styleMask: [.titled, .closable, .resizable, .miniaturizable, .fullSizeContentView],
                backing: .buffered, defer: false
            )
            window.appearance = NSAppearance(named: dark ? .darkAqua : .aqua)
            window.isReleasedWhenClosed = false
            let host = NSHostingController(rootView: MainView(models: models))
            host.sceneBridgingOptions = [.toolbars, .title]
            window.contentViewController = host
            window.setContentSize(CGSize(width: 1280, height: 800))
            window.orderFront(nil)
            try await Task.sleep(for: .seconds(1.5))

            let frame = try #require(window.contentView?.superview)
            let rep = try #require(frame.bitmapImageRepForCachingDisplay(in: frame.bounds))
            frame.cacheDisplay(in: frame.bounds, to: rep)
            window.close()
            #expect(rep.pixelsWide >= 1280)

            if ProcessInfo.processInfo.environment["BACKLOG_PREVIEWS"] != nil {
                let folder = URL.temporaryDirectory.appending(path: "BackLogPreviews", directoryHint: .isDirectory)
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                let png = try #require(rep.representation(using: .png, properties: [:]))
                try png.write(to: folder.appending(path: "MainWindow-\(kind.rawValue)-\(dark ? "dark" : "light").png"))
            }
        }
    }

    // MARK: - Sidebar

    /// The sidebar's search keeps names that contain the text, ignoring
    /// case; a context's ignores a leading @.
    @Test func sidebarSearchFiltersByName() async throws {
        let models = try await PreviewModels.make()
        try await PreviewModels.addMany(to: models, lists: 300, contexts: 50)
        let lists = models.lists.summaries, contexts = models.contexts.summaries
        #expect(lists.count == 300 && contexts.count == 50)
        #expect(lists.count > SidebarFilter.searchThreshold && contexts.count > SidebarFilter.searchThreshold)

        #expect(SidebarFilter.lists(lists, matching: "").count == 300)
        #expect(SidebarFilter.lists(lists, matching: "  project 01 ").map(\.list.name) == (10...19).map { "Project 0\($0)" })
        #expect(SidebarFilter.lists(lists, matching: "INBOX").map(\.list.name) == ["Inbox"])
        #expect(SidebarFilter.lists(lists, matching: "nothing like it").isEmpty)
        #expect(SidebarFilter.contexts(contexts, matching: "@hom").map(\.context.name) == ["home"])
        #expect(SidebarFilter.contexts(contexts, matching: "place-4").count == 10)
        #expect(SidebarFilter.contexts(contexts, matching: "@").count == 50)
    }

    /// Choosing a list or a context anywhere shows its side of the picker.
    @Test func newContextOpensItOrTheOneWithItsName() async throws {
        let models = try await PreviewModels.make()
        try await eventually { models.contexts.summaries.count == PreviewData.contexts.count }

        models.contexts.startCreating()
        #expect(models.contexts.isCreating)
        await models.contexts.create(named: "  @Garden shed ")
        try await eventually { models.contexts.summaries.contains { $0.context.name == "Garden shed" } }
        let created = try #require(models.contexts.summaries.first { $0.context.name == "Garden shed" })
        #expect(models.navigation.selection == .context(created.context.id))
        #expect(models.undo.manager == nil || models.undo.manager?.canUndo == true)

        // An existing name, in another case, opens that one: nothing new.
        await models.contexts.create(named: "HOME")
        let home = try #require(models.contexts.summaries.first { $0.context.name == "home" })
        #expect(models.navigation.selection == .context(home.context.id))
        #expect(models.contexts.summaries.count == PreviewData.contexts.count + 1)

        await models.contexts.create(named: " @ ")
        #expect(models.contexts.summaries.count == PreviewData.contexts.count + 1)
    }

    /// ⌘N is New Task in the File menu (D43); New Context is beside New List.
    @Test func newTaskAndNewContextAreCommands() async throws {
        let models = try await PreviewModels.make()
        #expect(models.canPerform(.newTask))
        #expect(models.canPerform(.newContext))
        #expect(models.title(of: .newContext) == "New Context…")
        #expect(Command.all.contains(.newContext))
        models.perform(.newTask)
        #expect(models.tasks.adding == .task)
        models.perform(.newContext)
        #expect(models.contexts.isCreating)
    }

    // MARK: - Rows

    /// A reminder's chip: the time alone on the due day (or today with no
    /// date), else the day too; none when it rings at the due time, which
    /// the due chip's bell says, or once the task is closed.
    @Test func reminderChipSaysWhenItRings() throws {
        let today = PreviewData.today
        let locale = Locale(identifier: "en_GB")
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .current
        func at(_ day: Kotlinx_datetimeLocalDate, _ hour: Int, _ minute: Int = 0) -> Int64 {
            var utc = Calendar(identifier: .gregorian)
            utc.timeZone = .gmt
            var parts = utc.dateComponents([.year, .month, .day], from: day.utc)
            parts.hour = hour
            parts.minute = minute
            let date = calendar.date(from: parts)!
            return Int64(date.timeIntervalSince1970 * 1000)
        }
        func task(due: Kotlinx_datetimeLocalDate?, time: Kotlinx_datetimeLocalTime?, rings: Int64?, done: Bool = false) -> TaskItem {
            TaskItem(
                id: "t", listId: "l", parentId: nil, title: "T", notesMd: nil, priority: .none, dueDate: due, dueTime: time,
                reminder: rings.map { ReminderAbsolute(atMillis: $0, timeZone: nil) }, rrule: nil, repeatFrom: .due,
                seriesId: nil, completedAt: done ? KotlinLong(value: 1) : nil, sortKey: "a"
            )
        }
        func label(_ item: TaskItem) -> ReminderLabel? {
            ReminderLabel(item: item, today: today, calendar: calendar, locale: locale)
        }
        let tomorrow = PreviewData.day(1)

        let atDue = try #require(label(task(due: tomorrow, time: PreviewData.time(15, 0), rings: at(tomorrow, 15))))
        #expect(atDue.ringsAtDue)
        let sameDay = try #require(label(task(due: tomorrow, time: nil, rings: at(tomorrow, 9))))
        #expect(!sameDay.ringsAtDue && sameDay.text == "09:00")
        let undated = try #require(label(task(due: nil, time: nil, rings: at(today, 18, 30))))
        #expect(undated.text == "18:30")
        let dayBefore = try #require(label(task(due: PreviewData.day(2), time: nil, rings: at(tomorrow, 9))))
        #expect(dayBefore.text == "Tomorrow 09:00")
        #expect(label(task(due: tomorrow, time: nil, rings: nil)) == nil)
        #expect(label(task(due: tomorrow, time: nil, rings: at(tomorrow, 9), done: true)) == nil)
    }
}
