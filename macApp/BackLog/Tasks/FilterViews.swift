import BackLogCore
import SwiftUI

/*
 * A list's filter on the Mac (5.13, D41, D43): the toolbar's popover, the
 * quick status chips and removable capsules beside the title, and the row a
 * filter that matches nothing leaves. The rules are the shared `TaskFilter`'s,
 * as Android's sheet applies them; `TaskListModel` keeps it per list.
 */

/// The Filter popover (the handoff's, with D43's Due group). It edits a
/// copy: "Show N tasks" applies it, Cancel or Escape leaves the list's
/// filter as it was. Reset clears the copy, so Reset then Show takes the
/// filter off.
struct FilterPopover: View {
    static let width: CGFloat = 340

    let models: ReadyModels
    let contents: ListContents
    @State private var draft: TaskFilter
    @State private var query = ""

    /// `draft` and `query` are for previews; the popover starts from the list's filter.
    init(models: ReadyModels, contents: ListContents, draft: TaskFilter? = nil, query: String = "") {
        self.models = models
        self.contents = contents
        _draft = State(initialValue: draft ?? models.taskList.filter)
        _query = State(initialValue: query)
    }

    var body: some View {
        let count = models.taskList.shownCount(for: draft)
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("Filter \(contents.list.name)")
                    .font(.system(size: 13, weight: .bold))
                    .lineLimit(1)
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: 8)
                Button("Reset") { draft = TaskFilter.companion.NONE }
                    .buttonStyle(.plain)
                    .font(.system(size: 12))
                    .foregroundStyle(draft.isOn ? AnyShapeStyle(.tint) : AnyShapeStyle(.tertiary))
                    .disabled(!draft.isOn)
                    .help("Clear every group")
            }
            // D33: a list with only TODO and DONE shows no status UI.
            if contents.usesStatuses {
                GroupLabel(title: "Status", note: statusNote)
                FlowLayout(spacing: 6) {
                    ForEach(contents.statusesByCategory, id: \.id) { status in
                        StatusToggle(status: status, isOn: draft.statusIds.contains(status.id)) {
                            draft = draft.togglingStatus(statusId: status.id)
                        }
                    }
                }
            }
            GroupLabel(title: "Priority")
            Picker("Priority", selection: priority) {
                Text("Any").tag(Priority?.none)
                ForEach(FilterChoices.priorities, id: \.self) { priority in
                    Text(priority.title).tag(Priority?.some(priority))
                }
            }
            .pickerStyle(.segmented)
            .labelsHidden()
            // Android's options (D43). Five segments don't fit 340 pt, so
            // they're chips, one at a time; clicking the chosen one is Any.
            GroupLabel(title: "Due", note: draft.due == nil ? "Any" : nil)
            FlowLayout(spacing: 6) {
                ForEach(DueFilter.allCases, id: \.self) { due in
                    OptionToggle(title: due.label, isOn: draft.due == due) {
                        draft = draft.withDue(due: draft.due == due ? nil : due)
                    }
                }
            }
            GroupLabel(title: "Context")
            ContextGroup(models: models, draft: $draft, query: $query)
            HStack(spacing: 8) {
                Spacer()
                Button("Cancel", action: close)
                    .keyboardShortcut(.cancelAction)
                    .buttonStyle(.glass)
                Button(count == 1 ? "Show 1 task" : "Show \(count) tasks", action: show)
                    .keyboardShortcut(.defaultAction)
                    .buttonStyle(.glassProminent)
            }
            .controlSize(.large)
            .padding(.top, 4)
        }
        .padding(16)
        .frame(width: Self.width)
    }

    /// The Status label's right side: Any, or how many are chosen.
    private var statusNote: String {
        let chosen = draft.statusIds.count
        return chosen == 0 ? "Any" : "\(chosen) chosen"
    }

    private var priority: Binding<Priority?> {
        Binding(get: { draft.priority }, set: { draft = draft.withPriority(priority: $0) })
    }

    private func show() {
        models.taskList.setFilter(draft)
        close()
    }

    private func close() {
        models.navigation.showsFilter = false
        models.navigation.wantsListFocus = true
    }
}

