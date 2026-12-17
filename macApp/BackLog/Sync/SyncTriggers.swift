import AppKit
import Foundation

/// When the Mac syncs (spec, Sync › Phase 1; 3.5): 2 s after a local change,
/// when BackLog comes to the front, every 30 s while it stays there (D38),
/// every 5 minutes, and on wake. With Syncthing, also a second after another
/// device's files change in the folder (6.3). Also when a
/// failed cycle's backoff ends, so a short outage clears without waiting for
/// the next 5-minute tick. The engine runs one cycle at a time and folds
/// overlapping calls, so triggers can fire freely.
@MainActor
final class SyncTriggers {
    struct Timing {
        var debounce: Duration = .seconds(2)
        var interval: Duration = .seconds(5 * 60)
        /// In front, so that a phone's edit shows while you look.
        var whileActive: Duration = .seconds(30)
        /// Wi-Fi takes a moment to come back after wake.
        var afterWake: Duration = .seconds(3)
        /// Syncthing delivers a batch of files over a moment (6.3).
        var folderSettle: Duration = .seconds(1)
    }

    /// Runs a cycle; returns when to try again after a failure, if anything says so.
    typealias Run = @MainActor (_ force: Bool) async -> Date?

    private let timing: Timing
    private let run: Run
    private var debounced: Task<Void, Never>?
    private var settling: Task<Void, Never>?
    private var retry: Task<Void, Never>?
    private var periodic: Task<Void, Never>?
    private var active: Task<Void, Never>?
    private var tokens: [(NotificationCenter, NSObjectProtocol)] = []

    init(timing: Timing = Timing(), run: @escaping Run) {
        self.timing = timing
        self.run = run
    }

    /// Syncs now, then on every trigger until `stop()`.
    func start() {
        guard periodic == nil else { return }
        let interval = timing.interval
        periodic = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                self?.fire()
                try? await Task.sleep(for: interval)
            }
        }
        observe(NotificationCenter.default, NSApplication.didBecomeActiveNotification) {
            $0.fire()
            $0.pollWhileActive()
        }
        observe(NotificationCenter.default, NSApplication.didResignActiveNotification) {
            $0.active?.cancel()
            $0.active = nil
        }
        if NSApp.isActive { pollWhileActive() }
        observe(NSWorkspace.shared.notificationCenter, NSWorkspace.didWakeNotification) { $0.fire(after: $0.timing.afterWake) }
    }

    func stop() {
        for task in [debounced, settling, retry, periodic, active] { task?.cancel() }
        debounced = nil
        settling = nil
        retry = nil
        periodic = nil
        active = nil
        tokens.forEach { $0.removeObserver($1) }
        tokens = []
    }

    /// Something changed here: sync once the edits pause for the debounce.
    func localChange() {
        guard periodic != nil else { return }
        debounced?.cancel()
        debounced = Task { @MainActor [weak self, timing] in
            try? await Task.sleep(for: timing.debounce)
            guard !Task.isCancelled else { return }
            self?.fire()
        }
    }

    /// Another device's files changed in the Syncthing folder (6.3): sync once
    /// they stop changing for a moment.
    func folderChanged() {
        guard periodic != nil else { return }
        settling?.cancel()
        settling = Task { @MainActor [weak self, timing] in
            try? await Task.sleep(for: timing.folderSettle)
            guard !Task.isCancelled else { return }
            self?.fire()
        }
    }

    /// "Sync Now": ignores a backoff, though not the daily limit's pause.
    func syncNow() {
        fire(force: true)
    }

    private func pollWhileActive() {
        active?.cancel()
        let pause = timing.whileActive
        active = Task { @MainActor [weak self] in
            while true {
                try? await Task.sleep(for: pause)
                guard !Task.isCancelled else { return }
                self?.fire()
            }
        }
    }

    private func fire(force: Bool = false, after delay: Duration? = nil) {
        Task { @MainActor [weak self] in
            if let delay { try? await Task.sleep(for: delay) }
            guard let self, self.periodic != nil else { return }
            let retryAt = await self.run(force)
            self.scheduleRetry(at: retryAt)
        }
    }

    /// One retry at the end of a backoff, if it ends before the next tick.
    private func scheduleRetry(at date: Date?) {
        retry?.cancel()
        retry = nil
        guard let date else { return }
        let wait = date.timeIntervalSinceNow
        guard wait < timing.interval.seconds else { return }
        retry = Task { @MainActor [weak self] in
            // A moment past it, so the engine's clock agrees the wait is over.
            try? await Task.sleep(for: .seconds(max(wait, 0)) + .milliseconds(250))
            guard !Task.isCancelled else { return }
            self?.fire()
        }
    }

    private func observe(_ center: NotificationCenter, _ name: Notification.Name, _ body: @escaping @MainActor (SyncTriggers) -> Void) {
        let token = center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated {
                if let self { body(self) }
            }
        }
        tokens.append((center, token))
    }
}

private extension Duration {
    var seconds: Double {
        let (s, attoseconds) = components
        return Double(s) + Double(attoseconds) / 1e18
    }
}
