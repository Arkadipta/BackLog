import BackLogCore
import Foundation

/// Floating dates and times (D6) as `Date`s for SwiftUI's pickers, which show
/// a `Date` in the device's calendar and zone. Reading the components back in
/// the same calendar gives the same wall values, so nothing shifts.
enum PickerDates {
    /// Noon, so the instant always exists: DST changes happen at night.
    static func date(_ date: Kotlinx_datetimeLocalDate, calendar: Calendar = .current) -> Date {
        let day = date.gmtComponents
        let components = DateComponents(year: day.year, month: day.month, day: day.day, hour: 12)
        return calendar.date(from: components) ?? date.utc
    }

    static func localDate(_ date: Date, calendar: Calendar = .current) -> Kotlinx_datetimeLocalDate {
        let day = calendar.dateComponents([.year, .month, .day], from: date)
        return Kotlinx_datetimeLocalDate(year: Int32(day.year ?? 1970), month: Int32(day.month ?? 1), day: Int32(day.day ?? 1))
    }

    /// The time on 1 January 2001, a day with no DST change in any zone.
    static func date(_ time: Kotlinx_datetimeLocalTime, calendar: Calendar = .current) -> Date {
        let components = DateComponents(year: 2001, month: 1, day: 1, hour: Int(time.hour), minute: Int(time.minute))
        return calendar.date(from: components) ?? Date(timeIntervalSinceReferenceDate: 0)
    }

    static func localTime(_ date: Date, calendar: Calendar = .current) -> Kotlinx_datetimeLocalTime {
        let time = calendar.dateComponents([.hour, .minute], from: date)
        return Kotlinx_datetimeLocalTime(hour: Int32(time.hour ?? 0), minute: Int32(time.minute ?? 0), second: 0, nanosecond: 0)
    }

    /// An instant in UTC epoch ms, as `reminder_at` stores it.
    static func date(millis: Int64) -> Date { Date(timeIntervalSince1970: TimeInterval(millis) / 1000) }

    static func millis(_ date: Date) -> Int64 { Int64((date.timeIntervalSince1970 * 1000).rounded()) }

    /// The date and wall time as an instant in the device's zone, for a new
    /// reminder. A time in a DST gap moves forward, as the shared core does (D6).
    static func instant(
        on date: Kotlinx_datetimeLocalDate, at time: Kotlinx_datetimeLocalTime, calendar: Calendar = .current
    ) -> Date {
        let day = date.gmtComponents
        let components = DateComponents(
            year: day.year, month: day.month, day: day.day, hour: Int(time.hour), minute: Int(time.minute)
        )
        return calendar.date(from: components) ?? date.utc
    }
}

extension Kotlinx_datetimeLocalDate {
    /// Year, month and day, read in UTC where `utc` is midnight.
    var gmtComponents: DateComponents {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        return calendar.dateComponents([.year, .month, .day], from: utc)
    }
}
