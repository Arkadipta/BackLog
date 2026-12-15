import AppKit
import BackLogCore
import Foundation
import SwiftUI
import Testing
@testable import BackLog

/// The animated moments (5.3, D42): where rows wait while they close, the
/// all clear's once a day, rolling counts, Reduce Motion's crossfades, and
/// the checkbox's and strike-through's drawing, read from pixels.
@MainActor
struct MotionTests {
    // MARK: - Where rows go (pure)

    @Test func aClosingRowStaysWhereItWasAndLeavesTheClosedOnes() {
        let id: (String) -> String = { $0.lowercased() }
        // Not written yet: it's still open, and stays put.
        var rows = Lingering.rows(open: ["A", "B", "C"], closed: ["D"], previous: ["A", "B", "C"], closing: ["b"], id: id)
        #expect(rows.open == ["A", "B", "C"] && rows.closed == ["D"])
        // Written: the list moved it to the closed ones; it comes back after A, as the closed row.
        rows = Lingering.rows(open: ["A", "C"], closed: ["b", "D"], previous: ["A", "B", "C"], closing: ["b"], id: id)
        #expect(rows.open == ["A", "b", "C"] && rows.closed == ["D"])
        // The first row, and a view of open tasks only, where it's gone altogether.
        rows = Lingering.rows(open: ["B", "C"], closed: [], previous: ["A", "B", "C"], closing: ["a"], id: id)
        #expect(rows.open == ["A", "B", "C"])
        // Two neighbours closing keep their order; nothing closing changes nothing.
        rows = Lingering.rows(open: ["C"], closed: [], previous: ["A", "B", "C"], closing: ["a", "b"], id: id)
        #expect(rows.open == ["A", "B", "C"])
        rows = Lingering.rows(open: ["C"], closed: ["A"], previous: ["A", "C"], closing: [], id: id)
        #expect(rows.open == ["C"] && rows.closed == ["A"])
        // A task closed somewhere else isn't in `closing`: it moves at once.
        rows = Lingering.rows(open: ["C"], closed: ["A"], previous: ["A", "C"], closing: ["x"], id: id)
        #expect(rows.open == ["C"] && rows.closed == ["A"])
    }

    @Test func aClosingTaskKeepsItsSectionEvenWhenTheSectionHasGone() {
        let previous = [(key: "Overdue", items: ["A"]), (key: "Today", items: ["B", "C"])]
        var shown = Lingering.sections([(key: "Today", items: ["B", "C"])], previous: previous, closing: ["A"]) { $0 }
        #expect(shown.map(\.key) == ["Overdue", "Today"])
        #expect(shown.map(\.items) == [["A"], ["B", "C"]])
        shown = Lingering.sections([(key: "Overdue", items: ["A"]), (key: "Today", items: ["C"])], previous: previous, closing: ["B"]) { $0 }
        #expect(shown.map(\.items) == [["A"], ["B", "C"]])
    }

    /// A list's rows are one `ForEach`, so a closing row moves into
    /// Completed; a drag still reorders within its own group only.
    @Test func aListsRowsAreOneSequenceButDragsStayInTheirGroup() {
        let open = ["a", "b", "c"].map { TaskRow.addSubtask(parentId: $0) }
        let completed = ["x", "y"].map { TaskRow.addSubtask(parentId: $0) }
        let items = ListItem.items(open: open, completed: completed, empty: nil, completedCount: 2)
        #expect(items.map(\.id) == open.map(\.id) + ["list:add", "list:completed"] + completed.map(\.id))

        // "c" (2) to the top (0); "y" (6) above "x" (5); "a" (0) into Completed (7): refused.
        #expect(ListItem.move(in: items, from: [2], to: 0).map { "\($0.group) \($0.from.first!) \($0.to)" } == "open 2 0")
        #expect(ListItem.move(in: items, from: [6], to: 5).map { "\($0.group) \($0.from.first!) \($0.to)" } == "completed 1 0")
        #expect(ListItem.move(in: items, from: [0], to: 7) == nil)
        // To just after the last open row (before the add row) is allowed.
        #expect(ListItem.move(in: items, from: [0], to: 3).map { "\($0.group) \($0.to)" } == "open 3")
        // The add row can't be moved.
        #expect(ListItem.move(in: items, from: [3], to: 0) == nil)
        // With Completed folded, only its header follows the add row.
        let folded = ListItem.items(open: open, completed: [], empty: nil, completedCount: 2)
        #expect(folded.map(\.id).suffix(2) == ["list:add", "list:completed"])
    }

