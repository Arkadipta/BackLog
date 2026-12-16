import BackLogCore
import SwiftUI

/// The sidebar (5.11, D43): the Today and Planned tiles, a Lists | Contexts
/// picker over one section at a time, a search field once that section is
/// long, and a bar with New List (or New Context) and the sync line. The
/// calendar opens from the toolbar. The rows are a `List` in the split
/// view's sidebar, which brings the glass and the selection style.
struct SidebarView: View {
    let models: ReadyModels
    @State private var query = ""

    private var section: SidebarSection { models.navigation.sidebarSection }

    var body: some View {
        @Bindable var navigation = models.navigation
        @Bindable var lists = models.lists
        VStack(spacing: 0) {
            header
            rows
            // Under the list, not over it: in the sidebar's column the
            // list ignores a safe-area inset, and its rows ran under the bar.
            bottomBar
        }
        // A context or a list chosen elsewhere (a chip, the palette, ⌘4)
        // shows its section, so its row is visible.
        .onChange(of: navigation.selection, initial: true) { _, selection in
            switch selection {
            case .list: navigation.sidebarSection = .lists
            case .context: navigation.sidebarSection = .contexts
            default: break
            }
        }
        .onChange(of: navigation.sidebarSection) { query = "" }
        .onDeleteCommand {
            if case .list(let id) = navigation.selection, let summary = lists.summaries.first(where: { $0.list.id == id }) {
                lists.requestDeletion(summary)
            }
        }
        .sheet(item: $lists.editing) { ListEditor(model: lists, editing: $0) }
        .confirmationDialog(
            "Delete “\(lists.pendingDeletion?.list.name ?? "")”?",
            isPresented: isPresent($lists.pendingDeletion),
            presenting: lists.pendingDeletion
        ) { summary in
            Button("Delete List", role: .destructive) { Task { await lists.delete(summary.list.id) } }
        } message: { summary in
            Text(deletionMessage(openCount: Int(summary.openCount)))
        }
        .confirmationDialog(
            lists.pendingClearing?.title ?? "",
            isPresented: isPresent($lists.pendingClearing),
            presenting: lists.pendingClearing
        ) { request in
            Button(request.confirmTitle, role: .destructive) { Task { await lists.confirmClearing(request) } }
        } message: { request in
            Text(request.message)
        }
        .alert("That didn’t work", isPresented: isPresent($lists.errorMessage), presenting: lists.errorMessage) { _ in
            Button("OK") {}
        } message: { Text($0) }
    }

    private var header: some View {
        VStack(spacing: 10) {
            SmartTiles(models: models)
            Picker("Show", selection: Bindable(models.navigation).sidebarSection) {
                ForEach(SidebarSection.allCases, id: \.self) { Text($0.title).tag($0) }
            }
            .pickerStyle(.segmented)
            .labelsHidden()
            .help("Lists or contexts")
            if rowCount > SidebarFilter.searchThreshold {
                SidebarSearchField(text: $query, prompt: section == .lists ? "Search lists" : "Search contexts")
            }
        }
        .padding(.horizontal, 10)
        .padding(.bottom, 6)
    }

    private var rows: some View {
        @Bindable var navigation = models.navigation
        return List(selection: $navigation.selection) {
            switch section {
            case .lists: listRows
            case .contexts: contextRows
            }
        }
        .overlay { noMatches }
    }

    /// Rows in the section shown, before the search.
    private var rowCount: Int {
        section == .lists ? models.lists.summaries.count : models.contexts.summaries.count
    }

    @ViewBuilder
    private var listRows: some View {
        let shown = SidebarFilter.lists(models.lists.summaries, matching: query)
        ForEach(shown, id: \.list.id) { summary in
            SidebarRow(title: summary.list.name, count: Int(summary.openCount)) { ListIcon(list: summary.list) }
                .tag(SidebarItem.list(summary.list.id))
                .contextMenu { menu(for: summary) }
        }
        // Only the whole sidebar order can be dragged, not a search's part of it.
        .onMove(perform: mover)
    }

