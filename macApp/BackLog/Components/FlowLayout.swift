import SwiftUI

/// Lays its subviews out left to right, starting a new line when the next
/// one doesn't fit: chips for the filter's statuses, the inspector's and the
/// context editor's contexts, and quick-add's chips, whose number varies.
/// Each is offered the whole width, so a chip longer than a line truncates
/// on a line of its own. It takes the width it's offered.
struct FlowLayout: Layout {
    var spacing: CGFloat = 6
    /// Between lines; nil is `spacing`.
    var lineSpacing: CGFloat?

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        let size = arrange(subviews, width: width).size
        return CGSize(width: width.isFinite ? width : size.width, height: size.height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (subview, frame) in zip(subviews, arrange(subviews, width: bounds.width).frames) {
            subview.place(
                at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY),
                proposal: ProposedViewSize(frame.size)
            )
        }
    }

    private func arrange(_ subviews: Subviews, width: CGFloat) -> (frames: [CGRect], size: CGSize) {
        let offer = ProposedViewSize(width: width.isFinite ? width : nil, height: nil)
        return Self.arrange(
            subviews.map { $0.sizeThatFits(offer) }, width: width, spacing: spacing, lineSpacing: lineSpacing ?? spacing
        )
    }

    /// Where each size goes, and the size of the whole (its widest line),
    /// for a given width. Items on a line are centred on it vertically. An
    /// item wider than `width` is cut to it. Infinite width is one line.
    static func arrange(
        _ sizes: [CGSize], width: CGFloat, spacing: CGFloat, lineSpacing: CGFloat
    ) -> (frames: [CGRect], size: CGSize) {
        var frames: [CGRect] = []
        var lines: [Range<Int>] = []
        var x: CGFloat = 0
        var lineStart = 0
        for (index, size) in sizes.enumerated() {
            if index > lineStart, x + spacing + size.width > width {
                lines.append(lineStart..<index)
                lineStart = index
                x = 0
            }
            let start = index == lineStart ? 0 : x + spacing
            let itemWidth = min(size.width, width)
            frames.append(CGRect(x: start, y: 0, width: itemWidth, height: size.height))
            x = start + itemWidth
        }
        if lineStart < sizes.count { lines.append(lineStart..<sizes.count) }

        var y: CGFloat = 0
        var widest: CGFloat = 0
        for (number, line) in lines.enumerated() {
            if number > 0 { y += lineSpacing }
            let height = line.map { frames[$0].height }.max() ?? 0
            for index in line {
                frames[index].origin.y = y + (height - frames[index].height) / 2
            }
            widest = max(widest, frames[line.last!].maxX)
            y += height
        }
        return (frames, CGSize(width: widest, height: y))
    }
}

#if DEBUG
/// The preview's content, which `ComponentPreviewTests` also renders.
struct FlowLayoutGallery: View {
    var body: some View {
        PreviewAppearances {
            VStack(alignment: .leading, spacing: 16) {
                // The filter's Status group with every seed and a few more (10+).
                FlowLayout {
                    ForEach(PreviewData.manyStatuses, id: \.id) { status in
                        HStack(spacing: 5) {
                            StatusGlyph(category: status.category, size: StatusGlyph.chip)
                            Text(status.name).font(.system(size: 12))
                        }
                        .padding(.horizontal, 8)
                        .frame(height: 24)
                        .background(.quaternary, in: .capsule)
                    }
                }
                // A task's contexts.
                FlowLayout {
                    ForEach(PreviewData.contexts, id: \.id) { MetaChip.context($0.name) }
                }
            }
            .frame(width: 300, alignment: .leading)
        }
    }
}

#Preview("Flow layout") { FlowLayoutGallery() }
#endif
