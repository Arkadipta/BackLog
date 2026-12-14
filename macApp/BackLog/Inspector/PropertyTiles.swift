import BackLogCore
import SwiftUI

/// The inspector's 2×2 tiles (5.12): Due, Reminder, Priority and Repeat.
/// A click, or Space with Full Keyboard Access, opens a popover with the
/// field's quick-add words at the top (`fri 5pm`, `none`), focused, and the
/// field's editor under them. A set tile's × clears it.
struct PropertyTiles: View {
    let task: TaskItem
    let models: ReadyModels
    @State private var editing: FieldKind?

    static let kinds: [[FieldKind]] = [[.due, .reminder], [.priority, .repeats]]

    var body: some View {
        let today = models.dateViews.currentDate ?? PickerDates.localDate(.now)
        Grid(horizontalSpacing: 8, verticalSpacing: 8) {
            ForEach(Self.kinds, id: \.self) { row in
                GridRow {
                    ForEach(row) { kind in
                        tile(kind, Self.content(of: kind, task: task, today: today))
                    }
                }
            }
        }
    }

    private func tile(_ kind: FieldKind, _ content: Content) -> some View {
        PropertyTile(
            icon: content.icon, value: content.value, label: content.label, tint: content.tint,
            onClear: { clear(kind) }
        ) {
            editing = kind
        }
        .help(content.help ?? "Set \(kind.title.lowercased()) (\(String(kind.key).uppercased()) in the list)")
        .popover(isPresented: presenting(kind), arrowEdge: .leading) {
            TileEditor(kind: kind, task: task, models: models) { editing = nil }
        }
    }

    private func presenting(_ kind: FieldKind) -> Binding<Bool> {
        Binding(get: { editing == kind }, set: { if !$0, editing == kind { editing = nil } })
    }

    private func clear(_ kind: FieldKind) {
        let task = task
        let tasks = models.tasks
        let today = models.dateViews.currentDate
        Task {
            switch kind {
            case .due: await tasks.setDue(task.id, date: nil, time: nil)
            case .reminder: await tasks.setReminder(task.id, nil)
            case .priority: await tasks.setPriority(task.id, .none)
            case .repeats: await tasks.setRepeat(task, rule: nil, from: .due, today: today)
            case .list, .contexts: break
            }
        }
    }

    /// What a tile shows.
    struct Content: Equatable {
        let icon: String
        let value: String
        let label: String
        /// Nil while unset.
        let tint: Color?
        var help: String?
    }

    /// Due blue (red once overdue), Reminder purple, Priority orange and
    /// Repeat teal when set, as the handoff tints them; unset, the value
    /// says so ("None", "Never") over the field's name.
    static func content(
        of kind: FieldKind, task: TaskItem, today: Kotlinx_datetimeLocalDate,
        calendar: Calendar = .autoupdatingCurrent, locale: Locale = .autoupdatingCurrent
    ) -> Content {
        switch kind {
        case .due:
            guard let date = task.dueDate else {
                return Content(icon: "calendar", value: "None", label: "Due", tint: nil)
            }
            let day = DueLabel(date: date, time: nil, today: today, locale: locale)
            let time = task.dueTime.map { DueLabel.text($0, locale: locale) } ?? "All day"
            let overdue = day.isOverdue && !task.isCompleted
            return Content(icon: "calendar", value: day.text, label: "Due · \(time)", tint: overdue ? .red : .blue)
        case .reminder:
            guard let reminder = task.reminder else {
                return Content(icon: "bell", value: "None", label: "Reminder", tint: nil)
            }
            var style = Date.FormatStyle(locale: locale, calendar: calendar, timeZone: calendar.timeZone)
            let at = PickerDates.date(millis: reminder.atMillis)
            let help: String? = if let before = reminder as? ReminderBeforeDue {
                "Rings \(ReminderSection.offsetLabel(Int(before.minutes)).lowercased())"
            } else {
                nil
            }
            let value = at.formatted(style.hour().minute())
            style = Date.FormatStyle(locale: locale, calendar: calendar, timeZone: calendar.timeZone)
            return Content(
                icon: "bell", value: value, label: at.formatted(style.weekday(.abbreviated).day().month(.abbreviated)),
                tint: .purple, help: help
            )
        case .priority:
            guard task.priority != .none else {
                return Content(icon: "flag", value: "None", label: "Priority", tint: nil)
            }
            return Content(icon: "flag", value: task.priority.name, label: "Priority", tint: .orange)
        case .repeats:
            guard let rule = task.repeatRule else {
                return Content(icon: "repeat", value: "Never", label: "Repeat", tint: nil)
            }
            let description = rule.describe()
            return Content(
                icon: "repeat", value: description,
                label: task.repeatFrom == .completion ? "Repeat · after done" : "Repeat",
                tint: .teal, help: description
            )
        case .list, .contexts:
            return Content(icon: "questionmark", value: "", label: "", tint: nil)
        }
    }
}

