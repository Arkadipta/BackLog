import AppKit
import BackLogCore
import Foundation

/// Everything the main window's keys do (spec, Main window keys). The keys,
/// the menus and the command palette all run these, so they behave alike.
enum Command: Hashable {
    case newTask, newList
    /// The sidebar's New Context (5.11).
    case newContext
    case complete, rename, addSubtask
    case indent, outdent
    case field(FieldKind)
    /// S and Shift+S (2.10): the next or previous status of the task's list.
    case status(forward: Bool)
    case moveUp, moveDown
    case delete
    case undo, redo
    case toggleInspector, search
    /// The list's filter popover (5.13), and taking the filter off.
    case filter, clearFilter
    case go(SidebarItem)
    /// The calendar as a month grid or a week (5.1).
    case calendarMode(CalendarModel.Mode)
    /// Shows or hides completed tasks in the calendar.
    case calendarCompleted

    /// In the palette's order. The lists come separately.
    static let all: [Command] = [
        .newTask, .complete, .rename, .addSubtask, .field(.due), .field(.reminder), .field(.repeats),
        .field(.priority), .field(.list), .field(.contexts), .status(forward: true), .status(forward: false), .indent, .outdent, .moveUp, .moveDown, .delete,
        .undo, .redo, .newList, .newContext, .search, .filter, .clearFilter, .toggleInspector, .go(.today), .go(.planned), .go(.calendar),
        .calendarMode(.month), .calendarMode(.week), .calendarCompleted,
    ]

    /// The keys, as the palette shows them.
    var shortcut: String? {
        switch self {
        // N in the list, ⌘N anywhere (D43).
        case .newTask: "N"
        case .newList: "⇧⌘N"
        case .newContext: nil
        // Space in the list, ⌘↩ anywhere (D43).
        case .complete: "⌘↩"
        case .rename: "↩"
        case .addSubtask: nil
        case .indent: "⇥"
        case .outdent: "⇧⇥"
        case .field(let kind): String(kind.key).uppercased()
        case .status(let forward): forward ? "S" : "⇧S"
        case .moveUp: "⌘↑"
        case .moveDown: "⌘↓"
        case .delete: "⌘⌫"
        case .undo: "⌘Z"
        case .redo: "⇧⌘Z"
        case .toggleInspector: "⌘I"
        case .search: "⌘F"
        case .filter: "⇧⌘F"
        case .clearFilter: nil
        case .go(.today): "⌘1"
        case .go(.planned): "⌘2"
        case .go(.calendar): "⌘3"
        case .go: nil
        case .calendarMode(.month): "⌃⌘M"
        case .calendarMode(.week): "⌃⌘W"
        case .calendarCompleted: "⌃⌘H"
        }
    }

    var symbol: String {
        switch self {
        case .newTask: "plus"
        case .newList: "folder.badge.plus"
        case .newContext: "at.badge.plus"
        case .complete: "checkmark.circle"
        case .rename: "pencil"
        case .addSubtask: "checklist"
        case .indent: "increase.indent"
        case .outdent: "decrease.indent"
        case .field(.due): "calendar"
        case .field(.reminder): "bell"
        case .field(.repeats): "repeat"
        case .field(.priority): "exclamationmark"
        case .field(.list): "tray.and.arrow.up"
        case .field(.contexts): "at"
        case .status(let forward): forward ? "arrow.forward.circle" : "arrow.backward.circle"
        case .moveUp: "arrow.up"
        case .moveDown: "arrow.down"
        case .delete: "trash"
        case .undo: "arrow.uturn.backward"
        case .redo: "arrow.uturn.forward"
        case .toggleInspector: "sidebar.right"
        case .search: "magnifyingglass"
        case .filter: "line.3.horizontal.decrease"
        case .clearFilter: "line.3.horizontal.decrease.circle"
        case .go(.today): "sun.max"
        case .go(.planned): "calendar.badge.clock"
        case .go(.calendar): "calendar"
        case .go(.context): "at"
        case .go: "list.bullet"
        case .calendarMode(.month): "calendar"
        case .calendarMode(.week): "calendar.day.timeline.left"
        case .calendarCompleted: "checkmark.circle"
        }
    }
}

/// Why Tab didn't indent (1.4's refusals), as the notice says it.
extension IndentRefusal {
    var message: String {
        switch self {
        case .hasNotes: "A task with notes can’t be a sub-task."
        case .hasRepeat: "A repeating task can’t be a sub-task."
        case .hasContexts: "A task with contexts can’t be a sub-task."
        case .hasFields: "A task with fields can’t be a sub-task."
        case .hasSubtasks: "This task has sub-tasks, and a sub-task can’t have its own."
        case .isSubtask: "It’s already a sub-task."
        case .nothingAbove: "There’s no task above it to go under."
        }
    }
}

