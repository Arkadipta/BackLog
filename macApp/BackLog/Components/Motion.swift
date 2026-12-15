import AppKit
import SwiftUI

/// The animated moments' timings (spec, Visual design: short, 150 to 350 ms,
/// spring-based). Android set them first (5.4, D42); the Mac follows them.
enum Motion {
    /// A row closed from a list stays where it was, shown done, before it
    /// moves to the Completed group (D42).
    static let linger: Duration = .milliseconds(600)

    /// What each moment becomes with Reduce Motion on.
    static let crossfadeSeconds = 0.15

    /// The checkbox: the fill, then the tick drawing itself, as one timeline.
    static let checkSeconds = 0.34
    /// Unticking runs the same timeline back, faster.
    static let uncheckSeconds = 0.2

    /// The strike-through's sweep, which starts as the tick does.
    static let strikeSeconds = 0.3
    static let strikeDelaySeconds = 0.12

    /// Quick-add opening: scale 0.96 to 1 and a fade.
    static let panelSeconds = 0.12
    static let panelScale: CGFloat = 0.96

    /// A count rolling to its new value.
    static let countSeconds = 0.22

    /// The sync dot's pulse, each way. Longer than a moment: it's a state, not an event.
    static let pulseSeconds = 0.7

    /// The "all clear" drawing, start to finish.
    static let allClearSeconds = 0.9

    /// A row moving to its new place, or sub-tasks opening: Android's
    /// no-bounce spring at medium-low stiffness (400).
    static var placement: Animation { .interpolatingSpring(mass: 1, stiffness: 400, damping: 40) }
    /// How long `placement` takes to come within half a point over 300 pt:
    /// it's critically damped at 20 rad/s, so (1 + 20t)e^(-20t) < 0.002 by
    /// then. What waits for rows to finish moving waits this long.
    static let placementSettle: Duration = .milliseconds(450)

    /// Something small popping in: a quick-add chip, the checkbox's bump.
    /// Android's 0.55 damping ratio at medium stiffness (1500).
    static var pop: Animation { .interpolatingSpring(mass: 1, stiffness: 1500, damping: 2 * 0.55 * 1500.0.squareRoot()) }

    /// The crossfade that stands in for motion.
    static var crossfade: Animation { .linear(duration: crossfadeSeconds) }

    /// `animation`, or the crossfade with Reduce Motion on.
    static func or(_ animation: Animation, reduced: Bool) -> Animation {
        reduced ? crossfade : animation
    }

    /// For rows a table inserts or removes (sub-tasks, the Completed group).
    /// A table slides rows under any animation, even a crossfade, so with
    /// Reduce Motion they change at once.
    @MainActor static var rowChange: Animation? {
        isReduced ? nil : placement
    }

    /// The system's Reduce Motion, or the Debug override. For code outside
    /// a view; views read `\.reducedMotion`.
    @MainActor static var isReduced: Bool {
        forcedReduced || NSWorkspace.shared.accessibilityDisplayShouldReduceMotion
    }

    /// Reduce Motion without changing the system setting: tests, and a
    /// Debug build launched with `BACKLOG_REDUCE_MOTION=1`, so each moment
    /// can be checked as a crossfade in a scratch profile.
    @MainActor static var forcedReduced: Bool = {
        #if DEBUG
        ProcessInfo.processInfo.environment["BACKLOG_REDUCE_MOTION"] == "1"
        #else
        false
        #endif
    }()
}

extension EnvironmentValues {
    /// Reduce Motion, as the app's moments read it: the system's setting,
    /// or `Motion.forcedReduced`. `FollowsReduceMotion` keeps it current.
    @Entry var reducedMotion = false
}

/// Puts the system's Reduce Motion, or the override, in `\.reducedMotion`.
/// On each window's root view.
struct FollowsReduceMotion: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var system

    func body(content: Content) -> some View {
        content.environment(\.reducedMotion, system || Motion.forcedReduced)
    }
}

extension View {
    func followsReduceMotion() -> some View { modifier(FollowsReduceMotion()) }
}

// MARK: - Strike-through (5.3)

extension View {
    /// A line through text that sweeps left to right as `struck` turns
    /// on, and greys the text, as a task closes (D42): over 300 ms from
    /// 120 ms in, and back in 200 ms. A crossfade with Reduce Motion. For
    /// one line of text at `size`; it replaces `strikethrough`, which can't
    /// animate.
    func struckThrough(_ struck: Bool, size: CGFloat = NSFont.systemFontSize) -> some View {
        modifier(StruckThrough(struck: struck, size: size))
    }
}

