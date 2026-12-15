import BackLogCore
import Foundation
import Observation
import SwiftUI

/// A task closed from its row (D42): the category it closed to (Done or
/// Cancelled), where its row is, and whether that row is fading out
/// (Reduce Motion).
struct Closing: Equatable {
    let category: StatusCategory
    let surface: TasksModel.Surface
    /// The main window's view it was closed in, for the all clear.
    let screen: SidebarItem?
    var leaving = false
}

/// Tasks closed from a row in the last `Motion.linger` (spec, Animated
/// moments; D42). Each row stays where it was, drawn done, while its
/// checkbox fills and the strike-through sweeps; then it moves to the
/// Completed group, or out of a view of open tasks. The write isn't
/// delayed: only what's shown is. Lists, Today, Planned, contexts and the
/// menu bar's window place their rows through `Lingering`.
@MainActor @Observable
final class ClosingTasks {
    /// By task id.
    private(set) var tasks: [String: Closing] = [:]
    /// A closing task's time is up, and its row has gone to its new place.
    @ObservationIgnored var onReleased: ((String, Closing) -> Void)?
    /// How long a row waits. Tests shorten it.
    @ObservationIgnored var linger: Duration = Motion.linger
    @ObservationIgnored private var timers: [String: Task<Void, Never>] = [:]

    func closing(_ id: String) -> Closing? { tasks[id] }

    /// The ids whose rows wait in `screen` on `surface`: rows elsewhere move at once.
    func ids(on surface: TasksModel.Surface, screen: SidebarItem?) -> Set<String> {
        Set(tasks.compactMap { $0.value.surface == surface && $0.value.screen == screen ? $0.key : nil })
    }

    /// The task was closed from its row: the row waits, then moves.
    func close(_ id: String, as category: StatusCategory, on surface: TasksModel.Surface, screen: SidebarItem?) {
        timers[id]?.cancel()
        tasks[id] = Closing(category: category.isClosed ? category : .done, surface: surface, screen: screen)
        let reduced = Motion.isReduced
        let linger = linger
        timers[id] = Task { [weak self] in
            if reduced {
                // Fade out in place, move, then fade in at the new place.
                let fade = Duration.seconds(Motion.crossfadeSeconds)
                try? await Task.sleep(for: max(linger - fade, .zero))
                guard !Task.isCancelled else { return }
                withAnimation(Motion.crossfade) { self?.tasks[id]?.leaving = true }
                try? await Task.sleep(for: min(fade, linger))
            } else {
                try? await Task.sleep(for: linger)
            }
            guard !Task.isCancelled else { return }
            self?.finish(id, reduced: reduced)
        }
    }

    /// Reopened while it waited: it shows as the data has it, where it is.
    func release(_ id: String) {
        timers.removeValue(forKey: id)?.cancel()
        arriving.remove(id)
        tasks[id] = nil
    }

    /// Rows that moved, with Reduce Motion, and are about to fade in.
    private(set) var arriving: Set<String> = []

    /// Whether the task's row is faded out: leaving its place, or not yet
    /// faded in at the new one.
    func isHidden(_ id: String) -> Bool {
        tasks[id]?.leaving == true || arriving.contains(id)
    }

    private func finish(_ id: String, reduced: Bool) {
        timers[id] = nil
        guard let closing = tasks[id] else { return }
        if reduced {
            // The move at once, with no animation (a table animates any
            // move it's given), then the row fades in at its new place.
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                arriving.insert(id)
                tasks[id] = nil
            }
            Task { @MainActor [weak self] in
                withAnimation(Motion.crossfade) { _ = self?.arriving.remove(id) }
            }
        } else {
            // A spring to the new place.
            withAnimation(Motion.placement) { tasks[id] = nil }
        }
        onReleased?(id, closing)
    }
}