    /// Nil while searching.
    private var mover: ((IndexSet, Int) -> Void)? {
        guard query.trimmed.isEmpty else { return nil }
        let lists = models.lists
        return { source, destination in
            Task { await lists.move(from: source, to: destination) }
        }
    }

    /// By name, with no manual order (D31). Settings renames and deletes them.
    @ViewBuilder
    private var contextRows: some View {
        let shown = SidebarFilter.contexts(models.contexts.summaries, matching: query)
        ForEach(shown, id: \.context.id) { summary in
            SidebarRow(title: summary.context.name, count: Int(summary.openCount)) { ContextIcon() }
                .tag(SidebarItem.context(summary.context.id))
        }
    }

    @ViewBuilder
    private var noMatches: some View {
        if !query.trimmed.isEmpty, rowCount > 0 {
            let none = section == .lists
                ? SidebarFilter.lists(models.lists.summaries, matching: query).isEmpty
                : SidebarFilter.contexts(models.contexts.summaries, matching: query).isEmpty
            if none {
                Text(section == .lists ? "No lists match “\(query.trimmed)”." : "No contexts match “\(query.trimmed)”.")
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding()
            }
        }
        if section == .contexts, models.contexts.summaries.isEmpty {
            Text("Type @name in a task to give it a context.")
                .font(.callout)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding()
        }
    }

    private var bottomBar: some View {
        HStack(spacing: 8) {
            Group {
                if section == .lists {
                    Button("New List", systemImage: "plus") { models.lists.startCreating() }
                        .help("New list (⇧⌘N)")
                } else {
                    Button("New Context", systemImage: "plus") { models.contexts.startCreating() }
                        .help("New context")
                }
            }
            .buttonStyle(.plain)
            .foregroundStyle(.secondary)
            Spacer(minLength: 8)
            if models.sync.isPaired {
                SyncDotButton(sync: models.sync, showsWords: true)
            }
        }
        .font(.system(size: 12))
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
    }

    @ViewBuilder
    private func menu(for summary: ListSummary) -> some View {
        Button("Edit List…") { models.lists.startEditing(summary.list) }
        clearCompletedMenu(for: summary.list)
        if !summary.list.isInbox {
            Divider()
            Button("Delete List…", role: .destructive) { models.lists.requestDeletion(summary) }
        }
    }

    /// D49: a checkmark on the list's current choice.
    private func clearCompletedMenu(for list: TaskList) -> some View {
        let lists = models.lists
        return Menu("Delete Completed Tasks") {
            ForEach(ClearCompleted.choices, id: \.self) { period in
                Toggle(ClearCompleted.menuTitle(period), isOn: Binding(
                    get: { list.clearCompleted == period },
                    set: { _ in Task { await lists.chooseClearCompleted(period, for: list) } }
                ))
            }
        }
    }

    private func deletionMessage(openCount: Int) -> String {
        switch openCount {
        case 0: "Its completed tasks are deleted too."
        case 1: "Its open task and any completed ones are deleted too."
        default: "Its \(openCount) open tasks and any completed ones are deleted too."
        }
    }
}

/// What the sidebar's picker shows.
enum SidebarSection: String, CaseIterable {
    case lists, contexts

    var title: String { self == .lists ? "Lists" : "Contexts" }
}

/// The sidebar's search (5.11): names that contain the text, ignoring case
/// and accents. A context's search ignores a leading `@`.
enum SidebarFilter {
    /// The field shows once a section has more rows than this (the handoff's ~15).
    static let searchThreshold = 15

    static func lists(_ summaries: [ListSummary], matching query: String) -> [ListSummary] {
        let text = query.trimmed
        guard !text.isEmpty else { return summaries }
        return summaries.filter { $0.list.name.localizedStandardContains(text) }
    }

