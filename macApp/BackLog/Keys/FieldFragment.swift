import BackLogCore
import Foundation

/// The field a D, R, E, P, M or C popover sets (spec, Main window keys).
/// C's contexts popover is a `ContextEditor`, not a line of quick-add words.
enum FieldKind: String, CaseIterable, Identifiable {
    case due, reminder, repeats, priority, list, contexts

    var id: String { rawValue }

    var title: String {
        switch self {
        case .due: "Due Date"
        case .reminder: "Reminder"
        case .repeats: "Repeat"
        case .priority: "Priority"
        case .list: "Move to List"
        case .contexts: "Contexts"
        }
    }

    /// The key that opens its popover.
    var key: Character {
        switch self {
        case .due: "d"
        case .reminder: "r"
        case .repeats: "e"
        case .priority: "p"
        case .list: "m"
        case .contexts: "c"
        }
    }

    var prompt: String {
        switch self {
        case .due: "fri 5pm, tomorrow, 5 dec, none"
        case .reminder: "30m, 1h, 9am, none"
        case .repeats: "every mon, daily, every 3 days after done, never"
        case .priority: "high, med, low, none"
        case .list: "A list’s name"
        case .contexts: "Add a context"
        }
    }
}

/// What a popover's text means: quick-add words (spec, Quick-add syntax),
/// read by the shared parser, of the one kind the popover sets. `none`,
/// `never` or `clear` clears the field.
enum FieldFragment: Equatable {
    case due(date: Kotlinx_datetimeLocalDate?, time: Kotlinx_datetimeLocalTime?)
    case reminder(TasksModel.ReminderChoice?)
    case repeats(rule: RepeatRule?, from: RepeatFrom)
    case priority(Priority)
    case list(TaskList)

    enum Outcome: Equatable {
        /// Nothing typed yet.
        case empty
        /// Why it can't be used, to show under the field.
        case invalid(String)
        /// Return applies it; the text says what it does.
        case value(FieldFragment, summary: String)
    }

    private static let clearWords: Set<String> = ["none", "never", "clear", "no", "off"]

    /// - Parameters:
    ///   - lists: every list, in sidebar order, for `@name`.
    ///   - now: for the reminder summary, which says when it rings.
    static func parse(
        _ text: String, for kind: FieldKind, task: TaskItem, lists: [TaskList], context: QuickAddContext,
        now: Date = .now
    ) -> Outcome {
        let text = text.trimmed
        guard !text.isEmpty else { return .empty }
        if clearWords.contains(text.lowercased()) {
            return clearing(kind, task: task)
        }
        switch kind {
        case .due: return due(text, task: task, context: context)
        case .reminder: return reminder(text, task: task, context: context, now: now)
        case .repeats: return repeats(text, task: task, context: context)
        case .priority: return priority(text, context: context)
        case .list: return list(text, lists: lists, context: context)
        case .contexts: return .invalid("Contexts are added one by one.")
        }
    }

    private static func clearing(_ kind: FieldKind, task: TaskItem) -> Outcome {
        switch kind {
        case .due: .value(.due(date: nil, time: nil), summary: "No due date")
        case .reminder: .value(.reminder(nil), summary: "No reminder")
        case .repeats: .value(.repeats(rule: nil, from: .due), summary: "Doesn’t repeat")
        case .priority: .value(.priority(.none), summary: "No priority")
        case .list: .invalid("Every task is in a list.")
        case .contexts: .invalid("Contexts are removed one by one.")
        }
    }

    // MARK: - Each kind

    /// `fri 5pm`, `tomorrow`, `5 dec`. A time alone keeps a dated task's
    /// date; on an undated one it means today, or tomorrow once it's passed.
    private static func due(_ text: String, task: TaskItem, context: QuickAddContext) -> Outcome {
        let result = QuickAddParser.shared.parse(text: text, ctx: context)
        if let problem = leftovers(result, allowed: [.date, .time]) { return .invalid(problem) }
        guard var date = result.dueDate else { return .invalid("Type a date or a time, such as “fri 5pm”.") }
        let typedDate = result.tokens.contains { $0.kind == .date }
        if !typedDate, let current = task.dueDate { date = current }
        return .value(.due(date: date, time: result.dueTime), summary: describeDue(date, result.dueTime))
    }

