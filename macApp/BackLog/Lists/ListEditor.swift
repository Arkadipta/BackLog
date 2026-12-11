import BackLogCore
import SwiftUI

/// The sheet that creates a list or edits one: name, colour, icon and the
/// statuses it uses (2.10).
struct ListEditor: View {
    let model: ListsModel
    let editing: ListsModel.Editing
    @State private var draft: ListDraft
    /// Statuses being taken off, with how many tasks fall back, waiting for "Remove".
    @State private var pendingRemoval: PendingRemoval?
    @FocusState private var nameFocused: Bool
    @Environment(\.dismiss) private var dismiss

    struct PendingRemoval: Equatable {
        let names: [String]
        let taskCount: Int
    }

    init(model: ListsModel, editing: ListsModel.Editing) {
        self.model = model
        self.editing = editing
        var draft = switch editing {
        case .new: model.newDraft
        case .existing(let id): model.list(id).map(ListDraft.init) ?? ListDraft()
        }
        if case .existing(let id) = editing { draft.statusIds = model.statuses?.chosenIds(forList: id) }
        _draft = State(initialValue: draft)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(editing == .new ? "New List" : "Edit List").font(.headline)
            TextField("Name", text: $draft.name)
                .textFieldStyle(.roundedBorder)
                .focused($nameFocused)
                .onSubmit(save)
            colors
            icons
            if let statuses = model.statuses, !statuses.statuses.isEmpty {
                statusChecklist(statuses)
            }
            HStack {
                Spacer()
                Button("Cancel", role: .cancel) { dismiss() }
                    .keyboardShortcut(.cancelAction)
                Button(editing == .new ? "Create" : "Save", action: save)
                    .keyboardShortcut(.defaultAction)
                    .disabled(!draft.isValid)
            }
        }
        .padding(20)
        .frame(width: 340)
        .onAppear { nameFocused = true }
        .alert(
            removalTitle,
            isPresented: Binding(get: { pendingRemoval != nil }, set: { if !$0 { pendingRemoval = nil } }),
            presenting: pendingRemoval
        ) { _ in
            Button("Remove and Save", role: .destructive) { write() }
            Button("Cancel", role: .cancel) { pendingRemoval = nil }
        } message: { pending in
            Text(pending.taskCount == 1
                ? "One task in this list has it. It becomes TODO if it’s open, or DONE if it’s closed."
                : "\(pending.taskCount) tasks in this list have them. Open ones become TODO and closed ones DONE.")
        }
    }

    private var removalTitle: String {
        guard let names = pendingRemoval?.names else { return "" }
        let list = draft.trimmedName.isEmpty ? "this list" : "“\(draft.trimmedName)”"
        return names.count == 1 ? "Take \(names[0]) off \(list)?" : "Take \(names.count) statuses off \(list)?"
    }

    /// Every status, ticked if the list uses it. TODO and DONE are always on.
    private func statusChecklist(_ statuses: StatusesModel) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Statuses").font(.subheadline.weight(.semibold))
            LazyVGrid(columns: [GridItem(.flexible(), alignment: .leading), GridItem(.flexible(), alignment: .leading)], spacing: 4) {
                ForEach(statuses.statuses, id: \.id) { status in
                    Toggle(isOn: chosen(status)) { StatusLabel(status: status).lineLimit(1) }
                        .toggleStyle(.checkbox)
                        .disabled(status.isBuiltIn)
                        .help(status.isBuiltIn ? "Every list has \(status.name)." : status.category.title)
                }
            }
            Text("With only TODO and DONE, the list shows no statuses.")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
    }

    private func chosen(_ status: TaskStatus) -> Binding<Bool> {
        Binding(
            get: { status.isBuiltIn || draft.statusIds?.contains(status.id) == true },
            set: { on in
                guard !status.isBuiltIn else { return }
                var ids = draft.statusIds ?? []
                if on { ids.insert(status.id) } else { ids.remove(status.id) }
                draft.statusIds = ids
            }
        )
    }

    private var colors: some View {
        HStack(spacing: 8) {
            ForEach(ListColor.allCases, id: \.self) { color in
                Button { draft.color = color } label: {
                    Circle()
                        .fill(color.color)
                        .frame(width: 22, height: 22)
                        .padding(4)
                        .overlay {
                            Circle().strokeBorder(color.color, lineWidth: draft.color == color ? 2 : 0)
                        }
                        .contentShape(.circle)
                }
                .buttonStyle(.plain)
                .help(color.label)
                .accessibilityLabel(color.label)
                .accessibilityAddTraits(draft.color == color ? .isSelected : [])
            }
        }
    }

    private var icons: some View {
        LazyVGrid(columns: Array(repeating: GridItem(.fixed(32), spacing: 4), count: 8), spacing: 4) {
            ForEach(ListIcons.all, id: \.self) { name in
                let selected = name == (draft.icon ?? defaultIcon)
                Button { draft.icon = name } label: {
                    Image(systemName: name)
                        .font(.system(size: 14))
                        .foregroundStyle(selected ? draft.color.color : .secondary)
                        .frame(width: 32, height: 32)
                        .background(selected ? draft.color.color.opacity(0.18) : .clear, in: .rect(cornerRadius: 8))
                        .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .help(ListIcons.label(name))
                .accessibilityLabel(ListIcons.label(name))
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        }
    }

    private var defaultIcon: String {
        if case .existing(let id) = editing, model.list(id)?.isInbox == true { ListIcons.inbox } else { ListIcons.fallback }
    }

    /// Taking a status off a list that has tasks with it asks first (D33).
    private func save() {
        guard draft.isValid else { return }
        guard case .existing(let id) = editing, let statuses = model.statuses, let chosen = draft.statusIds else {
            return write()
        }
        let removed = statuses.chosenIds(forList: id).subtracting(chosen)
        guard !removed.isEmpty else { return write() }
        Task {
            let count = (try? await statuses.fallbackCount(listId: id, removing: removed)) ?? 0
            guard count > 0 else { return write() }
            let names = statuses.statuses.filter { removed.contains($0.id) }.map(\.name)
            pendingRemoval = PendingRemoval(names: names, taskCount: count)
        }
    }

    private func write() {
        pendingRemoval = nil
        let draft = draft
        switch editing {
        case .new: Task { await model.create(draft) }
        case .existing(let id): Task { await model.update(id, to: draft) }
        }
        dismiss()
    }
}
