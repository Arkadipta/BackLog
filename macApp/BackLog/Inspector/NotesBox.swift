import MarkdownUI
import SwiftUI

/// The inspector's Notes group (5.12): markdown, edited as plain text, or
/// shown rendered, with an Edit / Preview switch (spec, Features › Tasks).
/// Links open in the browser; `- [ ]` draws a box that can't be ticked,
/// because notes aren't sub-tasks. The group takes the panel's spare height.
struct NotesBox: View {
    @Bindable var model: InspectorModel
    @FocusState private var focused: Bool

    var body: some View {
        InspectorBox {
            HStack {
                InspectorHeading("Notes")
                Spacer()
                Picker("Notes", selection: $model.notesPreviewing) {
                    Text("Edit").tag(false)
                    Text("Preview").tag(true)
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                .controlSize(.small)
                .fixedSize()
                .help("Edit the markdown, or see it rendered")
            }
            if model.notesPreviewing { preview } else { editor }
        }
    }

    private var editor: some View {
        TextEditor(text: Binding(get: { model.notes }, set: { model.editNotes($0) }))
            .font(.body)
            .scrollContentBackground(.hidden)
            // Its natural height in the scrolling panel; the group gives it
            // the spare height, and long notes scroll inside it.
            .frame(minHeight: 120, idealHeight: 120, maxHeight: .infinity)
            .padding(.horizontal, -5)
            .focused($focused)
            .onChange(of: focused) { _, isFocused in
                if !isFocused { Task { await model.saveNotes() } }
            }
            .overlay(alignment: .topLeading) {
                if model.notes.isEmpty {
                    Text("Notes in markdown")
                        .foregroundStyle(.tertiary)
                        .allowsHitTesting(false)
                }
            }
            .accessibilityLabel("Notes")
    }

    private var preview: some View {
        Group {
            if model.notes.trimmed.isEmpty {
                Text("No notes")
                    .foregroundStyle(.tertiary)
            } else {
                Markdown(model.notes)
                    .markdownTheme(.basic)
                    .textSelection(.enabled)
            }
        }
        .frame(maxWidth: .infinity, minHeight: 120, alignment: .topLeading)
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
