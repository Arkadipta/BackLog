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
    @Environment(\.reducedMotion) private var reduced
    /// The category a change started from; nil until the first change.
    @State private var from: StatusCategory?
    /// 0 to 1 through a change from `from` to `category` (5.3, D42).
    @State private var progress: Double = 1
    /// The small dip and spring back as a task closes.
    @State private var bump: CGFloat = 1
    /// Which change the running animation belongs to, so an older one's
    /// end doesn't start the bump of a newer one.
    @State private var change = 0

    var body: some View {
        let color = prominence == .increased ? Color.white : tint ?? category.tint
        GlyphDrawing(
            from: from ?? category, to: category, progress: progress, reduced: reduced, size: size, color: color
        )
        .scaleEffect(bump)
        .frame(width: size, height: size)
        .onChange(of: category) { old, new in animate(from: old, to: new) }
        .accessibilityElement()
        .accessibilityLabel(category.title)
        .accessibilityAddTraits(.isImage)
    }

    /// Closing fills the ring in the list's colour, then draws the tick (or
    /// cross) with a small bump; reopening runs that back, faster. Other
    /// changes crossfade, as every change does with Reduce Motion on.
    private func animate(from old: StatusCategory, to new: StatusCategory) {
        // Halfway through a change, the glyph on screen is closer to where it was going.
        from = progress >= 0.5 ? old : (from ?? old)
        change += 1
        let current = change
        let closing = new.isClosed && !(from ?? old).isClosed
        let opening = !new.isClosed && (from ?? old).isClosed
        let timeline: Animation = if reduced {
            Motion.crossfade
        } else if closing {
            .linear(duration: Motion.checkSeconds)
        } else if opening {
            .linear(duration: Motion.uncheckSeconds)
        } else {
            .easeInOut(duration: Motion.crossfadeSeconds + 0.05)
        }
        var still = Transaction()
        still.disablesAnimations = true
        withTransaction(still) {
            progress = 0
            bump = 1
        }
        // Next turn, so the first frame is drawn from the start.
        DispatchQueue.main.async {
            guard change == current else { return }
            withAnimation(timeline) { progress = 1 }
            guard closing, !reduced else { return }
            withAnimation(.easeOut(duration: 0.07)) { bump = 0.84 } completion: {
                guard change == current else { return }
                withAnimation(Motion.pop) { bump = 1 }
            }
        }
    }

    /// In grid units: 1.6 pt in a row and 2 pt in the inspector, as the handoff draws them.
    nonisolated static let ringWidth: CGFloat = 2.4
    nonisolated static let markWidth: CGFloat = 2.6
}

/// The glyph part way from one category to another (5.3): `progress` 0 is
/// `from`, 1 is `to`. Animatable, so a change draws every step between.
struct GlyphDrawing: View, Animatable {
    let from: StatusCategory
    let to: StatusCategory
    var progress: Double
    var reduced = false
    let size: CGFloat
    let color: Color

    nonisolated var animatableData: Double {
        get { progress }
        set { progress = newValue }
    }

    var body: some View {
        ZStack {
            if progress >= 1 || from == to {
                glyph(to)
            } else if reduced {
                glyph(from).opacity(1 - progress)
                glyph(to).opacity(progress)
            } else if to.isClosed, !from.isClosed {
                closing(open: from, closed: to, progress: progress)
            } else if from.isClosed, !to.isClosed {
                closing(open: to, closed: from, progress: 1 - progress)
            } else if to.isClosed {
                // Done and Cancelled: the disc stays, the marks crossfade.
                GlyphDisc().fill(color)
                Group {
                    mark(from).opacity(1 - progress)
                    mark(to).opacity(progress)
                }
                .blendMode(.destinationOut)
            } else {
                // Open, Active and Stalled share the ring; what's inside it crossfades.
                GlyphRing().stroke(color, style: line)
                inside(from).opacity(1 - progress)
                inside(to).opacity(progress)
            }
        }
        .compositingGroup()
        .frame(width: size, height: size)
    }

    private var unit: CGFloat { size / 24 }
    private var line: StrokeStyle { StrokeStyle(lineWidth: StatusGlyph.ringWidth * unit, lineCap: .round, lineJoin: .round) }
    private var markStyle: StrokeStyle { StrokeStyle(lineWidth: StatusGlyph.markWidth * unit, lineCap: .round, lineJoin: .round) }

    @ViewBuilder private func glyph(_ category: StatusCategory) -> some View {
        if category.isClosed {
            ZStack {
                GlyphDisc().fill(color)
                mark(category).blendMode(.destinationOut)
            }
            .compositingGroup()
        } else {
            ZStack {
                GlyphRing().stroke(color, style: line)
                inside(category)
            }
        }
    }

    /// Open, Active or Stalled's inside: nothing, the half, or the bars.
    @ViewBuilder private func inside(_ category: StatusCategory) -> some View {
        switch category {
        case .active: GlyphHalf().fill(color)
        case .stalled: GlyphPause().stroke(color, style: markStyle)
        default: EmptyView()
        }
    }

    /// The tick or the cross, drawn up to `fraction` of its length.
    private func mark(_ category: StatusCategory, fraction: CGFloat = 1) -> some View {
        Group {
            if category == .cancelled {
                GlyphCross().trim(from: 0, to: fraction).stroke(style: markStyle)
            } else {
                GlyphTick().trim(from: 0, to: fraction).stroke(style: markStyle)
            }
        }
    }

    /// Part way from `open`'s glyph to `closed`'s: at 0 the ring, which
    /// fills by 0.5, and the mark draws itself from 0.4 to 1 (D42).
    private func closing(open: StatusCategory, closed: StatusCategory, progress: Double) -> some View {
        let fill = Self.easeOut(min(max(progress / 0.5, 0), 1))
        let drawn = Self.easeOut(min(max((progress - 0.4) / 0.6, 0), 1))
        return ZStack {
            GlyphRing().stroke(color, style: line)
            inside(open).opacity(1 - fill)
            GlyphDisc().fill(color).scaleEffect(fill)
            if drawn > 0 { mark(closed, fraction: drawn).blendMode(.destinationOut) }
        }
        .compositingGroup()
    }

    /// Material's fast-out-slow-in, as Android's glyph uses.
    static func easeOut(_ t: Double) -> Double {
        UnitCurve.bezier(startControlPoint: UnitPoint(x: 0.4, y: 0), endControlPoint: UnitPoint(x: 0.2, y: 1)).value(at: t)
    }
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
