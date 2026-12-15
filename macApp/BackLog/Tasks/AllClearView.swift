import BackLogCore
import SwiftUI

/// The "all clear" (spec, Animated moments; D42): shown in place of a view's
/// empty state when its last open task was closed from its row there, once
/// a day for each view. A disc pops up in the view's colour, a tick draws
/// itself on it and eight rays burst out and fade, then it stays until the
/// view is left or gets a task. With Reduce Motion the finished drawing
/// fades in.
struct AllClearView: View {
    let color: Color
    /// False draws it finished: previews, and a view coming back.
    var animates = true
    @Environment(\.reducedMotion) private var reduced
    @State private var progress: Double = 0

    var body: some View {
        VStack(spacing: 6) {
            AllClearDrawing(progress: reduced || !animates ? 1 : progress, color: color)
                .frame(width: 96, height: 96)
                .opacity(reduced && animates ? progress : 1)
                .accessibilityHidden(true)
            Text("All clear")
                .font(.system(size: 15, weight: .semibold))
            Text("Everything here is done.")
                .font(.system(size: 13))
                .foregroundStyle(.secondary)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.vertical, 20)
        .accessibilityElement(children: .combine)
        .onAppear {
            guard animates else { return }
            withAnimation(reduced ? Motion.crossfade : .linear(duration: Motion.allClearSeconds)) { progress = 1 }
            AccessibilityNotification.Announcement("All clear. Everything here is done.").post()
        }
    }
}

/// The drawing at `progress` from 0 to 1: the disc (0 to 0.4, with an
/// overshoot), the tick (0.3 to 0.75), the rays (0.5 to 1), as Android's.
struct AllClearDrawing: View, Animatable {
    var progress: Double
    let color: Color

    nonisolated var animatableData: Double {
        get { progress }
        set { progress = newValue }
    }

    var body: some View {
        Canvas { context, size in
            let t = progress
            func phase(_ start: Double, _ end: Double) -> Double { min(max((t - start) / (end - start), 0), 1) }
            let center = CGPoint(x: size.width / 2, y: size.height / 2)
            let radius = min(size.width, size.height) * 0.34

            let disc = Self.overshoot(phase(0, 0.4))
            if disc > 0 {
                let r = radius * disc
                context.fill(Path(ellipseIn: CGRect(x: center.x - r, y: center.y - r, width: 2 * r, height: 2 * r)),
                             with: .color(color.opacity(ListColor.fillOpacity + 0.06)))
            }

            // The tick, on a grid centred on the disc.
            let tick = GlyphDrawing.easeOut(phase(0.3, 0.75))
            if tick > 0 {
                let unit = radius / 9
                var path = Path()
                path.move(to: CGPoint(x: center.x - 5 * unit, y: center.y + 0.5 * unit))
                path.addLine(to: CGPoint(x: center.x - 1.5 * unit, y: center.y + 4 * unit))
                path.addLine(to: CGPoint(x: center.x + 5.5 * unit, y: center.y - 3.5 * unit))
                context.stroke(
                    path.trimmedPath(from: 0, to: tick), with: .color(color),
                    style: StrokeStyle(lineWidth: unit * 2.2, lineCap: .round, lineJoin: .round)
                )
            }

            // Eight short rays that fly out from the disc and fade.
            let burst = phase(0.5, 1)
            if burst > 0, burst < 1 {
                let eased = GlyphDrawing.easeOut(burst)
                let from = radius * (1.15 + 0.3 * eased)
                let length = radius * 0.28 * (1 - eased)
                var rays = Path()
                for k in 0..<8 {
                    let angle = (22.5 + Double(k) * 45) * .pi / 180
                    let direction = CGPoint(x: cos(angle), y: sin(angle))
                    rays.move(to: CGPoint(x: center.x + direction.x * from, y: center.y + direction.y * from))
                    rays.addLine(to: CGPoint(
                        x: center.x + direction.x * (from + length), y: center.y + direction.y * (from + length)
                    ))
                }
                context.opacity = 1 - burst
                context.stroke(rays, with: .color(color), style: StrokeStyle(lineWidth: radius * 0.09, lineCap: .round))
            }
        }
    }

    /// A spring-like overshoot for the disc, as one curve, so the drawing is one timeline.
    static func overshoot(_ t: Double) -> Double {
        UnitCurve.bezier(startControlPoint: UnitPoint(x: 0.34, y: 1.56), endControlPoint: UnitPoint(x: 0.64, y: 1)).value(at: t)
    }
}

/// A list's empty state (5.3): the all clear once a day, else "No open
/// tasks". A row of the list, above the add field, so the Completed group
/// can follow it.
struct ListEmptyRow: View {
    let allClear: Bool
    let color: Color
    /// The list has no tasks at all, open or done.
    let isEmpty: Bool

    var body: some View {
        Group {
            if allClear {
                AllClearView(color: color)
            } else {
                VStack(spacing: 6) {
                    Image(systemName: isEmpty ? "tray" : "checkmark.circle")
                        .font(.system(size: 26))
                        .foregroundStyle(.tertiary)
                        .accessibilityHidden(true)
                    Text(isEmpty ? "No tasks yet" : "No open tasks")
                        .font(.system(size: 13, weight: .semibold))
                    Text(isEmpty ? "Add one below, or press N." : "Add one below, or open Completed.")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 24)
                .accessibilityElement(children: .combine)
            }
        }
        .transition(.opacity)
    }
}

#if DEBUG
/// The all clear at four moments of its drawing and finished, in both
/// appearances: the preview, and `MotionTests`' contact sheet.
struct AllClearGallery: View {
    var body: some View {
        PreviewAppearances {
            VStack(alignment: .leading, spacing: 12) {
                Strip()
                AllClearView(color: ListColor.sky.color, animates: false).frame(width: 360)
            }
        }
    }

    /// The drawing at moments of its 900 ms.
    struct Strip: View {
        var body: some View {
            HStack(spacing: 8) {
                ForEach([0.15, 0.3, 0.45, 0.6, 0.75, 0.9, 1.0], id: \.self) { t in
                    VStack(spacing: 2) {
                        AllClearDrawing(progress: t, color: ListColor.mint.color).frame(width: 72, height: 72)
                        Text("\(Int((t * Motion.allClearSeconds * 1000).rounded())) ms").font(.caption.monospacedDigit())
                    }
                }
            }
        }
    }
}

#Preview("All clear") { AllClearGallery() }
#endif
