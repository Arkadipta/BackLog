import BackLogCore
import SwiftUI

/// A status category's shape (D41, D43): Open a ring, Active a ring with its
/// right half filled, Stalled a ring with pause bars, Done a filled disc with
/// a tick, Cancelled a filled disc with a cross. The tick and cross are cut
/// out of the disc, so they show whatever is behind it, a selected row's
/// accent included.
///
/// Drawn from shapes on a 24-unit grid, not SF Symbols, so the sizes are
/// exact and 5.3 can draw the tick in. Menus, which take only images, use
/// `StatusCategory.symbol` instead.
struct StatusGlyph: View {
    /// In a task's row.
    static let row: CGFloat = 16
    /// The inspector's title (5.12).
    static let inspector: CGFloat = 20
    /// In a chip, such as the filter's (5.13).
    static let chip: CGFloat = 12

    let category: StatusCategory
    var size: CGFloat = StatusGlyph.row
    /// Rows pass the list's colour, as the spec's checkbox has it. Nil is
    /// the category's own colour.
    var tint: Color?
    @Environment(\.backgroundProminence) private var prominence

    var body: some View {
        let unit = size / 24
        let color = prominence == .increased ? Color.white : tint ?? category.tint
        let line = StrokeStyle(lineWidth: Self.ringWidth * unit, lineCap: .round, lineJoin: .round)
        let mark = StrokeStyle(lineWidth: Self.markWidth * unit, lineCap: .round, lineJoin: .round)
        ZStack {
            switch category {
            case .open:
                GlyphRing().stroke(color, style: line)
            case .active:
                GlyphRing().stroke(color, style: line)
                GlyphHalf().fill(color)
            case .stalled:
                GlyphRing().stroke(color, style: line)
                GlyphPause().stroke(color, style: mark)
            case .done, .cancelled:
                GlyphDisc().fill(color)
                Group {
                    if category == .done { GlyphTick().stroke(style: mark) } else { GlyphCross().stroke(style: mark) }
                }
                .blendMode(.destinationOut)
            }
        }
        .compositingGroup()
        .frame(width: size, height: size)
        .accessibilityElement()
        .accessibilityLabel(category.title)
        .accessibilityAddTraits(.isImage)
    }

    /// In grid units: 1.6 pt in a row and 2 pt in the inspector, as the handoff draws them.
    nonisolated static let ringWidth: CGFloat = 2.4
    nonisolated static let markWidth: CGFloat = 2.6
}

/// The outline's centre line: its outer edge sits one unit inside the box.
struct GlyphRing: Shape {
    func path(in rect: CGRect) -> Path {
        let u = rect.width / 24
        let r = (11 - StatusGlyph.ringWidth / 2) * u
        return Path(ellipseIn: CGRect(x: rect.midX - r, y: rect.midY - r, width: 2 * r, height: 2 * r))
    }
}

/// Active's right half, up to the ring's centre line.
struct GlyphHalf: Shape {
    func path(in rect: CGRect) -> Path {
        let u = rect.width / 24
        let r = (11 - StatusGlyph.ringWidth / 2) * u
        var path = Path()
        path.move(to: CGPoint(x: rect.midX, y: rect.midY - r))
        path.addArc(center: CGPoint(x: rect.midX, y: rect.midY), radius: r, startAngle: .degrees(-90), endAngle: .degrees(90), clockwise: false)
        path.closeSubpath()
        return path
    }
}

/// Done's and Cancelled's disc, as wide as the ring's outer edge.
struct GlyphDisc: Shape {
    func path(in rect: CGRect) -> Path {
        let u = rect.width / 24
        return Path(ellipseIn: rect.insetBy(dx: u, dy: u))
    }
}

/// Stalled's two bars.
struct GlyphPause: Shape {
    func path(in rect: CGRect) -> Path {
        let u = rect.width / 24
        var path = Path()
        for x: CGFloat in [9.75, 14.25] {
            path.move(to: CGPoint(x: rect.minX + x * u, y: rect.minY + 8.75 * u))
            path.addLine(to: CGPoint(x: rect.minX + x * u, y: rect.minY + 15.25 * u))
        }
        return path
    }
}

/// Drawn left to right, so `trim(from: 0, to:)` draws it in (5.3).
struct GlyphTick: Shape {
    func path(in rect: CGRect) -> Path {
        let u = rect.width / 24
        var path = Path()
        path.move(to: CGPoint(x: rect.minX + 7.5 * u, y: rect.minY + 12.25 * u))
        path.addLine(to: CGPoint(x: rect.minX + 10.5 * u, y: rect.minY + 15.25 * u))
        path.addLine(to: CGPoint(x: rect.minX + 16.5 * u, y: rect.minY + 9 * u))
        return path
    }
}

struct GlyphCross: Shape {
    func path(in rect: CGRect) -> Path {
        let u = rect.width / 24
        var path = Path()
        path.move(to: CGPoint(x: rect.minX + 8.5 * u, y: rect.minY + 8.5 * u))
        path.addLine(to: CGPoint(x: rect.minX + 15.5 * u, y: rect.minY + 15.5 * u))
        path.move(to: CGPoint(x: rect.minX + 15.5 * u, y: rect.minY + 8.5 * u))
        path.addLine(to: CGPoint(x: rect.minX + 8.5 * u, y: rect.minY + 15.5 * u))
        return path
    }
}

#if DEBUG
/// The preview's content, which `ComponentPreviewTests` also renders.
struct StatusGlyphGallery: View {
    var body: some View {
        PreviewAppearances {
            VStack(alignment: .leading, spacing: 12) {
                ForEach([StatusGlyph.chip, StatusGlyph.row, StatusGlyph.inspector, 48], id: \.self) { size in
                    HStack(spacing: 14) {
                        ForEach(StatusCategory.allCases, id: \.self) { category in
                            StatusGlyph(category: category, size: size)
                        }
                        Text("\(Int(size)) pt").font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                    }
                }
                // In a list's colour, as rows draw them.
                HStack(spacing: 14) {
                    ForEach(StatusCategory.allCases, id: \.self) { category in
                        StatusGlyph(category: category, tint: ListColor.rose.color)
                    }
                    Text("Rose list").font(.caption).foregroundStyle(.secondary)
                }
                // On a selected row.
                HStack(spacing: 14) {
                    ForEach(StatusCategory.allCases, id: \.self) { category in
                        StatusGlyph(category: category, tint: ListColor.sky.color)
                    }
                    Text("Selected").font(.caption)
                }
                .padding(6)
                .background(Color.accentColor, in: .rect(cornerRadius: 8))
                .environment(\.backgroundProminence, .increased)
                .foregroundStyle(.white)
            }
        }
    }
}

#Preview("Status glyphs") { StatusGlyphGallery() }
#endif
