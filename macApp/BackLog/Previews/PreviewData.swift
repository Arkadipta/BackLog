#if DEBUG
import BackLogCore
import SwiftUI

/// Fake values for previews (5.10 onwards): a list in each colour, statuses
/// for a list that uses only TODO and DONE and for one with 10+, contexts,
/// and task rows. Plain values, for components; `PreviewModels` puts the
/// same data in a database, for whole screens.
@MainActor
enum PreviewData {
    // MARK: Dates

    static let today: Kotlinx_datetimeLocalDate = {
        let parts = Calendar.current.dateComponents([.year, .month, .day], from: .now)
        return Kotlinx_datetimeLocalDate(year: Int32(parts.year!), month: Int32(parts.month!), day: Int32(parts.day!))
    }()

    /// Today plus `offset` days.
    static func day(_ offset: Int) -> Kotlinx_datetimeLocalDate {
        Kotlinx_datetimeLocalDate.companion.fromEpochDays(epochDays: today.toEpochDays() + Int64(offset))
    }

    static func time(_ hour: Int32, _ minute: Int32) -> Kotlinx_datetimeLocalTime {
        Kotlinx_datetimeLocalTime(hour: hour, minute: minute, second: 0, nanosecond: 0)
    }

    // MARK: Lists

    /// One list in each of the eight colours, the Inbox first.
    static let lists: [TaskList] = [
        list("Inbox", .sky, "tray", inbox: true),
        list("Personal", .mint, "person"),
        list("Work", .rose, "briefcase"),
        list("Wishlist", .amber, "gift"),
        list("Errands", .coral, "cart"),
        list("Reading", .violet, "book"),
        list("Archive", .slate, "folder"),
        list("Garden", .teal, "leaf"),
    ]

    static var inbox: TaskList { lists[0] }

    static func list(named name: String) -> TaskList { lists.first { $0.name == name }! }

    private static func list(_ name: String, _ color: ListColor, _ icon: String, inbox: Bool = false) -> TaskList {
        TaskList(id: "list-" + name.lowercased(), name: name, color: color, icon: icon, sortKey: name, isInbox: inbox, clearCompleted: nil)
    }

    // MARK: Statuses

    /// The nine seeds (D33) and three more, so a list can use 10+, in
    /// category order as Settings keeps them.
    static let manyStatuses: [TaskStatus] = [
        status("TODO", .open, id: TaskStatus.companion.TODO_ID),
        status("PLANNING", .open),
        status("SOMEDAY", .open),
        status("ONGOING", .active),
        status("ALMOST", .active),
        status("REVIEW", .active),
        status("WAITING", .stalled),
        status("DELEGATED", .stalled),
        status("BLOCKED", .stalled),
        status("PARKED", .stalled),
        status("DONE", .done, id: TaskStatus.companion.DONE_ID),
        status("CANCELLED", .cancelled),
    ]

    /// A list that uses only TODO and DONE, which shows no status UI (D33).
    static let twoStatuses = manyStatuses.filter(\.isBuiltIn)

    /// A new list's: TODO, ONGOING, DONE and CANCELLED.
    static let defaultStatuses = manyStatuses.filter { ["TODO", "ONGOING", "DONE", "CANCELLED"].contains($0.name) }

    static func status(_ name: String) -> TaskStatus { manyStatuses.first { $0.name == name }! }

    private static func status(_ name: String, _ category: StatusCategory, id: String? = nil) -> TaskStatus {
        TaskStatus(id: id ?? "status-" + name.lowercased(), name: name, category: category, sortKey: name)
    }

    // MARK: Contexts

    static let contexts: [ContextItem] = [
        "home", "office", "phone", "computer", "errands", "waiting-for",
        "deep-work", "calls", "weekend", "someday-maybe", "focus", "travel",
    ].map { ContextItem(id: "context-" + $0, name: $0) }

    static func context(_ name: String) -> ContextItem { contexts.first { $0.name == name }! }

    // MARK: Tasks

    /// Rows for the Inbox, as in the handoff's mockup, with a done one.
    /// Rows with notes, fields, both and neither (D47); "Sync from android"
    /// has notes of white space alone, which show no mark.
    static let inboxRows: [TaskSummary] = [
        task("Help", progress: (0, 1)),
        task(
            "Hello Test Task.", status: "ONGOING", due: day(1), at: time(15, 0), progress: nil,
            contexts: [], fields: [TaskField(key: "ticket", value: "BL-42")]
        ),
        task("Do laundry", due: today, progress: (0, 1), contexts: ["home"], notes: "Cold wash for the darks."),
        task("Sync from android", notes: "  \n "),
        task("Pay rent", due: day(-2), priority: .high, contexts: ["home", "phone", "computer"]),
        task(
            "Ship the redesign", status: "WAITING", due: day(4), priority: .medium, contexts: ["office"],
            fields: [TaskField(key: "figma", value: "v3"), TaskField(key: "owner", value: "Sam")], notes: "Waiting on review."
        ),
        task("Old idea", status: "CANCELLED", completed: true),
        task("Book flights", due: day(-1), completed: true),
    ]

    /// The inspector's "every property" task (5.12), in Work: a status, a
    /// due time with a reminder, High, a repeat, two contexts, two fields,
    /// sub-tasks and notes. `PreviewModels` seeds it.
    static let everythingTitle = "Prepare the quarterly review"
    static let everythingNotes = """
        Agenda for **Thursday**:

        - Numbers from [the dashboard](https://example.com)
        - Open questions
        """
    /// A Personal task with nothing set (5.12).
    static let plainTitle = "Read a book"

    static func task(
        _ title: String, list: TaskList = inbox, status: String? = nil, due: Kotlinx_datetimeLocalDate? = nil,
        at time: Kotlinx_datetimeLocalTime? = nil, priority: Priority = .none, progress: (Int32, Int32)? = nil,
        contexts: [String] = [], fields: [TaskField] = [], notes: String? = nil, completed: Bool = false
    ) -> TaskSummary {
        let item = TaskItem(
            id: "task-" + title.lowercased().filter(\.isLetter), listId: list.id, parentId: nil, title: title, notesMd: notes,
            priority: priority, dueDate: due, dueTime: time, reminder: nil, rrule: nil, repeatFrom: .due,
            seriesId: nil, completedAt: completed ? KotlinLong(value: 0) : nil, sortKey: title
        )
        let status = status.map(Self.status) ?? Self.status(completed ? "DONE" : "TODO")
        return TaskSummary(
            task: item, progress: progress.map { SubtaskProgress(done: $0.0, total: $0.1) },
            contexts: contexts.map(context), fields: fields, status: status
        )
    }
}

/// Its content twice, side by side: in the light appearance and the dark,
/// each on the window's background.
struct PreviewAppearances<Content: View>: View {
    @ViewBuilder let content: () -> Content

    var body: some View {
        HStack(spacing: 0) {
            ForEach([ColorScheme.light, .dark], id: \.self) { scheme in
                content()
                    .padding(16)
                    .background(Color(nsColor: .windowBackgroundColor))
                    .environment(\.colorScheme, scheme)
            }
        }
        .fixedSize()
    }
}
#endif
