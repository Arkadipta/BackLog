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
