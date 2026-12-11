import BackLogCore
import SwiftUI

/// Settings › Statuses (2.10): every status, grouped by category (D33).
/// Rename one in place, drag it within its group, delete it, or add one
/// with a category, which can't change afterwards. TODO and DONE can't be
/// deleted. Each list picks the ones it uses in its editor.
struct StatusesSettings: View {
    let statuses: StatusesModel
    @State private var newName = ""
    @State private var newCategory: StatusCategory = .open
    @FocusState private var newFocused: Bool

    var body: some View {
        @Bindable var statuses = statuses
        VStack(spacing: 0) {
            List {
                ForEach(statuses.groups, id: \.category) { group in
                    Section {
                        ForEach(group.statuses, id: \.id) { status in
                            StatusSettingsRow(status: status, statuses: statuses)
                        }
                        .onMove { source, destination in
                            Task { await statuses.move(in: group.category, from: source, to: destination) }
                        }
                    } header: {
                        Label(group.category.title, systemImage: group.category.symbol)
                            .foregroundStyle(group.category.tint)
                            .help(group.category.explanation)
                    }
                }
            }
            .listStyle(.inset(alternatesRowBackgrounds: false))
            Divider()
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    TextField("New status", text: $newName, prompt: Text("New status"))
                        .textFieldStyle(.roundedBorder)
                        .focused($newFocused)
                        .onSubmit(add)
                    Picker("Category", selection: $newCategory) {
                        ForEach(StatusCategory.allCases, id: \.self) { category in
                            Label(category.title, systemImage: category.symbol).tag(category)
                        }
                    }
                    .labelsHidden()
                    .fixedSize()
                    .help("The category says what the status does, and can’t change later.")
                    Button("Add", action: add).disabled(newName.trimmed.isEmpty)
                }
                footer
            }
            .padding(12)
        }
        .frame(height: 460)
        .confirmationDialog(
            "Delete “\(statuses.pendingDeletion?.status.name ?? "")”?",
            isPresented: isPresent($statuses.pendingDeletion),
            presenting: statuses.pendingDeletion
        ) { pending in
            Button("Delete Status", role: .destructive) { Task { await statuses.delete(pending.status.id) } }
        } message: { pending in
            Text(pending.message)
        }
    }

    @ViewBuilder
    private var footer: some View {
        if let error = statuses.settingsError {
            Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange).font(.callout)
        } else {
            Text("\(newCategory.title): \(newCategory.explanation) Lists choose their statuses in Edit List. TODO and DONE are on every list. Statuses sync with your other devices.")
                .font(.callout)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func add() {
        let name = newName.trimmed
        guard !name.isEmpty else { return }
        let category = newCategory
        newName = ""
        Task { await statuses.create(name: name, category: category) }
        newFocused = true
    }
}

/// A status's name, which can be edited, and Delete. TODO and DONE show a
/// lock instead of Delete.
private struct StatusSettingsRow: View {
    let status: TaskStatus
    let statuses: StatusesModel
    @State private var name: String
    @FocusState private var focused: Bool

    init(status: TaskStatus, statuses: StatusesModel) {
        self.status = status
        self.statuses = statuses
        _name = State(initialValue: status.name)
    }

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "line.3.horizontal")
                .foregroundStyle(.tertiary)
                .help("Drag to reorder within \(status.category.title)")
                .accessibilityHidden(true)
            Image(systemName: status.category.symbol).foregroundStyle(status.category.tint)
            TextField("Name", text: $name, prompt: Text("Name"))
                .labelsHidden()
                .textFieldStyle(.plain)
                .focused($focused)
                .onSubmit(save)
                .onExitCommand {
                    name = status.name
                    focused = false
                }
                .onChange(of: focused) { _, isFocused in if !isFocused { save() } }
                .accessibilityLabel("Name of \(status.name)")
            if status.isBuiltIn {
                Image(systemName: "lock")
                    .foregroundStyle(.tertiary)
                    .help("Every list has \(status.name), so it can’t be deleted. It can be renamed.")
                    .accessibilityLabel("Can’t be deleted")
            } else {
                Button {
                    Task { await statuses.requestDeletion(status) }
                } label: {
                    Image(systemName: "trash")
                }
                .buttonStyle(.borderless)
                .help("Delete \(status.name)…")
                .accessibilityLabel("Delete \(status.name)")
            }
        }
        .contextMenu {
            Button("Move Up") { Task { await statuses.move(status, by: -1) } }
            Button("Move Down") { Task { await statuses.move(status, by: 1) } }
            if !status.isBuiltIn {
                Divider()
                Button("Delete…", role: .destructive) { Task { await statuses.requestDeletion(status) } }
            }
        }
        .onChange(of: status.name) { _, new in if !focused { name = new } }
    }

    private func save() {
        let typed = name.trimmed
        guard !typed.isEmpty else { return name = status.name }
        guard typed != status.name else { return }
        let status = status
        Task { await statuses.rename(status, to: typed) }
    }
}
