import MarkdownUI
import SwiftUI

/// Markdown notes, edited as plain text with a live preview on the right
/// (spec, Features › Tasks). In a narrow inspector the preview goes under the
/// editor instead. Links open in the browser; `- [ ]` draws a box that can't
/// be ticked, because notes aren't sub-tasks.
struct NotesEditor: View {
    let model: InspectorModel
    @FocusState private var focused: Bool

    var body: some View {
        ViewThatFits(in: .horizontal) {
            // A fixed ideal width, so the choice depends on the inspector's
            // width and not on the text: typing a long line can't flip it.
            HStack(alignment: .top, spacing: 12) {
                editor.frame(minWidth: 150, idealWidth: 150, maxWidth: .infinity)
                Divider()
                preview.frame(minWidth: 150, idealWidth: 150, maxWidth: .infinity)
            }
            VStack(alignment: .leading, spacing: 12) {
                editor
                Divider()
                preview
            }
        }
    }

    private var editor: some View {
        TextEditor(text: Binding(get: { model.notes }, set: { model.editNotes($0) }))
            .font(.body)
            .scrollContentBackground(.hidden)
            .frame(minHeight: 140, maxHeight: .infinity)
            .focused($focused)
            .onChange(of: focused) { _, isFocused in
                if !isFocused { Task { await model.saveNotes() } }
            }
            .overlay(alignment: .topLeading) {
                if model.notes.isEmpty {
                    Text("Notes in markdown")
                        .foregroundStyle(.tertiary)
                        .padding(.leading, 5)
                        .allowsHitTesting(false)
                }
            }
            .accessibilityLabel("Notes")
    }

    private var preview: some View {
        Group {
            if model.notes.trimmed.isEmpty {
                Text("Preview")
                    .foregroundStyle(.tertiary)
            } else {
                Markdown(model.notes)
                    .markdownTheme(.basic)
                    .textSelection(.enabled)
            }
        }
        .frame(maxWidth: .infinity, alignment: .topLeading)
        .environment(\.openURL, OpenURLAction(handler: NotesLinks.open))
        .accessibilityLabel("Notes preview")
    }
}

/// What a link in the notes may open. Web and mail links go to their apps;
/// anything else, such as `file:` or another app's scheme, does nothing.
enum NotesLinks {
    static let schemes: Set<String> = ["http", "https", "mailto"]

    static func open(_ url: URL) -> OpenURLAction.Result {
        guard let scheme = url.scheme?.lowercased(), schemes.contains(scheme) else { return .discarded }
        return .systemAction
    }
}