    @Test func countsRollOnlyTheirNumbers() {
        #expect(RollingText.runs("6 open · 12 done") == [.number("6", 6), .text(" open · "), .number("12", 12), .text(" done")])
        #expect(RollingText.runs("2/5") == [.number("2", 2), .text("/"), .number("5", 5)])
        #expect(RollingText.runs("Completed") == [.text("Completed")])
        #expect(RollingText.runs("") == [])
    }

    @Test func theAllClearIsClaimedOncePerViewPerDay() {
        let first = AllClearRecord.claim(nil, screen: "today", today: "2026-12-15")
        #expect(first == "2026-12-15|today")
        #expect(AllClearRecord.claim(first, screen: "today", today: "2026-12-15") == nil)
        let second = AllClearRecord.claim(first, screen: "list:a", today: "2026-12-15")
        #expect(second == "2026-12-15|today,list:a")
        #expect(AllClearRecord.claim(second, screen: "today", today: "2026-12-16") == "2026-12-16|today")
        #expect(AllClearRecord.key(of: .calendar) == nil)
        #expect(AllClearRecord.key(of: .context("c")) == "context:c")
    }

    // MARK: - Rows waiting, through the models

    private func open(_ name: String, in models: ReadyModels) async throws -> TaskList {
        try await eventually { models.lists.lists.count == PreviewData.lists.count && models.dateViews.currentDate != nil }
        let list = try #require(models.lists.lists.first { $0.name == name })
        models.perform(.go(.list(list.id)))
        models.taskList.show(list.id)
        try await eventually { models.taskList.contents?.list.id == list.id }
        return list
    }

    private func titles(_ rows: [TaskRow]) -> [String] {
        rows.compactMap { if case .task(let summary) = $0 { summary.task.title } else { nil } }
    }

    /// The row stays in place, drawn done, for 600 ms from the tick, then
    /// moves to Completed; the write happens at once (D42).
    @Test func aTickedRowWaitsThenMovesToCompleted() async throws {
        let models = try await PreviewModels.make()
        let inbox = try await open("Inbox", in: models)
        models.taskList.showsCompleted = true
        let before = titles(models.taskList.openRows)
        let item = try #require(models.taskList.contents?.open[1].task)
        let started = ContinuousClock.now
        await models.tasks.setCompleted(item, true, row: .init(screen: .list(inbox.id)))
        try await eventually { models.taskList.contents?.completed.contains { $0.task.id == item.id } == true }
        // Written, but still in its place, and not in Completed yet.
        #expect(titles(models.taskList.openRows) == before)
        #expect(models.tasks.closing.closing(item.id)?.category == .done)
        #expect(!titles(models.taskList.completedRows).contains(item.title))
        let row = try #require(models.taskList.openRows.first { $0.id == item.id }?.item)
        #expect(row.isCompleted, "it shows the written row, drawn done")

        try await eventually { !titles(models.taskList.openRows).contains(item.title) }
        let waited = ContinuousClock.now - started
        #expect(waited >= .milliseconds(560) && waited < .milliseconds(1500), "waited \(waited)")
        #expect(titles(models.taskList.completedRows).contains(item.title))
        #expect(titles(models.taskList.openRows) == before.filter { $0 != item.title })
    }

    /// Ticking it again while it waits keeps it where it is, open; a task
    /// closed anywhere but its row moves at once.
    @Test func reopeningWhileItWaitsKeepsItOpenAndOtherClosingsDontWait() async throws {
        let models = try await PreviewModels.make()
        let inbox = try await open("Inbox", in: models)
        let before = titles(models.taskList.openRows)
        let item = try #require(models.taskList.contents?.open.first?.task)
        await models.tasks.setCompleted(item, true, row: .init(screen: .list(inbox.id)))
        await models.tasks.setCompleted(item, false)
        #expect(models.tasks.closing.closing(item.id) == nil)
        try await eventually { models.taskList.contents?.open.first?.task.id == item.id }
        try await Task.sleep(for: .milliseconds(700))
        #expect(titles(models.taskList.openRows) == before)

        // The inspector's Mark Done on a task that isn't the selected row: no row waits.
        await models.tasks.setCompleted(item, true)
        #expect(models.tasks.closing.tasks.isEmpty)
        try await eventually { !titles(models.taskList.openRows).contains(item.title) }
    }

