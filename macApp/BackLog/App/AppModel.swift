import AppKit
import BackLogCore
import Foundation
import KeyboardShortcuts
import Observation

/// Opens the database once per launch and owns every feature model, so they
/// outlive the main window: the menu bar and reminders need them with it closed.
@MainActor @Observable
final class AppModel {
    enum Phase {
        case opening
        case ready(ReadyModels)
        case failed(String)
    }

    private(set) var phase: Phase = .opening
    let settings: AppSettings
    /// The menu bar's titles and enabled items, kept current.
    @ObservationIgnored let menu = MenuStore()
    /// Brings the main window forward; the main window sets it once it's shown.
    @ObservationIgnored var openMainWindow: (() -> Void)?
    /// Hides the Dock icon while no window is open, if Settings says so. Nil in the hosted tests.
    @ObservationIgnored private var dock: DockController?
    @ObservationIgnored private var quickAddPanel: QuickAddPanelController?
    private let environment: AppEnvironment

    /// Callers waiting for the database, such as a notification's button
    /// pressed while BackLog was launching.
    @ObservationIgnored private var readyWaiters: [CheckedContinuation<ReadyModels?, Never>] = []

    init(environment: AppEnvironment = .current) {
        self.environment = environment
        settings = AppSettings(defaults: environment.defaults)
        menu.track(self)
        if environment.opensDatabaseAtLaunch {
            Task { await open() }
            registerHotkeys()
            dock = DockController(settings: settings)
        }
    }

    /// Notifications, hotkeys and the login item. The hosted tests leave them alone.
    var usesSystemServices: Bool { environment.opensDatabaseAtLaunch }

    /// The global hotkeys (spec, Mac app › Global hotkeys). The hosted tests
    /// don't register them.
    private func registerHotkeys() {
        KeyboardShortcuts.onKeyDown(for: .quickAdd) { [weak self] in self?.toggleQuickAdd() }
        KeyboardShortcuts.onKeyDown(for: .showMainWindow) { [weak self] in self?.showMainWindow() }
    }

    /// Opens the quick-add panel without activating the app, or closes it.
    func toggleQuickAdd() {
        guard let ready else { return }
        if quickAddPanel == nil {
            quickAddPanel = QuickAddPanelController(model: ready.quickAdd) { [weak self] saved in
                self?.showMainWindow()
                ready.open(taskId: saved.taskId, listId: saved.listId, parentId: nil)
            }
        }
        quickAddPanel?.toggle()
    }

    /// Activates the app, to show one of its windows.
    func activate() {
        // First, because an app without a Dock icon has no menu bar to show (D35).
        dock?.willShowWindow()
        NSApp.activate()
    }

    /// Activates the app and brings the main window forward.
    func showMainWindow() {
        activate()
        openMainWindow?()
    }

    var ready: ReadyModels? {
        if case .ready(let models) = phase { models } else { nil }
    }

    /// The models once the database is open; nil if it couldn't be.
    func whenReady() async -> ReadyModels? {
        switch phase {
        case .ready(let models): return models
        case .failed: return nil
        case .opening: return await withCheckedContinuation { readyWaiters.append($0) }
        }
    }

    /// A reminder's notification was clicked, or one of its buttons pressed.
    func handleReminder(_ action: ReminderAction, taskId: String) async {
        guard let ready = await whenReady() else { return }
        guard action == .open else { return await ready.reminders.perform(action, taskId: taskId) }
        showMainWindow()
        if let task = await ready.reminders.task(taskId) { ready.open(task) }
    }

    /// Creates, migrates and seeds the database (D5), then starts the models.
    func open() async {
        guard ready == nil else { return }
        phase = .opening
        do {
            let directory = environment.databaseDirectory
            if let directory {
                try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            }
            let data = try await openLocalData(directory: directory?.path(percentEncoded: false))
            #if DEBUG
            if environment.seedsPreviewData { try await PreviewModels.seedIfEmpty(data) }
            #endif
            let notifications: NotificationScheduling? = usesSystemServices ? SystemNotifications() : nil
            let secrets: SecretStore? = usesSystemServices ? KeychainSecretStore(service: environment.keychainService) : nil
            var events: EventSource? = usesSystemServices ? EventKitSource() : nil
            #if DEBUG
            // Scratch screenshots show made-up events, never the Mac's own (5.26).
            if environment.seedsPreviewData {
                events = PreviewData.eventSource()
                settings.showsEvents = true
            }
            #endif
            phase = .ready(ReadyModels(
                data: data, settings: settings, notifications: notifications, secrets: secrets, eventSource: events
            ))
            #if DEBUG
            if let screen = environment.previewScreen.flatMap(MainWindowPreviewKind.init(rawValue:)), let ready {
                Task { await PreviewModels.show(screen, in: ready) }
            } else if let name = environment.previewScreen?.replacing("inspector-", with: ""),
                      let kind = InspectorPreviewKind(rawValue: name), let ready {
                Task { await PreviewModels.show(kind, in: ready) }
            } else if let name = environment.previewScreen?.replacing("quickadd-", with: ""),
                      let kind = QuickAddPreviewKind(rawValue: name), let ready {
                Task {
                    await PreviewModels.show(kind, in: ready)
                    toggleQuickAdd()
                }
            }
            #endif
        } catch {
            phase = .failed(error.localizedDescription)
        }
        let waiters = readyWaiters
        readyWaiters = []
        for waiter in waiters { waiter.resume(returning: ready) }
    }
}