    static func contexts(_ summaries: [ContextSummary], matching query: String) -> [ContextSummary] {
        var text = query.trimmed
        if text.hasPrefix("@") { text = String(text.dropFirst()) }
        guard !text.isEmpty else { return summaries }
        return summaries.filter { $0.context.name.localizedStandardContains(text) }
    }
}

/// A row: the icon, the name and the open count, right-aligned.
private struct SidebarRow<Icon: View>: View {
    let title: String
    let count: Int
    @ViewBuilder let icon: Icon

    var body: some View {
        Label {
            Text(title).lineLimit(1)
        } icon: {
            icon
        }
        .badge(count > 0 ? Text(count, format: .number).monospacedDigit() : nil)
    }
}

/// A context's row icon, in the contexts' purple.
private struct ContextIcon: View {
    @Environment(\.backgroundProminence) private var prominence

    var body: some View {
        Image(systemName: ViewIcon.context.symbol)
            .foregroundStyle(prominence == .increased ? .white : Color.context)
            .accessibilityHidden(true)
    }
}

/// A small search field over the sidebar's rows. Escape clears it.
private struct SidebarSearchField: View {
    @Binding var text: String
    let prompt: String

    var body: some View {
        HStack(spacing: 6) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
            TextField(prompt, text: $text, prompt: Text(prompt))
                .textFieldStyle(.plain)
                .labelsHidden()
                .onExitCommand { text = "" }
            if !text.isEmpty {
                Button { text = "" } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .help("Clear")
                .accessibilityLabel("Clear")
            }
        }
        .font(.system(size: 12))
        .padding(.horizontal, 8)
        .frame(height: 26)
        .background(.quinary, in: .rect(cornerRadius: 8))
    }
}

/// Today and Planned, side by side (the handoff): the symbol and count on
/// top, the name below, on a tint. The one shown has a stronger tint and an
/// edge. Each is a button, so Full Keyboard Access reaches it, and ⌘1 and
/// ⌘2 do the same.
private struct SmartTiles: View {
    let models: ReadyModels

    var body: some View {
        HStack(spacing: 6) {
            tile(.today, title: "Today", icon: .today, count: models.dateViews.todayCount)
            tile(.planned, title: "Planned", icon: .planned, count: models.dateViews.plannedCount)
        }
    }

    private func tile(_ item: SidebarItem, title: String, icon: ViewIcon, count: Int) -> some View {
        SmartTile(
            title: title, icon: icon, count: count,
            selected: models.navigation.selection == item && !models.search.isActive
        ) {
            models.perform(.go(item))
        }
    }
}

struct SmartTile: View {
    let title: String
    let icon: ViewIcon
    let count: Int
    let selected: Bool
    let action: () -> Void
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        Button(action: action) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(alignment: .firstTextBaseline) {
                    Image(systemName: icon.symbol)
                        .font(.system(size: 14, weight: .medium))
                        .foregroundStyle(icon.color)
                    Spacer(minLength: 4)
                    RollingCount(count)
                        .font(.title3.weight(.bold).monospacedDigit())
                }
                Spacer(minLength: 4)
                Text(title).font(.system(size: 12, weight: .semibold))
            }
            // The tint, lightened in dark mode and darkened in light, as the mockup's text.
            .foregroundStyle(icon.color.mix(with: scheme == .dark ? .white : .black, by: scheme == .dark ? 0.75 : 0.35))
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .frame(height: 62)
            .background(icon.color.opacity(selected ? 0.38 : 0.22), in: shape)
            .overlay { if selected { shape.strokeBorder(icon.color, lineWidth: 1.5) } }
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .help("\(title) (\(title == "Today" ? "⌘1" : "⌘2"))")
        .accessibilityLabel(title)
        .accessibilityValue(count == 1 ? "1 task" : "\(count) tasks")
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}