/// The fixed options, in the popover's and the capsules' words.
enum FilterChoices {
    /// The Priority group (D43): Any, then lowest first, as the handoff draws it.
    static let priorities: [Priority] = [.low, .medium, .high]
}

extension Priority {
    /// The filter's word for it.
    var title: String {
        switch self {
        case .none: "None"
        case .low: "Low"
        case .medium: "Medium"
        case .high: "High"
        }
    }
}

extension ListContents {
    /// Whether the list shows status UI: it uses more than TODO and DONE (D33).
    var usesStatuses: Bool { statuses.contains { !$0.isBuiltIn } }

    /// The list's statuses, in category order (Open, Active, Stalled, Done,
    /// Cancelled), each category in the list's order.
    var statusesByCategory: [TaskStatus] {
        let order = StatusCategory.allCases
        return statuses.enumerated()
            .sorted { a, b in
                let (x, y) = (order.firstIndex(of: a.element.category) ?? 0, order.firstIndex(of: b.element.category) ?? 0)
                return x == y ? a.offset < b.offset : x < y
            }
            .map(\.element)
    }
}

/// A group's name, 11 pt semibold, with a note on the right.
private struct GroupLabel: View {
    let title: String
    var note: String?

    var body: some View {
        HStack {
            Text(title)
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(.secondary)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            if let note {
                Text(note).font(.system(size: 11)).foregroundStyle(.tertiary)
            }
        }
        .padding(.top, 2)
    }
}

/// A Due option: a capsule like a status's, without a glyph.
private struct OptionToggle: View {
    let title: String
    let isOn: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 12, weight: isOn ? .semibold : .regular))
                .lineLimit(1)
                .padding(.horizontal, 10)
                .frame(height: 24)
                .background(isOn ? AnyShapeStyle(Color.accentColor.opacity(0.22)) : AnyShapeStyle(.quinary), in: .capsule)
                .overlay {
                    Capsule().strokeBorder(isOn ? AnyShapeStyle(Color.accentColor) : AnyShapeStyle(.separator), lineWidth: 1)
                }
                .contentShape(.capsule)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}

/// A status in the popover: its glyph and name, chosen or not. Any number
/// of them wrap in a `FlowLayout`.
private struct StatusToggle: View {
    let status: TaskStatus
    let isOn: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 5) {
                StatusGlyph(category: status.category, size: StatusGlyph.chip)
                Text(status.name)
                    .font(.system(size: 12, weight: isOn ? .semibold : .regular))
                    .lineLimit(1)
            }
            .padding(.leading, 7)
            .padding(.trailing, 9)
            .frame(height: 24)
            .background(isOn ? AnyShapeStyle(Color.accentColor.opacity(0.22)) : AnyShapeStyle(.quinary), in: .capsule)
            .overlay {
                Capsule().strokeBorder(isOn ? AnyShapeStyle(Color.accentColor) : AnyShapeStyle(.separator), lineWidth: 1)
            }
            .contentShape(.capsule)
        }
        .buttonStyle(.plain)
        .help("\(status.name) (\(status.category.title))")
        .accessibilityLabel(status.name)
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}

/// The Context group: a search field over every context, and as chips the
/// chosen ones and up to 8 others (D41): those the list's tasks carry, or
/// those whose name has the typed text. Never every context.
private struct ContextGroup: View {
    let models: ReadyModels
    @Binding var draft: TaskFilter
    @Binding var query: String

