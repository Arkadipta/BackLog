import BackLogCore
import SwiftUI

/// The sheet that creates a list or edits one: name, colour and icon.
struct ListEditor: View {
    let model: ListsModel
    let editing: ListsModel.Editing
    @State private var draft: ListDraft
    @FocusState private var nameFocused: Bool
    @Environment(\.dismiss) private var dismiss

    init(model: ListsModel, editing: ListsModel.Editing) {
        self.model = model
        self.editing = editing
        let draft = switch editing {
        case .new: model.newDraft
        case .existing(let id): model.list(id).map(ListDraft.init) ?? ListDraft()
        }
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

    private func save() {
        guard draft.isValid else { return }
        let draft = draft
        switch editing {
        case .new: Task { await model.create(draft) }
        case .existing(let id): Task { await model.update(id, to: draft) }
        }
        dismiss()
    }
}
