import BackLogCore
import Foundation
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
    private let environment: AppEnvironment

    init(environment: AppEnvironment = .current) {
        self.environment = environment
        settings = AppSettings(defaults: environment.defaults)
        if environment.opensDatabaseAtLaunch {
            Task { await open() }
        }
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
    let lists: ListsModel
    let dateViews: DateViewsModel
    let tasks: TasksModel
    let taskList: TaskListModel
    let inspector: InspectorModel
    let search: SearchModel

    init(data: LocalData, settings: AppSettings) {
        self.settings = settings
        navigation = NavigationModel()
        lists = ListsModel(repository: data.lists, navigation: navigation)
        dateViews = DateViewsModel(repository: data.dates)
        tasks = TasksModel(repository: data.tasks)
        taskList = TaskListModel(repository: data.tasks, tasks: tasks)
        inspector = InspectorModel(repository: data.tasks, tasks: tasks)
        search = SearchModel(repository: data.tasks)
        lists.start()
        dateViews.start()
    }

    /// Shows the task selected in its list, with the inspector open: a
    /// sub-task under its expanded parent, a completed one in the open
    /// Completed group. Search results open this way.
    func open(_ task: TaskItem) {
        search.end()
        navigation.selection = .list(task.listId)
        taskList.show(task.listId)
        if let parentId = task.parentId { tasks.expand(parentId) }
        taskList.reveal(task.id, parentId: task.parentId)
        navigation.selectedTaskId = task.id
        navigation.revealTaskId = task.id
        navigation.showsInspector = true
    }
}