extension ReadyModels {
    // MARK: - What's shown

    /// The middle column's rows, as its list shows them: the open tasks, the
    /// add field at the cursor and the Completed group if it's open, or
    /// Today's and Planned's groups one after another.
    var visibleRows: [TaskRow] {
        switch navigation.selection {
        case .list(let id):
            guard taskList.contents?.list.id == id else { return [] }
            return taskList.openRows + taskList.completedRows
        case .today:
            return TaskRow.rows(for: dateViews.shownToday.flatMap(\.items), in: tasks)
        case .planned:
            return TaskRow.rows(for: dateViews.shownPlanned.flatMap(\.items), in: tasks)
        case .context(let id):
            guard contexts.contents?.context.id == id, let shown = contexts.shownTasks else { return [] }
            return TaskRow.rows(for: shown, in: tasks)
        case .calendar:
            // The selected day's tasks; its ghosts have no row (D26).
            guard let day = calendar.selectedDay, let tasks = calendar.day(day) else { return [] }
            return tasks.entries.filter { !$0.isGhost }.map { .task($0.summary) }
        case nil:
            return []
        }
    }

    /// The selected task's row in the middle column. Nil while search is open.
    var selectedRow: TaskRow? {
        guard !search.isActive, let id = navigation.selectedTaskId else { return nil }
        return visibleRows.first { $0.id == id && $0.item != nil }
    }

    /// What the task commands act on: the selected row, or search's selected result.
    var currentTask: TaskItem? {
        search.isActive ? search.selectedHit?.task : selectedRow?.item
    }

    private var isShowingList: Bool {
        if case .list = navigation.selection { true } else { false }
    }

    /// Lists have a filter; Today, Planned and contexts don't (D43).
    var canFilter: Bool {
        guard !search.isActive, case .list(let id) = navigation.selection else { return false }
        return taskList.contents?.list.id == id
    }

    // MARK: - Availability

    /// What availability depends on, worked out once for a whole menu.
    struct CommandContext {
        let selectedRow: TaskRow?
        let currentTask: TaskItem?
        let isShowingList: Bool
    }

    var commandContext: CommandContext {
        let row = selectedRow
        return CommandContext(
            selectedRow: row, currentTask: search.isActive ? search.selectedHit?.task : row?.item,
            isShowingList: isShowingList
        )
    }

    /// Whether the menu and the palette offer the command now.
    func canPerform(_ command: Command) -> Bool {
        canPerform(command, in: commandContext)
    }

    func canPerform(_ command: Command, in context: CommandContext) -> Bool {
        let selectedRow = context.selectedRow
        switch command {
        case .newTask:
            return !search.isActive && navigation.selection != .calendar && navigation.selection != nil
        case .newList, .newContext, .toggleInspector, .search, .go:
            return true
        case .calendarMode, .calendarCompleted:
            return !search.isActive && navigation.selection == .calendar
        case .filter:
            return canFilter
        case .clearFilter:
            return canFilter && taskList.filter.isOn
        case .complete, .delete:
            return context.currentTask != nil
        case .rename, .field:
            return selectedRow != nil
        case .status(let forward):
            return statusStep(from: selectedRow, forward: forward) != nil
        case .addSubtask:
            if case .task = selectedRow { return true } else { return false }
        case .indent:
            if case .task = selectedRow { return context.isShowingList } else { return false }
        case .outdent:
            if case .subtask = selectedRow { return true } else { return false }
        case .moveUp, .moveDown:
            return context.isShowingList && selectedRow != nil
        case .undo:
            return undo.manager?.canUndo == true
        case .redo:
            return undo.manager?.canRedo == true
        }
    }

    /// The palette's and the menu's name for it, which can depend on the
    /// selection ("Mark as Not Done") or the undo stack ("Undo Complete").
    func title(of command: Command) -> String {
        title(of: command, in: commandContext)
    }

