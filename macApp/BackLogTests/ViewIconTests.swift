import AppKit
import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// The icon beside the window's title and the repeat mark (2.11).
@MainActor
struct ViewIconTests {
    @Test func eachViewShowsItsSidebarIcon() async throws {
        let data = try await TestDatabase().open()
        let models = ReadyModels(data: data, settings: AppSettings(defaults: scratchDefaults()))
        let work = try await data.lists.create(name: "Work", color: .rose, icon: "briefcase").id
        let errands = try await data.contexts.create(name: "errands").id
        try await eventually { models.lists.list(work) != nil && models.contexts.context(errands) != nil }

        let expected: [(SidebarItem?, ViewIcon?)] = [
            (.today, .today), (.planned, .planned), (.calendar, .calendar),
            (.list(work), ViewIcon(symbol: "briefcase", color: ListColor.rose.color)),
            (.context(errands), .context), (.list("gone"), nil), (.context("gone"), nil), (nil, nil),
        ]
        for (item, icon) in expected {
            models.navigation.selection = item
            #expect(models.viewIcon == icon)
        }

        models.navigation.selection = .list(work)
        models.search.begin()
        #expect(models.viewIcon == .search)
        models.search.end()
        // It follows an edit to the list.
        _ = try await data.lists.setIcon(listId: work, icon: "house")
        try await eventually { models.viewIcon?.symbol == "house" }
    }

    @Test func onlyARepeatingTaskHasARule() async throws {
        let data = try await TestDatabase().open()
        let models = ReadyModels(data: data, settings: AppSettings(defaults: scratchDefaults()))
        let work = try await data.lists.create(name: "Work", color: .sky, icon: nil).id
        for text in ["Water plants today every week", "Call bank today"] {
            let parsed = QuickAddParser.shared.parse(text: text, ctx: models.settings.quickAddContext(lists: []))
            _ = try await data.tasks.createFromQuickAdd(result: parsed, fallbackListId: work, fallbackDueDate: nil)
        }
        models.taskList.show(work)
        try await eventually { models.taskList.contents?.open.count == 2 && models.dateViews.todayCount == 2 }
        func rules(_ tasks: [TaskSummary]) -> [String: Bool] {
            Dictionary(uniqueKeysWithValues: tasks.map { ($0.task.title, $0.task.repeatRule != nil) })
        }
        let expected = ["Water plants": true, "Call bank": false]
        #expect(rules(models.taskList.contents?.open ?? []) == expected)
        #expect(rules(models.dateViews.today.flatMap(\.tasks)) == expected)
    }
}

/// Settings › General › Show in Dock (D35), with the app's own policy left alone.
@MainActor
struct DockControllerTests {
    @MainActor
    private final class Recorder {
        var policies: [NSApplication.ActivationPolicy] = []
        var hasOpenWindow = true
    }

    private let settings = AppSettings(defaults: scratchDefaults("DockControllerTests"))
    private let recorder = Recorder()
    /// Apart from the app's, which carries other tests' windows.
    private let center = NotificationCenter()

    private func controller() -> DockController {
        let recorder = recorder
        return DockController(
            settings: settings,
            center: center,
            hasOpenWindow: { recorder.hasOpenWindow },
            setPolicy: { recorder.policies.append($0) }
        )
    }

    private func window(panel: Bool = false) -> NSWindow {
        let rect = NSRect(x: 0, y: 0, width: 200, height: 100)
        let window = panel
            ? NSPanel(contentRect: rect, styleMask: [.titled, .closable], backing: .buffered, defer: false)
            : NSWindow(contentRect: rect, styleMask: [.titled, .closable, .miniaturizable], backing: .buffered, defer: false)
        window.isReleasedWhenClosed = false
        return window
    }

    private func post(_ name: Notification.Name, _ window: NSWindow) {
        center.post(name: name, object: window)
    }

    /// Long enough for a close to have been acted on.
    private func settle() async throws { try await Task.sleep(for: .milliseconds(100)) }

    @Test func theSettingDefaultsToAlwaysAndSurvivesARelaunch() {
        let defaults = scratchDefaults()
        let settings = AppSettings(defaults: defaults)
        #expect(settings.dockIcon == .always)
        settings.dockIcon = .whileWindowOpen
        #expect(AppSettings(defaults: defaults).dockIcon == .whileWindowOpen)
    }

    @Test func alwaysKeepsTheIconWithNoWindowOpen() async throws {
        let dock = controller()
        recorder.hasOpenWindow = false
        post(NSWindow.willCloseNotification, window())
        try await settle()
        #expect(recorder.policies.isEmpty)
        _ = dock
    }

    @Test func closingTheLastWindowHidesTheIconAndOpeningOneBringsItBack() async throws {
        settings.dockIcon = .whileWindowOpen
        let dock = controller()
        // Another window is still open.
        post(NSWindow.willCloseNotification, window())
        try await settle()
        #expect(recorder.policies.isEmpty)

        recorder.hasOpenWindow = false
        post(NSWindow.willCloseNotification, window())
        try await eventually { recorder.policies == [.accessory] }
        dock.willShowWindow()
        #expect(recorder.policies == [.accessory, .regular])
        dock.willShowWindow()
        #expect(recorder.policies.count == 2)

        // A window that opens some other way brings it back too; a panel doesn't.
        post(NSWindow.willCloseNotification, window())
        try await eventually { recorder.policies.count == 3 }
        post(NSWindow.didBecomeKeyNotification, window(panel: true))
        #expect(recorder.policies.last == .accessory)
        post(NSWindow.didBecomeKeyNotification, window())
        #expect(recorder.policies.last == .regular)
    }

    @Test func aPanelClosingChangesNothing() async throws {
        settings.dockIcon = .whileWindowOpen
        let dock = controller()
        recorder.hasOpenWindow = false
        post(NSWindow.willCloseNotification, window(panel: true))
        try await settle()
        #expect(recorder.policies.isEmpty)
        _ = dock
    }

    @Test func changingTheSettingActsAtOnce() async throws {
        let dock = controller()
        recorder.hasOpenWindow = false
        settings.dockIcon = .whileWindowOpen
        try await eventually { recorder.policies == [.accessory] }
        settings.dockIcon = .always
        try await eventually { recorder.policies == [.accessory, .regular] }
        _ = dock
    }

    @Test func onlyOrdinaryWindowsOnScreenCountAsOpen() {
        let ordinary = window()
        #expect(!DockController.isOpen(ordinary))
        ordinary.orderFront(nil)
        #expect(DockController.isOpen(ordinary))
        ordinary.close()
        #expect(!DockController.isOpen(ordinary))

        final class Minimised: NSWindow { override var isMiniaturized: Bool { true } }
        let minimised = Minimised(contentRect: .zero, styleMask: [.titled], backing: .buffered, defer: false)
        #expect(!minimised.isVisible && DockController.isOpen(minimised))

        let panel = window(panel: true)
        panel.orderFront(nil)
        #expect(!DockController.isOpen(panel))
        panel.close()
        #expect(!DockController.isOrdinary(QuickAddPanel()))
    }
}
