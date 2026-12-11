import BackLogCore
import SwiftUI

/// The inspector's contexts (D31): remove one with its button, add one with
/// suggestions from the existing ones.
struct ContextsSection: View {
    let detail: TaskDetail
    let models: ReadyModels

    var body: some View {
        Section("Contexts") {
            ContextEditor(taskId: detail.task.id, contexts: detail.contexts, models: models)
        }
    }
}

/// The inspector's fields (D32): each key and value can be edited, and a
/// blank value removes the field. The last line adds one.
struct FieldsSection: View {
    let detail: TaskDetail
    let model: TasksModel

    static let keyWidth: CGFloat = 110

    var body: some View {
        Section("Fields") {
            ForEach(detail.fields, id: \.key) { field in
                FieldLine(taskId: detail.task.id, field: field, model: model)
            }
            NewFieldLine(taskId: detail.task.id, keys: detail.fields.map(\.key), model: model)
        }
    }
}

/// A field's key and value. Return or leaving either saves; Escape puts
/// both back.
private struct FieldLine: View {
    let taskId: String
    let field: TaskField
    let model: TasksModel
    @State private var key: String
    @State private var value: String
    @State private var hovering = false
    @FocusState private var focus: Part?

    private enum Part { case key, value }

    init(taskId: String, field: TaskField, model: TasksModel) {
        self.taskId = taskId
        self.field = field
        self.model = model
        _key = State(initialValue: field.key)
        _value = State(initialValue: field.value)
    }

    var body: some View {
        HStack(spacing: 8) {
            TextField("Key", text: $key, prompt: Text("Key"))
                .labelsHidden()
                .textFieldStyle(.plain)
                .foregroundStyle(.secondary)
                .frame(width: FieldsSection.keyWidth, alignment: .leading)
                .focused($focus, equals: .key)
                .accessibilityLabel("Key of \(field.key)")
            TextField("Value", text: $value, prompt: Text("Value"))
                .labelsHidden()
                .textFieldStyle(.plain)
                .focused($focus, equals: .value)
                .accessibilityLabel(field.key)
            Button {
                Task { await model.removeField(taskId, key: field.key) }
            } label: {
                Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
            .opacity(hovering || focus != nil ? 1 : 0)
            .help("Remove Field")
            .accessibilityLabel("Remove \(field.key)")
        }
        .onHover { hovering = $0 }
        .onSubmit(save)
        .onExitCommand {
            key = field.key
            value = field.value
            focus = nil
        }
        // Leaving the line saves; moving between its key and value doesn't yet.
        .onChange(of: focus) { _, part in if part == nil { save() } }
        .onChange(of: field) { _, new in
            if focus == nil {
                key = new.key
                value = new.value
            }
        }
    }

    private func save() {
        if key.trimmed.isEmpty { key = field.key }
        guard key.trimmed != field.key || value.trimmed != field.value else { return }
        let key = key, value = value, old = field.key
        Task { await model.setField(taskId, key: key, value: value, replacing: old) }
    }
}

/// A key and a value; Return in either adds the field once both are typed.
private struct NewFieldLine: View {
    let taskId: String
    let keys: [String]
    let model: TasksModel
    @State private var key = ""
    @State private var value = ""
    @FocusState private var focus: Part?

    private enum Part { case key, value }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 8) {
                TextField("New key", text: $key, prompt: Text("Add a field"))
                    .labelsHidden()
                    .textFieldStyle(.plain)
                    .frame(width: FieldsSection.keyWidth, alignment: .leading)
                    .focused($focus, equals: .key)
                    .onSubmit { focus = key.trimmed.isEmpty ? .key : .value }
                    .accessibilityLabel("New field’s key")
                TextField("Value", text: $value, prompt: Text("Value"))
                    .labelsHidden()
                    .textFieldStyle(.plain)
                    .focused($focus, equals: .value)
                    .onSubmit(add)
                    .accessibilityLabel("New field’s value")
            }
            .onExitCommand {
                key = ""
                value = ""
                focus = nil
            }
            if let existing = keys.first(where: { $0.lowercased() == key.trimmed.lowercased() }) {
                Text("Replaces the value of \(existing).")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private func add() {
        guard !key.trimmed.isEmpty, !value.trimmed.isEmpty else { return }
        let key = key, value = value
        self.key = ""
        self.value = ""
        focus = .key
        Task { await model.setField(taskId, key: key, value: value) }
    }
}
