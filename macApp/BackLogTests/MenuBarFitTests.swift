import AppKit
import BackLogCore
import Foundation
import SwiftUI
import Testing
@testable import BackLog

/// The whole menu bar window, hosted at its real width (5.28, dogfood item
/// 27): in Today and Planned, as in a list, every row stays inside it, with
/// its chevron, checkbox and chips whole.
///
/// The real `MenuBarExtra` can't be opened by a script (5.17's Notes), so
/// `MenuBarView(app:)` is the content view of a borderless `NSPanel`, which
/// sizes itself to its content as the menu bar's window does. Frames come
/// from the in-process accessibility tree, which needs no permission.
@MainActor
struct MenuBarFitTests {
    /// Rows like the screenshots': short titles, the list's name, a timed due
    /// chip with a bell, priority, repeat, and a task with sub-tasks.
    static let rows = [
        "Walking +habits daily !!",
        "Pillow x3 +shopping today !!!",
        "Clean up Masala container +home today",
        "Pay rent +home !",
        "Call bank +personal today 5pm ^30m !high",
        "Trip +personal today\n- Flights\n- Hotel",
        "Dentist +personal tomorrow 9am ^1h !!",
        "Write up the long list of everything the quarterly review has to cover +personal tomorrow 3pm ^1h !!! every week",
    ]

    @Test(arguments: [false, true])
    func everyRowStaysInsideTheWindow(dark: Bool) async throws {
        let app = AppModel(environment: AppEnvironment(
            defaults: scratchDefaults(), databaseDirectory: try TestDatabase().directory, opensDatabaseAtLaunch: false
        ))
        await app.open()
        let models = try #require(app.ready)
        for (name, color) in [("Habits", ListColor.mint), ("Home", .rose), ("Shopping", .amber), ("Personal", .sky)] {
            _ = try await models.data.lists.create(name: name, color: color, icon: nil)
        }
        try await eventually { models.lists.lists.count == 5 }
        var trip: String?
        for text in Self.rows {
            models.menuBarQuickAdd.update(text: text)
            let saved = try #require(await models.menuBarQuickAdd.save())
            if text.hasPrefix("Trip") { trip = saved.taskId }
            // Quick-add has no past dates: an overdue task, whose chip says its day.
            if text.hasPrefix("Pay rent") {
                _ = try await models.data.tasks.setDue(taskId: saved.taskId, date: PreviewData.day(-3), time: nil)
            }
        }
        let habits = try #require(models.lists.lists.first { $0.name == "Habits" })
        let personal = try #require(models.lists.lists.first { $0.name == "Personal" })

        let panel = NSPanel(
            contentRect: CGRect(x: 200, y: 200, width: 360, height: 400), styleMask: [.borderless, .nonactivatingPanel],
            backing: .buffered, defer: false
        )
        panel.isReleasedWhenClosed = false
        panel.appearance = NSAppearance(named: dark ? .darkAqua : .aqua)
        // The menu bar draws its window's material; the screenshots get a plain background.
        let host = NSHostingView(rootView: MenuBarView(app: app).background(Color(nsColor: .windowBackgroundColor)))
        panel.contentView = host
        panel.orderFront(nil)
        defer { panel.close() }

        var checkboxes: [String: Set<CGFloat>] = [:]
        for view in [SidebarItem.today, .planned, .list(habits.id), .list(personal.id)] {
            let menuBar = models.menuBar
            for _ in menuBar.views where menuBar.shown != view { menuBar.step(forward: true) }
            try #require(menuBar.shown == view)
            try await eventually { menuBar.sections?.isEmpty == false }
            if view == .today, let trip {
                menuBar.toggleExpanded(trip)
                try await eventually { menuBar.openSubtasks(trip).count == 2 }
            }
            try await Task.sleep(for: .seconds(1))
            let name = menuBar.title

            #expect(panel.frame.width == MenuBarView.width, "\(name): the window is \(panel.frame.width) pt wide")
            // The system's scroller overhangs its scroll view by a point; the scroll view itself is checked.
            let elements = elements(of: host).filter { $0.frame.width > 0 && $0.role != NSAccessibility.Role.scrollBar.rawValue }
            for element in elements {
                let x = element.frame.minX - panel.frame.minX
                #expect(
                    x >= 0 && x + element.frame.width <= panel.frame.width,
                    "\(name): \(element.role) “\(element.label)” spans \(x)…\(x + element.frame.width)"
                )
            }
            let rowCheckboxes = elements.filter { $0.label.hasPrefix("Complete “") }
            #expect(rowCheckboxes.count >= (menuBar.sections ?? []).reduce(0) { $0 + $1.tasks.count })
            for checkbox in rowCheckboxes {
                checkboxes[checkbox.label, default: []].insert(checkbox.frame.minX - panel.frame.minX)
            }

            // Each row, offered the window's width, takes no more.
            for summary in (menuBar.sections ?? []).flatMap(\.tasks) {
                let row = MenuBarTaskRow(summary: summary, models: models, open: {})
                let width = NSHostingController(rootView: row).sizeThatFits(in: CGSize(width: MenuBarView.width, height: 36)).width
                #expect(width <= MenuBarView.width, "\(name): “\(summary.task.title)” is \(width) pt wide")
            }

            if ProcessInfo.processInfo.environment["BACKLOG_PREVIEWS"] != nil {
                let rep = try #require(host.bitmapImageRepForCachingDisplay(in: host.bounds))
                host.cacheDisplay(in: host.bounds, to: rep)
                let folder = URL.temporaryDirectory.appending(path: "BackLogPreviews", directoryHint: .isDirectory)
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                let png = try #require(rep.representation(using: .png, properties: [:]))
                try png.write(to: folder.appending(path: "MenuBar-\(name)-\(dark ? "dark" : "light").png"))
            }
        }
        // Nothing shifts sideways: a task's checkbox is in the same place in
        // Today, Planned and its list. (Sub-tasks' are one step in.)
        let taskCheckboxes = checkboxes.filter { !["Complete “Flights”", "Complete “Hotel”"].contains($0.key) }
        #expect(Set(taskCheckboxes.values.flatMap { $0 }).count == 1, "\(checkboxes)")
    }

    struct Element {
        let role: String
        let label: String
        let frame: CGRect
    }

    /// Every element in the view's accessibility tree, with its frame on
    /// screen. SwiftUI's own nodes answer only through Objective-C's
    /// dynamic lookup.
    private func elements(of view: NSView) -> [Element] {
        var result: [Element] = []
        func walk(_ object: AnyObject, depth: Int) {
            guard depth < 30 else { return }
            result.append(Element(
                role: object.accessibilityRole?()?.rawValue ?? "?", label: object.accessibilityLabel?() ?? "",
                frame: object.accessibilityFrame?() ?? .zero
            ))
            for child in object.accessibilityChildren?() ?? [] { walk(child as AnyObject, depth: depth + 1) }
        }
        walk(view, depth: 0)
        return result
    }
}
