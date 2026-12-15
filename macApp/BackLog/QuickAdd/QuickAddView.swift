import AppKit
import BackLogCore
import SwiftUI

/// The quick-add panel's content (5.14): the field, its chips, a status
/// line and the keys, on a glass card with 26 pt corners.
struct QuickAddView: View {
    let model: QuickAddModel
    let onKey: (QuickAddKey) -> Void

    static let width: CGFloat = 680
    static let cornerRadius: CGFloat = 26
    private static let inset: CGFloat = 20

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            QuickAddEditor(model: model, metrics: .panel, onKey: onKey)
            // Edge to edge, as the handoff draws it.
            Divider()
                .padding(.horizontal, -Self.inset)
                .padding(.top, 2)
            KeyHints()
        }
        .padding(.top, 18)
        .padding(.horizontal, Self.inset)
        .padding(.bottom, 14)
        .frame(width: Self.width)
        // The panel draws the shadow, around the glass (`QuickAddPanel`).
        .glassEffect(.regular, in: .rect(cornerRadius: Self.cornerRadius))
        .fixedSize(horizontal: false, vertical: true)
    }
}

/// The field, its chips and the status line: the panel's, the menu bar
/// window's at a smaller size, and the task add fields' in a list (2.8).
struct QuickAddEditor: View {
    let model: QuickAddModel
    let metrics: QuickAddField.Metrics
    /// The hint in the empty field. The panel and the menu bar show one of
    /// `QuickAddHints`, which changes each time they open.
    var prompt: String?
    let onKey: (QuickAddKey) -> Void
    /// A row's field lost the keyboard.
    var onBlur: () -> Void = {}
    @State private var fieldHeight: CGFloat?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let display = model.display
        let chips = display.chips
        // A row's field files into the list it's in, whose rows show their
        // statuses; the panel and the menu bar say which status a task gets.
        let status = metrics.inRow || model.text.isEmpty ? nil : display.status
        let size = metrics.font.pointSize
        let gap = (size * 0.64).rounded()
        let iconWidth = metrics.inRow ? AddField.iconWidth + AddField.spacing : size + gap
        VStack(alignment: .leading, spacing: metrics.inRow ? 6 : gap) {
            // The field has no baseline SwiftUI can see, so both align at the
            // top, the icon centred on the first line.
            HStack(alignment: .top, spacing: 0) {
                icon(list: display.list)
                    .frame(width: iconWidth, height: metrics.lineHeight, alignment: .leading)
                    .accessibilityHidden(true)
                QuickAddField(
                    metrics: metrics,
                    text: model.text,
                    chips: chips,
                    height: Binding(get: { fieldHeight ?? metrics.lineHeight }, set: { fieldHeight = $0 }),
                    onChange: { text, edit in model.update(text: text, edit: edit) },
                    onKey: onKey,
                    onBackspace: { model.revertChip(endingAt: $0) },
                    onBlur: onBlur,
                    suggestion: model.suggestion,
                    onCaret: { model.select(caret: $0) },
                    onDismissSuggestion: { model.dismissSuggestion() }
                )
                .frame(height: fieldHeight ?? metrics.lineHeight)
                .overlay(alignment: .topLeading) {
                    if model.text.isEmpty {
                        Text(prompt ?? model.hint)
                            .font(Font(metrics.font as CTFont))
                            .foregroundStyle(.tertiary)
                            .lineLimit(1)
                            .allowsHitTesting(false)
                            .accessibilityHidden(true)
                    }
                }
            }
            if !chips.isEmpty || status != nil {
                FlowLayout(spacing: 6) {
                    ForEach(chips) { chip in
                        ChipView(chip: chip, style: metrics.chips)
                            .transition(chipTransition)
                    }
                    if let status {
                        ChipView(label: "Status: " + status.name, style: metrics.chips)
                            .transition(chipTransition)
                    }
                }
                .padding(.leading, iconWidth)
                .animation(chipAnimation, value: chips.map(\.id) + [status?.id ?? ""])
            }
            StatusLine(model: model, onKey: onKey)
                .font(metrics.inRow ? .caption : .callout)
                .padding(.leading, iconWidth)
        }
    }

    /// The panel's and the menu bar's Open glyph, in the colour of the list
    /// the task would go to (5.14); a row's plain plus, under the checkboxes.
    @ViewBuilder private func icon(list: TaskList?) -> some View {
        if metrics.inRow {
            AddField.icon.frame(width: AddField.iconWidth, alignment: .center)
        } else {
            StatusGlyph(category: .open, size: metrics.font.pointSize, tint: list?.color.color ?? .accentColor)
        }
    }

    private var chipTransition: AnyTransition {
        reduceMotion ? .opacity : .scale(scale: 0.6).combined(with: .opacity)
    }

    /// Chips pop in on a spring as tokens are recognised; a fade with Reduce Motion.
    private var chipAnimation: Animation {
        reduceMotion ? .easeInOut(duration: 0.15) : .spring(response: 0.3, dampingFraction: 0.62)
    }
}

