import AppKit
import Observation

/// Settings › General › Show in Dock (D35).
enum DockIcon: String {
    case always
    case whileWindowOpen
}

/// Keeps BackLog's Dock icon as Settings says. With `whileWindowOpen`, closing
/// the last ordinary window makes BackLog an accessory app, which has no Dock
/// icon, menu bar or Cmd+Tab entry, and opening one makes it regular again.
///
/// Only an ordinary window closing hides the icon. The menu bar's window also
/// closes as it opens the main window, which isn't on screen yet at that point.
@MainActor
final class DockController {
    private let settings: AppSettings
    private let center: NotificationCenter
    private let hasOpenWindow: @MainActor () -> Bool
    private let setPolicy: @MainActor (NSApplication.ActivationPolicy) -> Void
    private var policy = NSApplication.ActivationPolicy.regular
    private var tokens: [NSObjectProtocol] = []

    /// The tests pass their own centre and closures; the app's policy is then left alone.
    init(
        settings: AppSettings,
        center: NotificationCenter = .default,
        hasOpenWindow: @escaping @MainActor () -> Bool = { NSApp.windows.contains { DockController.isOpen($0) } },
        setPolicy: @escaping @MainActor (NSApplication.ActivationPolicy) -> Void = { _ = NSApp.setActivationPolicy($0) }
    ) {
        self.settings = settings
        self.center = center
        self.hasOpenWindow = hasOpenWindow
        self.setPolicy = setPolicy
        followSetting()
        on(NSWindow.willCloseNotification) { [weak self] in
            // Once it has closed.
            Task { @MainActor in self?.update() }
        }
        // `willShowWindow` covers every way to open one; this is for any it misses.
        on(NSWindow.didBecomeKeyNotification) { [weak self] in self?.willShowWindow() }
    }

    isolated deinit {
        tokens.forEach(center.removeObserver)
    }

    /// Brings the Dock icon back for a window that's about to open.
    func willShowWindow() {
        set(.regular)
    }

    /// The main window and Settings count. The menu bar's window, the
    /// quick-add panel and system panels don't. `canBecomeMain` is no help:
    /// it's false for a window that's minimised or not on screen yet.
    static func isOrdinary(_ window: NSWindow) -> Bool {
        window.styleMask.contains(.titled) && !(window is NSPanel)
    }

    /// A window minimised to the Dock is open: without its icon it would be hard to find.
    static func isOpen(_ window: NSWindow) -> Bool {
        isOrdinary(window) && (window.isVisible || window.isMiniaturized)
    }

    private func update() {
        set(settings.dockIcon == .always || hasOpenWindow() ? .regular : .accessory)
    }

    private func set(_ next: NSApplication.ActivationPolicy) {
        guard next != policy else { return }
        policy = next
        setPolicy(next)
    }

    private func followSetting() {
        withObservationTracking {
            _ = settings.dockIcon
        } onChange: { [weak self] in
            // Called before the change lands.
            Task { @MainActor in
                self?.update()
                self?.followSetting()
            }
        }
    }

    /// Calls `body` when an ordinary window posts the notification.
    private func on(_ name: Notification.Name, _ body: @escaping @MainActor () -> Void) {
        tokens.append(center.addObserver(forName: name, object: nil, queue: .main) { note in
            // Posted and read on the main thread.
            nonisolated(unsafe) let object = note.object
            MainActor.assumeIsolated {
                guard let window = object as? NSWindow, Self.isOrdinary(window) else { return }
                body()
            }
        })
    }
}