    func title(of command: Command, in context: CommandContext) -> String {
        switch command {
        case .newTask: "New Task"
        case .newList: "New List…"
        case .newContext: "New Context…"
        case .complete: context.currentTask?.isCompleted == true ? "Mark as Not Done" : "Complete"
        case .rename: "Rename"
        case .addSubtask: "Add Sub-task"
        case .indent: "Make Sub-task"
        case .outdent: "Make Top-level Task"
        case .field(.due): "Set Due Date…"
        case .field(.reminder): "Set Reminder…"
        case .field(.repeats): "Set Repeat…"
        case .field(.priority): "Set Priority…"
        case .field(.list): "Move to List…"
        case .field(.contexts): "Edit Contexts…"
        case .status(let forward):
            (forward ? "Next Status" : "Previous Status")
                + (statusStep(from: context.selectedRow, forward: forward).map { ": \($0.name)" } ?? "")
        case .moveUp: "Move Up"
        case .moveDown: "Move Down"
        case .delete: "Delete"
        case .undo: undo.manager?.undoMenuItemTitle ?? "Undo"
        case .redo: undo.manager?.redoMenuItemTitle ?? "Redo"
        case .toggleInspector: navigation.showsInspector ? "Hide Inspector" : "Show Inspector"
        case .search: "Search Tasks…"
        case .filter: "Filter…"
        case .clearFilter: "Clear Filter"
        case .go(.today): "Go to Today"
        case .go(.planned): "Go to Planned"
        case .go(.calendar): "Go to Calendar"
        case .go(.list(let id)): "Go to \(lists.list(id)?.name ?? "List")"
        case .go(.context(let id)): "Go to @\(contexts.context(id)?.name ?? "Context")"
        case .calendarMode(let mode): "Show \(mode.title)"
        case .calendarCompleted: calendar.showsCompleted ? "Hide Completed Tasks" : "Show Completed Tasks"
        }
    }

    // MARK: - Running one

    /// Does what the key does. One that doesn't apply here says why, or does nothing.
    func perform(_ command: Command) {
        switch command {
        case .newTask: newTask()
        case .newList: lists.startCreating()
        case .newContext: contexts.startCreating()
        case .complete: toggleComplete()
        case .rename:
            if let item = selectedRow?.item { tasks.renamingId = item.id }
        case .addSubtask:
            if case .task(let summary) = selectedRow { tasks.startAddingSubtask(to: summary.task.id) }
        case .indent: indent()
        case .outdent: outdent()
        case .field(let kind): edit(kind)
        case .status(let forward): stepStatus(forward: forward)
        case .moveUp: moveSelected(by: -1)
        case .moveDown: moveSelected(by: 1)
        case .delete: deleteCurrent()
        case .undo: undo.manager?.undo()
        case .redo: undo.manager?.redo()
        case .toggleInspector: navigation.showsInspector.toggle()
        case .search: search.begin()
        case .filter:
            if canFilter { navigation.showsFilter = true }
        case .clearFilter:
            if canFilter { taskList.setFilter(TaskFilter.companion.NONE) }
        case .go(let item):
            search.end()
            navigation.go(to: item)
        case .calendarMode(let mode):
            calendar.mode = mode
            navigation.wantsListFocus = true
        case .calendarCompleted:
            calendar.showsCompleted.toggle()
        }
    }

    /// The inspector's Mark Done and Delete (5.12): the command, when the
    /// inspector shows the task the commands act on, so the selection moves
    /// on as it does for Space and ⌘⌫; otherwise the write alone.
    func perform(_ command: Command, on task: TaskItem) {
        if currentTask?.id == task.id { return perform(command) }
        switch command {
        case .complete: Task { await tasks.setCompleted(task, !task.isCompleted) }
        case .delete: Task { await tasks.delete(task.id) }
        default: break
        }
    }

    /// N: a new task just below the selected one, or at the end with nothing
    /// selected. A selected sub-task gets a new sub-task under its parent.
    /// Today and Planned add at the end, due today.
    private func newTask() {
        guard canPerform(.newTask) else { return }
        tasks.renamingId = nil
        switch selectedRow {
        // Under a sort, a new task goes at the end and shows where the sort puts it (D46).
        case .task(let summary) where isShowingList && !summary.task.isCompleted && taskList.sort.isManual:
            tasks.startAdding(after: summary.task.id)
        case .subtask(_, let parentId) where isShowingList:
            tasks.startAddingSubtask(to: parentId)
        default:
            tasks.adding = .task
        }
    }

    /// Space, ⌘↩ and the inspector's Mark Done on the selected row. A task
    /// closed from its row waits there, drawn done, before it moves (D42),
    /// and the selection moves on at once, so the next Space closes the
    /// next task. Reopening a row that waits keeps it where it is.
    private func toggleComplete() {
        guard let task = currentTask else { return }
        let closed = task.isCompleted || tasks.closing.closing(task.id) != nil
        guard !closed else {
            Task { await tasks.setCompleted(task, false) }
            return
        }
        let row = rowOrigin
        if row != nil { selectNeighbourNow(task.id) } else { selectNeighbourWhenGone(task.id) }
        Task { await tasks.setCompleted(task, true, row: row) }
    }

