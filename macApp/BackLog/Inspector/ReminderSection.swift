import BackLogCore
import SwiftUI

/// The task's one reminder (spec, Reminders; D7): a fixed time that stays put
/// when the task is rescheduled, or an offset before the due time that
/// follows it.
struct ReminderSection: View {
    let task: TaskItem
    let model: TasksModel

    enum Kind: Hashable {
        case none, at, beforeDue
    }

    /// The offsets the menu offers, in minutes. A different one, from
    /// quick-add's `^45m` or another device, is added to the list.
    static let offsets = [0, 5, 10, 15, 30, 60, 120, 1440, 2880, 10080]

    var body: some View {
        Section {
            Picker("Reminder", selection: kindBinding) {
                Text("None").tag(Kind.none)
                Text("At a time").tag(Kind.at)
                // An offset needs a due time to count back from.
                if task.dueDate != nil || kind == .beforeDue {
                    Text("Before due").tag(Kind.beforeDue)
                }
            }
            switch reminder {
            case .absolute(let absolute):
                DatePicker("At", selection: instantBinding(absolute), displayedComponents: [.date, .hourAndMinute])
            case .beforeDue(let offset):
                Picker("When", selection: offsetBinding) {
                    ForEach(Self.menuOffsets(including: Int(offset.minutes)), id: \.self) { minutes in
                        Text(Self.offsetLabel(minutes)).tag(minutes)
                    }
                }
            case nil:
                EmptyView()
            }
        } header: {
            Text("Reminder")
        } footer: {
            if let reminder = task.reminder {
                Text(footer(reminder))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .monospacedDigit()
            }
        }
    }

    private enum Shown {
        case absolute(ReminderAbsolute)
        case beforeDue(ReminderBeforeDue)
    }

    private var reminder: Shown? {
        guard let reminder = task.reminder else { return nil }
        switch onEnum(of: reminder) {
        case .absolute(let absolute): return .absolute(absolute)
        case .beforeDue(let offset): return .beforeDue(offset)
        }
    }

    private var kind: Kind {
        switch reminder {
        case .absolute: .at
        case .beforeDue: .beforeDue
        case nil: .none
        }
    }

    private var kindBinding: Binding<Kind> {
        Binding(get: { kind }, set: { newKind in
            guard newKind != kind else { return }
            let spec: TasksModel.ReminderChoice? = switch newKind {
            case .none: nil
            case .at: .at(millis: PickerDates.millis(defaultInstant()))
            case .beforeDue: .beforeDue(minutes: 30)
            }
            let id = task.id
            Task { await model.setReminder(id, spec) }
        })
    }

    private func instantBinding(_ absolute: ReminderAbsolute) -> Binding<Date> {
        Binding(get: { PickerDates.date(millis: absolute.atMillis) }, set: { picked in
            let millis = PickerDates.millis(picked)
            guard millis != absolute.atMillis else { return }
            let id = task.id
            Task { await model.setReminder(id, .at(millis: millis)) }
        })
    }

    private var offsetBinding: Binding<Int> {
        Binding(get: {
            if case .beforeDue(let offset) = reminder { Int(offset.minutes) } else { 0 }
        }, set: { minutes in
            let id = task.id
            Task { await model.setReminder(id, .beforeDue(minutes: minutes)) }
        })
    }

    /// The due time, or 09:00 on the due date, if that's still ahead;
    /// otherwise the next whole hour.
    private func defaultInstant(now: Date = .now) -> Date {
        if let date = task.dueDate {
            let nine = Kotlinx_datetimeLocalTime(hour: 9, minute: 0, second: 0, nanosecond: 0)
            let due = PickerDates.instant(on: date, at: task.dueTime ?? nine)
            if due > now { return due }
        }
        return Calendar.current.nextDate(after: now, matching: DateComponents(minute: 0), matchingPolicy: .nextTime)
            ?? now.addingTimeInterval(3600)
    }

    private func footer(_ reminder: Reminder) -> String {
        let at = PickerDates.date(millis: reminder.atMillis)
        let when = at.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated).hour().minute())
        var text = at > .now ? "Rings \(when)." : "Rang \(when)."
        if case .beforeDue = self.reminder, task.dueTime == nil {
            text += " The task is all-day, so this counts back from 09:00."
        }
        return text
    }

    static func menuOffsets(including minutes: Int) -> [Int] {
        offsets.contains(minutes) ? offsets : (offsets + [minutes]).sorted()
    }

    /// "At due time", "30 minutes before", "1 day before".
    nonisolated static func offsetLabel(_ minutes: Int) -> String {
        guard minutes > 0 else { return "At due time" }
        let length = Duration.seconds(minutes * 60)
            .formatted(.units(allowed: [.days, .hours, .minutes], width: .wide, maximumUnitCount: 2))
        return "\(length) before"
    }
}
