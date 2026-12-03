import BackLogCore
import Foundation
import os

/// What the scheduler needs from the notification system. The app uses
/// `SystemNotifications`; the tests use a fake.
protocol NotificationScheduling: Sendable {
    /// Asks once, and returns once it's answered: true if reminders may show.
    func requestAuthorization() async -> Bool
    /// The ids of every reminder waiting to fire.
    func pendingIds() async -> [String]
    /// The ids of every reminder on screen, in Notification Centre.
    func deliveredIds() async -> [String]
    /// Removes these reminders whether they're waiting or on screen.
    func remove(_ ids: [String]) async
    /// Removes these only if they're on screen.
    func removeDelivered(_ ids: [String]) async
    /// Schedules the reminder, replacing a waiting one with its id.
    func schedule(_ reminder: PlannedReminder) async throws
}

/// Keeps the notifications in step with the shared planner (1.9; D25): on
/// launch, after every change, at the daily rollover, and after
/// `DateViewRepository.timeChanged()`, which `DateViewsModel` calls on wake
/// and on clock and time-zone changes.
@MainActor
final class ReminderScheduler {
    /// At most this many reminders wait to fire (D25).
    static let cap: Int32 = 60

    private let repository: ReminderRepository
    private let notifications: NotificationScheduling
    /// The plan the notifications match, less any reminder that couldn't be
    /// scheduled; nil until the first one is applied.
    private(set) var applied: ReminderPlan?
    /// The last plan applied, whole.
    private var latest: ReminderPlan?
    private var observation: Task<Void, Never>?
    /// The step applied last, which the next one waits for.
    private var tail: Task<Void, Never>?
    private var askedForPermission = false
    private let log = Logger(subsystem: "com.backlog.app", category: "reminders")

    init(repository: ReminderRepository, notifications: NotificationScheduling) {
        self.repository = repository
        self.notifications = notifications
    }

    func start() {
        guard observation == nil else { return }
        let plans = repository.plans(cap: Self.cap)
        observation = Task { @MainActor [weak self] in
            for await plan in plans {
                guard let self, !Task.isCancelled else { return }
                self.enqueue(plan)
            }
        }
    }

    func stop() {
        observation?.cancel()
        observation = nil
    }

    /// Some reminders couldn't be scheduled, such as before permission was given.
    var hasUnscheduled: Bool { applied != latest }

    /// Schedules what couldn't be scheduled before. Notifications may have
    /// been allowed since, in System Settings.
    func retry() {
        guard hasUnscheduled else { return }
        enqueue(nil)
    }

    /// Waits until every plan so far is applied.
    func settle() async {
        await tail?.value
    }

    /// One plan at a time, in order: each diff is from the plan before it.
    /// Nil applies the latest plan again.
    private func enqueue(_ plan: ReminderPlan?) {
        let previous = tail
        tail = Task { @MainActor [weak self] in
            await previous?.value
            guard let self, let plan = plan ?? self.latest else { return }
            await self.apply(plan)
        }
    }

    /// Makes the notifications match `plan`, doing as little as it can.
    private func apply(_ plan: ReminderPlan) async {
        latest = plan
        let diff: ReminderDiff
        if let applied {
            diff = plan.diffFrom(previous: applied)
        } else {
            diff = plan.diffFrom(previous: .companion.EMPTY)
            await reconcile(with: plan)
        }
        if !askedForPermission, !plan.upcoming.isEmpty {
            askedForPermission = true
            // Not awaited here: macOS asks with a notification of its own,
            // which may wait for an answer for a long time. Until then
            // scheduling fails, so once it's allowed, try again.
            let notifications = notifications
            Task { @MainActor [weak self] in
                if await notifications.requestAuthorization() { self?.retry() }
            }
        }
        if !diff.cancel.isEmpty { await notifications.remove(diff.cancel) }
        // A snoozed reminder may still be on screen under the same id.
        let ids = diff.schedule.map(\.notificationId)
        if !ids.isEmpty { await notifications.removeDelivered(ids) }
        var failed: Set<String> = []
        for reminder in diff.schedule {
            do {
                try await notifications.schedule(reminder)
            } catch {
                // An earlier request under this id would ring at the old time.
                await notifications.remove([reminder.notificationId])
                failed.insert(reminder.taskId)
                log.error("Couldn’t schedule \(reminder.notificationId, privacy: .public): \(error.localizedDescription, privacy: .public)")
            }
        }
        // A reminder that failed counts as not scheduled, so the next diff
        // schedules it again.
        applied = failed.isEmpty
            ? plan
            : ReminderPlan(upcoming: plan.upcoming.filter { !failed.contains($0.taskId) }, elapsed: plan.elapsed)
    }

    /// The first plan of a launch. Nothing remembers the plan the last launch
    /// applied (1.9's notes), so the waiting reminders are dropped and the
    /// whole plan is scheduled afresh. Reminders on screen stay only while
    /// their task is open and the plan still has them where they fired;
    /// one whose task was done or deleted while BackLog wasn't running goes.
    private func reconcile(with plan: ReminderPlan) async {
        let pending = await notifications.pendingIds().filter(Self.isReminder)
        if !pending.isEmpty { await notifications.remove(pending) }
        let kept = Set((plan.elapsed + plan.upcoming).map(\.notificationId))
        let stale = await notifications.deliveredIds().filter { Self.isReminder($0) && !kept.contains($0) }
        if !stale.isEmpty { await notifications.remove(stale) }
    }

    private static func isReminder(_ id: String) -> Bool { id.hasPrefix("reminder:") }
}

/// A reminder notification's buttons (spec, Features › Reminders: Mac).
enum ReminderAction: Equatable, Sendable {
    /// A click on the notification itself.
    case open
    case complete
    case snooze(minutes: Int)

    static let completeId = "complete"
    static let snooze10Id = "snooze10"
    static let snooze60Id = "snooze60"

    /// Nil for a dismissal, or an action this version doesn't know.
    init?(identifier: String, defaultIdentifier: String) {
        switch identifier {
        case defaultIdentifier: self = .open
        case Self.completeId: self = .complete
        case Self.snooze10Id: self = .snooze(minutes: 10)
        case Self.snooze60Id: self = .snooze(minutes: 60)
        default: return nil
        }
    }

    /// The task a reminder's notification id belongs to.
    static func taskId(fromNotificationId id: String) -> String? {
        guard id.hasPrefix("reminder:") else { return nil }
        let taskId = String(id.dropFirst("reminder:".count))
        return taskId.isEmpty ? nil : taskId
    }
}
