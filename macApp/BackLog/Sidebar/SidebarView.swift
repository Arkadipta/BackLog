import BackLogCore
import SwiftUI

/// Today, Planned, Calendar, the lists, then the contexts (D31). `List` in a
/// split view's sidebar brings the translucent material and the selection style.
struct SidebarView: View {
    let models: ReadyModels

    var body: some View {
        @Bindable var navigation = models.navigation
        @Bindable var lists = models.lists
        List(selection: $navigation.selection) {
            Section {
                row("Today", "sun.max", .accentColor, count: models.dateViews.todayCount)
                    .tag(SidebarItem.today)
                row("Planned", "calendar.badge.clock", .accentColor, count: models.dateViews.plannedCount)
                    .tag(SidebarItem.planned)
                row("Calendar", "calendar", .accentColor, count: 0)
                    .tag(SidebarItem.calendar)
            }
            Section("Lists") {
                ForEach(lists.summaries, id: \.list.id) { summary in
                    row(summary.list.name, summary.list.symbolName, summary.list.color.color, count: Int(summary.openCount))
                        .tag(SidebarItem.list(summary.list.id))
                        .contextMenu { menu(for: summary) }
                }
                .onMove { source, destination in
                    Task { await lists.move(from: source, to: destination) }
                }
            }
            // By name, with no manual order (D31). Settings renames and deletes them.
            if !models.contexts.summaries.isEmpty {
                Section("Contexts") {
                    ForEach(models.contexts.summaries, id: \.context.id) { summary in
                        row(summary.context.name, "at", QuickAddChip.Tint.context.color, count: Int(summary.openCount))
                            .tag(SidebarItem.context(summary.context.id))
                    }
                }
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            HStack(spacing: 0) {
                Button("New List", systemImage: "plus") { lists.startCreating() }
                    .buttonStyle(.plain)
                    .foregroundStyle(.secondary)
                Spacer(minLength: 8)
                if models.sync.isPaired {
                    SyncDotButton(sync: models.sync).padding(.trailing, -6)
                }
            }
            .padding(12)
        }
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
        .alert("That didn’t work", isPresented: isPresent($lists.errorMessage), presenting: lists.errorMessage) { _ in
            Button("OK") {}
        } message: { Text($0) }
    }

    private func row(_ title: String, _ symbol: String, _ color: Color, count: Int) -> some View {
        Label {
            Text(title).lineLimit(1)
        } icon: {
            Image(systemName: symbol).foregroundStyle(color)
        }
        .badge(count > 0 ? Text(count, format: .number).monospacedDigit() : nil)
    }

    @ViewBuilder
    private func menu(for summary: ListSummary) -> some View {
        Button("Edit List…") { models.lists.startEditing(summary.list) }
        if !summary.list.isInbox {
            Divider()
            Button("Delete List…", role: .destructive) { models.lists.requestDeletion(summary) }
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
