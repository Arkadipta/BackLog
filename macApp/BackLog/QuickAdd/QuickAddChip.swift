import BackLogCore
import Foundation

/// One recognised token of the quick-add text, as the chip under the field
/// shows it: the value it resolved to, not the words typed ("Tomorrow" for
/// `tmr`, "Finance" for `+fin`).
struct QuickAddChip: Identifiable, Equatable {
    enum Tint: Equatable {
        case list(ListColor)
        case date, priority, repeats, reminder, notes, subtask, warning, context, field
    }

    /// Stable while the value stays the same, so a chip pops in only when
    /// it's new, not each time typing before it moves its range.
    let id: String
    let label: String
    let symbol: String
    let tint: Tint
    /// The token's range in the text, which the field colours.
    let range: TextSpan

    /// The chips for a parse, in text order.
    static func chips(for result: ParseResult, lists: [TaskList], today: Kotlinx_datetimeLocalDate) -> [QuickAddChip] {
        var seen: [String: Int] = [:]
        return result.tokens.map { token in
            let (label, symbol, tint) = describe(token, result: result, lists: lists, today: today)
            let key = "\(tint):\(label)"
            let n = seen[key, default: 0]
            seen[key] = n + 1
            return QuickAddChip(id: n == 0 ? key : "\(key)#\(n)", label: label, symbol: symbol, tint: tint, range: token.range)
        }
    }

    private static func describe(
        _ token: QuickAddToken, result: ParseResult, lists: [TaskList], today: Kotlinx_datetimeLocalDate
    ) -> (String, String, Tint) {
        switch onEnum(of: token) {
        case .listName(let token):
            switch onEnum(of: token.match) {
            case .found(let found):
                let list = lists.first { $0.name == found.name }
                return (found.name, list?.symbolName ?? ListIcons.fallback, .list(list?.color ?? .slate))
            case .unknown(let unknown):
                return ("No list “\(unknown.name)”", "questionmark.folder", .warning)
            }
        case .contextName(let token):
            switch onEnum(of: token.match) {
            case .found(let found): return (found.name, "at", .context)
            // Saving creates it (spec, Quick-add syntax); the chip says so first.
            case .new(let new): return ("New context “\(new.name)”", "at.badge.plus", .context)
            }
        case .field(let token):
            return ("\(token.field.key): \(token.field.value)", "tag", .field)
        case .priorityLevel(let token):
            // The marks as the icon and the name as the text, as a row's chip (5.10).
            switch token.priority {
            case .low: return ("Low", "exclamationmark", .priority)
            case .medium: return ("Medium", "exclamationmark.2", .priority)
            default: return ("High", "exclamationmark.3", .priority)
            }
        case .dueDate(let token):
            return (dateLabel(token.date, today: today), "calendar", .date)
        case .dueTime(let token):
            return (DueLabel.text(token.time), "clock", .date)
        case .notes:
            return ("Notes", "note.text", .notes)
        case .subtask(let token):
            return (token.title, "checklist", .subtask)
        case .repeat(let token):
            let from = token.from == .completion ? ", from completion" : ""
            return (token.rule.describe() + from, "repeat", .repeats)
        case .reminder(let token):
            return (reminderLabel(token.reminder, dueDate: result.dueDate, today: today), "bell", .reminder)
        case .warning(let token):
            switch token.warning {
            default: return ("A reminder before the due time needs a due date", "exclamationmark.triangle", .warning)
            }
        }
    }

    /// The date with its weekday (5.14): "Tomorrow · Mon 14 Dec" near
    /// today, "Fri 18 Dec" further off, with the year when it isn't this one.
    static func dateLabel(
        _ date: Kotlinx_datetimeLocalDate, today: Kotlinx_datetimeLocalDate, locale: Locale = .autoupdatingCurrent
    ) -> String {
        var style = Date.FormatStyle(locale: locale, timeZone: .gmt).weekday(.abbreviated).day().month(.abbreviated)
        if date.year != today.year { style = style.year() }
        let day = date.utc.formatted(style)
        let days = Int(date.toEpochDays() - today.toEpochDays())
        guard (-1...1).contains(days) else { return day }
        return ["Yesterday", "Today", "Tomorrow"][days + 1] + " · " + day
    }

    private static func reminderLabel(
        _ reminder: QuickAddReminder, dueDate: Kotlinx_datetimeLocalDate?, today: Kotlinx_datetimeLocalDate
    ) -> String {
        switch onEnum(of: reminder) {
        case .beforeDue(let offset):
            return "Remind " + ReminderSection.offsetLabel(Int(offset.minutes)).lowercased()
        case .at(let at):
            if at.date == dueDate { return "Remind at " + DueLabel.text(at.time) }
            return "Remind " + DueLabel(date: at.date, time: at.time, today: today).text
        }
    }
}
