import AppKit
import BackLogCore
import Foundation
import SwiftUI
import Testing
@testable import BackLog

/// The redesigned quick-add panel (5.14): what its chips say, the list and
/// status it shows, and its previews.
@MainActor
struct QuickAddViewTests {
    // MARK: - Previews

    /// Each preview's chips, list and status, then the panel drawn in a
    /// window in light and dark. With `BACKLOG_PREVIEWS` set
    /// (`TEST_RUNNER_BACKLOG_PREVIEWS=1`), they're saved as PNGs beside the
    /// components' (see `ComponentsTests`).
    @Test(arguments: QuickAddPreviewKind.allCases)
    func previewsShowTheirChipsAndDraw(_ kind: QuickAddPreviewKind) async throws {
        let models = try await PreviewModels.make()
        await PreviewModels.show(kind, in: models)
        let quickAdd = models.quickAdd
        #expect(quickAdd.text == kind.text)
        let display = quickAdd.display
        let tints = display.chips.map(\.tint)
        let labels = display.chips.map(\.label)
        switch kind {
        case .empty:
            #expect(display.chips.isEmpty)
            // The default list, whose status the panel leaves out while it's empty.
            #expect(display.list?.isInbox == true)
        case .handoff:
            #expect(tints == [.list(.sky), .date, .priority])
            #expect(labels[0] == "Inbox" && labels[1].hasPrefix("Tomorrow · ") && labels[2] == "High")
            #expect(display.list?.name == "Inbox" && display.status?.name == "TODO")
        case .everyChip:
            #expect(tints == [
                .list(.rose), .date, .date, .priority, .repeats, .reminder, .context, .context, .field, .subtask, .notes,
            ])
            #expect(labels.contains("New context “garden”") && labels.contains("ref: AC-12") && labels.contains("bring ID"))
            #expect(display.list?.name == "Work" && display.status?.name == "TODO")
        case .unknownList:
            #expect(tints == [.warning, .date])
            #expect(quickAdd.unknownListName == "travel" && quickAdd.proposedListName == "Travel")
            // It goes to the default list, which uses statuses.
            #expect(display.list?.isInbox == true && display.status?.name == "TODO")
        case .noStatuses:
            #expect(tints == [.list(.mint), .date])
            // Personal uses only TODO and DONE: no Status chip (D43).
            #expect(display.list?.name == "Personal" && display.status == nil)
        }

        for dark in [false, true] {
            let window = NSWindow(
                contentRect: CGRect(x: 0, y: 0, width: QuickAddView.width + 48, height: 300),
                styleMask: [.titled, .closable], backing: .buffered, defer: false
            )
            window.appearance = NSAppearance(named: dark ? .darkAqua : .aqua)
            window.isReleasedWhenClosed = false
            let host = NSHostingController(rootView: QuickAddView(model: quickAdd) { _ in }.padding(24))
            host.sizingOptions = .preferredContentSize
            window.contentViewController = host
            window.orderFront(nil)
            try await Task.sleep(for: .seconds(1))

            let view = try #require(window.contentView)
            #expect(view.bounds.width >= QuickAddView.width)
            let rep = try #require(view.bitmapImageRepForCachingDisplay(in: view.bounds))
            view.cacheDisplay(in: view.bounds, to: rep)
            window.close()

            if ProcessInfo.processInfo.environment["BACKLOG_PREVIEWS"] != nil {
                let folder = URL.temporaryDirectory.appending(path: "BackLogPreviews", directoryHint: .isDirectory)
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                let png = try #require(rep.representation(using: .png, properties: [:]))
                try png.write(to: folder.appending(path: "QuickAdd-\(kind.rawValue)-\(dark ? "dark" : "light").png"))
            }
        }
    }

    // MARK: - Chips

    /// The date chip says the weekday too, after the word near today.
    @Test func theDateChipSaysTheWeekday() {
        let gb = Locale(identifier: "en_GB")
        let today = Kotlinx_datetimeLocalDate(year: 2026, month: 12, day: 14)
        func label(_ year: Int32, _ month: Int32, _ day: Int32) -> String {
            QuickAddChip.dateLabel(Kotlinx_datetimeLocalDate(year: year, month: month, day: day), today: today, locale: gb)
        }
        #expect(label(2026, 12, 14) == "Today · Mon 14 Dec")
        #expect(label(2026, 12, 15) == "Tomorrow · Tue 15 Dec")
        #expect(label(2026, 12, 13) == "Yesterday · Sun 13 Dec")
        #expect(label(2026, 12, 18) == "Fri 18 Dec")
        #expect(label(2027, 1, 4) == "Mon, 4 Jan 2027")
    }

    /// The footer's and the add row's words are ones the parser reads; the
    /// handoff's `due:` isn't, as `due:fri` is a field named due.
    @Test func theHintsTeachWordsTheParserReads() async throws {
        let models = try await PreviewModels.make()
        await PreviewModels.show(.empty, in: models)
        let quickAdd = models.quickAdd
        quickAdd.update(text: "Plan +work @home fri !high")
        #expect(quickAdd.chips.map(\.tint) == [.list(.rose), .context, .date, .priority])
        quickAdd.update(text: "Plan due:fri")
        #expect(quickAdd.chips.map(\.tint) == [.field])
    }

    /// A list made from the offer shows its colour once it has loaded, and
    /// a list that gains a status gets the Status chip.
    @Test func theListAndStatusFollowTheText() async throws {
        let models = try await PreviewModels.make()
        await PreviewModels.show(.unknownList, in: models)
        let quickAdd = models.quickAdd
        await quickAdd.createList()
        try await eventually { quickAdd.display.list?.name == "Travel" }
        #expect(quickAdd.display.chips.map(\.tint).first == .list(models.lists.lists.first { $0.name == "Travel" }!.color))
        // A new list takes the new-list statuses, so it shows the chip.
        #expect(quickAdd.display.status?.name == "TODO")

        quickAdd.update(text: "Read a book +personal")
        #expect(quickAdd.display.status == nil)
        let personal = try #require(models.lists.lists.first { $0.name == "Personal" })
        let waiting = try #require(models.statuses.statuses.first { $0.name == "WAITING" })
        _ = try await models.data.statuses.addToList(listId: personal.id, statusId: waiting.id)
        try await eventually { quickAdd.display.status?.name == "TODO" }
    }
}
