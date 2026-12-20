import AppKit
import BackLogCore
import SwiftUI
import Testing
@testable import BackLog

/// Rows coming and going in a real window while the last change is still
/// moving, and `LiftedDrag` on the same table (8.1). A failure here is a
/// crash, so run it under Address Sanitizer after touching either:
/// `xcodebuild … test -enableAddressSanitizer YES -only-testing:BackLogTests/RowChangeTests`.
@MainActor
struct RowChangeTests {
    /// The crash of 18 Dec 2026. A list that fits the window while Completed
    /// is closed, and doesn't while it's open: scrolled to its end, closing
    /// Completed brings the title back while AppKit animates (and observes)
    /// the table's height. The title's row sets up the table again.
    ///
    /// `TEST_RUNNER_BACKLOG_TOGGLES=3000` runs it for longer.
    @Test(arguments: [false, true])
    func togglingRowsFasterThanTheyMove(reduced: Bool) async throws {
        Motion.forcedReduced = reduced
        defer { Motion.forcedReduced = false }
        let models = try await PreviewModels.make()
        await PreviewModels.show(.list, in: models)
        let list = try #require(models.taskList.contents?.list)
        for n in 1...30 {
            let id = try #require(await models.tasks.create(title: "Done \(n)", listId: list.id))
            try await eventually { models.taskList.contents?.open.contains { $0.task.id == id } == true }
            let item = try #require(models.taskList.contents?.open.first { $0.task.id == id }?.task)
            await models.tasks.setCompleted(item, true)
        }
        let parentId = try #require(await models.tasks.create(title: "Parent", listId: list.id))
        for n in 1...4 { await models.tasks.createSubtask(of: parentId, title: "Sub-task \(n)") }
        try await eventually { (models.taskList.contents?.completed.count ?? 0) >= 30 }

        let window = show(models)
        defer { window.close() }
        try await Task.sleep(for: .seconds(1))
        let table = try #require(tables(in: window).max { $0.numberOfRows < $1.numberOfRows })
        #expect(LiftedDrag.isInstalled(on: table))

        let toggles = ProcessInfo.processInfo.environment["BACKLOG_TOGGLES"].flatMap(Int.init) ?? 60
        let waits = [30, 60, 100, 150, 220, 300, 400]
        for n in 0..<toggles {
            table.scrollRowToVisible(table.numberOfRows - 1)
            try await Task.sleep(for: .milliseconds(20))
            withAnimation(Motion.rowChange) { models.taskList.showsCompleted.toggle() }
            if n % 3 == 1 { models.tasks.toggleExpanded(parentId) }
            // A row gliding into Completed, or back out, during the toggles.
            if n % 10 == 5, let item = models.taskList.contents?.open.first(where: { $0.task.id != parentId })?.task {
                await models.tasks.setCompleted(item, true, row: .init(screen: .list(list.id)))
            } else if n % 10 == 9, let item = models.taskList.contents?.completed.first?.task {
                await models.tasks.setCompleted(item, false)
            }
            try await Task.sleep(for: .milliseconds(waits[n % waits.count]))
            // The table keeps its own class: only KVO's may come over it.
            let name = String(cString: class_getName(object_getClass(table)))
            #expect(name.hasSuffix(String(cString: class_getName(table.classForCoder))), "\(name)")
            #expect(table.isKind(of: NSTableView.self))
        }
    }

    /// Setting up a table that's being observed leaves it whole: KVO keeps a
    /// lock with the class it gave the table, and setting the size takes it.
    @Test func anObservedTableKeepsItsClass() {
        let table = ObservedTable(frame: CGRect(x: 0, y: 0, width: 100, height: 100))
        let observer = Observer()
        LiftedDrag.install(on: table, reduced: false)
        table.addObserver(observer, forKeyPath: "frameSize", context: nil)
        let observed: AnyClass? = object_getClass(table)
        #expect(observed != ObservedTable.self)
        LiftedDrag.install(on: table, reduced: false)
        #expect(object_getClass(table) == observed)
        table.setValue(NSValue(size: CGSize(width: 100, height: 200)), forKeyPath: "frameSize")
        #expect(table.frame.height == 200 && observer.changes == 1)
        table.removeObserver(observer, forKeyPath: "frameSize")
        #expect(object_getClass(table) == ObservedTable.self)
    }

