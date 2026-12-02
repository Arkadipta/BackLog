import BackLogCore
import SwiftUI

/// The repeat menu (spec, Recurring tasks; D23): presets for the due date,
/// or today's for a task without one, a custom builder, and whether the next
/// date counts from the due date or from completion.
struct RepeatSection: View {
    let task: TaskItem
    let models: ReadyModels
    @State private var builder: RepeatDraft?

    private var rule: RepeatRule? { task.rrule.flatMap { RepeatRule.companion.parseOrNull(text: $0) } }

    /// The date the presets are named for.
    private var anchor: Kotlinx_datetimeLocalDate? { task.dueDate ?? models.dateViews.currentDate }

    var body: some View {
        let rule = rule
        Section("Repeat") {
            LabeledContent("Repeat") {
                Menu(rule?.describe() ?? "Never") {
                    menuItems(current: rule)
                }
                .fixedSize()
            }
            if rule != nil {
                Picker("Next date", selection: fromBinding) {
                    Text("From due date").tag(RepeatFrom.due)
                    Text("From completion").tag(RepeatFrom.completion)
                }
                .help("“From completion” counts from the day you complete it: water the plants 3 days after you last did.")
            }
        }
        .sheet(isPresented: isPresent($builder)) {
            if let draft = builder {
                RepeatBuilder(draft: draft) { newRule, from in
                    set(newRule, from: from)
                }
            }
        }
    }

    @ViewBuilder
    private func menuItems(current: RepeatRule?) -> some View {
        choice("Never", selected: current == nil) { set(nil, from: .due) }
        Divider()
        if let anchor {
            ForEach(RepeatPresets.suggestions(for: anchor), id: \.self) { preset in
                let presetRule = preset.toRule()
                choice(presetRule.describe(), selected: current == presetRule) { set(presetRule, from: task.repeatFrom) }
            }
        }
        Divider()
        Button("Custom…") {
            guard let anchor else { return }
            builder = current.map { RepeatDraft(rule: $0, from: task.repeatFrom, date: anchor) }
                ?? RepeatDraft(date: anchor)
        }
    }

    /// A menu item with the system's checkmark when it's the current repeat.
    private func choice(_ title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Toggle(title, isOn: Binding(get: { selected }, set: { _ in action() }))
    }

    private var fromBinding: Binding<RepeatFrom> {
        Binding(get: { task.repeatFrom }, set: { from in set(rule, from: from) })
    }

    private func set(_ rule: RepeatRule?, from: RepeatFrom) {
        let task = task
        let today = models.dateViews.currentDate
        Task { await models.tasks.setRepeat(task, rule: rule, from: from, today: today) }
    }
}

/// The shared presets, hashable for `ForEach`.
enum RepeatPresets {
    static func suggestions(for date: Kotlinx_datetimeLocalDate) -> [HashablePreset] {
        RepeatPresetCompanion.shared.suggestions(date: date).map(HashablePreset.init)
    }

    struct HashablePreset: Hashable {
        let preset: any RepeatPreset

        func toRule() -> RepeatRule { preset.toRule() }

        static func == (a: Self, b: Self) -> Bool { a.toRule() == b.toRule() }
        func hash(into hasher: inout Hasher) { hasher.combine(toRule().toRRule()) }
    }
}

