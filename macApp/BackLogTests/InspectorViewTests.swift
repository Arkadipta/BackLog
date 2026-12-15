import AppKit
import BackLogCore
import Foundation
import SwiftUI
import Testing
@testable import BackLog

/// The redesigned inspector (5.12): its previews draw, the tiles say what
/// the task has, the status menu's groups, the field entry, Mark Done and
/// the notes' Preview.
@MainActor
struct InspectorViewTests {
    // MARK: - Previews

    /// Each preview shows what it says, and draws in a window in light and
    /// dark. With `BACKLOG_PREVIEWS` set (`TEST_RUNNER_BACKLOG_PREVIEWS=1`),
    /// they're saved as PNGs beside the components' (see `ComponentsTests`).
    @Test(arguments: InspectorPreviewKind.allCases)
    func previewsShowTheirTaskAndDraw(_ kind: InspectorPreviewKind) async throws {
        let models = try await PreviewModels.make()
        await PreviewModels.show(kind, in: models)
        let detail = try #require(models.inspector.detail)
        let task = detail.task
        switch kind {
        case .everything:
            #expect(detail.statuses.count > 2 && detail.status.name == "ONGOING")
            #expect(task.dueDate != nil && task.dueTime != nil && task.reminder != nil)
            #expect(task.priority == .high && task.repeatRule != nil && task.notesMd != nil)
            #expect(detail.contexts.count == 2 && detail.fields.count == 2 && detail.checklist.progress?.done == 1)
        case .nothing:
            // A TODO + DONE list: no status button.
            #expect(detail.statuses.count == 2)
            #expect(task.dueDate == nil && task.reminder == nil && task.priority == .none && task.repeatRule == nil)
            #expect(detail.contexts.isEmpty && detail.fields.isEmpty && detail.checklist.items.isEmpty)
        case .subtask:
            #expect(task.isSubtask && detail.parent != nil && detail.statuses.isEmpty)
        case .manyStatuses:
            #expect(detail.statuses.count == 12)
        case .done:
            #expect(task.isCompleted)
        }

        for dark in [false, true] {
            let window = NSWindow(
                contentRect: CGRect(x: 0, y: 0, width: InspectorView.width, height: 760),
                styleMask: [.titled, .closable], backing: .buffered, defer: false
            )
            window.appearance = NSAppearance(named: dark ? .darkAqua : .aqua)
            window.isReleasedWhenClosed = false
            window.contentViewController = NSHostingController(rootView: InspectorView(models: models))
            window.setContentSize(CGSize(width: InspectorView.width, height: 760))
            window.orderFront(nil)
            try await Task.sleep(for: .seconds(1))

            let view = try #require(window.contentView)
            let rep = try #require(view.bitmapImageRepForCachingDisplay(in: view.bounds))
            view.cacheDisplay(in: view.bounds, to: rep)
            window.close()
            #expect(rep.pixelsWide >= Int(InspectorView.width))

            if ProcessInfo.processInfo.environment["BACKLOG_PREVIEWS"] != nil {
                let folder = URL.temporaryDirectory.appending(path: "BackLogPreviews", directoryHint: .isDirectory)
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                let png = try #require(rep.representation(using: .png, properties: [:]))
                try png.write(to: folder.appending(path: "Inspector-\(kind.rawValue)-\(dark ? "dark" : "light").png"))
            }
        }
    }

    // MARK: - Tiles

