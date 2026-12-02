import AppKit
import BackLogCore
import Foundation
import KeyboardShortcuts
import Observation

/// Opens the database once per launch and owns every feature model, so they
/// outlive the main window (the menu bar needs them in 2.6).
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
    @ObservationIgnored private var quickAddPanel: QuickAddPanelController?
    private let environment: AppEnvironment

    init(environment: AppEnvironment = .current) {
        self.environment = environment
        settings = AppSettings(defaults: environment.defaults)
        menu.track(self)
        if environment.opensDatabaseAtLaunch {
            Task { await open() }
            registerHotkeys()
        }
    }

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

    /// Activates the app and brings the main window forward.
    func showMainWindow() {
        NSApp.activate()
        openMainWindow?()
    }

    var ready: ReadyModels? {
        if case .ready(let models) = phase { models } else { nil }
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
            phase = .ready(ReadyModels(data: data, settings: settings))
        } catch {
            phase = .failed(error.localizedDescription)
        }
    }
}

/// The feature models, once there's a database. Each wraps the shared
/// repositories; shared code has no ViewModels (spec, Rules for the shared core).
@MainActor @Observable
final class ReadyModels {
    let settings: AppSettings
    let navigation: NavigationModel
    let undo: UndoModel
    let lists: ListsModel
    let dateViews: DateViewsModel
    let tasks: TasksModel
    let taskList: TaskListModel
    let inspector: InspectorModel
    let search: SearchModel
    let palette: PaletteModel
    let quickAdd: QuickAddModel

    init(data: LocalData, settings: AppSettings) {
        self.settings = settings
        navigation = NavigationModel()
        undo = UndoModel(repository: data.undo)
        lists = ListsModel(repository: data.lists, navigation: navigation, undo: undo)
        dateViews = DateViewsModel(repository: data.dates)
        tasks = TasksModel(repository: data.tasks, undo: undo)
        taskList = TaskListModel(repository: data.tasks, tasks: tasks)
        inspector = InspectorModel(repository: data.tasks, tasks: tasks)
        search = SearchModel(repository: data.tasks)
        palette = PaletteModel(repository: data.tasks)
        quickAdd = QuickAddModel(tasks: tasks, lists: lists, settings: settings)
        lists.start()
        dateViews.start()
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