    /// Closing a list's last open task from its row shows the all clear,
    /// once a day for that list; not while a filter is on.
    @Test func closingTheLastTaskShowsTheAllClearOnceADay() async throws {
        let models = try await PreviewModels.make()
        let wishlist = try await open("Wishlist", in: models)
        let screen = SidebarItem.list(wishlist.id)
        #expect(models.taskList.contents?.open.isEmpty == true)
        func addAndClose(_ title: String) async throws {
            await models.tasks.create(title: title, listId: wishlist.id)
            try await eventually { models.taskList.contents?.open.count == 1 }
            let item = try #require(models.taskList.contents?.open.first?.task)
            await models.tasks.setCompleted(item, true, row: .init(screen: screen))
            try await eventually { models.tasks.closing.tasks.isEmpty }
        }
        try await addAndClose("Camera")
        #expect(models.navigation.allClear == screen)
        #expect(models.showsAllClear(screen))
        // Leaving the list forgets it; the next time that day, the plain empty state.
        models.perform(.go(.today))
        #expect(models.navigation.allClear == nil)
        _ = try await open("Wishlist", in: models)
        try await addAndClose("Lens")
        #expect(models.navigation.allClear == nil)
        #expect(!models.showsAllClear(screen))
    }

    /// With Reduce Motion, the row fades out in place before it moves
    /// (`leaving`), then moves at once; the times are the same.
    @Test func withReduceMotionTheRowFadesOutThenMoves() async throws {
        Motion.forcedReduced = true
        defer { Motion.forcedReduced = false }
        let models = try await PreviewModels.make()
        let inbox = try await open("Inbox", in: models)
        let item = try #require(models.taskList.contents?.open.first?.task)
        await models.tasks.setCompleted(item, true, row: .init(screen: .list(inbox.id)))
        #expect(models.tasks.closing.closing(item.id)?.leaving == false)
        try await eventually { models.tasks.closing.closing(item.id)?.leaving == true }
        #expect(titles(models.taskList.openRows).contains(item.title), "it fades where it was")
        try await eventually { !titles(models.taskList.openRows).contains(item.title) }
    }

    // MARK: - Drawing

    /// The checkbox's timeline (D42), on white: at 0 the ring alone; by the
    /// middle the disc has filled and the tick hasn't drawn; at the end the
    /// tick is cut out of the disc. Unticking runs it back.
    @Test func theCheckboxFillsThenDrawsItsTick() throws {
        func frame(_ progress: Double, from: StatusCategory = .open, to: StatusCategory = .done) throws -> Pixels {
            try Pixels(
                GlyphDrawing(from: from, to: to, progress: progress, size: 48, color: .black)
                    .frame(width: 48, height: 48).background(.white)
            )
        }
        let start = try frame(0)
        #expect(start.isDark(1.2, 12) && !start.isDark(12, 12) && !start.isDark(10.5, 15.25))
        let middle = try frame(0.5)
        #expect(middle.isDark(12, 12) && middle.isDark(16.5, 9), "filled, the tick not drawn yet")
        let end = try frame(1)
        #expect(end.isDark(12, 6) && !end.isDark(10.5, 15.25), "the tick is cut out")
        // Part way, the tick has drawn its first stroke only.
        let drawing = try frame(0.7)
        #expect(!drawing.isDark(9, 13.75) && drawing.isDark(16, 9.5))
        // Back: from done to open at 0.75 of the way is mostly the ring again.
        let back = try frame(0.9, from: .done, to: .open)
        #expect(!back.isDark(6, 12))
    }