    private let locale = Locale(identifier: "en_GB")
    private var calendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Europe/London")!
        return calendar
    }

    private func item(
        due: Kotlinx_datetimeLocalDate? = nil, at time: Kotlinx_datetimeLocalTime? = nil, priority: Priority = .none,
        reminder: Reminder? = nil, rrule: String? = nil, from: RepeatFrom = .due, completed: Bool = false
    ) -> TaskItem {
        TaskItem(
            id: "t", listId: "l", parentId: nil, title: "T", notesMd: nil, priority: priority, dueDate: due, dueTime: time,
            reminder: reminder, rrule: rrule, repeatFrom: from, seriesId: nil,
            completedAt: completed ? KotlinLong(value: 0) : nil, sortKey: "a"
        )
    }

    private func content(_ kind: FieldKind, _ task: TaskItem, today: Kotlinx_datetimeLocalDate) -> PropertyTiles.Content {
        PropertyTiles.content(of: kind, task: task, today: today, calendar: calendar, locale: locale)
    }

    /// Unset, each tile says so over its name, untinted.
    @Test func unsetTilesSaySo() {
        let today = Kotlinx_datetimeLocalDate(year: 2026, month: 12, day: 14)
        let plain = item()
        let shown = FieldKind.allCases.filter { ![.list, .contexts].contains($0) }.map { content($0, plain, today: today) }
        #expect(shown.map(\.value) == ["None", "None", "Never", "None"])
        #expect(shown.map(\.label) == ["Due", "Reminder", "Repeat", "Priority"])
        #expect(shown.allSatisfy { $0.tint == nil })
    }

    /// Set, they show the value and are tinted as the handoff has them.
    @Test func setTilesShowTheirValues() {
        let today = Kotlinx_datetimeLocalDate(year: 2026, month: 12, day: 14)
        let tomorrow = Kotlinx_datetimeLocalDate(year: 2026, month: 12, day: 15)
        let yesterday = Kotlinx_datetimeLocalDate(year: 2026, month: 12, day: 13)

        let due = content(.due, item(due: tomorrow, at: Kotlinx_datetimeLocalTime(hour: 15, minute: 0, second: 0, nanosecond: 0)), today: today)
        #expect(due == PropertyTiles.Content(icon: "calendar", value: "Tomorrow", label: "Due · 15:00", tint: .blue))
        #expect(content(.due, item(due: tomorrow), today: today).label == "Due · All day")
        // Overdue is red, unless the task is done.
        #expect(content(.due, item(due: yesterday), today: today).tint == .red)
        #expect(content(.due, item(due: yesterday, completed: true), today: today).tint == .blue)

        let priority = content(.priority, item(priority: .medium), today: today)
        #expect(priority.value == "Medium" && priority.label == "Priority" && priority.tint == .orange)

        let weekly = content(.repeats, item(due: today, rrule: "FREQ=WEEKLY;BYDAY=TH"), today: today)
        #expect(weekly.value == "Weekly on Thu" && weekly.label == "Repeat" && weekly.tint == .teal)
        #expect(content(.repeats, item(due: today, rrule: "FREQ=DAILY", from: .completion), today: today).label == "Repeat · after done")

        // 14:30 on Tuesday 15 December 2026, in London.
        let at = calendar.date(from: DateComponents(year: 2026, month: 12, day: 15, hour: 14, minute: 30))!
        let fixed = ReminderAbsolute(atMillis: PickerDates.millis(at), timeZone: "Europe/London")
        let reminder = content(.reminder, item(reminder: fixed), today: today)
        #expect(reminder.value == "14:30" && reminder.label == "Tue 15 Dec" && reminder.tint == .purple)
    }

    // MARK: - Status menu

    /// Grouped by category, in the list's order, for 12 statuses and for 2.
    @Test func statusMenuGroupsByCategory() {
        let many = StatusMenu.groups(PreviewData.manyStatuses)
        #expect(many.map(\.category) == [.open, .active, .stalled, .done, .cancelled])
        #expect(many.map(\.statuses.count) == [3, 3, 4, 1, 1])
        #expect(StatusMenu.groups(PreviewData.twoStatuses).map(\.category) == [.open, .done])
    }

    // MARK: - Fields

    /// `key:value` splits at the first colon; an existing field with its
    /// value cleared is removed.
    @Test func fieldEntryReadsKeyColonValue() {
        let ticket = TaskField(key: "ticket", value: "BL-42")
        #expect(FieldEntry.outcome(of: "", editing: nil) == .empty)
        #expect(FieldEntry.outcome(of: " size : L ", editing: nil) == .set(key: "size", value: "L"))
        #expect(FieldEntry.outcome(of: "time:10:30", editing: nil) == .set(key: "time", value: "10:30"))
        #expect(FieldEntry.outcome(of: "room 4.12", editing: nil) == .invalid("Type a key, a colon and a value."))
        #expect(FieldEntry.outcome(of: ":x", editing: nil) == .invalid("Type a key before the colon."))
        #expect(FieldEntry.outcome(of: "size:", editing: nil) == .invalid("Type a value after the colon."))
        #expect(FieldEntry.outcome(of: "ticket:", editing: ticket) == .remove(key: "ticket"))
        #expect(FieldEntry.outcome(of: "", editing: ticket) == .remove(key: "ticket"))
        #expect(FieldEntry.outcome(of: "Ticket:BL-43", editing: ticket) == .set(key: "Ticket", value: "BL-43"))
    }

    // MARK: - Mark Done and Delete

    /// ⌘↩ is the menu's Complete. Mark Done on the selected row's task runs
    /// it, so the selection moves on, as Space's does; on a task that isn't
    /// the selected row it only completes, and again reopens.
    @Test func markDoneCompletesAndReopens() async throws {
        #expect(Command.complete.shortcut == "⌘↩")
        let models = try await PreviewModels.make()
        await PreviewModels.show(.nothing, in: models)
        let task = try #require(models.inspector.detail?.task)
        #expect(models.currentTask?.id == task.id)

        let others = models.visibleRows.compactMap(\.item).filter { $0.id != task.id && !$0.isCompleted }
        models.perform(.complete, on: task)
        // The selection moves on at once, as Space's does, and the row waits, drawn done (D42).
        #expect(models.navigation.selectedTaskId != task.id || others.isEmpty)
        try await eventually { models.inspector.detail?.task.isCompleted == true }
        #expect(models.tasks.closing.closing(task.id) != nil)

        // Shown, but no longer a row (Completed is closed): it only reopens.
        try await eventually { models.tasks.closing.closing(task.id) == nil }
        let done = try #require(models.inspector.detail?.task)
        #expect(models.currentTask?.id != task.id)
        models.perform(.complete, on: done)
        try await eventually { models.inspector.detail?.task.isCompleted == false }
        #expect(models.navigation.selectionAfterRemoval == nil)

        models.perform(.delete, on: done)
        try await eventually { models.inspector.detail == nil }
    }

    // MARK: - Notes

    /// Switching to Preview saves what's typed at once, and the choice
    /// stays for the next task.
    @Test func previewSavesTypedNotes() async throws {
        let models = try await PreviewModels.make()
        await PreviewModels.show(.nothing, in: models)
        let inspector = models.inspector
        let id = try #require(inspector.detail?.task.id)
        inspector.notesSaveDelay = .seconds(60)
        inspector.editNotes("**Chapter 3**")
        #expect(inspector.hasUnsavedNotes)

        inspector.notesPreviewing = true
        #expect(!inspector.hasUnsavedNotes)
        try await eventually { inspector.detail?.task.notesMd == "**Chapter 3**" }

        await PreviewModels.show(.everything, in: models)
        #expect(inspector.detail?.task.id != id)
        #expect(inspector.notesPreviewing)
    }
}