/// A chip's size: the panel's are the handoff's 24 pt with 12 pt text; a
/// row's are a row's `MetaChip`s (5.10), and the menu bar's sit between.
struct QuickAddChipStyle {
    let height: CGFloat
    let cornerRadius: CGFloat
    let fontSize: CGFloat
    let padding: CGFloat

    static let panel = QuickAddChipStyle(height: 24, cornerRadius: 7, fontSize: 12, padding: 9)
    static let menuBar = QuickAddChipStyle(height: 22, cornerRadius: 6, fontSize: 11.5, padding: 8)
    static let row = QuickAddChipStyle(height: 20, cornerRadius: 6, fontSize: 11, padding: 7)
}

/// One chip: a token's value in its colour on a fill of that colour, as a
/// row's chips are drawn, or a plain one (notes, the status).
private struct ChipView: View {
    let label: String
    var symbol: String?
    /// Nil is plain.
    var tint: Color?
    var strong = false
    let style: QuickAddChipStyle
    @Environment(\.colorScheme) private var scheme

    init(label: String, symbol: String? = nil, tint: Color? = nil, strong: Bool = false, style: QuickAddChipStyle) {
        self.label = label
        self.symbol = symbol
        self.tint = tint
        self.strong = strong
        self.style = style
    }

    init(chip: QuickAddChip, style: QuickAddChipStyle) {
        self.init(
            label: chip.label, symbol: chip.symbol, tint: chip.tint == .notes ? nil : chip.tint.color,
            strong: chip.tint == .priority, style: style
        )
    }

    var body: some View {
        HStack(spacing: (style.fontSize * 0.4).rounded()) {
            if let symbol {
                Image(systemName: symbol).font(.system(size: style.fontSize - 1, weight: .semibold))
            }
            Text(label)
                .font(.system(size: style.fontSize, weight: strong ? .semibold : .regular).monospacedDigit())
                .lineLimit(1)
        }
        .foregroundStyle(tint.map { AnyShapeStyle($0.chipText(scheme)) } ?? AnyShapeStyle(.secondary))
        .padding(.horizontal, style.padding)
        .frame(height: style.height)
        .background(
            tint.map { AnyShapeStyle($0.opacity(ListColor.fillOpacity)) } ?? AnyShapeStyle(.quaternary),
            in: .rect(cornerRadius: style.cornerRadius)
        )
    }
}

/// What the last save did, why it couldn't, or the "Create list" offer.
private struct StatusLine: View {
    let model: QuickAddModel
    let onKey: (QuickAddKey) -> Void