    /// Drags lift from a table that was set up, observed or not, after its
    /// class's own work; another table of the class drags as before.
    @Test func onlyATableThatWasSetUpLiftsItsDrags() {
        func dragged(from table: ObservedTable) -> CGRect {
            let session = FakeSession()
            // As AppKit calls it: a message, which Swift's own call to a final class isn't.
            let source: any NSDraggingSource = table
            source.draggingSession?(session, willBeginAt: .zero)
            #expect(table.begun == 1)
            return session.item.draggingFrame
        }
        let lifted = ObservedTable(), plain = ObservedTable(), observed = ObservedTable()
        LiftedDrag.install(on: lifted, reduced: false)
        let observer = Observer()
        observed.addObserver(observer, forKeyPath: "frameSize", context: nil)
        LiftedDrag.install(on: observed, reduced: true)
        defer { observed.removeObserver(observer, forKeyPath: "frameSize") }

        #expect(dragged(from: plain) == FakeSession.frame)
        #expect(dragged(from: lifted).width > FakeSession.frame.width, "the card has room for its shadow")
        #expect(dragged(from: observed).width > FakeSession.frame.width)
    }

    // MARK: -

    private func show(_ models: ReadyModels) -> NSWindow {
        let window = NSWindow(
            contentRect: CGRect(x: 0, y: 0, width: 1280, height: 700),
            styleMask: [.titled, .closable, .resizable, .miniaturizable, .fullSizeContentView],
            backing: .buffered, defer: false
        )
        window.isReleasedWhenClosed = false
        let host = NSHostingController(rootView: MainView(models: models))
        host.sceneBridgingOptions = [.toolbars, .title]
        window.contentViewController = host
        window.setContentSize(CGSize(width: 1280, height: 700))
        window.orderFront(nil)
        return window
    }

    private func tables(in window: NSWindow) -> [NSTableView] {
        func tables(_ view: NSView) -> [NSTableView] {
            (view as? NSTableView).map { [$0] } ?? view.subviews.flatMap(tables)
        }
        return window.contentView.map(tables) ?? []
    }
}

/// A Swift class, as the `List`'s table is: KVO names its subclass
/// differently from an Objective-C class's.
private final class ObservedTable: NSTableView {
    var begun = 0

    override func draggingSession(_ session: NSDraggingSession, willBeginAt screenPoint: NSPoint) { begun += 1 }
}

private final class Observer: NSObject {
    var changes = 0

    override func observeValue(
        forKeyPath keyPath: String?, of object: Any?, change: [NSKeyValueChangeKey: Any]?, context: UnsafeMutableRawPointer?
    ) { changes += 1 }
}

/// A drag of one row, without a mouse.
private final class FakeSession: NSDraggingSession {
    static let frame = CGRect(x: 0, y: 0, width: 200, height: 40)

    let item: NSDraggingItem = {
        let item = NSDraggingItem(pasteboardWriter: NSPasteboardItem())
        item.draggingFrame = frame
        item.imageComponentsProvider = {
            let component = NSDraggingImageComponent(key: .icon)
            component.contents = NSImage(size: frame.size)
            component.frame = CGRect(origin: .zero, size: frame.size)
            return [component]
        }
        return item
    }()

    override func enumerateDraggingItems(
        options: NSDraggingItemEnumerationOptions, for view: NSView?, classes: [AnyClass],
        searchOptions: [NSPasteboard.ReadingOptionKey: Any],
        using block: (NSDraggingItem, Int, UnsafeMutablePointer<ObjCBool>) -> Void
    ) {
        var stop = ObjCBool(false)
        block(item, 0, &stop)
    }
}
