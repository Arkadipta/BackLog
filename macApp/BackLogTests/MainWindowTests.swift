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

    /// The notes mark and the fields chip (D47), on the seeded Inbox's rows:
    /// fields alone, notes alone, both, neither, and notes of white space
    /// alone, which show nothing. Each chip widens the row's chips by its
    /// own width; the help tag and VoiceOver list the fields.
    @Test func rowsShowNotesAndFields() async throws {
        let models = try await PreviewModels.make()
        await PreviewModels.show(.list, in: models)
        let open = try #require(models.taskList.contents?.open)
        func row(_ title: String) throws -> TaskSummary { try #require(open.first { $0.task.title == title }) }

        let fieldsOnly = try row("Hello Test Task."), notesOnly = try row("Do laundry"), both = try row("Ship the redesign")
        let neither = try row("Help"), blank = try row("Sync from android")
        #expect(!fieldsOnly.task.hasNotes && fieldsOnly.fields.count == 1)
        #expect(notesOnly.task.hasNotes && notesOnly.fields.isEmpty)
        #expect(both.task.hasNotes && both.fields.map(\.key) == ["figma", "owner"])
        #expect(!neither.task.hasNotes && neither.fields.isEmpty)
        #expect(blank.task.notesMd?.isEmpty == false && !blank.task.hasNotes)

        let today = PreviewData.today
        func width(_ summary: TaskSummary) -> CGFloat {
            NSHostingController(rootView: RowChips(summary: summary, today: today)).sizeThatFits(in: CGSize(width: 2000, height: 100)).width
        }
        func without(_ summary: TaskSummary, notes: Bool = false, fields: Bool = false) -> TaskSummary {
            let item = summary.task
            return TaskSummary(
                task: TaskItem(
                    id: item.id, listId: item.listId, parentId: nil, title: item.title, notesMd: notes ? nil : item.notesMd,
                    priority: item.priority, dueDate: item.dueDate, dueTime: item.dueTime, reminder: item.reminder,
                    rrule: item.rrule, repeatFrom: item.repeatFrom, seriesId: item.seriesId, completedAt: item.completedAt,
                    sortKey: item.sortKey
                ),
                progress: summary.progress, contexts: summary.contexts, fields: fields ? [] : summary.fields, status: summary.status
            )
        }
        func chip(_ view: some View) -> CGFloat {
            NSHostingController(rootView: view).sizeThatFits(in: CGSize(width: 2000, height: 100)).width
        }
        let spacing: CGFloat = 6
        let notesWidth = chip(MetaChip.notes), fieldsWidth = chip(MetaChip.fields(count: 2))
        #expect(notesWidth > 15 && fieldsWidth > notesWidth)
        #expect(abs(width(notesOnly) - width(without(notesOnly, notes: true)) - notesWidth - spacing) < 1)
        #expect(abs(width(fieldsOnly) - width(without(fieldsOnly, fields: true)) - chip(MetaChip.fields(count: 1)) - spacing) < 1)
        #expect(abs(width(both) - width(without(both, notes: true, fields: true)) - notesWidth - fieldsWidth - 2 * spacing) < 1)
        #expect(width(blank) == 0 && width(neither) == width(without(neither, notes: true, fields: true)))

        #expect(FieldsChip.spoken(both.fields) == "Fields: figma, v3; owner, Sam")
    }

    /// A row with a long title and every chip, D47's two included. The
    /// title gives way down to `RowChips.titleMinWidth`, then the chips do,
    /// step by step, so the due chip always fits: at the window's minimum
    /// width, with the sidebar at its usual width and no inspector, the
    /// list is 490 pt wide, and such a row needs 762 pt with all its chips.
    /// The menu bar's row (360 pt) does the same.
    @Test func aLongRowStillFitsItsDueChip() async throws {
        let models = try await PreviewModels.make()
        try await eventually { !models.lists.lists.isEmpty }
        let work = try #require(models.lists.lists.first { $0.name == "Work" })
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .current
        var tomorrow = calendar.dateComponents([.year, .month, .day], from: .now)
        tomorrow.day! += 1
        tomorrow.hour = 9
        let rings = Int64(calendar.date(from: tomorrow)!.timeIntervalSince1970 * 1000)
        let item = TaskItem(
            id: "long", listId: work.id, parentId: nil,
            title: "Write up the long list of everything the quarterly review has to cover, and send it round",
            notesMd: "Agenda", priority: .high, dueDate: PreviewData.day(2), dueTime: PreviewData.time(15, 0),
            reminder: ReminderAbsolute(atMillis: rings, timeZone: nil), rrule: "FREQ=WEEKLY", repeatFrom: .due,
            seriesId: nil, completedAt: nil, sortKey: "a"
        )
        let summary = TaskSummary(
            task: item, progress: SubtaskProgress(done: 2, total: 5),
            contexts: ["home", "office", "phone"].map(PreviewData.context),
            fields: [TaskField(key: "ticket", value: "BL-42"), TaskField(key: "room", value: "4.12")],
            status: PreviewData.status("ONGOING")
        )
        func width(_ view: some View, proposed: CGFloat = 3000) -> CGFloat {
            NSHostingController(rootView: view).sizeThatFits(in: CGSize(width: proposed, height: 200)).width
        }

        // Each step is narrower than the one before, and the chips take the
        // first that fits; never less than the due chip alone.
        let chips = RowChips(summary: summary, today: models.dateViews.currentDate)
        let steps = RowChips.Fit.allCases.map { width(chips.chips($0)) }
        #expect(zip(steps, steps.dropFirst()).allSatisfy { $0 > $1 }, "\(steps)")
        for step in steps { #expect(width(chips, proposed: step) == step) }
        #expect(width(chips, proposed: steps[0] + 50) == steps[0])
        #expect(width(chips, proposed: 10) == steps.last)
        #expect(width(chips.chips(.dueOnly)) == width(DueChip(item: item, today: models.dateViews.currentDate)))

        // The whole row: wide, every chip; in the narrowest list, it still fits.
        let row = TaskRowView(models: models, row: .task(summary))
        #expect(width(row) > 700)
        let list: CGFloat = 720 - 230
        #expect(width(row, proposed: list) <= list)
        // The title keeps its room: what's left for the chips is less than all of them.
        #expect(list - RowChips.titleMinWidth < steps[0])

        let menuBarRow = MenuBarTaskRow(summary: summary, models: models, open: {})
        #expect(width(menuBarRow, proposed: 360) <= 360)
    }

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