    var body: some View {
        if models.contexts.summaries.isEmpty {
            Text("No contexts yet. Type @ in quick add to tag a task with one.")
                .font(.system(size: 12))
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        } else {
            let choices = models.taskList.contextChoices(for: draft, query: query)
            HStack(spacing: 6) {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 12))
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)
                TextField("Search contexts", text: $query, prompt: Text("Search contexts"))
                    .textFieldStyle(.plain)
                    .font(.system(size: 12))
                    .accessibilityLabel("Search contexts")
            }
            .padding(.horizontal, 8)
            .frame(height: 28)
            .background(.quinary, in: .rect(cornerRadius: 8))
            .overlay { RoundedRectangle(cornerRadius: 8).strokeBorder(.separator) }
            if !choices.shown.isEmpty {
                FlowLayout(spacing: 6) {
                    ForEach(choices.shown, id: \.id) { context in
                        ContextToggle(name: context.name, isOn: draft.contextIds.contains(context.id)) {
                            draft = draft.togglingContext(contextId: context.id)
                        }
                    }
                }
            }
            if let note = note(choices) {
                Text(note)
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private func note(_ choices: ContextChoices) -> String? {
        let text = query.trimmingCharacters(in: .whitespaces)
        if choices.more > 0 { return "\(choices.more) more. Keep typing to narrow them down." }
        if !text.isEmpty, choices.shown.count == draft.contextIds.count { return "No context matches “\(text)”." }
        return nil
    }
}

/// A context in the popover: a purple capsule, ticked when chosen.
private struct ContextToggle: View {
    let name: String
    let isOn: Bool
    let action: () -> Void
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Button(action: action) {
            HStack(spacing: 4) {
                if isOn {
                    Image(systemName: "checkmark").font(.system(size: 9, weight: .bold))
                }
                Text("@" + name)
                    .font(.system(size: 12, weight: isOn ? .semibold : .regular))
                    .lineLimit(1)
                    .truncationMode(.middle)
            }
            .foregroundStyle(Color.context.chipText(scheme))
            .padding(.horizontal, 8)
            .frame(height: 22)
            .background(Color.context.opacity(isOn ? 0.32 : ListColor.fillOpacity), in: .capsule)
            .overlay { if isOn { Capsule().strokeBorder(Color.context, lineWidth: 1) } }
            .contentShape(.capsule)
        }
        .buttonStyle(.plain)
        .frame(maxWidth: 200, alignment: .leading)
        .fixedSize()
        .accessibilityLabel("@" + name)
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}

// MARK: - Beside the title

/// Right of a list's title (D41, D43): the quick status chips, in lists
/// that use more than TODO and DONE, and a removable capsule for each group
/// that's on. Too wide for the room left, they scroll sideways.
struct TitleFilterBar: View {
    let models: ReadyModels
    let contents: ListContents
    /// Right of the title, at its natural width; else under it, where a
    /// row too wide for the list scrolls sideways.
    var beside = true

    var body: some View {
        let filter = models.taskList.filter
        let sort = models.taskList.sort
        let quick = contents.statuses.filter { !$0.isBuiltIn }
        if !quick.isEmpty || filter.isOn || !sort.isManual {
            VStack(alignment: beside ? .trailing : .leading, spacing: 8) {
                if !quick.isEmpty {
                    let chips = QuickStatusChips(statuses: quick, filter: filter) { models.taskList.setFilter($0) }
                    if beside {
                        chips
                    } else {
                        ScrollView(.horizontal) { chips.padding(.vertical, 1) }.scrollIndicators(.never)
                    }
                }
                if filter.isOn || !sort.isManual { capsules(filter, sort: sort) }
            }
        }
    }

    /// Wraps under the title; beside it, the bar's at its full width anyway.
    /// The sort's capsule (5.20) comes last: × goes back to manual order.
    private func capsules(_ filter: TaskFilter, sort: TaskSort) -> some View {
        FlowLayout(spacing: 6) {
            ForEach(filter.groups, id: \.self) { group in
                FilterCapsule(text: capsuleText(group, filter: filter)) {
                    models.taskList.setFilter(filter.without(group: group))
                }
            }
            if let summary = sort.summary {
                FilterCapsule(text: summary, removeHelp: "Back to the list’s own order") {
                    models.taskList.setSort(TaskSort.companion.MANUAL)
                }
            }
        }
    }

