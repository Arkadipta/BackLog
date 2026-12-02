import BackLogCore
import SwiftUI

/// The command palette's sheet: a field over the best matches. Up and Down
/// move the selection, Return runs it, Escape closes.
struct PaletteView: View {
    let models: ReadyModels
    @FocusState private var fieldFocused: Bool

    var body: some View {
        @Bindable var palette = models.palette
        let items = models.paletteItems
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Image(systemName: "command").foregroundStyle(.secondary)
                TextField("Type a command, a list or a task", text: $palette.query)
                    .textFieldStyle(.plain)
                    .font(.title3)
                    .focused($fieldFocused)
                    .onSubmit { run(items) }
                    .onKeyPress(.downArrow) { palette.moveSelection(by: 1, count: items.count); return .handled }
                    .onKeyPress(.upArrow) { palette.moveSelection(by: -1, count: items.count); return .handled }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            Divider()
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(Array(items.enumerated()), id: \.element.id) { index, item in
                            PaletteRow(item: item, models: models, selected: index == palette.selectedIndex)
                                .id(item.id)
                                .contentShape(.rect)
                                .onTapGesture { models.run(item) }
                        }
                    }
                    .padding(6)
                }
                .onChange(of: palette.selectedIndex) { _, index in
                    if items.indices.contains(index) { proxy.scrollTo(items[index].id) }
                }
            }
            .overlay {
                if items.isEmpty {
                    ContentUnavailableView.search(text: palette.query)
                }
            }
        }
        .frame(width: 560, height: 420)
        .onAppear {
            palette.start()
            fieldFocused = true
        }
        .onDisappear { palette.stop() }
    }

    private func run(_ items: [PaletteItem]) {
        let index = models.palette.selectedIndex
        guard items.indices.contains(index) else { return }
        models.run(items[index])
    }
}

private struct PaletteRow: View {
    let item: PaletteItem
    let models: ReadyModels
    let selected: Bool

    var body: some View {
        HStack(spacing: 10) {
            icon.frame(width: 20)
            VStack(alignment: .leading, spacing: 1) {
                Text(title).lineLimit(1)
                if let subtitle {
                    Text(subtitle).font(.caption).foregroundStyle(selected ? .white.opacity(0.8) : .secondary).lineLimit(1)
                }
            }
            Spacer(minLength: 8)
            if let shortcut {
                Text(shortcut)
                    .font(.callout.monospaced())
                    .foregroundStyle(selected ? .white.opacity(0.8) : .secondary)
            }
        }
        .padding(.horizontal, 10)
        .frame(minHeight: 36)
        .foregroundStyle(selected ? .white : .primary)
        .background(selected ? Color.accentColor : .clear, in: .rect(cornerRadius: 6))
    }

    @ViewBuilder
    private var icon: some View {
        switch item {
        case .command(let command, _):
            Image(systemName: command.symbol).foregroundStyle(selected ? .white : .secondary)
        case .list(let list, _):
            Image(systemName: list.symbolName).foregroundStyle(selected ? .white : list.color.color)
        case .task(let task):
            Image(systemName: task.isCompleted ? "checkmark.circle.fill" : "circle")
                .foregroundStyle(selected ? .white : models.lists.list(task.listId)?.color.color ?? .secondary)
        }
    }

    private var title: String {
        switch item {
        case .command(_, let title): title
        case .list(let list, _): list.name
        case .task(let task): task.title
        }
    }

    private var subtitle: String? {
        switch item {
        case .command: return nil
        case .list: return "List"
        case .task(let task):
            let list = models.lists.list(task.listId)?.name ?? ""
            return task.isSubtask ? "Sub-task in \(list)" : list
        }
    }

    private var shortcut: String? {
        switch item {
        case .command(let command, _): command.shortcut
        case .list(_, let shortcut): shortcut
        case .task: nil
        }
    }
}
