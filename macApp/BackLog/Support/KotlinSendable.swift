import BackLogCore

// Kotlin classes reach Swift as plain ObjC classes, which Swift 6 treats as
// non-Sendable, so passing one across actors (a SKIE `async` method's
// receiver or result) is a "sending risks data race" error. Declare the
// thread-safe and immutable shared types here, one line per type.

// The open database (2.1): immutable references to the repositories below,
// returned from the async `openLocalData` to the main actor.
extension LocalData: @retroactive @unchecked Sendable {}
// The tests' clock (2.2): one atomic value.
extension ManualClock: @retroactive @unchecked Sendable {}

// Repositories (1.4): every write runs under one lock in the shared core, so
// they're safe to call from any actor. Their inputs and results are immutable.
extension TaskRepository: @retroactive @unchecked Sendable {}
extension ListRepository: @retroactive @unchecked Sendable {}
extension UndoRepository: @retroactive @unchecked Sendable {}
extension UndoSet: @retroactive @unchecked Sendable {}
extension Created: @retroactive @unchecked Sendable {}
extension Completion: @retroactive @unchecked Sendable {}
extension TaskDraft: @retroactive @unchecked Sendable {}

// Read Flows (1.5). The date views have no mutable state of their own, and
// every snapshot a Flow emits is an immutable data class.
extension DateViewRepository: @retroactive @unchecked Sendable {}
extension TaskList: @retroactive @unchecked Sendable {}
extension TaskItem: @retroactive @unchecked Sendable {}
extension ListSummary: @retroactive @unchecked Sendable {}
extension ListContents: @retroactive @unchecked Sendable {}
extension TaskSummary: @retroactive @unchecked Sendable {}
extension SubtaskProgress: @retroactive @unchecked Sendable {}
extension Checklist: @retroactive @unchecked Sendable {}
extension TaskDetail: @retroactive @unchecked Sendable {}
extension DueSection: @retroactive @unchecked Sendable {}
// The calendar (5.1).
extension CalendarDay: @retroactive @unchecked Sendable {}
extension CalendarEntry: @retroactive @unchecked Sendable {}
extension SearchHit: @retroactive @unchecked Sendable {}
extension Snippet: @retroactive @unchecked Sendable {}
extension TextSpan: @retroactive @unchecked Sendable {}

// Device calendar events (5.25, 5.26): immutable values. EventKit's reads run
// off the main actor and hand their events back.
extension DeviceEvent: @retroactive @unchecked Sendable {}
extension DeviceCalendar: @retroactive @unchecked Sendable {}
extension EventWindow: @retroactive @unchecked Sendable {}
extension EventDay: @retroactive @unchecked Sendable {}
extension EventOnDay: @retroactive @unchecked Sendable {}

// kotlinx-datetime values (2.3): immutable. The inspector passes due dates and
// times to async writes.
extension Kotlinx_datetimeLocalDate: @retroactive @unchecked Sendable {}
extension Kotlinx_datetimeLocalTime: @retroactive @unchecked Sendable {}

// Repeat rules (1.6): immutable, so the inspector can hold one across actors.
extension RepeatRule: @retroactive @unchecked Sendable {}
extension WeekdayRule: @retroactive @unchecked Sendable {}

// Quick-add (1.8): `TaskRepository.createFromQuickAdd` is async and takes a
// ParseResult, an immutable data class.
extension ParseResult: @retroactive @unchecked Sendable {}

// Reminders and backup (1.9): repositories with no mutable state of their own,
// and the immutable values they return.
extension ReminderRepository: @retroactive @unchecked Sendable {}
extension ReminderPlan: @retroactive @unchecked Sendable {}
extension PlannedReminder: @retroactive @unchecked Sendable {}
extension ReminderDiff: @retroactive @unchecked Sendable {}
extension BackupRepository: @retroactive @unchecked Sendable {}

// Contexts and fields (1.10): a repository like the others, and the immutable
// values it and the views return. `ContextRenameResult` is a sealed interface,
// so it reaches Swift as a protocol and needs no line, like `IndentResult`.
extension ContextRepository: @retroactive @unchecked Sendable {}
extension ContextItem: @retroactive @unchecked Sendable {}
extension TaskField: @retroactive @unchecked Sendable {}
extension ContextSummary: @retroactive @unchecked Sendable {}
extension ContextContents: @retroactive @unchecked Sendable {}
extension Attached: @retroactive @unchecked Sendable {}

// Task statuses (1.12): a repository like the others, and the immutable
// status it and the views return.
extension StatusRepository: @retroactive @unchecked Sendable {}
extension TaskStatus: @retroactive @unchecked Sendable {}

// Sync (3.5). The engine runs one cycle at a time under its own lock and
// publishes a StateFlow; secrets, statuses, reports and test results are
// immutable.
extension SyncEngine: @retroactive @unchecked Sendable {}
extension SyncSecret: @retroactive @unchecked Sendable {}
extension SyncReport: @retroactive @unchecked Sendable {}
extension SyncStatusIdle: @retroactive @unchecked Sendable {}
extension SyncStatusSyncing: @retroactive @unchecked Sendable {}
extension SyncStatusFailed: @retroactive @unchecked Sendable {}
extension ConnectionTestConnected: @retroactive @unchecked Sendable {}
extension ConnectionTestRefused: @retroactive @unchecked Sendable {}
// Purging (6.1): the devices the Worker waits for, and what forgetting one did.
extension SyncedDevice: @retroactive @unchecked Sendable {}
extension SyncedDevicesLoaded: @retroactive @unchecked Sendable {}
extension SyncedDevicesFailed: @retroactive @unchecked Sendable {}
extension ForgetDeviceResultForgotten: @retroactive @unchecked Sendable {}
extension ForgetDeviceResultFailed: @retroactive @unchecked Sendable {}