/// Where rows show while tasks are closing (D42), as Android's `lingering`.
enum Lingering {
    /// The rows to show. A closing task stays in `open` where it was last
    /// shown (after the row that was above it, in `previous`), as `closed`
    /// has it once the write has landed, or as `previous` had it until then.
    /// It leaves `closed` meanwhile, so no row is shown twice.
    static func rows<T>(
        open: [T], closed: [T], previous: [T], closing: Set<String>, id: (T) -> String
    ) -> (open: [T], closed: [T]) {
        guard !closing.isEmpty else { return (open, closed) }
        let closedById = Dictionary(closed.map { (id($0), $0) }) { first, _ in first }
        var rows = open.map { row in closing.contains(id(row)) ? closedById[id(row)] ?? row : row }
        // In the order they were shown, so neighbours that both close keep their order.
        for (was, row) in previous.enumerated() where closing.contains(id(row)) {
            let rowId = id(row)
            guard !rows.contains(where: { id($0) == rowId }) else { continue }
            let shown = Set(rows.map(id))
            let above = previous[..<was].last { shown.contains(id($0)) }
            let at = above.flatMap { above in rows.firstIndex { id($0) == id(above) }.map { $0 + 1 } } ?? 0
            rows.insert(closedById[rowId] ?? row, at: at)
        }
        let inOpen = Set(rows.map(id))
        return (rows, closed.filter { !inOpen.contains(id($0)) })
    }

    /// The same for a view in sections, such as Today's: a closing task
    /// keeps the section it was shown in, even once that section has gone.
    static func sections<Key: Hashable, T>(
        _ sections: [(key: Key, items: [T])], previous: [(key: Key, items: [T])], closing: Set<String>,
        id: (T) -> String
    ) -> [(key: Key, items: [T])] {
        guard !closing.isEmpty else { return sections }
        let flat = sections.flatMap { section in section.items.map { (key: section.key, item: $0) } }
        let before = previous.flatMap { section in section.items.map { (key: section.key, item: $0) } }
        let placed = rows(open: flat, closed: [], previous: before, closing: closing) { id($0.item) }.open
        var order: [Key] = []
        var items: [Key: [T]] = [:]
        for (key, item) in placed {
            if items[key] == nil { order.append(key) }
            items[key, default: []].append(item)
        }
        return order.map { (key: $0, items: items[$0] ?? []) }
    }
}

/// The once-a-day record of the screens that have shown the all clear
/// (D42), as Android's `allClearClaimed`: "2026-12-15|today,list:…".
enum AllClearRecord {
    /// The record with `screen` added, or nil if it has shown today already.
    static func claim(_ stored: String?, screen: String, today: String) -> String? {
        let day = today + "|"
        let shown: [String] = if let stored, stored.hasPrefix(day) {
            stored.dropFirst(day.count).split(separator: ",").map(String.init)
        } else {
            []
        }
        guard !shown.contains(screen) else { return nil }
        return day + (shown + [screen]).joined(separator: ",")
    }

    /// The key a view's all clear is counted under.
    static func key(of item: SidebarItem) -> String? {
        switch item {
        case .today: "today"
        case .planned: "planned"
        case .list(let id): "list:" + id
        case .context(let id): "context:" + id
        case .calendar: nil
        }
    }
}

extension ReadyModels {
    /// A closing row has moved on. If it was the last open task of the view
    /// it was closed in, and that view is still showing with no filter on,
    /// the view shows the all clear: once a day for each view (D42).
    func claimAllClear(after closing: Closing) {
        guard closing.surface == .main, let screen = closing.screen, navigation.selection == screen,
              !search.isActive, !tasks.closing.tasks.values.contains(where: { $0.screen == screen }),
              openRowsAreEmpty(in: screen), let key = AllClearRecord.key(of: screen),
              let today = dateViews.currentDate, settings.claimAllClear(screen: key, today: today)
        else { return }
        navigation.allClear = screen
    }

    /// Nothing open shows in the view, and no filter hides anything.
    private func openRowsAreEmpty(in screen: SidebarItem) -> Bool {
        switch screen {
        case .list(let id):
            guard let contents = taskList.contents, contents.list.id == id, !taskList.filter.isOn else { return false }
            return contents.open.isEmpty
        case .today: return dateViews.today.isEmpty
        case .planned: return dateViews.planned.isEmpty
        case .context(let id):
            guard let contents = contexts.contents, contents.context.id == id else { return false }
            return contents.tasks.isEmpty
        case .calendar: return false
        }
    }

    /// Whether `screen` shows the all clear now: claimed, and still empty.
    func showsAllClear(_ screen: SidebarItem) -> Bool {
        navigation.allClear == screen && openRowsAreEmpty(in: screen)
    }
}