private struct StruckThrough: ViewModifier {
    let struck: Bool
    let size: CGFloat
    @Environment(\.reducedMotion) private var reduced

    func body(content: Content) -> some View {
        content
            .modifier(StrikeLine(progress: struck ? 1 : 0, reduced: reduced, size: size))
            // Outside the line, so the line is in the text's grey, as the
            // system's strikethrough is (5.17).
            .foregroundStyle(Color.primary.opacity(struck ? 0.5 : 1))
            .animation(animation, value: struck)
    }

    private var animation: Animation {
        if reduced { return Motion.crossfade }
        return struck
            ? .easeOut(duration: Motion.strikeSeconds).delay(Motion.strikeDelaySeconds)
            : .easeIn(duration: Motion.uncheckSeconds)
    }
}

/// The line, drawn `progress` of the way across, where the system's
/// strikethrough sits: centred half an x-height above the baseline
/// (measured against `strikethrough` on SF Pro). It's in the foreground
/// style around it, which `StruckThrough` greys with the text.
private struct StrikeLine: ViewModifier, Animatable {
    var progress: Double
    let reduced: Bool
    let size: CGFloat

    nonisolated var animatableData: Double {
        get { progress }
        set { progress = newValue }
    }

    func body(content: Content) -> some View {
        let font = NSFont.systemFont(ofSize: size)
        let thickness = max(1, font.underlineThickness)
        let above = font.xHeight / 2
        content.overlay(alignment: Alignment(horizontal: .leading, vertical: .firstTextBaseline)) {
            if progress > 0 {
                Rectangle()
                    .fill(.foreground)
                    .frame(height: thickness)
                    .scaleEffect(x: reduced ? 1 : progress, y: 1, anchor: .leading)
                    .opacity(reduced ? progress : 1)
                    .alignmentGuide(.firstTextBaseline) { $0[.bottom] + above - thickness / 2 }
                    .accessibilityHidden(true)
            }
        }
    }
}

// MARK: - Rolling counts (5.3)

/// A line of text whose numbers roll when they change (D42): each number
/// slides out and the new one in, up for a bigger number and down for a
/// smaller one, over 220 ms; the words around it stay still. A crossfade
/// with Reduce Motion. Use it in a font with tabular figures, so the words
/// beside a count don't shift.
struct RollingText: View {
    let text: String
    @Environment(\.reducedMotion) private var reduced

    init(_ text: String) {
        self.text = text
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 0) {
            ForEach(Array(Self.runs(text).enumerated()), id: \.offset) { _, run in
                switch run {
                case .number(let digits, let value):
                    Text(verbatim: digits)
                        .contentTransition(reduced ? .opacity : .numericText(value: Double(value)))
                case .text(let words):
                    Text(verbatim: words)
                }
            }
        }
        .lineLimit(1)
        .animation(Motion.or(.smooth(duration: Motion.countSeconds), reduced: reduced), value: text)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(text)
    }

    enum Run: Equatable {
        case number(String, Int)
        case text(String)
    }

    /// The text cut into runs of digits and of everything else, as
    /// Android's `numberRuns`.
    static func runs(_ text: String) -> [Run] {
        var runs: [Run] = []
        var current = ""
        var inNumber = false
        func flush() {
            guard !current.isEmpty else { return }
            runs.append(inNumber ? .number(current, Int(current) ?? 0) : .text(current))
            current = ""
        }
        for character in text {
            let digit = character.isASCII && character.isNumber
            if digit != inNumber {
                flush()
                inNumber = digit
            }
            current.append(character)
        }
        flush()
        return runs
    }
}

/// A count that rolls as it changes (`RollingText`), in tabular figures.
struct RollingCount: View {
    let value: Int

    init(_ value: Int) {
        self.value = value
    }

    var body: some View {
        RollingText(value.formatted(.number)).monospacedDigit()
    }
}

#if DEBUG
/// The strike-through at a fixed point of its sweep, for previews and the
/// contact sheet in `MotionTests`.
struct StrikePreview: ViewModifier {
    let progress: Double

    func body(content: Content) -> some View {
        content
            .modifier(StrikeLine(progress: progress, reduced: false, size: NSFont.systemFontSize))
            .foregroundStyle(Color.primary.opacity(1 - 0.5 * progress))
    }
}
#endif
