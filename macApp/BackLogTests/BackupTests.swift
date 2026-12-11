import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// Settings › Data (2.6): export and import through `BackupModel`.
@MainActor
struct BackupTests {
    /// Every list and task with its fields, as another connection reads them.
    private func snapshot(_ database: TestDatabase) async throws -> [String] {
        let data = try await database.open()
        var lines: [String] = []
        for await lists in data.lists.lists() {
            lines += lists.map {
                "list \($0.list.id) \($0.list.name) \($0.list.color) \($0.list.icon ?? "-") \($0.list.sortKey) \($0.openCount)"
            }
            break
        }
        for await tasks in data.tasks.allTasks() {
            lines += tasks.map {
                "task \($0.id) \($0.listId) \($0.parentId ?? "-") \($0.title) \($0.notesMd ?? "-") \($0.priority) "
                    + "\(String(describing: $0.dueDate)) \(String(describing: $0.dueTime)) "
                    + "\(String(describing: $0.reminder)) \($0.rrule ?? "-") \($0.completedAt?.int64Value ?? 0) \($0.sortKey)"
            }
            break
        }
        return lines.sorted()
    }

    @Test func anExportImportsBackCleanly() async throws {
        let source = try TestDatabase()
        let data = try await source.open()
        let settings = AppSettings(defaults: scratchDefaults())
        let context = settings.quickAddContext(lists: [])
        let work = try await data.lists.create(name: "Work", color: .violet, icon: "briefcase").id
        for text in [
            "Call bank tomorrow 5pm !high ^30m", "Water plants every 3 days after done", "Pay rent\n - find cheque\n - post it",
        ] {
            _ = try await data.tasks.createFromQuickAdd(result: QuickAddParser.shared.parse(text: text, ctx: context), fallbackListId: work, fallbackDueDate: nil)
        }
        let done = try await data.tasks.createFromQuickAdd(
            result: QuickAddParser.shared.parse(text: "Done already", ctx: context), fallbackListId: nil, fallbackDueDate: nil
        ).id
        _ = try await data.tasks.complete(taskId: done, includeSubtasks: false)
        _ = try await data.tasks.setNotes(taskId: done, notesMd: "# Notes\n- [ ] a box")

        let exporter = BackupModel(repository: data.backups)
        let file = try #require(await exporter.exportData())
        // 00:07 on 4 Dec in Kolkata is still 3 Dec in UTC; the name takes the local date.
        let justAfterMidnight = Date(timeIntervalSince1970: 1_796_323_020)
        #expect(BackupModel.fileName(on: justAfterMidnight, in: TimeZone(identifier: "Asia/Kolkata")!) == "BackLog 2026-12-04.json")
        #expect(BackupModel.fileName(on: justAfterMidnight, in: .gmt) == "BackLog 2026-12-03.json")

        // Into an empty database, through a file on disk as the open panel gives it.
        let target = try TestDatabase()
        let importer = BackupModel(repository: try await target.open().backups)
        let url = target.directory.appending(path: BackupModel.fileName())
        try file.write(to: url)
        await importer.importFile(at: url)
        guard case .imported(let applied, 0) = importer.outcome else {
            Issue.record("Not imported: \(String(describing: importer.outcome))")
            return
        }
        #expect(applied > 0)
        #expect(try await snapshot(target) == snapshot(source))

        // A second import changes nothing.
        await importer.importData(file)
        #expect(importer.outcome == .imported(applied: 0, skipped: 0))
        #expect(try await snapshot(target) == snapshot(source))
    }

    @Test func aFileThatIsntAnExportIsRefused() async throws {
        let model = BackupModel(repository: try await TestDatabase().open().backups)
        await model.importData(Data("{\"hello\": 1}".utf8))
        #expect(model.outcome == .failed(BackupModel.message(for: .notABackup)))
        await model.importData(Data([0xFF, 0xFE, 0x00, 0xD8]))
        #expect(model.outcome == .failed(BackupModel.message(for: .notABackup)))
        await model.importFile(at: URL(filePath: "/nonexistent/BackLog.json"))
        guard case .failed(let message) = model.outcome else { Issue.record("Not refused"); return }
        #expect(message.contains("BackLog.json"))
    }
}

/// The menu bar's checkboxes (2.6).
@MainActor
struct MenuBarTests {
    @Test func aSubtaskOfferShowsWhereTheTaskWasTicked() async throws {
        let data = try await TestDatabase().open()
        let models = ReadyModels(data: data, settings: AppSettings(defaults: scratchDefaults()))
        let context = models.settings.quickAddContext(lists: [])
        let parent = try await data.tasks.createFromQuickAdd(
            result: QuickAddParser.shared.parse(text: "Pay rent today\n - find cheque", ctx: context), fallbackListId: nil, fallbackDueDate: nil
        ).id
        try await eventually { models.dateViews.todayCount == 1 }
        let item = try #require(models.dateViews.today.first?.tasks.first?.task)
        #expect(item.id == parent)

        await models.tasks.setCompleted(item, true, on: .menuBar)
        let offer = try #require(models.tasks.subtaskOffer(on: .menuBar))
        #expect(models.tasks.subtaskOffer(on: .main) == nil)
        try await eventually { models.dateViews.todayCount == 0 }

        // Closing the menu bar's window leaves the sub-task open.
        models.tasks.dismissOffer()
        #expect(models.tasks.subtaskOffer == nil)
        _ = offer
        for await checklist in data.tasks.checklist(parentId: parent) {
            #expect(checklist.items.map(\.isCompleted) == [false])
            break
        }
    }
}