    /// The drawn strike-through sits where the system's would, so a task
    /// looks the same once the sweep has finished.
    @Test func theStrikeLineSitsWhereTheSystemsDoes() throws {
        func centre(_ view: some View) throws -> Double {
            let renderer = ImageRenderer(content: view.padding(2).background(.white).environment(\.colorScheme, .light))
            renderer.scale = 4
            let pixels = Pixels(try #require(renderer.cgImage))
            let plain = Pixels(try #require(ImageRenderer(content: Text("xxxxxxxx").padding(2).background(.white)).cgImage(scale: 4)))
            // The rows where the line adds ink over the plain text.
            var rows: [Int] = []
            for y in 0..<min(pixels.height, plain.height) {
                var added = 0
                for x in 0..<min(pixels.width, plain.width) where pixels.luminance(x: x, y: y) < 0.85 && plain.luminance(x: x, y: y) >= 0.85 {
                    added += 1
                }
                if added > pixels.width / 3 { rows.append(y) }
            }
            let found = try #require(rows.isEmpty ? nil : rows)
            return Double(found.reduce(0, +)) / Double(found.count) / 4
        }
        let system = try centre(Text("xxxxxxxx").strikethrough())
        let drawn = try centre(Text("xxxxxxxx").struckThrough(true))
        #expect(abs(system - drawn) <= 0.5, "system \(system) pt, drawn \(drawn) pt")
    }

    /// The line is in the text's grey, as the system's strikethrough is,
    /// not the full foreground (5.17).
    @Test(arguments: [ColorScheme.light, .dark])
    func theStrikeLineIsTheTextsGrey(scheme: ColorScheme) throws {
        let background: Color = scheme == .light ? .white : .black
        let paper = scheme == .light ? 1.0 : 0.0
        func render(_ view: some View) throws -> Pixels {
            let renderer = ImageRenderer(content: view.padding(2).background(background).environment(\.colorScheme, scheme))
            renderer.scale = 4
            return Pixels(try #require(renderer.cgImage))
        }
        // Between the two letters only the line has ink: its colour is the
        // pixel down the middle that's furthest from the paper.
        func line(_ pixels: Pixels) -> Double {
            (0..<pixels.height).map { pixels.luminance(x: pixels.width / 2, y: $0) }.max { abs($0 - paper) < abs($1 - paper) } ?? paper
        }
        // The text's own grey: the inkiest pixel of the first letter's stem.
        func stem(_ pixels: Pixels) -> Double {
            let column = (0..<pixels.width / 4).flatMap { x in (0..<pixels.height).map { pixels.luminance(x: x, y: $0) } }
            return column.max { abs($0 - paper) < abs($1 - paper) } ?? paper
        }
        let text = "l          l"
        let grey = Color.primary.opacity(0.5)
        let drawn = try render(Text(text).struckThrough(true))
        let system = try render(Text(text).strikethrough().foregroundStyle(grey))
        let plain = try render(Text(text).foregroundStyle(grey))
        #expect(abs(line(drawn) - line(system)) < 0.03, "drawn \(line(drawn)), system \(line(system))")
        #expect(abs(line(drawn) - stem(plain)) < 0.03, "line \(line(drawn)), text \(stem(plain))")
        #expect(abs(line(drawn) - paper) > 0.2, "the line is there")
    }

    /// A contact sheet of every drawn moment, frame by frame, in light and
    /// dark: the checkbox closing and reopening, Cancelled's cross, the
    /// Reduce Motion crossfade, the strike's sweep and the all clear. With
    /// `BACKLOG_PREVIEWS` set it's saved as `Motion.png` (see `ComponentsTests`).
    @Test func theMomentsDrawFrameByFrameInBothAppearances() throws {
        let renderer = ImageRenderer(content: MotionContactSheet())
        renderer.scale = 2
        let image = try #require(renderer.cgImage)
        let pixels = Pixels(image)
        #expect(pixels.luminance(x: 2, y: 2) > 0.8)
        #expect(pixels.luminance(x: image.width - 3, y: 2) < 0.3)
        if ProcessInfo.processInfo.environment["BACKLOG_PREVIEWS"] != nil {
            let folder = URL.temporaryDirectory.appending(path: "BackLogPreviews", directoryHint: .isDirectory)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            let png = try #require(NSBitmapImageRep(cgImage: image).representation(using: .png, properties: [:]))
            try png.write(to: folder.appending(path: "Motion.png"))
        }
    }
}

@MainActor private extension ImageRenderer {
    func cgImage(scale: CGFloat) -> CGImage? {
        self.scale = scale
        return cgImage
    }
}

/// Every drawn moment at its frames, as the contact sheet shows them.
private struct MotionContactSheet: View {
    private let steps: [Double] = [0, 0.15, 0.3, 0.45, 0.6, 0.75, 0.9, 1]

    var body: some View {
        PreviewAppearances {
            VStack(alignment: .leading, spacing: 10) {
                strip("Complete, 340 ms") { GlyphDrawing(from: .open, to: .done, progress: $0, size: 24, color: ListColor.sky.color) }
                strip("Reopen, 200 ms") { GlyphDrawing(from: .done, to: .open, progress: $0, size: 24, color: ListColor.sky.color) }
                strip("Active to Cancelled") {
                    GlyphDrawing(from: .active, to: .cancelled, progress: $0, size: 24, color: ListColor.rose.color)
                }
                strip("Reduce Motion") {
                    GlyphDrawing(from: .open, to: .done, progress: $0, reduced: true, size: 24, color: ListColor.mint.color)
                }
                strip("Strike, 300 ms") { progress in
                    Text("Buy milk").modifier(StrikePreview(progress: progress))
                }
                AllClearGallery.Strip()
            }
        }
    }

    private func strip(_ title: String, @ViewBuilder frame: @escaping (Double) -> some View) -> some View {
        HStack(spacing: 10) {
            Text(title).font(.caption).frame(width: 120, alignment: .leading)
            ForEach(steps, id: \.self) { step in frame(step).frame(width: 64, height: 28) }
        }
    }
}
