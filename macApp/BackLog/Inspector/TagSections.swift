import BackLogCore
import SwiftUI

/// The inspector's Contexts and Fields rows (5.12; D31, D32): the task's
/// chips, then a dashed "+ @context" or "+ key:value" token. A context chip
/// opens the context and a field chip edits the field; each chip's × takes
/// it off. Top-level tasks only.
struct TagRows: View {
    let detail: TaskDetail
    let models: ReadyModels

    static let labelWidth: CGFloat = 58

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            row("Contexts") { ContextTokens(detail: detail, models: models) }
            row("Fields") { FieldTokens(detail: detail, model: models.tasks) }
        }
    }

    private func row(_ label: String, @ViewBuilder content: () -> some View) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Text(label)
                .font(.system(size: 12))
                .foregroundStyle(.secondary)
                .frame(width: Self.labelWidth, height: TagToken.height, alignment: .leading)
            content()
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

// MARK: - Contexts

private struct ContextTokens: View {
    let detail: TaskDetail
    let models: ReadyModels
    @State private var adding = false

    var body: some View {
        let taskId = detail.task.id
        FlowLayout(spacing: 6, lineSpacing: 6) {
            ForEach(detail.contexts, id: \.id) { context in
                TagChip(text: "@" + context.name, tint: .context, help: "Show @\(context.name)") {
                    models.navigation.go(to: .context(context.id))
                } remove: {
                    Task { await models.contexts.detach(context.id, from: taskId) }
                }
            }
            TagToken(text: "@context", shape: .capsule) { adding = true }
                .help("Add a context (C in the list)")
                .popover(isPresented: $adding, arrowEdge: .leading) {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("Contexts").font(.headline)
                        ContextEditor(taskId: taskId, contexts: detail.contexts, models: models) { adding = false }
                    }
                    .padding(12)
                    .frame(width: 320)
                }
        }
    }
}

// MARK: - Fields

private struct FieldTokens: View {
    let detail: TaskDetail
    let model: TasksModel
    /// The key being edited, or "" for a new field.
    @State private var editing: String?

    var body: some View {
        let taskId = detail.task.id
        FlowLayout(spacing: 6, lineSpacing: 6) {
            ForEach(detail.fields, id: \.key) { field in
                TagChip(text: "\(field.key): \(field.value)", tint: nil, monospaced: true, help: "Edit \(field.key)") {
                    editing = field.key
                } remove: {
                    Task { await model.removeField(taskId, key: field.key) }
                }
                .popover(isPresented: presenting(field.key), arrowEdge: .leading) {
                    FieldEntry(taskId: taskId, field: field, keys: detail.fields.map(\.key), model: model) { editing = nil }
                }
            }
            TagToken(text: "key:value", shape: .rect(cornerRadius: 6), monospaced: true) { editing = "" }
                .help("Add a field")
                .popover(isPresented: presenting(""), arrowEdge: .leading) {
                    FieldEntry(taskId: taskId, field: nil, keys: detail.fields.map(\.key), model: model) { editing = nil }
                }
        }
    }

    private func presenting(_ key: String) -> Binding<Bool> {
        Binding(get: { editing == key }, set: { if !$0, editing == key { editing = nil } })
    }
}

/// One line, `key:value`, as quick-add writes a field. Return sets it; an
/// existing field with its value cleared is removed (D32). Escape closes.
struct FieldEntry: View {
    let taskId: String
    /// Nil for a new field.
    let field: TaskField?
    let keys: [String]
    let model: TasksModel
    let close: () -> Void
    @State private var text: String
    @FocusState private var focused: Bool

    init(taskId: String, field: TaskField?, keys: [String], model: TasksModel, close: @escaping () -> Void) {
        self.taskId = taskId
        self.field = field
        self.keys = keys
        self.model = model
        self.close = close
        _text = State(initialValue: field.map { "\($0.key):\($0.value)" } ?? "")
    }

    /// What Return does with the text.
    enum Outcome: Equatable {
        case empty
        case invalid(String)
        case set(key: String, value: String)
        case remove(key: String)
    }

    /// Splits at the first colon, so a value can hold colons (`time:10:30`).
    static func outcome(of text: String, editing field: TaskField?) -> Outcome {
        guard !text.trimmed.isEmpty else { return field.map { .remove(key: $0.key) } ?? .empty }
        guard let colon = text.firstIndex(of: ":") else { return .invalid("Type a key, a colon and a value.") }
        let key = String(text[..<colon]).trimmed, value = String(text[text.index(after: colon)...]).trimmed
        guard !key.isEmpty else { return .invalid("Type a key before the colon.") }
        if value.isEmpty {
            if let field, field.key.lowercased() == key.lowercased() { return .remove(key: field.key) }
            return .invalid("Type a value after the colon.")
        }
        return .set(key: key, value: value)
    }