/// The feature models, once there's a database. Each wraps the shared
/// repositories; shared code has no ViewModels (spec, Rules for the shared core).
@MainActor @Observable
final class ReadyModels {
    /// The database the models wrap. Screens go through the models; previews
    /// use it to add data (5.11).
    let data: LocalData
    let settings: AppSettings
    let navigation: NavigationModel
    let undo: UndoModel
    let lists: ListsModel
    let contexts: ContextsModel
    let statuses: StatusesModel
    let dateViews: DateViewsModel
    /// The calendar's month or week, and its selection (5.1).
    let calendar: CalendarModel
    /// Device calendar events: the setting, access and reads (5.26, D51).
    let events: EventsModel
    /// Today's Schedule strip (5.26).
    let schedule: TodaySchedule
    let tasks: TasksModel
    let taskList: TaskListModel
    let inspector: InspectorModel
    let search: SearchModel
    let palette: PaletteModel
    let quickAdd: QuickAddModel
    /// The menu bar's own field, so its text is apart from the panel's.
    let menuBarQuickAdd: QuickAddModel
    /// The view the menu bar's window shows (2.12).
    let menuBar: MenuBarModel
    /// The open task add field's, in the main window (2.8).
    let addField: QuickAddModel
    let reminders: RemindersModel
    let backup: BackupModel
    let sync: SyncModel
    /// Deletes old completed tasks, by each list's setting (5.22).
    let completedSweep: CompletedSweep

    /// With `notifications`, reminders are scheduled there. With `secrets`,
    /// a saved pairing is picked up and syncs on its triggers; without, sync
    /// keeps its secret in memory and runs only when asked. Device events
    /// come from `eventSource`, or nowhere; `eventClock` fades Today's.
    init(
        data: LocalData, settings: AppSettings, notifications: NotificationScheduling? = nil, secrets: SecretStore? = nil,
        eventSource: EventSource? = nil, eventClock: EventClock = SystemEventClock()
    ) {
        self.data = data
        self.settings = settings
        navigation = NavigationModel()
        undo = UndoModel(repository: data.undo)
        statuses = StatusesModel(repository: data.statuses, undo: undo)
        let completedSweep = CompletedSweep(repository: data.tasks, dates: data.dates)
        self.completedSweep = completedSweep
        lists = ListsModel(
            repository: data.lists, navigation: navigation, undo: undo, statuses: statuses, sweep: completedSweep
        )
        contexts = ContextsModel(repository: data.contexts, navigation: navigation, undo: undo)
        dateViews = DateViewsModel(repository: data.dates)
        events = EventsModel(source: eventSource ?? NoEventSource(), settings: settings)
        calendar = CalendarModel(
            repository: data.dates, dateViews: dateViews, navigation: navigation, defaults: settings.defaults,
            events: events
        )
        schedule = TodaySchedule(events: events, dateViews: dateViews, clock: eventClock)
        tasks = TasksModel(repository: data.tasks, contexts: data.contexts, undo: undo)
        taskList = TaskListModel(
            repository: data.tasks, tasks: tasks, settings: settings, dateViews: dateViews, contexts: contexts,
            navigation: navigation
        )
        inspector = InspectorModel(repository: data.tasks, tasks: tasks)
        search = SearchModel(repository: data.tasks)
        palette = PaletteModel(repository: data.tasks)
        quickAdd = QuickAddModel(tasks: tasks, lists: lists, contexts: contexts, settings: settings)
        menuBarQuickAdd = QuickAddModel(tasks: tasks, lists: lists, contexts: contexts, settings: settings)
        menuBar = MenuBarModel(
            tasks: data.tasks, contextTasks: data.contexts, dates: data.dates, lists: lists, contexts: contexts,
            dateViews: dateViews, quickAdd: menuBarQuickAdd
        )
        let addField = QuickAddModel(tasks: tasks, lists: lists, contexts: contexts, settings: settings)
        self.addField = addField
        tasks.addingChanged = { [weak addField] in addField?.reset() }
        dateViews.closing = tasks.closing
        contexts.closing = tasks.closing
        menuBar.closing = tasks.closing
        reminders = RemindersModel(repository: data.reminders, tasks: data.tasks, undo: undo, notifications: notifications)
        backup = BackupModel(repository: data.backups)
        sync = SyncModel(data: data, settings: settings, secrets: secrets ?? InMemorySecretStore(), timing: secrets == nil ? nil : SyncTriggers.Timing())
        lists.start()
        contexts.start()
        statuses.start()
        dateViews.start()
        reminders.start()
        sync.onCycle = { [weak completedSweep] in await completedSweep?.sweep() }
        completedSweep.start()
        if secrets != nil { sync.start() }
        tasks.closing.onReleased = { [weak self] _, closing in self?.claimAllClear(after: closing) }
    }

    /// Shows the task selected in its list, with the inspector open: a
    /// sub-task under its expanded parent, a completed one in the open
    /// Completed group. Search results and the palette's tasks open this way.
    func open(_ task: TaskItem, showingInspector: Bool = true) {
        open(taskId: task.id, listId: task.listId, parentId: task.parentId, showingInspector: showingInspector)
    }

    /// The same, for a task that may not have reached the list's Flow yet,
    /// such as one quick-add has just saved.
    func open(taskId: String, listId: String, parentId: String?, showingInspector: Bool = true) {
        search.end()
        navigation.selection = .list(listId)
        taskList.show(listId)
        if let parentId { tasks.expand(parentId) }
        taskList.reveal(taskId, parentId: parentId)
        navigation.selectedTaskId = taskId
        navigation.revealTaskId = taskId
        if showingInspector { navigation.showsInspector = true }
    }
}