    /// The row a key or a row's control acts on: the main window's view,
    /// unless search shows its results, which don't wait (D42).
    var rowOrigin: TasksModel.RowOrigin? {
        guard !search.isActive, let selection = navigation.selection, selection != .calendar else { return nil }
        return TasksModel.RowOrigin(screen: selection)
    }

    /// The status S (or Shift+S) would set on the row's task: the next (or
    /// previous) one its list uses, wrapping at either end. Nil for a
    /// sub-task, and for a list that uses only TODO and DONE (D33).
    func statusStep(from row: TaskRow?, forward: Bool) -> TaskStatus? {
        guard case .task(let summary) = row, statuses.usesStatuses(summary.task.listId) else { return nil }
        return StatusesModel.step(from: summary.status, in: statuses.set(ofList: summary.task.listId), forward: forward)
    }

    /// S and Shift+S. The task stays selected when it stays in view: in a
    /// list, a closed step opens the Completed group and the task moves
    /// there, so the next S goes on from it. Today, Planned and a context
    /// show only open tasks, so there the selection moves on, as Space's does.
    private func stepStatus(forward: Bool) {
        guard let row = selectedRow, let item = row.item else { return }
        guard case .task = row else {
            return navigation.show(notice: "A sub-task has only its checkbox. Select its parent to set a status.")
        }
        guard let target = statusStep(from: row, forward: forward) else {
            let name = lists.list(item.listId)?.name ?? "This list"
            return navigation.show(notice: "“\(name)” uses only TODO and DONE. Choose more statuses in Edit List.")
        }
        let origin = rowOrigin
        if target.category.isClosed != item.isCompleted {
            if isShowingList {
                if target.category.isClosed { taskList.showsCompleted = true }
                navigation.revealTaskId = item.id
            } else if target.category.isClosed {
                // The row waits (D42), and the selection goes on, as Space's does.
                if origin != nil { selectNeighbourNow(item.id) } else { selectNeighbourWhenGone(item.id) }
            }
        }
        Task { await tasks.setStatus(item, to: target, row: origin) }
    }

    /// Tab, in a list. Today and Planned have no "task above" to go under.
    private func indent() {
        guard case .task(let summary) = selectedRow else { return }
        guard isShowingList else {
            return navigation.show(notice: "Open the task’s list to make it a sub-task.")
        }
        // The task above in the list's own order may not be the row above.
        guard taskList.sort.isManual else { return navigation.show(notice: sortedNotice("make a sub-task")) }
        Task {
            if let refusal = await tasks.indent(summary.task.id) {
                navigation.show(notice: refusal.message)
            }
        }
    }

    /// Shift+Tab. A top-level task stays as it is.
    private func outdent() {
        guard case .subtask(let item, _) = selectedRow else { return }
        Task { await tasks.outdent(item.id) }
    }

    /// Cmd+Up and Cmd+Down: one place up or down among the task's siblings,
    /// in its group (open or Completed) or its checklist.
    private func moveSelected(by offset: Int) {
        guard let row = selectedRow, let item = row.item else { return }
        guard isShowingList else {
            if case .context = navigation.selection {
                return navigation.show(notice: "A context shows its tasks in their lists’ order. Open the list to move one.")
            }
            if navigation.selection == .calendar {
                return navigation.show(notice: "Option-Left and Option-Right move a task to another day.")
            }
            return navigation.show(notice: "Today and Planned are in due-date order.")
        }
        let siblings: [String]
        switch row {
        case .task:
            guard taskList.sort.allowsDrag else { return navigation.show(notice: sortedNotice("move a task")) }
            // Among the rows shown: a filter's hidden ones keep their places (D41).
            guard let contents = taskList.contents,
                  var order = taskList.shown?.groupOf(id: item.id)?.map(\.task.id),
                  let index = order.firstIndex(of: item.id), order.indices.contains(index + offset)
            else { return }
            order.swapAt(index, index + offset)
            guard let move = contents.taskMove(id: item.id, order: order) else { return }
            Task { await tasks.reorder(item.id, after: move.afterId) }
            return
        case .subtask(_, let parentId):
            siblings = tasks.checklists[parentId]?.items.map(\.id) ?? []
        default:
            return
        }
        guard let index = siblings.firstIndex(of: item.id) else { return }
        let target = index + offset
        guard siblings.indices.contains(target) else { return }
        // Up goes after the one two above (or first); down goes after the next one.
        let afterId = offset < 0 ? (target > 0 ? siblings[target - 1] : nil) : siblings[target]
        Task { await tasks.reorder(item.id, after: afterId) }
    }