    /// "Priority: High", "Due: This week", "Status: ONGOING, WAITING", "@home".
    private func capsuleText(_ group: FilterGroup, filter: TaskFilter) -> String {
        switch group {
        case .status:
            let names = contents.statusesByCategory.filter { filter.statusIds.contains($0.id) }.map(\.name)
            return "Status: " + (names.count > 2 ? "\(names.count) chosen" : names.joined(separator: ", "))
        case .priority:
            return "Priority: " + (filter.priority?.title ?? "")
        case .due:
            return "Due: " + (filter.due?.label ?? "")
        case .context:
            let names = models.contexts.summaries.map(\.context).filter { filter.contextIds.contains($0.id) }.map { "@" + $0.name }
            return names.count > 2 ? "\(names.count) contexts" : names.joined(separator: ", ")
        }
    }
}

/// All plus the list's statuses other than TODO and DONE (D41). A click
/// chooses that status alone; clicking the only chosen one, or All, goes
/// back to every status.
struct QuickStatusChips: View {
    let statuses: [TaskStatus]
    let filter: TaskFilter
    let onChange: (TaskFilter) -> Void

    var body: some View {
        HStack(spacing: 6) {
            QuickChip(title: "All", category: nil, isOn: filter.statusIds.isEmpty) {
                onChange(filter.withQuickStatus(statusId: nil))
            }
            ForEach(statuses, id: \.id) { status in
                QuickChip(title: status.name, category: status.category, isOn: filter.statusIds.contains(status.id)) {
                    onChange(filter.withQuickStatus(statusId: status.id))
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Show statuses")
    }
}

private struct QuickChip: View {
    let title: String
    let category: StatusCategory?
    let isOn: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 5) {
                if let category {
                    StatusGlyph(category: category, size: StatusGlyph.chip, tint: isOn ? .white : nil)
                }
                Text(title)
                    .font(.system(size: 12, weight: isOn ? .semibold : .regular))
                    .lineLimit(1)
            }
            .foregroundStyle(isOn ? AnyShapeStyle(.white) : AnyShapeStyle(.primary))
            .padding(.leading, category == nil ? 10 : 7)
            .padding(.trailing, 10)
            .frame(height: 24)
            .background(isOn ? AnyShapeStyle(Color.accentColor) : AnyShapeStyle(.quinary), in: .capsule)
            .contentShape(.capsule)
        }
        .buttonStyle(.plain)
        .fixedSize()
        .accessibilityLabel(title)
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}

/// An active group, "Priority: High ×": the × takes that group off.
private struct FilterCapsule: View {
    let text: String
    var removeHelp = "Remove this part of the filter"
    let remove: () -> Void
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        HStack(spacing: 6) {
            Text(text)
                .font(.system(size: 12, weight: .semibold))
                .lineLimit(1)
                .truncationMode(.tail)
                .frame(maxWidth: 220, alignment: .leading)
                .fixedSize()
            Button(action: remove) {
                Image(systemName: "xmark")
                    .font(.system(size: 8, weight: .heavy))
                    .frame(width: 18, height: 18)
                    .background(.primary.opacity(0.12), in: .circle)
                    .contentShape(.circle)
            }
            .buttonStyle(.plain)
            .help(removeHelp)
            .accessibilityLabel("Remove \(text)")
        }
        .foregroundStyle(Color.accentColor.chipText(scheme))
        .padding(.leading, 10)
        .padding(.trailing, 4)
        .frame(height: 26)
        .background(Color.accentColor.opacity(ListColor.fillOpacity), in: .capsule)
        .accessibilityElement(children: .contain)
    }
}

/// Under the title when the filter leaves no open rows (D41): says so and
/// offers to clear it.
struct FilteredEmptyRow: View {
    /// Whether completed tasks match, though no open one does.
    let completedMatch: Bool
    let clear: () -> Void

