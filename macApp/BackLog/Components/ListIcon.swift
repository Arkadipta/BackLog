import BackLogCore
import SwiftUI

/// A list's SF Symbol in its colour (D43). The list stores the colour's
/// name, never a colour, so both apps draw a list in the same hue. White on
/// a selected row.
struct ListIcon: View {
    let colorKey: ListColor
    let symbol: String
    var size: CGFloat = 14
    var weight: Font.Weight = .medium
    @Environment(\.backgroundProminence) private var prominence

    var body: some View {
        Image(systemName: symbol)
            .font(.system(size: size, weight: weight))
            .foregroundStyle(prominence == .increased ? .white : colorKey.color)
            // Symbols differ in width; a fixed one lines up the names after them.
            .frame(width: (size * 1.4).rounded())
            .accessibilityHidden(true)
    }
}

extension ListIcon {
    init(list: TaskList, size: CGFloat = 14, weight: Font.Weight = .medium) {
        self.init(colorKey: list.color, symbol: list.symbolName, size: size, weight: weight)
    }
}

#if DEBUG
/// The preview's content, which `ComponentPreviewTests` also renders.
struct ListIconGallery: View {
    var body: some View {
        PreviewAppearances {
            VStack(alignment: .leading, spacing: 10) {
                ForEach(PreviewData.lists, id: \.id) { list in
                    HStack(spacing: 8) {
                        ListIcon(list: list, size: 16)
                        Text(list.name)
                        Spacer()
                        Text(list.color.label).foregroundStyle(.secondary)
                        // The 0.22 fill that tiles and chips take.
                        RoundedRectangle(cornerRadius: 4)
                            .fill(list.color.color.opacity(ListColor.fillOpacity))
                            .frame(width: 28, height: 16)
                    }
                    .font(.callout)
                }
                HStack(spacing: 8) {
                    Image(systemName: "at").foregroundStyle(Color.context)
                    Text("Contexts")
                    Spacer()
                    Text("Purple").foregroundStyle(.secondary)
                    RoundedRectangle(cornerRadius: 4).fill(Color.context.opacity(ListColor.fillOpacity)).frame(width: 28, height: 16)
                }
                .font(.callout)
            }
            .frame(width: 240)
        }
    }
}

#Preview("List icons") { ListIconGallery() }
#endif