    /// Why a key that works on the list's own order doesn't under a sort (D46).
    private func sortedNotice(_ action: String) -> String {
        let by = taskList.sort.by.label.lowercased()
        return "The list is sorted by \(by). Choose Manual in Sort to \(action) here."
    }

    /// Cmd+Backspace. Undo brings it back.
    private func deleteCurrent() {
        guard let task = currentTask else { return }
        selectNeighbourWhenGone(task.id)
        Task { await tasks.delete(task.id) }
    }

    /// D, R, E, P, M and C open a popover on the selected row.
    private func edit(_ kind: FieldKind) {
        guard let item = selectedRow?.item else { return }
        if item.isSubtask {
            let message = switch kind {
            case .list: "A sub-task moves with its parent. Select the parent to move both."
            case .contexts: "Only top-level tasks have contexts. Select the parent to give it one."
            default: "A sub-task has only a title. Select its parent to set this."
            }
            return navigation.show(notice: message)
        }
        tasks.renamingId = nil
        navigation.fieldEditor = FieldEditor(kind: kind, taskId: item.id)
    }

    /// Writes what a popover's text means.
    func apply(_ fragment: FieldFragment, to task: TaskItem) async {
        switch fragment {
        case .due(let date, let time):
            await tasks.setDue(task.id, date: date, time: time)
        case .reminder(let choice):
            await tasks.setReminder(task.id, choice)
        case .repeats(let rule, let from):
            await tasks.setRepeat(task, rule: rule, from: from, today: dateViews.currentDate)
        case .priority(let priority):
            await tasks.setPriority(task.id, priority)
        case .list(let list):
            if case .list = navigation.selection { selectNeighbourWhenGone(task.id) }
            await tasks.move(task.id, toList: list.id)
        }
    }

    /// What a popover's text means, for this task.
    func parse(_ text: String, as kind: FieldKind, for task: TaskItem) -> FieldFragment.Outcome {
        let lists = lists.lists
        return FieldFragment.parse(
            text, for: kind, task: task, lists: lists,
            context: settings.quickAddContext(lists: lists, contextNames: contexts.names)
        )
    }

    // MARK: - Selection

    /// J and K, like Down and Up. Stops at either end.
    func moveSelection(by offset: Int) {
        let ids = visibleRows.compactMap { $0.item?.id }
        guard !ids.isEmpty else { return }
        let index = ids.firstIndex { $0 == navigation.selectedTaskId }.map { $0 + offset }
            ?? (offset > 0 ? 0 : ids.count - 1)
        navigation.selectedTaskId = ids[min(max(index, 0), ids.count - 1)]
    }

    /// The selection moves to the next row (or the one before) once the task
    /// leaves the list: completed, deleted or moved. Keys can go on from there.
    private func selectNeighbourWhenGone(_ id: String) {
        guard !search.isActive, let next = neighbour(of: id, preferringOpen: false) else { return }
        navigation.selectionAfterRemoval = (removed: id, next: next)
    }

    /// The same, now: the task's row waits where it is for a moment (D42),
    /// and the keys go on from the next one meanwhile.
    private func selectNeighbourNow(_ id: String) {
        guard !search.isActive, navigation.selectedTaskId == id, let next = neighbour(of: id, preferringOpen: true) else {
            return
        }
        navigation.selectedTaskId = next
    }

    /// The next row that isn't the task's own sub-task, or else the one
    /// before. `preferringOpen` skips rows that are closed or closing, so
    /// Space after Space goes down the open tasks.
    private func neighbour(of id: String, preferringOpen: Bool) -> String? {
        let rows = visibleRows.filter { $0.item != nil }
        guard let index = rows.firstIndex(where: { $0.id == id }) else { return nil }
        let closing = tasks.closing.tasks
        func other(_ row: TaskRow) -> Bool {
            if case .subtask(_, id) = row { false } else { true }
        }
        func open(_ row: TaskRow) -> Bool {
            other(row) && closing[row.id] == nil && row.item?.isCompleted == false
        }
        let after = rows[(index + 1)...]
        let before = rows[..<index]
        if preferringOpen, let row = after.first(where: open) ?? before.last(where: open) { return row.id }
        return (after.first(where: other) ?? before.last)?.id
    }
}
