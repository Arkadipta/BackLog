import BackLogCore
import Foundation
import Observation

/// One row of the command palette.
enum PaletteItem: Identifiable {
    case command(Command, title: String)
    case list(TaskList, shortcut: String?)
    case task(TaskItem)

    var id: String {
        switch self {
        case .command(let command, _): "command:\(command)"
        case .list(let list, _): "list:" + list.id
        case .task(let task): "task:" + task.id
        }
    }

    /// Ties in score go commands, lists, open tasks, then completed ones.
    fileprivate var rank: Int {
        switch self {
        case .command: 0
        case .list: 1
        case .task(let task): task.isCompleted ? 3 : 2
        }
    }
}

/// Cmd+K (spec, Main window keys): any action, any list, any task by name.
/// It reads every task only while it's open.
@MainActor @Observable
final class PaletteModel {
    var query = "" {
        didSet { if query != oldValue { selectedIndex = 0 } }
    }
    var selectedIndex = 0
    private(set) var tasks: [TaskItem] = []

    /// The most tasks a query shows; the best come first.
    static let taskLimit = 50

    private let repository: TaskRepository
    private var observation: Task<Void, Never>?

    init(repository: TaskRepository) {
        self.repository = repository
    }

    /// Opening starts from an empty query.
    func start() {
        query = ""
        selectedIndex = 0
        guard observation == nil else { return }
        observation = observe(repository.allTasks(), for: self) { $0.tasks = $1 }
    }

    func stop() {
        observation?.cancel()
        observation = nil
        tasks = []
    }

    /// Up and Down in the field. Stops at either end.
    func moveSelection(by offset: Int, count: Int) {
        guard count > 0 else { return }
        selectedIndex = min(max(selectedIndex + offset, 0), count - 1)
    }

    /// Best first. With no query: the commands that apply now, then the lists.
    static func items(
        query: String, commands: [(Command, String)], lists: [TaskList], tasks: [TaskItem]
    ) -> [PaletteItem] {
        let listItems = lists.enumerated().map { index, list in
            PaletteItem.list(list, shortcut: index < 6 ? "⌘\(index + 4)" : nil)
        }
        let commandItems = commands.map { PaletteItem.command($0, title: $1) }
        guard !query.trimmed.isEmpty else { return commandItems + listItems }

        var scored: [(item: PaletteItem, score: Int, order: Int)] = []
        func add(_ item: PaletteItem, _ text: String) {
            if let score = FuzzyMatch.score(query, in: text) {
                scored.append((item, score, scored.count))
            }
        }
        for item in commandItems { if case .command(_, let title) = item { add(item, title) } }
        for item in listItems { if case .list(let list, _) = item { add(item, list.name) } }
        var taskHits: [(item: PaletteItem, score: Int, order: Int)] = []
        for (index, task) in tasks.enumerated() {
            if let score = FuzzyMatch.score(query, in: task.title) {
                taskHits.append((.task(task), score, index))
            }
        }
        taskHits.sort(by: better)
        let sorted = (scored + taskHits.prefix(taskLimit)).sorted(by: better)
        return sorted.map(\.item)
    }

    private static func better(
        _ a: (item: PaletteItem, score: Int, order: Int), _ b: (item: PaletteItem, score: Int, order: Int)
    ) -> Bool {
        if a.score != b.score { return a.score > b.score }
        if a.item.rank != b.item.rank { return a.item.rank < b.item.rank }
        return a.order < b.order
    }
}

extension ReadyModels {
    /// The palette's rows for its query, from what's shown now.
    var paletteItems: [PaletteItem] {
        let context = commandContext
        let commands = Command.all.filter { canPerform($0, in: context) }.map { ($0, title(of: $0, in: context)) }
        return PaletteModel.items(query: palette.query, commands: commands, lists: lists.lists, tasks: palette.tasks)
    }

    /// Runs a row. The palette is closed first, so a popover or a field
    /// opened by the command takes the keyboard.
    func run(_ item: PaletteItem) {
        navigation.showsPalette = false
        switch item {
        case .command(let command, _):
            navigation.wantsListFocus = true
            // After the sheet has gone, or a popover would anchor to nothing.
            Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(150))
                perform(command)
            }
        case .list(let list, _):
            search.end()
            navigation.go(to: .list(list.id))
        case .task(let task):
            open(task, showingInspector: navigation.showsInspector)
            navigation.wantsListFocus = true
        }
    }
}
