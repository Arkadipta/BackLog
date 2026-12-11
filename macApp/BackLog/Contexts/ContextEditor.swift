import BackLogCore
import SwiftUI

/// A context as a small capsule: `@name`, in quick-add's context colour.
struct ContextChip: View {
    let name: String
    /// On a row: the due chip's size. Larger in the inspector.
    var small = true
    @Environment(\.backgroundProminence) private var prominence

    var body: some View {
        let tint = prominence == .increased ? Color.white : QuickAddChip.Tint.context.color
        Text("@" + name)
            .font(small ? .caption : .callout)
            .lineLimit(1)
            .truncationMode(.tail)
            .foregroundStyle(tint)
            .padding(.horizontal, small ? 6 : 8)
            .padding(.vertical, small ? 2 : 3)
            .background(tint.opacity(prominence == .increased ? 0.22 : 0.12), in: .capsule)
    }
}

/// Its content at its natural width up to `max`, past which the content is
/// offered `max` and truncates. A `frame(maxWidth:)` would widen short
/// content to `max` instead.
struct CappedWidth: Layout {
    let max: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = Swift.min(proposal.width ?? max, max)
        return subviews.first?.sizeThatFits(ProposedViewSize(width: width, height: proposal.height)) ?? .zero
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        subviews.first?.place(at: bounds.origin, proposal: ProposedViewSize(bounds.size))
    }
}

/// A task's contexts, each with a button that takes it off, and a field that
/// adds one (2.9): the inspector's Contexts section and C's popover.
///
/// Typing suggests existing contexts whose names start with the text. Tab or
/// Return takes the first suggestion, and a click takes any of them. Escape
/// hides the suggestions, so Return then adds the text as typed: an existing
/// context of that name, or a new one.
struct ContextEditor: View {
    let taskId: String
    let contexts: [ContextItem]
    let models: ReadyModels
    /// The popover's: Return or Escape on an empty field closes it.
    var onClose: (() -> Void)?
    @State private var typed = ""
    /// Escape hid the suggestions for this text.
    @State private var dismissed = false
    @FocusState private var focused: Bool

    /// The most suggestions shown at once.
    static let suggestionLimit = 5

    var body: some View {
        let suggestions = suggestions
        VStack(alignment: .leading, spacing: 8) {
            if !contexts.isEmpty {
                FlowLayout(spacing: 6) {
                    ForEach(contexts, id: \.id) { context in
                        RemovableChip(name: context.name) {
                            Task { await models.contexts.detach(context.id, from: taskId) }
                        }
                    }
                }
            }
            HStack(spacing: AddField.spacing) {
                Image(systemName: "at")
                    .foregroundStyle(.secondary)
                    .frame(width: 16)
                TextField("Add a context", text: $typed, prompt: Text("Add a context"))
                    .labelsHidden()
                    .textFieldStyle(.plain)
                    .focused($focused)
                    .onSubmit { add(suggestions.first) }
                    .onKeyPress(.tab) {
                        guard let first = suggestions.first else { return .ignored }
                        add(first)
                        return .handled
                    }
                    .onExitCommand(perform: escape)
                    .onChange(of: typed) { dismissed = false }
                    .accessibilityLabel("Add a context")
            }
            hint(suggestions)
        }
        .onAppear { if onClose != nil { focused = true } }
    }

    /// Existing contexts the task hasn't got that start with the text; one
    /// spelled as typed comes first.
    private var suggestions: [String] {
        guard !dismissed else { return [] }
        let key = typed.trimmed.lowercased()
        let names = ContextSuggestion.names(startingWith: typed, in: models.contexts.names, excluding: Set(contexts.map(\.name)))
        let exact = names.filter { $0.lowercased() == key }
        return Array((exact + names.filter { $0.lowercased() != key }).prefix(Self.suggestionLimit))
    }

    @ViewBuilder
    private func hint(_ suggestions: [String]) -> some View {
        let name = typed.trimmed
        if !suggestions.isEmpty {
            FlowLayout(spacing: 6) {
                ForEach(Array(suggestions.enumerated()), id: \.element) { index, suggestion in
                    Button { add(suggestion) } label: {
                        HStack(spacing: 4) {
                            ContextChip(name: suggestion, small: true)
                            if index == 0 { Text("⇥").font(.caption).foregroundStyle(.secondary) }
                        }
                    }
                    .buttonStyle(.plain)
                    .help(index == 0 ? "Tab or Return adds @\(suggestion)" : "Add @\(suggestion)")
                }
            }
            .padding(.leading, 16 + AddField.spacing)
        } else if !name.isEmpty {
            let attached = contexts.contains { $0.name.lowercased() == name.lowercased() }
            let exists = models.contexts.names.contains { $0.lowercased() == name.lowercased() }
            Text(attached ? "It has @\(name) already." : exists ? "Return adds @\(name)." : "Return creates the context @\(name).")
                .font(.caption)
                .foregroundStyle(.secondary)
                .padding(.leading, 16 + AddField.spacing)
        }
    }

    /// Adds `suggestion`, or the text as typed without one. An empty field
    /// closes the popover.
    private func add(_ suggestion: String?) {
        let name = suggestion ?? typed.trimmed
        guard !name.isEmpty else {
            onClose?()
            return
        }
        typed = ""
        dismissed = false
        focused = true
        let taskId = taskId
        Task { await models.contexts.attach(named: name, to: taskId) }
    }

    /// Hides the suggestions, then clears the text, then closes the popover.
    private func escape() {
        if !suggestions.isEmpty {
            dismissed = true
        } else if !typed.isEmpty {
            typed = ""
        } else {
            onClose?()
        }
    }
}

/// A context chip with a button that removes it.
private struct RemovableChip: View {
    let name: String
    let remove: () -> Void

    var body: some View {
        HStack(spacing: 2) {
            ContextChip(name: name, small: false)
            Button(action: remove) {
                Image(systemName: "xmark.circle.fill")
                    .foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
            .help("Remove @\(name)")
            .accessibilityLabel("Remove @\(name)")
        }
    }
}