    /// `30m`, `1h` (before the due time) or `9am` (on the due date); the `^`
    /// is optional. A date picks another day for a fixed time.
    private static func reminder(_ text: String, task: TaskItem, context: QuickAddContext, now: Date) -> Outcome {
        let typed = text.hasPrefix("^") ? text : "^" + text
        let result = parseOnDueDate(typed, task: task, context: context)
        if result.tokens.contains(where: { $0.kind == .warning }) {
            return .invalid("A reminder before the due time needs a due date. Set one with D, or type a time.")
        }
        if let problem = leftovers(result, allowed: [.reminder, .date]) { return .invalid(problem) }
        guard let reminder = result.reminder else { return .invalid("Type a time or an offset, such as “9am” or “30m”.") }
        switch onEnum(of: reminder) {
        case .beforeDue(let offset):
            let minutes = Int(offset.minutes)
            let summary = ReminderSection.offsetLabel(minutes) + (task.dueTime == nil ? " 09:00 on the due date" : "")
            return .value(.reminder(.beforeDue(minutes: minutes)), summary: summary)
        case .at(let at):
            let instant = PickerDates.instant(on: at.date, at: at.time)
            let when = instant.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated).hour().minute())
            let summary = instant > now ? "Rings \(when)" : "\(when), which has passed"
            return .value(.reminder(.at(millis: PickerDates.millis(instant))), summary: summary)
        }
    }

    /// `every mon`, `daily`, `every 3 days after done`. Read as if typed with
    /// the task's due date, as quick-add would, so `weekly` takes its weekday.
    private static func repeats(_ text: String, task: TaskItem, context: QuickAddContext) -> Outcome {
        let result = parseOnDueDate(text, task: task, context: context)
        if let problem = leftovers(result, allowed: [.`repeat`, .date]) { return .invalid(problem) }
        if typesDate(text, context) { return .invalid("Only a repeat here, not a date. Set the date with D.") }
        guard let rule = result.repeat else { return .invalid("Type a repeat, such as “every mon” or “daily”.") }
        var summary = rule.describe()
        if result.repeatFrom == .completion { summary += ", counting from completion" }
        if task.dueDate == nil, let first = result.dueDate {
            summary += "; first due \(describeDue(first, nil))"
        }
        return .value(.repeats(rule: rule, from: result.repeatFrom), summary: summary)
    }

    /// `high`, `!!`, `!med`; the `!` is optional.
    private static func priority(_ text: String, context: QuickAddContext) -> Outcome {
        let typed = text.hasPrefix("!") ? text : "!" + text
        let result = QuickAddParser.shared.parse(text: typed, ctx: context)
        if let problem = leftovers(result, allowed: [.priority]) { return .invalid(problem) }
        guard result.tokens.contains(where: { $0.kind == .priority }) else {
            return .invalid("Type high, med or low, or !, !! or !!!.")
        }
        let names: [Priority: String] = [.low: "Low priority", .medium: "Medium priority", .high: "High priority"]
        return .value(.priority(result.priority), summary: names[result.priority] ?? "No priority")
    }

    /// The start of a list's name, with or without `+` (D30). A leading `@`,
    /// typed out of habit, reads as `+`: this popover only picks lists.
    private static func list(_ text: String, lists: [TaskList], context: QuickAddContext) -> Outcome {
        let typed: String
        if text.hasPrefix("+") {
            typed = text
        } else if text.hasPrefix("@") {
            typed = "+" + text.dropFirst()
        } else {
            // Quoted, so a name with spaces is one token.
            typed = "+\"" + text.replacingOccurrences(of: "\"", with: "") + "\""
        }
        let result = QuickAddParser.shared.parse(text: typed, ctx: context)
        if let problem = leftovers(result, allowed: [.list]) { return .invalid(problem) }
        guard let match = result.list else { return .invalid("Type the start of a list’s name.") }
        switch onEnum(of: match) {
        case .found(let found):
            guard let list = lists.first(where: { $0.name == found.name })
                ?? lists.first(where: { $0.name.lowercased() == found.name.lowercased() })
            else { return .invalid("No list called “\(found.name)”.") }
            return .value(.list(list), summary: "Move to \(list.name)")
        case .unknown(let unknown):
            return .invalid("No list starts with “\(unknown.name)”.")
        }
    }

    // MARK: - Helpers

    /// Parses the text as if the task's due date were typed before it, so an
    /// offset has something to count back from and `weekly` takes its
    /// weekday. A date typed in the text is used instead.
    private static func parseOnDueDate(_ text: String, task: TaskItem, context: QuickAddContext) -> ParseResult {
        let plain = QuickAddParser.shared.parse(text: text, ctx: context)
        guard let due = task.dueDate, !plain.tokens.contains(where: { $0.kind == .date }) else { return plain }
        return QuickAddParser.shared.parse(text: "\(due.description) \(text)", ctx: context)
    }

    private static func typesDate(_ text: String, _ context: QuickAddContext) -> Bool {
        QuickAddParser.shared.parse(text: text, ctx: context).tokens.contains { $0.kind == .date }
    }

    /// Why the text holds more than this popover sets, if it does.
    private static func leftovers(_ result: ParseResult, allowed: Set<TokenKind>) -> String? {
        if let other = result.tokens.first(where: { !allowed.contains($0.kind) && $0.kind != .warning }) {
            return "Only \(names(allowed)) here, not \(name(of: other.kind))."
        }
        let title = result.title.trimmed
        if !title.isEmpty { return "“\(title)” isn’t something I understand here." }
        return nil
    }

    private static func names(_ kinds: Set<TokenKind>) -> String {
        if kinds.contains(.`repeat`) { return "a repeat" }
        if kinds.contains(.reminder) { return "a reminder" }
        if kinds.contains(.priority) { return "a priority" }
        if kinds.contains(.list) { return "a list" }
        return "a date and time"
    }

    private static func name(of kind: TokenKind) -> String {
        switch kind {
        case .list: "a list"
        case .priority: "a priority"
        case .date: "a date"
        case .time: "a time"
        case .notes: "notes"
        case .subtask: "sub-tasks"
        case .`repeat`: "a repeat"
        case .reminder: "a reminder"
        case .context: "a context"
        case .field: "a field"
        default: "that"
        }
    }

    static func describeDue(_ date: Kotlinx_datetimeLocalDate, _ time: Kotlinx_datetimeLocalTime?) -> String {
        var day = Date.FormatStyle(timeZone: .gmt).weekday(.abbreviated).day().month(.abbreviated)
        if date.year != Int32(Calendar.current.component(.year, from: .now)) { day = day.year() }
        var text = "Due " + date.utc.formatted(day)
        if let time {
            let seconds = TimeInterval(time.hour * 3600 + time.minute * 60)
            text += ", " + Date(timeIntervalSince1970: seconds).formatted(Date.FormatStyle(timeZone: .gmt).hour().minute())
        }
        return text
    }
}
