import AppKit
import SwiftUI

/// The quick-add panel's content: the field, its chips, a status line and the
/// keys (spec, Quick-add panel keys).
struct QuickAddView: View {
    let model: QuickAddModel
    let onKey: (QuickAddKey) -> Void

    static let width: CGFloat = 640
    /// Room around the card for its shadow.
    static let margin: CGFloat = 28

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            QuickAddEditor(model: model, metrics: .panel, onKey: onKey)
            Divider()
            KeyHints()
        }
        .padding(16)
        .frame(width: Self.width)
        .background {
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(.background.opacity(0.35))
                .background(VisualEffect().clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous)))
        }
        .overlay {
            RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(.separator)
        }
        .shadow(color: .black.opacity(0.28), radius: 18, y: 8)
        .padding(Self.margin)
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
        let chips = model.chips
        let size = metrics.font.pointSize
        let iconWidth = metrics.inRow ? AddField.iconWidth + AddField.spacing : (size * 1.5).rounded()
        VStack(alignment: .leading, spacing: metrics.inRow ? 6 : (size * 0.6).rounded()) {
            // The field has no baseline SwiftUI can see, so both align at the
            // top, the icon centred on the first line.
            HStack(alignment: .top, spacing: 0) {
                icon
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
                            .font(.system(size: metrics.font.pointSize))
                            .foregroundStyle(.tertiary)
                            .lineLimit(1)
                            .allowsHitTesting(false)
                            .accessibilityHidden(true)
                    }
                }
            }
            if !chips.isEmpty {
                FlowLayout(spacing: 6) {
                    ForEach(chips) { chip in
                        ChipView(chip: chip, small: metrics.inRow)
                            .transition(reduceMotion ? .opacity : .scale(scale: 0.6).combined(with: .opacity))
                    }
                }
                .padding(.leading, iconWidth)
                .animation(chipAnimation, value: chips.map(\.id))
            }
            StatusLine(model: model, onKey: onKey)
                .font(metrics.inRow ? .caption : .callout)
                .padding(.leading, iconWidth)
        }
    }

    /// The panel's filled plus, or a row's plain one under the checkboxes.
    @ViewBuilder private var icon: some View {
        if metrics.inRow {
            AddField.icon.frame(width: AddField.iconWidth, alignment: .center)
        } else {
            Image(systemName: "plus.circle.fill")
                .font(.system(size: metrics.font.pointSize))
                .foregroundStyle(.tint)
        }
    }

    /// Chips pop in on a spring as tokens are recognised; a fade with Reduce Motion.
    private var chipAnimation: Animation {
        reduceMotion ? .easeInOut(duration: 0.15) : .spring(response: 0.3, dampingFraction: 0.62)
    }
}

private struct ChipView: View {
    let chip: QuickAddChip
    /// In a list's add field, at the rows' due-chip size.
    var small = false

    var body: some View {
        Label(chip.label, systemImage: chip.symbol)
            .font(small ? .caption : .callout)
            .monospacedDigit()
            .lineLimit(1)
            .padding(.horizontal, small ? 7 : 8)
            .padding(.vertical, small ? 2 : 3)
            .foregroundStyle(chip.tint.color)
            .background(chip.tint.color.opacity(0.14), in: .capsule)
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

private struct KeyHints: View {
    var body: some View {
        HStack(spacing: 14) {
            hint("↩", "Add")
            hint("⌘↩", "Add and Show")
            hint("⌥↩", "Add Another")
            hint("⇧↩", "New Line")
            Spacer(minLength: 0)
            hint("esc", "Close")
        }
        .font(.caption)
        .foregroundStyle(.secondary)
    }

    private func hint(_ key: String, _ action: String) -> some View {
        HStack(spacing: 4) {
            Text(key).fontWeight(.semibold)
            Text(action)
        }
    }
}

/// The panel's translucent background. It stays active when BackLog isn't,
/// which is most of the time the panel is open.
private struct VisualEffect: NSViewRepresentable {
    func makeNSView(context: NSViewRepresentableContext<Self>) -> NSVisualEffectView {
        let view = NSVisualEffectView()
        view.material = .popover
        view.blendingMode = .behindWindow
        view.state = .active
        return view
    }

    func updateNSView(_ view: NSVisualEffectView, context: NSViewRepresentableContext<Self>) {}
}

/// Lays its views out in rows, wrapping when a row is full.
struct FlowLayout: Layout {
    var spacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = rows(for: subviews, width: proposal.width ?? .infinity)
        let height = rows.map(\.height).reduce(0, +) + spacing * CGFloat(max(rows.count - 1, 0))
        let width = rows.map(\.width).max() ?? 0
        return CGSize(width: proposal.width ?? width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in rows(for: subviews, width: bounds.width) {
            var x = bounds.minX
            for index in row.indices {
                let size = Self.size(of: subviews[index], width: bounds.width)
                subviews[index].place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
                x += size.width + spacing
            }
            y += row.height + spacing
        }
    }

    /// Its natural size, but no wider than a row: a long chip truncates.
    private static func size(of subview: LayoutSubview, width: CGFloat) -> CGSize {
        subview.sizeThatFits(ProposedViewSize(width: width.isFinite ? width : nil, height: nil))
    }

    private struct Row {
        var indices: [Int] = []
        var width: CGFloat = 0
        var height: CGFloat = 0
    }

    private func rows(for subviews: Subviews, width: CGFloat) -> [Row] {
        var rows: [Row] = []
        var row = Row()
        for index in subviews.indices {
            let size = Self.size(of: subviews[index], width: width)
            let needed = row.indices.isEmpty ? size.width : row.width + spacing + size.width
            if needed > width, !row.indices.isEmpty {
                rows.append(row)
                row = Row()
            }
            row.width = row.indices.isEmpty ? size.width : row.width + spacing + size.width
            row.height = max(row.height, size.height)
            row.indices.append(index)
        }
        if !row.indices.isEmpty { rows.append(row) }
        return rows
    }
}
