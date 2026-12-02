import BackLogCore
import Foundation
import SwiftUI
import Testing
@testable import BackLog

@MainActor
struct SearchTests {
    let data: LocalData
    let models: ReadyModels
    let listId: String

    init() async throws {
        data = try await TestDatabase().open()
        models = ReadyModels(data: data, settings: AppSettings(defaults: scratchDefaults("SearchTests")))
        listId = try await data.lists.create(name: "Home", color: .mint, icon: nil).id
    }

    private func newTask(_ title: String, notes: String? = nil) async throws -> String {
        let draft = TaskDraft(title: title, priority: .none, dueDate: nil, dueTime: nil, reminder: nil, rrule: nil,
                              repeatFrom: .due, notesMd: notes)
        return try await data.tasks.create(listId: listId, draft: draft).id
    }

    @Test func resultsFollowTheQueryAndKeepTheSelection() async throws {
        _ = try await newTask("Buy groceries")
        _ = try await newTask("Grout the bathroom")
        _ = try await newTask("Call mum", notes: "Ask about the grocery delivery")
        let search = models.search
        search.begin()
        #expect(search.isActive)

        search.query = "gro"
        try await eventually { search.hits.count == 3 }
        // Title matches first (D9), and the best is selected.
        #expect(Set(search.hits.prefix(2).map(\.task.title)) == ["Buy groceries", "Grout the bathroom"])
        #expect(search.hits.last?.task.title == "Call mum")
        #expect(search.selectedId == search.hits.first?.task.id)
        let notesHit = try #require(search.hits.last?.notesSnippet)
        #expect(!notesHit.highlights.isEmpty)

        search.moveSelection(by: 1)
        search.moveSelection(by: 5)
        #expect(search.selectedId == search.hits.last?.task.id)
        search.moveSelection(by: -1)
        #expect(search.selectedId == search.hits[1].task.id)

        // Narrowing keeps the selection while it's still a result, else takes the best.
        let groceries = try #require(search.hits.first { $0.task.title == "Buy groceries" }).task.id
        search.selectedId = groceries
        search.query = "grocer"
        try await eventually { search.hits.count == 2 }
        #expect(search.selectedId == groceries)
        search.query = "delivery"
        try await eventually { search.hits.count == 1 }
        #expect(search.selectedHit?.task.title == "Call mum")

        search.query = "   "
        try await eventually { search.hits.isEmpty }
        #expect(search.selectedId == nil)
        search.end()
        #expect(!search.isActive)
    }

    @Test func openingAResultShowsItInItsList() async throws {
        let parent = try await newTask("Plan trip")
        let sub = try await data.tasks.createSubtask(parentId: parent, title: "Pack the passport").id
        _ = try await data.tasks.complete(taskId: parent, includeSubtasks: true)
        models.navigation.selection = .today
        let search = models.search
        search.begin()
        search.query = "passport"
        try await eventually { search.selectedHit?.task.id == sub }

        models.open(try #require(search.selectedHit).task)
        #expect(!search.isActive)
        #expect(models.navigation.selection == .list(listId))
        #expect(models.navigation.selectedTaskId == sub)
        #expect(models.navigation.revealTaskId == sub)
        #expect(models.navigation.showsInspector)
        #expect(models.tasks.isExpanded(parent))
        // The parent is done, so the Completed group opens once the list is read.
        let taskList = models.taskList
        try await eventually { taskList.showsCompleted }
        try await eventually { taskList.completedRows.contains { $0.id == sub } }
    }

    @Test func highlightsMarkTheMatchedWords() {
        // UTF-16 offsets: "é" is one unit, the emoji two.
        let text = "Café 🍰 groceries"
        let marked = Highlights.text(text, [TextSpan(start: 0, end: 4), TextSpan(start: 8, end: 17)])
        let bold = marked.runs.filter { $0.inlinePresentationIntent == .stronglyEmphasized }
            .map { String(marked[$0.range].characters) }
        #expect(bold == ["Café", "groceries"])
        // Spans past the end are skipped rather than crashing.
        _ = Highlights.text("abc", [TextSpan(start: 2, end: 9)])
    }

    @Test func onlyWebAndMailLinksOpen() throws {
        for link in ["https://example.com", "http://example.com/a?b", "mailto:me@example.com", "HTTPS://EXAMPLE.COM"] {
            #expect(isSystemAction(NotesLinks.open(try #require(URL(string: link)))), "\(link)")
        }
        for link in ["file:///etc/hosts", "javascript:alert(1)", "x-apple.systempreferences:", "relative/path"] {
            #expect(!isSystemAction(NotesLinks.open(try #require(URL(string: link)))), "\(link)")
        }
    }

    private func isSystemAction(_ result: OpenURLAction.Result) -> Bool {
        String(describing: result) == String(describing: OpenURLAction.Result.systemAction)
    }

    @Test func pickerDatesKeepWallValuesInAnyZone() throws {
        for zone in ["Asia/Kolkata", "America/New_York", "Europe/London", "Pacific/Chatham", "America/Sao_Paulo"] {
            var calendar = Calendar(identifier: .gregorian)
            calendar.timeZone = try #require(TimeZone(identifier: zone))
            for (year, month, day) in [(2027, 3, 14), (2027, 3, 28), (2026, 11, 1), (2026, 12, 31), (2028, 2, 29)] {
                let date = Kotlinx_datetimeLocalDate(year: Int32(year), month: Int32(month), day: Int32(day))
                #expect(PickerDates.localDate(PickerDates.date(date, calendar: calendar), calendar: calendar) == date, "\(zone) \(date)")
            }
            for (hour, minute) in [(0, 0), (2, 30), (9, 5), (23, 59)] {
                let time = Kotlinx_datetimeLocalTime(hour: Int32(hour), minute: Int32(minute), second: 0, nanosecond: 0)
                #expect(PickerDates.localTime(PickerDates.date(time, calendar: calendar), calendar: calendar) == time, "\(zone) \(time)")
            }
        }
        #expect(PickerDates.millis(PickerDates.date(millis: 1_800_000_123_456)) == 1_800_000_123_456)
    }

    @Test func reminderOffsetsReadNaturally() {
        #expect(ReminderSection.offsetLabel(0) == "At due time")
        #expect(ReminderSection.offsetLabel(30).hasSuffix(" before"))
        #expect(ReminderSection.offsetLabel(90).contains("1"))
        #expect(ReminderSection.menuOffsets(including: 45).contains(45))
        #expect(ReminderSection.menuOffsets(including: 30) == ReminderSection.offsets)
    }
}
