import BackLogCore
import SwiftUI

extension Color {
    /// Contexts' colour everywhere, as on Android (D43).
    static let context = Color.purple
}

/// One of a task's details on its row: a status, reminder, sub-task count,
/// context, notes mark, field count or due date (the handoff's order, D47). 20 pt tall with 6 pt corners
/// and 11 pt text in tabular figures, so a count or a time doesn't jitter.
/// A tinted chip has a fill of its colour; a plain one has the quaternary
/// fill. On a selected row the chip turns white, like the row's text.
struct MetaChip: View {
    static let height: CGFloat = 20
    static let cornerRadius: CGFloat = 6

    let text: String
    var icon: String?
    /// Nil is a plain chip.
    var tint: Color?
    /// Colours the icon alone, such as a list's on Today.
    var iconTint: Color?
    /// Semibold, for a status or a due date that needs attention.
    var strong = false
    var maxWidth: CGFloat = 160
    /// Its numbers roll as they change (5.3), as a sub-task count's do.
    var rolls = false
    @Environment(\.backgroundProminence) private var prominence
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let selected = prominence == .increased
        let foreground = selected ? Color.white : tint.map { $0.chipText(scheme) } ?? .secondary
        CappedWidth(max: maxWidth) {
            HStack(spacing: 4) {
                if let icon {
                    Image(systemName: icon)
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(selected ? .white : iconTint ?? foreground)
                }
                // Empty for an icon alone, such as the repeat mark.
                if rolls {
                    RollingText(text)
                        .font(.system(size: 11, weight: strong ? .semibold : .regular).monospacedDigit())
                } else if !text.isEmpty {
                    Text(text)
                        .font(.system(size: 11, weight: strong ? .semibold : .regular).monospacedDigit())
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
            }
            .foregroundStyle(foreground)
            .padding(.horizontal, 7)
            .frame(height: Self.height)
            .background(fill(selected: selected), in: .rect(cornerRadius: Self.cornerRadius))
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    private func fill(selected: Bool) -> AnyShapeStyle {
        if selected { return AnyShapeStyle(Color.white.opacity(0.22)) }
        if let tint { return AnyShapeStyle(tint.opacity(ListColor.fillOpacity)) }
        return AnyShapeStyle(.quaternary)
    }
}

extension Color {
    /// A tinted chip's text: in dark mode, lightened toward white, as the
    /// handoff draws it, so it reads on its own tinted fill.
    func chipText(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? mix(with: .white, by: 0.4) : self
    }
}

extension MetaChip {
    /// A status other than TODO and DONE (D33), in its category's colour;
    /// an Open one, whose colour is grey, is plain. So is a closed task's,
    /// as the rest of its row is grey.
    static func status(_ status: TaskStatus, closed: Bool) -> MetaChip {
        let tint: Color? = closed || status.category == .open ? nil : status.category.tint
        return MetaChip(text: status.name, tint: tint, strong: true, maxWidth: 120)
    }

    /// Today in the accent colour and overdue in red; other days, and any
    /// day on a done task, plain.
    /// `bell` when the reminder rings at the due time (5.11).
    static func due(_ label: DueLabel, completed: Bool, bell: Bool = false) -> MetaChip {
        let tint: Color? = completed ? nil : label.isOverdue ? .red : label.isToday ? .accentColor : nil
        return MetaChip(text: label.text, icon: bell ? "bell" : nil, tint: tint, strong: tint != nil)
    }

    static func context(_ name: String) -> MetaChip {
        MetaChip(text: "@" + name, tint: .context, maxWidth: 110)
    }

    static func reminder(_ text: String) -> MetaChip {
        MetaChip(text: text, icon: "bell")
    }

    /// A task with notes (D47): the icon alone.
    static let notes = MetaChip(text: "", icon: "note.text")

    /// How many `key:value` fields a task has (D47).
    static func fields(count: Int) -> MetaChip {
        MetaChip(text: "\(count)", icon: "tag")
    }

    static func progress(_ progress: SubtaskProgress) -> MetaChip {
        MetaChip(text: "\(progress.done)/\(progress.total)", icon: "checklist", rolls: true)
    }

    /// High in orange (the handoff); Medium and Low plain. The marks are
    /// quick-add's: `!`, `!!` and `!!!`.
    static func priority(_ priority: Priority) -> MetaChip? {
        switch priority {
        case .none: nil
        case .low: MetaChip(text: "Low", icon: "exclamationmark")
        case .medium: MetaChip(text: "Medium", icon: "exclamationmark.2")
        case .high: MetaChip(text: "High", icon: "exclamationmark.3", tint: .orange, strong: true)
        }
    }

    /// A task's list on Today and Planned: its icon in its colour, and its name.
    static func list(_ list: TaskList) -> MetaChip {
        MetaChip(text: list.name, icon: list.symbolName, iconTint: list.color.color, maxWidth: 140)
    }
}

#if DEBUG
/// The preview's content, which `ComponentPreviewTests` also renders.
struct MetaChipGallery: View {
    var body: some View {
        PreviewAppearances {
            let today = PreviewData.today
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 6) {
                    MetaChip.due(DueLabel(date: today, time: nil, today: today), completed: false)
                    MetaChip.due(DueLabel(date: PreviewData.day(1), time: PreviewData.time(15, 0), today: today), completed: false)
                    MetaChip.due(DueLabel(date: PreviewData.day(-2), time: nil, today: today), completed: false)
                    MetaChip.due(DueLabel(date: today, time: nil, today: today), completed: true)
                }
                HStack(spacing: 6) {
                    MetaChip.reminder("3:00 PM")
                    MetaChip.progress(SubtaskProgress(done: 2, total: 5))
                    MetaChip.context("home")
                    MetaChip.context("a-context-name-long-enough-to-be-cut-short")
                    MetaChip.list(PreviewData.inbox)
                }
                HStack(spacing: 6) {
                    MetaChip.notes
                    MetaChip.fields(count: 2)
                    MetaChip(text: "", icon: "repeat")
                }
                HStack(spacing: 6) {
                    ForEach([Priority.low, .medium, .high], id: \.self) { MetaChip.priority($0) }
                }
                HStack(spacing: 6) {
                    ForEach(["PLANNING", "ONGOING", "REVIEW", "WAITING", "BLOCKED"].map(PreviewData.status), id: \.id) {
                        MetaChip.status($0, closed: false)
                    }
                }
                HStack(spacing: 6) {
                    MetaChip.status(PreviewData.status("CANCELLED"), closed: true)
                    MetaChip.status(PreviewData.status("ONGOING"), closed: true)
                }
                // On a selected row.
                HStack(spacing: 6) {
                    MetaChip.status(PreviewData.status("ONGOING"), closed: false)
                    MetaChip.context("home")
                    MetaChip.due(DueLabel(date: today, time: nil, today: today), completed: false)
                    MetaChip.progress(SubtaskProgress(done: 0, total: 1))
                    MetaChip.notes
                    MetaChip.fields(count: 1)
                }
                .padding(6)
                .background(Color.accentColor, in: .rect(cornerRadius: 8))
                .environment(\.backgroundProminence, .increased)
            }
        }
    }
}

#Preview("Meta chips") { MetaChipGallery() }
#endif