    var body: some View {
        if let name = model.unknownListName, let proposed = model.proposedListName {
            // Side by side in the panel; one under the other in the menu bar.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) { offer(name); create(proposed) }
                VStack(alignment: .leading, spacing: 6) { offer(name); create(proposed) }
            }
        } else if let status = model.status {
            switch status {
            case .added(let title, let listName):
                Label("Added “\(title)” to \(listName)", systemImage: "checkmark.circle.fill")
                    .foregroundStyle(.green)
                    .lineLimit(2)
            case .problem(let message):
                Label(message, systemImage: "exclamationmark.triangle.fill")
                    .foregroundStyle(.orange)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private func offer(_ name: String) -> some View {
        Text("No list starts with “\(name)”, so this goes to \(destination).")
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }

    /// The field's own list by name; the panel's is Settings' choice.
    private var destination: String {
        guard model.defaults.listId != nil, let list = model.fallbackList else { return "your default list" }
        return "“\(list.name)”"
    }

    private func create(_ proposed: String) -> some View {
        Button("Create “\(proposed)” ⌘L") { onKey(.createList) }
            .controlSize(.small)
    }
}

/// The footer (5.14): the syntax on the left, the keys on the right. When
/// they don't fit one line, the keys go under the syntax.
private struct KeyHints: View {
    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 14) {
                syntax
                Spacer(minLength: 0)
                keys
            }
            VStack(alignment: .leading, spacing: 8) {
                syntax
                keys.frame(maxWidth: .infinity, alignment: .trailing)
            }
        }
        .font(.system(size: 12))
        .foregroundStyle(.secondary)
    }

    /// The handoff's `due:` is no quick-add word (`due:fri` is a field
    /// named due), so the date's hint is a date.
    private var syntax: some View {
        HStack(spacing: 14) {
            hint("@", "context")
            hint("+", "list")
            hint("fri", "date")
            hint("!", "priority")
        }
    }

    private var keys: some View {
        HStack(spacing: 14) {
            hint("↩", "Add")
            hint("⌘↩", "Add and Show")
            hint("⌥↩", "Add Another")
            hint("⇧↩", "New Line")
            hint("esc", nil)
        }
    }

    private func hint(_ key: String, _ action: String?) -> some View {
        HStack(spacing: 5) {
            Text(key)
                .font(.system(size: 11))
                .foregroundStyle(.primary.opacity(0.75))
                .padding(.horizontal, 6)
                .padding(.vertical, 1)
                .background(.quaternary, in: .rect(cornerRadius: 5))
            if let action { Text(action) }
        }
        .fixedSize()
        .accessibilityElement(children: .combine)
    }
}

#if DEBUG
/// The panel's previews (5.14). `QuickAddViewTests` draws each, and a Debug
/// build with a scratch profile opens the real panel on one with
/// `BACKLOG_SHOW=quickadd-<kind>`, on `PreviewData`'s lists and contexts.
enum QuickAddPreviewKind: String, CaseIterable {
    /// No text: the rotating hint.
    case empty
    /// The handoff's: a list, a date, a priority, and the Inbox's status.
    case handoff
    /// A chip of every kind a save can show, with the Work list's status,
    /// on three lines.
    case everyChip
    /// An unknown list: its warning chip and the Create offer.
    case unknownList
    /// A list that uses only TODO and DONE: no Status chip (D43).
    case noStatuses

    var text: String {
        switch self {
        case .empty: ""
        case .handoff: "Exercise +Inbox tomorrow !!!"
        case .everyChip:
            "Call the bank +work tomorrow 5pm !high every mon ^30m @phone @garden ref:AC-12\n - bring ID\nAsk about the fees"
        case .unknownList: "Renew passport +travel sat"
        case .noStatuses: "Read a book +personal sat"
        }
    }
}

extension PreviewModels {
    /// Types the kind's text into the panel's model, once the lists and
    /// their statuses have loaded, so its chips are the real ones.
    static func show(_ kind: QuickAddPreviewKind, in models: ReadyModels) async {
        for _ in 0..<300 where models.lists.lists.count < PreviewData.lists.count
            || models.contexts.summaries.isEmpty || models.statuses.sets.isEmpty {
            try? await Task.sleep(for: .milliseconds(10))
        }
        models.quickAdd.update(text: kind.text)
    }
}

/// A preview's panel, light on the left and dark on the right.
struct QuickAddPreview: View {
    let kind: QuickAddPreviewKind

    var body: some View {
        WithPreviewModels { models in
            PreviewAppearances {
                QuickAddView(model: models.quickAdd) { _ in }.padding(24)
            }
            .task { await PreviewModels.show(kind, in: models) }
        }
    }
}

#Preview("Empty") { QuickAddPreview(kind: .empty) }
#Preview("Handoff") { QuickAddPreview(kind: .handoff) }
#Preview("Every chip") { QuickAddPreview(kind: .everyChip) }
#Preview("Unknown list") { QuickAddPreview(kind: .unknownList) }
#Preview("No statuses") { QuickAddPreview(kind: .noStatuses) }
#endif