    var body: some View {
        let outcome = Self.outcome(of: text, editing: field)
        VStack(alignment: .leading, spacing: 8) {
            Text(field == nil ? "New Field" : "Field").font(.headline)
            TextField("key:value", text: $text, prompt: Text("key:value"))
                .textFieldStyle(.roundedBorder)
                .font(.system(.body, design: .monospaced))
                .focused($focused)
                .onSubmit { apply(outcome) }
                .onExitCommand(perform: close)
                .accessibilityLabel(field.map { "Field \($0.key)" } ?? "New field")
            feedback(outcome)
                .font(.callout)
                .fixedSize(horizontal: false, vertical: true)
                .frame(minHeight: 16, alignment: .topLeading)
        }
        .padding(12)
        .frame(width: 300)
        .onAppear { focused = true }
    }

    @ViewBuilder
    private func feedback(_ outcome: Outcome) -> some View {
        switch outcome {
        case .empty:
            Text("Such as ticket:BL-42. Return to add, Escape to cancel.").foregroundStyle(.secondary)
        case .invalid(let reason):
            Label(reason, systemImage: "exclamationmark.triangle").foregroundStyle(.orange)
        case .remove(let key):
            Label("Removes \(key)", systemImage: "return")
        case .set(let key, let value):
            let replaced = keys.first { $0.lowercased() == key.lowercased() && $0 != field?.key }
            Label(
                replaced.map { "Replaces the value of \($0)" } ?? "Sets \(key) to \(value)",
                systemImage: "return"
            )
        }
    }

    private func apply(_ outcome: Outcome) {
        let taskId = taskId, model = model, old = field?.key
        switch outcome {
        case .empty:
            close()
        case .invalid:
            NSSound.beep()
        case .remove(let key):
            close()
            Task { await model.removeField(taskId, key: key) }
        case .set(let key, let value):
            close()
            guard key != field?.key || value != field?.value else { return }
            Task { await model.setField(taskId, key: key, value: value, replacing: old) }
        }
    }
}

// MARK: - Chips and tokens

/// A context or field on the task: a button that opens or edits it, and an ×.
private struct TagChip: View {
    let text: String
    let tint: Color?
    var monospaced = false
    let help: String
    let open: () -> Void
    let remove: () -> Void
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let foreground = tint.map { $0.chipText(scheme) } ?? .primary
        CappedWidth(max: 240) { chip(foreground) }
            .fixedSize(horizontal: false, vertical: true)
    }

    private func chip(_ foreground: Color) -> some View {
        HStack(spacing: 0) {
            Button(action: open) {
                Text(text)
                    .font(.system(size: 12, design: monospaced ? .monospaced : .default))
                    .lineLimit(1)
                    .truncationMode(.middle)
                    .foregroundStyle(foreground)
                    .padding(.leading, 8)
                    .padding(.trailing, 2)
                    .frame(height: TagToken.height)
                    .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .help(help)
            Button(action: remove) {
                Image(systemName: "xmark")
                    .font(.system(size: 8, weight: .bold))
                    .foregroundStyle(foreground.opacity(0.7))
                    .frame(width: 18, height: TagToken.height)
                    .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .help("Remove \(text)")
            .accessibilityLabel("Remove \(text)")
        }
        .padding(.trailing, 2)
        .background(tint.map { AnyShapeStyle($0.opacity(ListColor.fillOpacity)) } ?? AnyShapeStyle(.quaternary), in: shape)
    }

    private var shape: AnyShape {
        tint == nil ? AnyShape(.rect(cornerRadius: 6)) : AnyShape(.capsule)
    }
}

/// The dashed "+ @context" and "+ key:value" tokens.
struct TagToken: View {
    static let height: CGFloat = 22

    let text: String
    let shape: AnyShape
    var monospaced = false
    let action: () -> Void

    init(text: String, shape: some Shape, monospaced: Bool = false, action: @escaping () -> Void) {
        self.text = text
        self.shape = AnyShape(shape)
        self.monospaced = monospaced
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Text("+ " + text)
                .font(.system(size: 12, design: monospaced ? .monospaced : .default))
                .foregroundStyle(.secondary)
                .padding(.horizontal, 8)
                .frame(height: Self.height)
                .overlay { shape.stroke(.tertiary, style: StrokeStyle(lineWidth: 1, dash: [3, 2])) }
                .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(text == "@context" ? "Add a context" : "Add a field")
    }
}
