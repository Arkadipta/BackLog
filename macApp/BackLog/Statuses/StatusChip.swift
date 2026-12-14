import BackLogCore
import SwiftUI

extension StatusCategory {
    var title: String {
        switch self {
        case .open: "Open"
        case .active: "Active"
        case .stalled: "Stalled"
        case .done: "Done"
        case .cancelled: "Cancelled"
        }
    }

    /// What Settings says each category does.
    var explanation: String {
        switch self {
        case .open: "Not started."
        case .active: "Under way."
        case .stalled: "Held up."
        case .done: "Closes the task, as ticking it does."
        case .cancelled: "Closes the task without doing it. A repeating task still gets its next one."
        }
    }

    /// The SF Symbol closest to `StatusGlyph`'s shape, for menus, which
    /// take only images.
    var symbol: String {
        switch self {
        case .open: "circle"
        case .active: "circle.righthalf.filled"
        case .stalled: "pause.circle"
        case .done: "checkmark.circle.fill"
        case .cancelled: "xmark.circle.fill"
        }
    }

    /// The handoff's colours (D43).
    var tint: Color {
        switch self {
        case .open: .secondary
        case .active: .blue
        case .stalled: .orange
        case .done: .green
        case .cancelled: .red
        }
    }
}

extension TaskStatus {
    /// Whether a row shows it. TODO and DONE never show: the checkbox says
    /// as much, and a list that uses only those two looks as it did before
    /// statuses (D33).
    var showsOnRow: Bool { !isBuiltIn }
}

/// A task's status on its row (2.10), tinted by category, like the due chip.
/// On a closed task it's grey, as the rest of the row is.
struct StatusChip: View {
    static let maxWidth: CGFloat = 120

    let status: TaskStatus
    var closed = false
    @Environment(\.backgroundProminence) private var prominence

    var body: some View {
        let tint = prominence == .increased ? Color.white : closed ? Color.secondary : status.category.tint
        // Cut short if the name is long, without widening a short one; the title gives way first.
        CappedWidth(max: Self.maxWidth) {
            Text(status.name)
                .font(.caption.weight(.medium))
                .foregroundStyle(tint)
                .lineLimit(1)
                .padding(.horizontal, 7)
                .padding(.vertical, 2)
                .background(tint.opacity(0.14), in: .capsule)
        }
        .layoutPriority(1)
        .help("Status: \(status.name) (\(status.category.title))")
        .accessibilityLabel("Status: \(status.name)")
    }
}

/// A status's symbol, in its category's colour, with its name: the
/// inspector's picker, Settings and the list editor.
struct StatusLabel: View {
    let status: TaskStatus

    var body: some View {
        Label {
            Text(status.name)
        } icon: {
            Image(systemName: status.category.symbol).foregroundStyle(status.category.tint)
        }
    }
}