/// The custom builder, in a sheet.
struct RepeatBuilder: View {
    @State var draft: RepeatDraft
    let save: (RepeatRule, RepeatFrom) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let result = Result { try draft.rule() }
        VStack(spacing: 0) {
            Form {
                Section {
                    LabeledContent("Every") {
                        HStack {
                            TextField("Interval", value: $draft.interval, format: .number)
                                .labelsHidden()
                                .frame(width: 44)
                                .multilineTextAlignment(.trailing)
                            Stepper("Interval", value: $draft.interval, in: 1...999).labelsHidden()
                            Picker("Unit", selection: $draft.unit) {
                                ForEach(RepeatDraft.Unit.allCases, id: \.self) { unit in
                                    Text(unit.name(plural: draft.interval != 1)).tag(unit)
                                }
                            }
                            .labelsHidden()
                            .fixedSize()
                        }
                    }
                    switch draft.unit {
                    case .week: weekdays
                    case .month: monthly
                    case .day, .year: EmptyView()
                    }
                }
                Section {
                    Picker("Ends", selection: $draft.endKind) {
                        Text("Never").tag(RepeatDraft.EndKind.never)
                        Text("After a number of times").tag(RepeatDraft.EndKind.count)
                        Text("On a date").tag(RepeatDraft.EndKind.until)
                    }
                    switch draft.endKind {
                    case .count:
                        Stepper(draft.count == 1 ? "Once, this one" : "\(draft.count) times, this one included",
                                value: $draft.count, in: 1...999)
                    case .until:
                        DatePicker("Last date", selection: untilBinding, displayedComponents: .date)
                    case .never:
                        EmptyView()
                    }
                }
                Section {
                    Picker("Next date", selection: $draft.repeatFrom) {
                        Text("From due date").tag(RepeatFrom.due)
                        Text("From completion").tag(RepeatFrom.completion)
                    }
                    .pickerStyle(.segmented)
                } footer: {
                    VStack(alignment: .leading, spacing: 4) {
                        switch result {
                        case .success(let rule): Text(rule.describe()).font(.headline)
                        case .failure(let error): Text(error.localizedDescription).foregroundStyle(.red)
                        }
                        if draft.isApproximate {
                            Text("This repeat has parts the builder can’t show. Saving replaces them.")
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .formStyle(.grouped)
            HStack {
                Spacer()
                Button("Cancel", role: .cancel) { dismiss() }
                    .keyboardShortcut(.cancelAction)
                Button("Done") {
                    if case .success(let rule) = result {
                        save(rule, draft.repeatFrom)
                        dismiss()
                    }
                }
                .keyboardShortcut(.defaultAction)
                .disabled((try? result.get()) == nil)
            }
            .padding()
        }
        .frame(width: 440)
        .fixedSize(horizontal: false, vertical: true)
    }

    private var weekdays: some View {
        LabeledContent("On") {
            HStack(spacing: 4) {
                ForEach(Weekday.inWeekOrder()) { day in
                    DayChip(day: day, isOn: Binding(
                        get: { draft.weekdays.contains(day) },
                        set: { on in if on { draft.weekdays.insert(day) } else { draft.weekdays.remove(day) } }
                    ))
                }
            }
        }
    }

    @ViewBuilder
    private var monthly: some View {
        Picker("On", selection: $draft.monthlyKind) {
            Text(draft.repeatFrom == .completion ? "A month after it’s done" : "The due date’s day")
                .tag(RepeatDraft.MonthlyKind.sameDay)
            Text("A day of the month").tag(RepeatDraft.MonthlyKind.day)
            Text("A weekday of the month").tag(RepeatDraft.MonthlyKind.weekday)
            Text("The last day").tag(RepeatDraft.MonthlyKind.lastDay)
        }
        switch draft.monthlyKind {
        case .day:
            Picker("Day", selection: $draft.monthDay) {
                ForEach(1...31, id: \.self) { Text("\($0)").tag($0) }
            }
        case .weekday:
            LabeledContent("The") {
                HStack {
                    Picker("Which", selection: $draft.ordinal) {
                        ForEach([1, 2, 3, 4, 5, -1], id: \.self) { n in
                            Text(Self.ordinalName(n)).tag(n)
                        }
                    }
                    .labelsHidden()
                    .fixedSize()
                    Picker("Weekday", selection: $draft.ordinalWeekday) {
                        ForEach(Weekday.inWeekOrder()) { Text($0.name()).tag($0) }
                    }
                    .labelsHidden()
                    .fixedSize()
                }
            }
        case .sameDay, .lastDay:
            EmptyView()
        }
    }

    private var untilBinding: Binding<Date> {
        Binding(get: { PickerDates.date(draft.until) }, set: { draft.until = PickerDates.localDate($0) })
    }

    static func ordinalName(_ n: Int) -> String {
        switch n {
        case 1: "first"
        case 2: "second"
        case 3: "third"
        case 4: "fourth"
        case 5: "fifth"
        default: "last"
        }
    }
}

/// A weekday that's clearly on or off: filled with the accent colour when on.
private struct DayChip: View {
    let day: Weekday
    @Binding var isOn: Bool

    var body: some View {
        Button { isOn.toggle() } label: {
            Text(day.shortName())
                .font(.callout.weight(isOn ? .semibold : .regular))
                .frame(minWidth: 30)
                .padding(.horizontal, 4)
                .padding(.vertical, 4)
                .foregroundStyle(isOn ? Color.white : Color.primary)
                .background(isOn ? AnyShapeStyle(.tint) : AnyShapeStyle(.quaternary), in: .rect(cornerRadius: 6))
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .help(day.name())
        .accessibilityLabel(day.name())
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}

extension RepeatDraft.Unit {
    func name(plural: Bool) -> String {
        switch self {
        case .day: plural ? "days" : "day"
        case .week: plural ? "weeks" : "week"
        case .month: plural ? "months" : "month"
        case .year: plural ? "years" : "year"
        }
    }
}
