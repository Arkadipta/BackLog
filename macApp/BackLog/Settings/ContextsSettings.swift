import BackLogCore
import SwiftUI

/// Settings › Contexts (2.9): rename and delete contexts. A rename onto
/// another context's name asks, then merges the two (D31). Deleting one
/// says how many tasks lose it.
struct ContextsSettings: View {
    let contexts: ContextsModel

    var body: some View {
        @Bindable var contexts = contexts
        Form {
            Section {
                if contexts.summaries.isEmpty {
                    Text("No contexts yet. Type @ and a name in quick-add, or add one in a task’s inspector.")
                        .foregroundStyle(.secondary)
                }
                ForEach(contexts.summaries, id: \.context.id) { summary in
                    ContextSettingsRow(summary: summary, contexts: contexts)
                }
            } footer: {
                if let error = contexts.settingsError {
                    Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                } else {
                    Text("Contexts sync with your other devices. Return saves a new name.")
                }
            }
        }
        .formStyle(.grouped)
        .frame(height: 360)
        .confirmationDialog(
            "Merge “\(contexts.pendingMerge?.context.name ?? "")” into “\(contexts.pendingMerge?.existing.name ?? "")”?",
            isPresented: isPresent($contexts.pendingMerge),
            presenting: contexts.pendingMerge
        ) { pending in
            Button("Merge") { Task { await contexts.confirmMerge(pending) } }
            Button("Cancel", role: .cancel) { contexts.pendingMerge = nil }
        } message: { pending in
            Text("A context called “\(pending.existing.name)” exists. Merging gives its tasks and those of “\(pending.context.name)” one context, called “\(pending.name)”.")
        }
        .confirmationDialog(
            "Delete “\(contexts.pendingDeletion?.context.name ?? "")”?",
            isPresented: isPresent($contexts.pendingDeletion),
            presenting: contexts.pendingDeletion
        ) { summary in
            Button("Delete Context", role: .destructive) { Task { await contexts.delete(summary.context.id) } }
        } message: { summary in
            Text(summary.deletionMessage)
        }
    }
}

/// A context's name, which can be edited, its task count, and Delete.
private struct ContextSettingsRow: View {
    let summary: ContextSummary
    let contexts: ContextsModel
    @State private var name: String
    @FocusState private var focused: Bool

    init(summary: ContextSummary, contexts: ContextsModel) {
        self.summary = summary
        self.contexts = contexts
        _name = State(initialValue: summary.context.name)
    }

    private var context: ContextItem { summary.context }

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "at").foregroundStyle(QuickAddChip.Tint.context.color)
            TextField("Name", text: $name, prompt: Text("Name"))
                .labelsHidden()
                .textFieldStyle(.plain)
                .focused($focused)
                .onSubmit(save)
                .onExitCommand {
                    name = context.name
                    focused = false
                }
                .onChange(of: focused) { _, isFocused in if !isFocused { save() } }
                .accessibilityLabel("Name of \(context.name)")
            Text(count)
                .font(.callout.monospacedDigit())
                .foregroundStyle(.secondary)
            Button {
                contexts.requestDeletion(summary)
            } label: {
                Image(systemName: "trash")
            }
            .buttonStyle(.borderless)
            .help("Delete @\(context.name)…")
            .accessibilityLabel("Delete \(context.name)")
        }
        .onChange(of: context.name) { _, new in if !focused { name = new } }
        // A merge that was cancelled leaves the old name.
        .onChange(of: contexts.pendingMerge) { old, new in
            if new == nil, old?.context.id == context.id { name = context.name }
        }
    }

    private var count: String {
        let n = Int(summary.taskCount)
        return n == 1 ? "1 task" : "\(n) tasks"
    }

    private func save() {
        let typed = name.trimmed
        guard !typed.isEmpty else { return name = context.name }
        guard typed != context.name else { return }
        let context = context
        Task { await contexts.rename(context, to: typed) }
    }
}
