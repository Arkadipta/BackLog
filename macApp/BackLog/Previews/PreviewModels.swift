#if DEBUG
import BackLogCore
import SwiftUI

/// `PreviewData` in a real database, behind real models, for previews of
/// whole screens (5.11 onwards): the lists in every colour, the Inbox with
/// the mockup's tasks and the default statuses, Work with 10+ statuses,
/// Personal with only TODO and DONE, and twelve contexts. Each call makes a
/// new database in a temporary directory.
@MainActor
enum PreviewModels {
    static func make() async throws -> ReadyModels {
        let directory = URL.temporaryDirectory.appending(path: "BackLogPreview-\(UUID().uuidString)", directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let data = try await openLocalData(directory: directory.path(percentEncoded: false))
        let ids = try await seed(data)
        let defaults = UserDefaults(suiteName: "BackLogPreview")!
        defaults.removePersistentDomain(forName: "BackLogPreview")
        let settings = AppSettings(defaults: defaults)
        settings.showsEvents = true
        let models = ReadyModels(data: data, settings: settings, eventSource: PreviewData.eventSource())
        models.navigation.go(to: .list(ids.inbox))
        models.taskList.show(ids.inbox)
        return models
    }

    struct Seeded {
        /// Real ids, by `PreviewData`'s list name.
        var lists: [String: String] = [:]
        var inbox: String { lists["Inbox"]! }
    }

    /// `seed`, into a database that has only the Inbox: a scratch profile's
    /// first run with `BACKLOG_SEED=preview`.
    static func seedIfEmpty(_ data: LocalData) async throws {
        for await summaries in data.lists.lists() {
            guard summaries.count == 1, summaries[0].openCount == 0 else { return }
            break
        }
        _ = try await seed(data)
    }

    static func seed(_ data: LocalData) async throws -> Seeded {
        var seeded = Seeded()
        var inboxId: String?
        for await summaries in data.lists.lists() {
            inboxId = summaries.first { $0.list.isInbox }?.list.id
            break
        }
        seeded.lists["Inbox"] = inboxId
        for list in PreviewData.lists where !list.isInbox {
            seeded.lists[list.name] = try await data.lists.create(name: list.name, color: list.color, icon: list.icon).id
        }

        // Statuses: the seeds are there; add the three extra ones.
        var statusIds: [String: String] = [:]
        for await statuses in data.statuses.statuses() {
            for status in statuses { statusIds[status.name] = status.id }
            break
        }
        for status in PreviewData.manyStatuses where statusIds[status.name] == nil {
            statusIds[status.name] = try await data.statuses.create(name: status.name, category: status.category).id
        }
        let work = seeded.lists["Work"]!, personal = seeded.lists["Personal"]!
        for status in PreviewData.manyStatuses where !status.isBuiltIn {
            _ = try await data.statuses.addToList(listId: work, statusId: statusIds[status.name]!)
        }
        // The Inbox keeps a new list's set, plus what its mockup rows use.
        for name in Set(PreviewData.inboxRows.map(\.status).filter { !$0.isBuiltIn }.map(\.name)) {
            _ = try await data.statuses.addToList(listId: seeded.inbox, statusId: statusIds[name]!)
        }
        for id in TaskStatus.companion.NEW_LIST_IDS {
            _ = try await data.statuses.removeFromList(listId: personal, statusId: id)
        }

        var contextIds: [String: String] = [:]
        for context in PreviewData.contexts {
            contextIds[context.name] = try await data.contexts.create(name: context.name).id
        }

        // Tasks.
        func add(_ summary: TaskSummary, to listId: String, subtasks: [String] = []) async throws {
            let item = summary.task
            let draft = TaskDraft(
                title: item.title, priority: item.priority, dueDate: item.dueDate, dueTime: item.dueTime,
                reminder: item.dueTime == nil ? nil : ReminderSpecBeforeDue(minutes: 0), rrule: item.rrule,
                repeatFrom: item.repeatFrom, notesMd: item.notesMd
            )
            let id = try await data.tasks.create(listId: listId, draft: draft).id
            for title in subtasks { _ = try await data.tasks.createSubtask(parentId: id, title: title) }
            for context in summary.contexts { _ = try await data.contexts.attach(taskId: id, contextId: contextIds[context.name]!) }
            for field in summary.fields { _ = try await data.tasks.setField(taskId: id, key: field.key, value: field.value) }
            if !summary.status.isBuiltIn {
                _ = try await data.tasks.setStatus(taskId: id, statusId: statusIds[summary.status.name]!)
            } else if item.isCompleted {
                _ = try await data.tasks.complete(taskId: id, includeSubtasks: false)
            }
        }
        for summary in PreviewData.inboxRows {
            let subtasks = (0..<Int(summary.progress?.total ?? 0)).map { "Step \($0 + 1)" }
            try await add(summary, to: seeded.inbox, subtasks: subtasks)
        }
        let workTasks: [(String, String?, Kotlinx_datetimeLocalDate?, Priority)] = [
            ("Review the pull request", "REVIEW", PreviewData.today, .high),
            ("Draft the plan", "PLANNING", PreviewData.day(2), .none),
            ("Wait for the designer", "WAITING", nil, .none),
            ("Hand over the release", "DELEGATED", PreviewData.day(-1), .medium),
            ("Fix the build", "BLOCKED", PreviewData.today, .high),
            ("Write tests", "ALMOST", PreviewData.day(3), .low),
            ("Tidy the backlog", nil, nil, .none),
        ]
        for (title, status, due, priority) in workTasks {
            try await add(PreviewData.task(title, status: status, due: due, priority: priority, contexts: ["office"]), to: work)
        }
        for (title, due) in [("Call mum", PreviewData.today), ("Renew passport", PreviewData.day(-3)), ("Plan the weekend", PreviewData.day(5))] {
            try await add(PreviewData.task(title, due: due, contexts: ["phone"]), to: personal)
        }
        // The inspector's previews (5.12).
        let everything = try await data.tasks.create(listId: work, draft: TaskDraft(
            title: PreviewData.everythingTitle, priority: .high, dueDate: PreviewData.day(1), dueTime: PreviewData.time(15, 0),
            reminder: ReminderSpecBeforeDue(minutes: 30), rrule: "FREQ=WEEKLY;BYDAY=TH", repeatFrom: .due,
            notesMd: PreviewData.everythingNotes
        )).id
        _ = try await data.tasks.setStatus(taskId: everything, statusId: statusIds["ONGOING"]!)
        for context in ["office", "computer"] { _ = try await data.contexts.attach(taskId: everything, contextId: contextIds[context]!) }
        _ = try await data.tasks.setField(taskId: everything, key: "ticket", value: "BL-42")
        _ = try await data.tasks.setField(taskId: everything, key: "room", value: "4.12")
        for (index, title) in ["Collect the numbers", "Draft the slides", "Book the room"].enumerated() {
            let step = try await data.tasks.createSubtask(parentId: everything, title: title).id
            if index == 0 { _ = try await data.tasks.complete(taskId: step, includeSubtasks: false) }
        }
        try await add(PreviewData.task(PreviewData.plainTitle), to: personal)
        return seeded
    }
}

/// Shows `content` once `PreviewModels` are ready: `#Preview { WithPreviewModels { MainView(models: $0) } }`.
struct WithPreviewModels<Content: View>: View {
    @ViewBuilder let content: (ReadyModels) -> Content
    @State private var models: ReadyModels?
    @State private var failure: String?

    var body: some View {
        Group {
            if let models {
                content(models)
            } else if let failure {
                Text(failure).foregroundStyle(.red).padding()
            } else {
                ProgressView()
            }
        }
        .task {
            do { models = try await PreviewModels.make() } catch { failure = "\(error)" }
        }
    }
}
#endif