    var body: some View {
        VStack(spacing: 8) {
            Image(systemName: "line.3.horizontal.decrease.circle")
                .font(.system(size: 28))
                .foregroundStyle(.tertiary)
                .accessibilityHidden(true)
            Text(completedMatch ? "No open tasks match the filter" : "No tasks match the filter")
                .font(.system(size: 13, weight: .semibold))
            Button("Clear Filter", action: clear)
                .buttonStyle(.glass)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 24)
    }
}

#if DEBUG
/// The popover's content on its own (5.13), for previews and
/// `FilterTests`, which draw it in both appearances: a popover is a window
/// of its own, which the main window's previews can't draw.
enum FilterPopoverPreviewKind: String, CaseIterable {
    /// The Inbox's few statuses, ONGOING and High chosen.
    case inbox
    /// Work's 12 statuses, three chosen, and a context.
    case manyStatuses
    /// Personal: TODO and DONE only, so no Status group.
    case twoStatuses
    /// "e" typed in the context search: more match than it shows.
    case contextSearch
}

struct FilterPopoverPreview: View {
    let kind: FilterPopoverPreviewKind

    var body: some View {
        WithPreviewModels { models in
            FilterPopoverPreviewContent(kind: kind, models: models)
        }
    }
}

private struct FilterPopoverPreviewContent: View {
    let kind: FilterPopoverPreviewKind
    let models: ReadyModels
    @State private var ready: (contents: ListContents, draft: TaskFilter)?

    var body: some View {
        Group {
            if let ready {
                FilterPopover(
                    models: models, contents: ready.contents, draft: ready.draft,
                    query: kind == .contextSearch ? "e" : ""
                )
                .background(.regularMaterial)
            } else {
                ProgressView().frame(width: FilterPopover.width, height: 300)
            }
        }
        .task { ready = await PreviewModels.load(kind, in: models) }
    }
}

extension PreviewModels {
    /// Shows the preview's list and returns it with the popover's draft.
    static func load(_ kind: FilterPopoverPreviewKind, in models: ReadyModels) async -> (contents: ListContents, draft: TaskFilter)? {
        let name = switch kind {
        case .inbox, .contextSearch: "Inbox"
        case .manyStatuses: "Work"
        case .twoStatuses: "Personal"
        }
        for _ in 0..<200 where models.lists.lists.count < PreviewData.lists.count || models.contexts.summaries.isEmpty {
            try? await Task.sleep(for: .milliseconds(10))
        }
        guard let list = models.lists.lists.first(where: { $0.name == name }) else { return nil }
        models.navigation.go(to: .list(list.id))
        models.taskList.show(list.id)
        for _ in 0..<200 where models.taskList.contents?.list.id != list.id || models.dateViews.filterDays == nil {
            try? await Task.sleep(for: .milliseconds(10))
        }
        guard let contents = models.taskList.contents else { return nil }
        func statuses(_ names: String...) -> Set<String> {
            Set(contents.statuses.filter { names.contains($0.name) }.map(\.id))
        }
        let office = Set(models.contexts.summaries.filter { $0.context.name == "office" }.map(\.context.id))
        let draft = switch kind {
        case .inbox: TaskFilter(statusIds: statuses("ONGOING"), due: nil, contextIds: [], priority: .high)
        case .manyStatuses:
            TaskFilter(statusIds: statuses("ONGOING", "REVIEW", "BLOCKED"), due: .thisWeek, contextIds: office, priority: nil)
        case .twoStatuses: TaskFilter(statusIds: [], due: .overdue, contextIds: [], priority: nil)
        case .contextSearch: TaskFilter(statusIds: [], due: nil, contextIds: office, priority: nil)
        }
        return (contents, draft)
    }
}

#Preview("Filter: Inbox") { FilterPopoverPreview(kind: .inbox) }
#Preview("Filter: 12 statuses") { FilterPopoverPreview(kind: .manyStatuses) }
#Preview("Filter: TODO and DONE only") { FilterPopoverPreview(kind: .twoStatuses) }
#Preview("Filter: context search") { FilterPopoverPreview(kind: .contextSearch) }
#endif
