import AppKit
import UserNotifications

/// Owns the app model, so it exists before launch finishes: a notification
/// button that launched BackLog arrives then, before any scene is built.
@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate {
    let app = AppModel()
    private var notificationDelegate: NotificationDelegate?

    func applicationWillFinishLaunching(_ notification: Notification) {
        guard app.usesSystemServices else { return }
        let app = app
        let delegate = NotificationDelegate { action, taskId in
            await app.handleReminder(action, taskId: taskId)
        }
        notificationDelegate = delegate
        UNUserNotificationCenter.current().delegate = delegate
        SystemNotifications.registerCategory()
    }

    /// The menu bar keeps BackLog running with every window closed (spec,
    /// Mac app › Three surfaces (2)).
    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { false }

    /// A click on the Dock icon with no window open brings the main window back.
    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows: Bool) -> Bool {
        if !hasVisibleWindows { app.showMainWindow() }
        return true
    }
}
