import BackLogCore
import Foundation

/// A weekday as Swift sees it, so drafts stay plain values.
enum Weekday: Int, CaseIterable, Identifiable, Comparable {
    case monday = 1, tuesday, wednesday, thursday, friday, saturday, sunday

    private static let kotlinDays: [Kotlinx_datetimeDayOfWeek] = [
        .monday, .tuesday, .wednesday, .thursday, .friday, .saturday, .sunday,
    ]

    init(_ day: Kotlinx_datetimeDayOfWeek) {
        self = Self(rawValue: (Self.kotlinDays.firstIndex(of: day) ?? 0) + 1) ?? .monday
    }

    var kotlin: Kotlinx_datetimeDayOfWeek { Self.kotlinDays[rawValue - 1] }
    var id: Int { rawValue }

    static func < (a: Weekday, b: Weekday) -> Bool { a.rawValue < b.rawValue }

    /// "Mon", in the calendar's language.
    func shortName(_ calendar: Calendar = .current) -> String {
        calendar.shortWeekdaySymbols[rawValue % 7]
    }

    func name(_ calendar: Calendar = .current) -> String {
        calendar.weekdaySymbols[rawValue % 7]
    }

    /// All seven, starting on the calendar's first weekday.
    static func inWeekOrder(_ calendar: Calendar = .current) -> [Weekday] {
        // Calendar counts Sunday as 1; ours is Monday = 1.
        let first = calendar.firstWeekday == 1 ? 7 : calendar.firstWeekday - 1
        return (0..<7).map { Weekday(rawValue: (first - 1 + $0) % 7 + 1)! }
    }
}

/// What the custom repeat builder edits (spec, Recurring tasks), as plain
/// values. `rule()` makes the shared `RepeatRule`, which checks it.
struct RepeatDraft: Equatable {
    enum Unit: CaseIterable {
        case day, week, month, year
    }

    enum MonthlyKind: CaseIterable {
        /// No `BYDAY` or `BYMONTHDAY`: the due date's own day, or a month
        /// after it's done.
        case sameDay
        /// `BYMONTHDAY=n`.
        case day
        /// `BYDAY=2TU`, `BYDAY=-1FR`.
        case weekday
        /// `BYMONTHDAY=-1` (D23).
        case lastDay
    }

    enum EndKind: CaseIterable {
        case never, count, until
    }

    var unit: Unit = .week
    var interval = 1
    /// Weekly: no days repeats on the due date's weekday, or a week after it's done.
    var weekdays: Set<Weekday> = []
    var monthlyKind: MonthlyKind = .day
    var monthDay = 1
    /// 1 to 5, or -1 for the last.
    var ordinal = 1
    var ordinalWeekday: Weekday = .monday
    var endKind: EndKind = .never
    /// Instances in all, this one included (D22).
    var count = 5
    var until: Kotlinx_datetimeLocalDate
    var repeatFrom: RepeatFrom = .due
    /// The rule it came from had parts the builder can't show, such as
    /// several month days. Saving replaces them.
    private(set) var isApproximate = false

    /// A new rule's defaults come from `date`: the due date, or today.
    init(date: Kotlinx_datetimeLocalDate) {
        let day = Int(date.day)
        until = date
        weekdays = [Weekday(date.dayOfWeek)]
        monthDay = day
        let nth = (day - 1) / 7 + 1
        ordinal = nth <= 4 ? nth : -1
        ordinalWeekday = Weekday(date.dayOfWeek)
    }

