import BackLogCore
import Foundation
@testable import BackLog

/// A database file in its own temporary directory. `open()` again for a
/// second connection to the same file, which is what a relaunch sees.
///
/// Nothing deletes a directory while its models may still be reading: a Flow
/// whose read fails crashes the process. Each run clears the previous run's.
final class TestDatabase: Sendable {
    let directory: URL

    private static let root: URL = {
        let root = URL.temporaryDirectory.appending(path: "BackLogTests", directoryHint: .isDirectory)
        try? FileManager.default.removeItem(at: root)
        return root
    }()

    init() throws {
        directory = Self.root.appending(path: UUID().uuidString, directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    func open() async throws -> LocalData {
        try await openLocalData(directory: directory.path(percentEncoded: false))
    }

    /// The database on a clock the test moves.
    func open(clock: ManualClock) async throws -> LocalData {
        try await openLocalData(directory: directory.path(percentEncoded: false), clock: clock)
    }
}

struct TimedOut: Error {}

/// Waits for a model to catch up with its Flow.
@MainActor
func eventually(_ condition: () -> Bool) async throws {
    for _ in 0..<500 {
        if condition() { return }
        try await Task.sleep(for: .milliseconds(10))
    }
    throw TimedOut()
}

/// Empty UserDefaults, apart from the app's own. Named by the test, so runs
/// reuse one file each.
func scratchDefaults(_ test: String = #function) -> UserDefaults {
    let name = "BackLogTests." + test.filter(\.isLetter)
    let defaults = UserDefaults(suiteName: name)!
    defaults.removePersistentDomain(forName: name)
    return defaults
}

/// A task list model on `data`, with no filter (5.13 gave it settings, the
/// date and the contexts, for its filter).
@MainActor
func makeTaskListModel(_ data: LocalData, tasks: TasksModel) -> TaskListModel {
    let navigation = NavigationModel()
    return TaskListModel(
        repository: data.tasks, tasks: tasks, settings: AppSettings(defaults: scratchDefaults("makeTaskListModel")),
        dateViews: DateViewsModel(repository: data.dates),
        contexts: ContextsModel(repository: data.contexts, navigation: navigation, undo: UndoModel(repository: data.undo)),
        navigation: navigation
    )
}
