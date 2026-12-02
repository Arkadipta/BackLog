import BackLogCore
import SwiftUI

/// Search results in the middle column. Up and Down move the selection from
/// the field, Return opens the selected result in its list, and Escape goes
/// back to the view search replaced.
struct SearchView: View {
    let models: ReadyModels
    @FocusState private var fieldFocused: Bool

    var body: some View {
        @Bindable var search = models.search
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
                TextField("Search titles and notes", text: $search.query)
                    .textFieldStyle(.plain)
                    .font(.title3)
                    .focused($fieldFocused)
                    .onSubmit(openSelected)
                    .onKeyPress(.downArrow) { search.moveSelection(by: 1); return .handled }
                    .onKeyPress(.upArrow) { search.moveSelection(by: -1); return .handled }
                if !search.query.isEmpty {
                    Button { search.query = "" } label: {
                        Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .help("Clear")
                }
                Button("Done") { search.end() }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            Divider()
            List(selection: $search.selectedId) {
                ForEach(search.hits, id: \.task.id) { hit in
                    SearchHitRow(hit: hit, models: models)
                }
            }
            .listStyle(.inset)
            .contextMenu(forSelectionType: String.self) { _ in
            } primaryAction: { _ in
                openSelected()
            }
            .overlay { emptyState }
        }
        .onExitCommand { search.end() }
        .navigationTitle("Search")
        .onChange(of: search.focusRequest, initial: true) { fieldFocused = true }
    }

    @ViewBuilder
    private var emptyState: some View {
        let search = models.search
        if search.hits.isEmpty {
            if search.query.trimmed.isEmpty {
                ContentUnavailableView("Search all lists", systemImage: "magnifyingglass",
                                       description: Text("Titles and notes, by the start of each word."))
            } else {
                ContentUnavailableView.search(text: search.query)
            }
        }
    }

    private func openSelected() {
        guard let hit = models.search.selectedHit else { return }
        models.open(hit.task)
    }
}

private struct SearchHitRow: View {
    let hit: SearchHit
    let models: ReadyModels

    var body: some View {
        let task = hit.task
        let list = models.lists.list(task.listId)
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Image(systemName: task.isCompleted ? "checkmark.circle.fill" : "circle")
                .foregroundStyle(list?.color.color ?? .secondary)
                .accessibilityLabel(task.isCompleted ? "Done" : "Open")
            VStack(alignment: .leading, spacing: 2) {
                Text(Highlights.text(task.title, hit.titleHighlights))
                    .strikethrough(task.isCompleted)
                    .lineLimit(1)
                if let snippet = hit.notesSnippet {
                    Text(Highlights.text(snippet.text, snippet.highlights))
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
                HStack(spacing: 6) {
                    if let list {
                        Label(list.name, systemImage: list.symbolName)
                    }
                    if task.isSubtask {
                        Text("Sub-task")
                    }
                }
                .font(.caption)
                .foregroundStyle(.secondary)
            }
            Spacer(minLength: 8)
            DueChip(item: task, today: models.dateViews.currentDate)
        }
        .padding(.vertical, 4)
    }
}

/// Matched words, in bold on a tint.
enum Highlights {
    static func text(_ text: String, _ spans: [TextSpan]) -> AttributedString {
        var result = AttributedString(text)
        for span in spans {
            let utf16 = NSRange(location: Int(span.start), length: Int(span.end - span.start))
            guard let range = Range(utf16, in: text), let attributed = Range(range, in: result) else { continue }
            result[attributed].inlinePresentationIntent = .stronglyEmphasized
            result[attributed].backgroundColor = Color.yellow.opacity(0.3)
        }
        return result
    }
}
