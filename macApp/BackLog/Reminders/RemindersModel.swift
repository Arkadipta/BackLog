import AppKit
import BackLogCore
import Foundation
import os

/// The reminders' notifications and what their buttons do. The buttons work
/// with the main window closed, since the models outlive it.
@MainActor
final class RemindersModel {
    /// Nil where nothing is scheduled: the hosted tests, unless they pass one.
    let scheduler: ReminderScheduler?
    private let repository: ReminderRepository
    private let tasks: TaskRepository
    private let undo: UndoModel
    private let log = Logger(subsystem: "com.backlog.app", category: "reminders")

    init(repository: ReminderRepository, tasks: TaskRepository, undo: UndoModel, notifications: NotificationScheduling?) {
        self.repository = repository
        self.tasks = tasks
        self.undo = undo
        scheduler = notifications.map { ReminderScheduler(repository: repository, notifications: $0) }
    }

    private var activation: NSObjectProtocol?

    func start() {
        guard let scheduler, activation == nil else { return }
        scheduler.start()
        // Notifications may have been allowed in System Settings meanwhile.
        activation = NotificationCenter.default.addObserver(
            forName: NSApplication.didBecomeActiveNotification, object: nil, queue: .main
        ) { [weak scheduler] _ in
            MainActor.assumeIsolated { scheduler?.retry() }
        }
    }

    /// Complete or Snooze. A stale notification, whose task has since been
    /// done or deleted, does nothing (1.9's notes).
    func perform(_ action: ReminderAction, taskId: String) async {
        do {
            switch action {
            case .open:
                break
            case .complete:
                // Leaves sub-tasks open: there's nowhere to ask. Undoable from
                // the main window, if it's open.
                if let completion = try await repository.complete(taskId: taskId) {
                    undo.register(completion.undo, named: "Complete")
                }
            case .snooze(let minutes):
                // Not an undo step: undoing it would only move the reminder
                // back into the past.
                _ = try await repository.snooze(taskId: taskId, minutes: Int32(minutes))
            }
        } catch {
            log.error("Reminder action failed for \(taskId, privacy: .public): \(error.localizedDescription, privacy: .public)")
        }
    }

    /// The task as it is now, or nil if it's gone.
    func task(_ id: String) async -> TaskItem? {
        for await detail in tasks.detail(taskId: id) {
            return detail?.task
        }
        return nil
    }
}