    /// The draft that shows `rule`, with defaults from `date` for the rest.
    init(rule: RepeatRule, from: RepeatFrom, date: Kotlinx_datetimeLocalDate) {
        self.init(date: date)
        repeatFrom = from
        interval = Int(rule.interval)
        let byDay = rule.byDay
        let byMonthDay = rule.byMonthDay.map { Int($0.int32Value) }
        var exact = true
        switch rule.frequency {
        case .daily:
            unit = .day
            exact = rule.isPlain
        case .weekly:
            unit = .week
            weekdays = Set(byDay.map { Weekday($0.weekday) })
            exact = byDay.allSatisfy { $0.ordinal == nil }
        case .monthly:
            unit = .month
            if rule.isPlain {
                monthlyKind = .sameDay
            } else if byDay.isEmpty, byMonthDay == [-1] {
                monthlyKind = .lastDay
            } else if byDay.isEmpty, byMonthDay.count == 1, byMonthDay[0] > 0 {
                monthlyKind = .day
                monthDay = byMonthDay[0]
            } else if byMonthDay.isEmpty, byDay.count == 1, let n = byDay[0].ordinal {
                monthlyKind = .weekday
                ordinal = Int(n.int32Value)
                ordinalWeekday = Weekday(byDay[0].weekday)
            } else {
                exact = false
            }
        default:
            unit = .year
        }
        if let n = rule.count {
            endKind = .count
            count = Int(n.int32Value)
        } else if let date = rule.until {
            endKind = .until
            until = date
        }
        isApproximate = !exact
    }

    /// - Throws: `RepeatRuleException` when the parts can't go together,
    ///   such as a fifth-from-last weekday.
    func rule() throws -> RepeatRule {
        var byDay: [WeekdayRule] = []
        var byMonthDay: [Int] = []
        let frequency: Frequency
        switch unit {
        case .day:
            frequency = .daily
        case .week:
            frequency = .weekly
            byDay = weekdays.sorted().map { WeekdayRule(weekday: $0.kotlin, ordinal: nil) }
        case .month:
            frequency = .monthly
            switch monthlyKind {
            case .sameDay: break
            case .day: byMonthDay = [monthDay]
            case .weekday: byDay = [WeekdayRule(weekday: ordinalWeekday.kotlin, ordinal: KotlinInt(int: Int32(ordinal)))]
            case .lastDay: byMonthDay = [-1]
            }
        case .year:
            frequency = .yearly
        }
        return try RepeatRule.companion.make(
            frequency: frequency,
            interval: interval,
            byDay: byDay,
            byMonthDay: byMonthDay,
            count: endKind == .count ? count : nil,
            until: endKind == .until ? until : nil
        )
    }
}

extension RepeatRule.Companion {
    /// The shared constructor, which throws `RepeatRuleException` for a rule
    /// outside the subset. Kotlin constructors aren't `@Throws`, so Swift
    /// can't catch that; this checks the same things first.
    func make(
        frequency: Frequency, interval: Int, byDay: [WeekdayRule], byMonthDay: [Int], count: Int?,
        until: Kotlinx_datetimeLocalDate?
    ) throws -> RepeatRule {
        // Build the RRULE text and let the parser, which is `@Throws`, judge it.
        var parts = ["FREQ=" + frequency.token, "INTERVAL=\(interval)"]
        if !byDay.isEmpty {
            parts.append("BYDAY=" + byDay.map { ($0.ordinal.map { "\($0.int32Value)" } ?? "") + $0.weekday.token }.joined(separator: ","))
        }
        if !byMonthDay.isEmpty { parts.append("BYMONTHDAY=" + byMonthDay.map(String.init).joined(separator: ",")) }
        if let count { parts.append("COUNT=\(count)") }
        if let until {
            let day = until.gmtComponents
            parts.append(String(format: "UNTIL=%04d%02d%02d", day.year ?? 0, day.month ?? 0, day.day ?? 0))
        }
        return try RepeatRule.companion.parse(text: parts.joined(separator: ";"))
    }
}

private extension Frequency {
    var token: String {
        switch self {
        case .daily: "DAILY"
        case .weekly: "WEEKLY"
        case .monthly: "MONTHLY"
        case .yearly: "YEARLY"
        }
    }
}

private extension Kotlinx_datetimeDayOfWeek {
    var token: String {
        ["MO", "TU", "WE", "TH", "FR", "SA", "SU"][Weekday(self).rawValue - 1]
    }
}
