import BackLogCore
import Foundation
import UserNotifications

/// `NotificationScheduling` on the real Notification Centre.
struct SystemNotifications: NotificationScheduling {
    static let categoryId = "reminder"
    static let taskIdKey = "taskId"

    private var center: UNUserNotificationCenter { .current() }

    /// The Complete and Snooze buttons. None of them brings BackLog forward.
    static func registerCategory() {
        let category = UNNotificationCategory(
            identifier: categoryId,
            actions: [
                UNNotificationAction(identifier: ReminderAction.completeId, title: "Complete"),
                UNNotificationAction(identifier: ReminderAction.snooze10Id, title: "Snooze 10 min"),
                UNNotificationAction(identifier: ReminderAction.snooze60Id, title: "Snooze 1 hour"),
            ],
            intentIdentifiers: []
        )
        UNUserNotificationCenter.current().setNotificationCategories([category])
    }

    func requestAuthorization() async -> Bool {
        (try? await center.requestAuthorization(options: [.alert, .sound])) ?? false
    }

    func pendingIds() async -> [String] {
        await center.pendingNotificationRequests().map(\.identifier)
    }

    func deliveredIds() async -> [String] {
        await center.deliveredNotifications().map(\.request.identifier)
    }

    func remove(_ ids: [String]) async {
        center.removePendingNotificationRequests(withIdentifiers: ids)
        center.removeDeliveredNotifications(withIdentifiers: ids)
    }

    func removeDelivered(_ ids: [String]) async {
        center.removeDeliveredNotifications(withIdentifiers: ids)
    }

    func schedule(_ reminder: PlannedReminder) async throws {
        try await center.add(Self.request(for: reminder))
    }

    static func request(for reminder: PlannedReminder) -> UNNotificationRequest {
        let content = UNMutableNotificationContent()
        content.title = reminder.title
        if let date = reminder.dueDate {
            let today = PickerDates.localDate(.now)
            content.body = "Due " + DueLabel(date: date, time: reminder.dueTime, today: today).text.lowercasedFirstDay
        }
        content.sound = .default
        content.categoryIdentifier = categoryId
        content.userInfo = [taskIdKey: reminder.taskId]
        // The planner gives a fixed instant (D6), so the trigger is pinned to
        // UTC: a floating one would move with a later zone change by itself.
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = .gmt
        let fireAt = Date(timeIntervalSince1970: TimeInterval(reminder.fireAtMillis) / 1000)
        var components = utc.dateComponents([.year, .month, .day, .hour, .minute, .second], from: fireAt)
        components.timeZone = .gmt
        let trigger = UNCalendarNotificationTrigger(dateMatching: components, repeats: false)
        return UNNotificationRequest(identifier: reminder.notificationId, content: content, trigger: trigger)
    }
}

private extension String {
    /// "Today 17:00" reads "Due today 17:00"; a weekday or date keeps its case.
    var lowercasedFirstDay: String {
        for word in ["Yesterday", "Today", "Tomorrow"] where hasPrefix(word) {
            return word.lowercased() + dropFirst(word.count)
        }
        return self
    }
}

/// Receives notification clicks and buttons, and shows reminders while
/// BackLog is in front. It's set before launch finishes, so a button pressed
/// while BackLog wasn't running still arrives.
final class NotificationDelegate: NSObject, UNUserNotificationCenterDelegate, Sendable {
    private let handler: @MainActor @Sendable (ReminderAction, String) async -> Void

    init(handler: @escaping @MainActor @Sendable (ReminderAction, String) async -> Void) {
        self.handler = handler
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse
    ) async {
        let request = response.notification.request
        guard let action = ReminderAction(
            identifier: response.actionIdentifier, defaultIdentifier: UNNotificationDefaultActionIdentifier
        ),
            let taskId = request.content.userInfo[SystemNotifications.taskIdKey] as? String
            ?? ReminderAction.taskId(fromNotificationId: request.identifier)
        else { return }
        await handler(action, taskId)
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter, willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        [.banner, .list, .sound]
    }
}
