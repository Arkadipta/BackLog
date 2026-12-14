import BackLogCore
import SwiftUI

/// One of the inspector's Due, Reminder, Priority and Repeat tiles (5.12):
/// 74 pt tall with 14 pt corners, its symbol at the top left and the value
/// over its label at the bottom. Set, it's filled with its tint and has a ×
/// that clears it; unset, it has the quinary fill and says so ("None").
/// A click runs `action`, which opens the field's editor.
struct PropertyTile: View {
    static let height: CGFloat = 74
    static let cornerRadius: CGFloat = 14

    let icon: String
    let value: String
    let label: String
    /// Nil while the property isn't set.
    let tint: Color?
    var onClear: (() -> Void)?
    let action: () -> Void
    /// The tile takes focus back from its ×, which goes once it's cleared,
    /// so keyboard focus doesn't fall out of the inspector.
    @FocusState private var focused: Bool

    private var isSet: Bool { tint != nil }

    var body: some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 0) {
                Image(systemName: icon)
                    .font(.system(size: 14, weight: .medium))
                    .foregroundStyle(tint ?? .secondary)
                    .frame(height: 18)
                Spacer(minLength: 4)
                Text(value)
                    .font(.system(size: 14, weight: isSet ? .semibold : .medium).monospacedDigit())
                    .foregroundStyle(isSet ? .primary : .secondary)
                    .lineLimit(1)
                Text(label)
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .frame(height: Self.height)
            .background(fill, in: .rect(cornerRadius: Self.cornerRadius))
            .contentShape(.rect(cornerRadius: Self.cornerRadius))
        }
        .buttonStyle(.plain)
        .focused($focused)
        .overlay(alignment: .topTrailing) {
            if isSet, let onClear {
                Button {
                    focused = true
                    onClear()
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 13))
                        .symbolRenderingMode(.hierarchical)
                        .foregroundStyle(.secondary)
                        .frame(width: 24, height: 24)
                        .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .padding(5)
                .help("Clear \(label)")
                .accessibilityLabel("Clear \(label)")
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(label)
        .accessibilityValue(value)
    }

    private var fill: AnyShapeStyle {
        if let tint { AnyShapeStyle(tint.opacity(ListColor.fillOpacity)) } else { AnyShapeStyle(.quinary) }
    }
}

#if DEBUG
/// The preview's content, which `ComponentPreviewTests` also renders.
struct PropertyTileGallery: View {
    var body: some View {
        PreviewAppearances {
            VStack(spacing: 16) {
                // Every property set.
                Grid(horizontalSpacing: 8, verticalSpacing: 8) {
                    GridRow {
                        PropertyTile(icon: "calendar", value: "Tomorrow", label: "Due · All day", tint: .blue, onClear: {}) {}
                        PropertyTile(icon: "bell", value: "3:00 PM", label: "Sun, 13 Dec", tint: .purple, onClear: {}) {}
                    }
                    GridRow {
                        PropertyTile(icon: "flag", value: "High", label: "Priority", tint: .orange, onClear: {}) {}
                        PropertyTile(icon: "repeat", value: "Every week", label: "Repeat", tint: .teal, onClear: {}) {}
                    }
                }
                // Nothing set.
                Grid(horizontalSpacing: 8, verticalSpacing: 8) {
                    GridRow {
                        PropertyTile(icon: "calendar", value: "None", label: "Due", tint: nil) {}
                        PropertyTile(icon: "bell", value: "None", label: "Reminder", tint: nil) {}
                    }
                    GridRow {
                        PropertyTile(icon: "flag", value: "None", label: "Priority", tint: nil) {}
                        PropertyTile(icon: "repeat", value: "Never", label: "Repeat", tint: nil) {}
                    }
                }
            }
            .frame(width: 316)
        }
    }
}

#Preview("Property tiles") { PropertyTileGallery() }
#endif
