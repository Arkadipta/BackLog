import BackLogCore
import Foundation

/// A due chip's text. Due dates float (D6), so it's worked out on plain dates,
/// in UTC, and never passes through the device's zone.
struct DueLabel: Equatable {
    let text: String
    /// Due before today, whatever the time (D10).
    let isOverdue: Bool
    let isToday: Bool

    init(
        date: Kotlinx_datetimeLocalDate, time: Kotlinx_datetimeLocalTime?, today: Kotlinx_datetimeLocalDate,
        locale: Locale = .autoupdatingCurrent
    ) {
        let days = Int(date.toEpochDays() - today.toEpochDays())
        isOverdue = days < 0
        isToday = days == 0
        var day = Date.FormatStyle(locale: locale, timeZone: .gmt)
        switch days {
        case -1...1:
            text = Self.join(["Yesterday", "Today", "Tomorrow"][days + 1], time, locale)
        case 2...6:
            day = day.weekday(.abbreviated)
            text = Self.join(date.utc.formatted(day), time, locale)
        default:
            day = day.day().month(.abbreviated)
            if date.year != today.year { day = day.year() }
            text = Self.join(date.utc.formatted(day), time, locale)
        }
    }

    private static func join(_ day: String, _ time: Kotlinx_datetimeLocalTime?, _ locale: Locale) -> String {
        guard let time else { return day }
        return "\(day) \(text(time, locale: locale))"
    }

    /// A wall time in the locale's style, such as `17:00` or `5:00 PM`.
    static func text(_ time: Kotlinx_datetimeLocalTime, locale: Locale = .autoupdatingCurrent) -> String {
        let seconds = TimeInterval(time.hour * 3600 + time.minute * 60)
        let style = Date.FormatStyle(locale: locale, timeZone: .gmt).hour().minute()
        return Date(timeIntervalSince1970: seconds).formatted(style)
    }
}

extension Kotlinx_datetimeLocalDate {
    /// Midnight UTC on this date, to format in UTC.
    var utc: Date { Date(timeIntervalSince1970: TimeInterval(toEpochDays()) * 86_400) }
}

/// A row's reminder chip (5.11): the time alone when it rings on the day the
/// task is due (or today, for a task with no date), else the day too, as the
/// due chip says days. Reminders are instants, read in this Mac's zone.
/// Nil for no reminder, or a closed task, whose reminder never rings.
struct ReminderLabel: Equatable {
    let text: String
    /// It rings at the due date and time, which the due chip says already.
    let ringsAtDue: Bool

    init?(
        item: TaskItem, today: Kotlinx_datetimeLocalDate,
        calendar: Calendar = .autoupdatingCurrent, locale: Locale = .autoupdatingCurrent
    ) {
        guard let reminder = item.reminder, !item.isCompleted else { return nil }
        let at = Date(timeIntervalSince1970: TimeInterval(reminder.atMillis) / 1000)
        let parts = calendar.dateComponents([.year, .month, .day, .hour, .minute], from: at)
        let day = Kotlinx_datetimeLocalDate(year: Int32(parts.year ?? 1970), month: Int32(parts.month ?? 1), day: Int32(parts.day ?? 1))
        let time = Kotlinx_datetimeLocalTime(hour: Int32(parts.hour ?? 0), minute: Int32(parts.minute ?? 0), second: 0, nanosecond: 0)
        let dueDay = item.dueDate?.toEpochDays()
        ringsAtDue = dueDay == day.toEpochDays() && item.dueTime.map { $0.hour == time.hour && $0.minute == time.minute } == true
        if day.toEpochDays() == (dueDay ?? today.toEpochDays()) {
            text = DueLabel.text(time, locale: locale)
        } else {
            text = DueLabel(date: day, time: time, today: today, locale: locale).text
        }
    }
}