/// A tile's popover: the field's quick-add words, focused, so the keyboard
/// alone sets or clears it, and the field's editor from the inspector
/// before 5.12 under them.
private struct TileEditor: View {
    let kind: FieldKind
    let task: TaskItem
    let models: ReadyModels
    let close: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            FieldWords(kind: kind, task: task, models: models, onClose: close)
                .padding(12)
            Divider()
            Form {
                switch kind {
                case .due: DueSection(task: task, models: models)
                case .reminder: ReminderSection(task: task, model: models.tasks)
                case .priority: PrioritySection(task: task, model: models.tasks)
                case .repeats: RepeatSection(task: task, models: models)
                case .list, .contexts: EmptyView()
                }
            }
            .formStyle(.grouped)
            .scrollDisabled(true)
            .fixedSize(horizontal: false, vertical: true)
        }
        .frame(width: 340)
    }
}

// MARK: - The editors

/// None, Low, Medium or High.
private struct PrioritySection: View {
    let task: TaskItem
    let model: TasksModel

    var body: some View {
        let selection = Binding(
            get: { task.priority },
            set: { priority in Task { await model.setPriority(task.id, priority) } }
        )
        Section {
            Picker("Priority", selection: selection) {
                Text("None").tag(Priority.none)
                Text("Low").tag(Priority.low)
                Text("Medium").tag(Priority.medium)
                Text("High").tag(Priority.high)
            }
            .pickerStyle(.segmented)
        }
    }
}

/// The date, and a time or all day.
private struct DueSection: View {
    let task: TaskItem
    let models: ReadyModels

    private var tasks: TasksModel { models.tasks }

    var body: some View {
        Section {
            Toggle("Due date", isOn: hasDate)
            if let date = task.dueDate {
                DatePicker("Date", selection: dateBinding(date), displayedComponents: .date)
                Toggle("Time", isOn: hasTime(date))
                if let time = task.dueTime {
                    DatePicker("At", selection: timeBinding(date, time), displayedComponents: .hourAndMinute)
                }
            }
        }
    }

    /// On means today.
    private var hasDate: Binding<Bool> {
        Binding(get: { task.dueDate != nil }, set: { on in
            let today = models.dateViews.currentDate
            Task { await tasks.setDue(task.id, date: on ? today : nil, time: nil) }
        })
    }

    private func dateBinding(_ date: Kotlinx_datetimeLocalDate) -> Binding<Date> {
        Binding(get: { PickerDates.date(date) }, set: { picked in
            let newDate = PickerDates.localDate(picked)
            guard newDate != date else { return }
            Task { await tasks.setDue(task.id, date: newDate, time: task.dueTime) }
        })
    }

    /// On means 09:00, quick-add's `morning`.
    private func hasTime(_ date: Kotlinx_datetimeLocalDate) -> Binding<Bool> {
        Binding(get: { task.dueTime != nil }, set: { on in
            let time = on ? Kotlinx_datetimeLocalTime(hour: 9, minute: 0, second: 0, nanosecond: 0) : nil
            Task { await tasks.setDue(task.id, date: date, time: time) }
        })
    }

    private func timeBinding(_ date: Kotlinx_datetimeLocalDate, _ time: Kotlinx_datetimeLocalTime) -> Binding<Date> {
        Binding(get: { PickerDates.date(time) }, set: { picked in
            let newTime = PickerDates.localTime(picked)
            guard newTime != time else { return }
            Task { await tasks.setDue(task.id, date: date, time: newTime) }
        })
    }
}
