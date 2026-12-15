import BackLogCore
import SwiftUI

/// The sync dot (spec, Visual design › Animated moments): idle, pulsing while
/// syncing, amber after a failure. No spinners in the content. Its colour
/// eases; it breathes (scale and alpha, 700 ms each way) while syncing, but
/// not with Reduce Motion, where its colour already says so (D42).
struct SyncDotShape: View {
    let status: SyncStatus?
    @Environment(\.reducedMotion) private var reduced
    @State private var pulsing = false

    var body: some View {
        let breathes = isSyncing && !reduced
        Circle()
            .fill(color)
            .animation(Motion.or(.easeOut(duration: Motion.crossfadeSeconds), reduced: reduced), value: color)
            .frame(width: 8, height: 8)
            .scaleEffect(breathes && pulsing ? 1.35 : 1)
            .opacity(breathes && pulsing ? 0.45 : 1)
            .animation(
                breathes ? .easeInOut(duration: Motion.pulseSeconds).repeatForever(autoreverses: true) : .easeOut(duration: 0.2),
                value: pulsing
            )
            .onChange(of: breathes, initial: true) { pulsing = breathes }
            .accessibilityHidden(true)
    }

    private var isSyncing: Bool {
        guard let status else { return false }
        if case .syncing = onEnum(of: status) { return true }
        return false
    }

    private var color: Color {
        guard let status else { return .secondary }
        switch onEnum(of: status) {
        case .idle(let idle): return idle.lastSuccessAt == nil ? .secondary : .green
        case .syncing: return .accentColor
        case .failed: return .orange
        }
    }
}

/// The sidebar's sync line (5.11): the dot and the state in words ("Up to
/// date", amber "Sync paused"), with the status and the last success in a
/// popover and the last sync time as its tooltip. Shown only once the Mac is
/// paired.
struct SyncDotButton: View {
    let sync: SyncModel
    var showsWords = false
    @State private var showsPopover = false

    var body: some View {
        Button {
            showsPopover.toggle()
        } label: {
            HStack(spacing: 6) {
                SyncDotShape(status: sync.status)
                if showsWords {
                    Text(SyncStatusLabel.title(of: sync.status))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            .padding(.vertical, 6)
            .padding(.horizontal, showsWords ? 0 : 6)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .help(helpText)
        .accessibilityLabel("Sync status")
        .accessibilityValue(helpText)
        .popover(isPresented: $showsPopover, arrowEdge: .top) {
            VStack(alignment: .leading, spacing: 12) {
                SyncStatusLabel(status: sync.status)
                HStack {
                    SettingsLink { Text("Sync Settings…") }
                    Spacer()
                    Button("Sync Now") { sync.syncNow() }
                        .keyboardShortcut(.defaultAction)
                }
                .controlSize(.small)
            }
            .padding(14)
            .frame(width: 280, alignment: .leading)
        }
    }

    private var helpText: String {
        guard let status = sync.status else { return "Not syncing" }
        switch onEnum(of: status) {
        case .idle(let idle):
            guard let at = idle.lastSuccessAt else { return "Waiting to sync" }
            let date = Date(timeIntervalSince1970: Double(at.int64Value) / 1000)
            return "Last synced " + date.formatted(date: .abbreviated, time: .shortened)
        case .syncing: return "Syncing"
        case .failed(let failed): return SyncModel.describe(failed.kind, failed.message, newSecret: false)
        }
    }
}
