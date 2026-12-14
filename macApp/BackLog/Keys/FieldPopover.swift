import BackLogCore
import SwiftUI

/// The small popover D, R, E, P and M open on a row (spec, Main window keys).
/// It takes quick-add words, such as `fri 5pm`, says under the field what
/// they mean, and sets them on Return. Escape closes it. C's popover edits
/// the task's contexts instead (2.9).
struct FieldPopover: View {
    let kind: FieldKind
    let task: TaskItem
    /// The task's contexts, for C.
    var contexts: [ContextItem] = []
    let models: ReadyModels

    var body: some View {
        if kind == .contexts {
            VStack(alignment: .leading, spacing: 10) {
                Text(kind.title).font(.headline)
                ContextEditor(taskId: task.id, contexts: contexts, models: models, onClose: close)
            }
            .padding(12)
            .frame(width: 320)
        } else {
            words
        }
    }

    /// D, R, E, P and M: a line of quick-add words.
    private var words: some View {
        FieldWords(kind: kind, task: task, models: models, onClose: close)
            .padding(12)
            .frame(width: 320)
    }

    private func close() {
        models.navigation.fieldEditor = nil
        models.navigation.wantsListFocus = true
    }
}

/// A line of quick-add words for one field, such as `fri 5pm`, with what
/// they mean under it: D, R, E, P and M's popover on a row, and the top of
/// each inspector tile's popover (5.12). Return sets the value and closes;
/// Escape, or Return on an empty field, closes. `none` clears the field.
struct FieldWords: View {
    let kind: FieldKind
    let task: TaskItem
    let models: ReadyModels
    let onClose: () -> Void
    @State private var text = ""
    @FocusState private var focused: Bool

    var body: some View {
        let outcome = models.parse(text, as: kind, for: task)
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                Text(kind.title).font(.headline)
                Spacer()
                Text(current).font(.callout).foregroundStyle(.secondary).lineLimit(1)
            }
            TextField(kind.prompt, text: $text)
                .textFieldStyle(.roundedBorder)
                .focused($focused)
                .onSubmit { apply(outcome) }
                .onExitCommand(perform: onClose)
                .accessibilityLabel(kind.title)
            feedback(outcome)
                .font(.callout)
                .fixedSize(horizontal: false, vertical: true)
                .frame(minHeight: 16, alignment: .topLeading)
        }
        .onAppear { focused = true }
    }

    @ViewBuilder
    private func feedback(_ outcome: FieldFragment.Outcome) -> some View {
        switch outcome {
        case .empty:
            Text("Return to set, Escape to cancel.").foregroundStyle(.secondary)
        case .invalid(let reason):
            Label(reason, systemImage: "exclamationmark.triangle").foregroundStyle(.orange)
        case .value(_, let summary):
            Label(summary, systemImage: "return").foregroundStyle(.primary)
        }
    }

    /// The field's value now.
    private var current: String {
        switch kind {
        case .due:
            guard let date = task.dueDate else { return "No date" }
            return FieldFragment.describeDue(date, task.dueTime)
        case .reminder:
            guard let reminder = task.reminder else { return "None" }
            return PickerDates.date(millis: reminder.atMillis)
                .formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated).hour().minute())
        case .repeats:
            return task.repeatRule?.describe() ?? "Never"
        case .priority:
            return task.priority.name
        case .list:
            return models.lists.list(task.listId)?.name ?? ""
        case .contexts:
            return ""
        }
    }

    private func apply(_ outcome: FieldFragment.Outcome) {
        switch outcome {
        case .empty:
            onClose()
        case .invalid:
            NSSound.beep()
        case .value(let fragment, _):
            let task = task
            let models = models
            onClose()
            Task { await models.apply(fragment, to: task) }
        }
    }
}

extension Priority {
    /// "None", "Low", "Medium", "High".
    var name: String {
        switch self {
        case .low: "Low"
        case .medium: "Medium"
        case .high: "High"
        default: "None"
        }
    }
}
