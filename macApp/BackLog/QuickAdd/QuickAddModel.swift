import BackLogCore
import Foundation
import Observation

/// The quick-add panel's text and what it means (spec, Quick-add syntax; Mac
/// app › Quick-add panel keys). The shared parser reads the text on every
/// change. Its tokens become chips. Backspace on a chip turns it back into
/// title text by adding its range to `literalRanges`, which move with later
/// edits. AppKit stays out of here, in `QuickAddPanel`.
@MainActor @Observable
final class QuickAddModel {
    /// What Return does, by its modifier.
    enum Submit: Equatable {
        /// Return: save and close.
        case close
        /// Cmd+Return: save, close, and show the task in the main window.
        case show
        /// Option+Return: save and stay open for the next task.
        case keepOpen
    }

    /// What the panel does after a submit.
    enum Outcome: Equatable {
        case stay
        case close
        case show(Saved)
    }

    /// A saved task, and where it went.
    struct Saved: Equatable {
        let taskId: String
        let listId: String
        let title: String
        let listName: String
    }

    /// The line under the chips.
    enum Status: Equatable {
        /// Option+Return saved this; the panel is ready for the next one.
        case added(title: String, listName: String)
        case problem(String)
    }

    private(set) var text = ""
    /// UTF-16 ranges of `text` that are plain title text, whatever they look like.
    private(set) var literalRanges: [TextSpan] = []
    private(set) var status: Status?
    private(set) var isSaving = false

    /// Lists made from the "Create list" offer, by lowercased name. A save
    /// that comes before the list's Flow catches up still files the task there.
    private var createdLists: [String: (id: String, name: String)] = [:]
    /// When text left with Escape is cleared, if the panel hasn't opened by then.
    @ObservationIgnored private var keptUntil: Date?

    /// How long Escape keeps the text (spec: "in case it was an accident").
    static let keepTextFor: TimeInterval = 60

    private let tasks: TasksModel
    private let lists: ListsModel
    private let settings: AppSettings
    /// For the minute Escape keeps the text; tests move it.
    private let now: () -> Date

    init(tasks: TasksModel, lists: ListsModel, settings: AppSettings, now: @escaping () -> Date = Date.init) {
        self.tasks = tasks
        self.lists = lists
        self.settings = settings
        self.now = now
    }

    // MARK: - Reading the text

    /// The parse of the text as it stands. It depends on the time of day too
    /// (`5pm` is today or tomorrow), so it isn't cached.
    var result: ParseResult {
        let context = settings.quickAddContext(lists: lists.lists, literalRanges: literalRanges)
        return QuickAddParser.shared.parse(text: text, ctx: context)
    }

    /// The tokens the parser lifted out, as chips, in text order.
    var chips: [QuickAddChip] {
        // The parser reads "today" from the system clock, so the chips do too.
        QuickAddChip.chips(for: result, lists: lists.lists, today: PickerDates.localDate(.now))
    }

    /// The name `@name` gave when no list starts with it: the panel offers to
    /// create it. Without the list, the task goes to the default list.
    var unknownListName: String? {
        guard let match = result.list, case .unknown(let unknown) = onEnum(of: match) else { return nil }
        return createdLists[unknown.name.lowercased()] == nil ? unknown.name : nil
    }

    /// What "Create list" names it: as typed, with a capital first letter if
    /// it was typed all in lower case (`@finance` makes "Finance"). `@name`
    /// ignores case, so the typed name still matches it.
    var proposedListName: String? {
        guard let name = unknownListName else { return nil }
        guard name == name.lowercased() else { return name }
        return name.prefix(1).uppercased() + name.dropFirst()
    }

    // MARK: - Editing

    /// The field's text changed. `edit` is the UTF-16 range of the old text
    /// that was replaced and the length of what replaced it; without it, or
    /// if it doesn't fit, the change is worked out from the two texts.
    func update(text newText: String, edit: (range: TextSpan, length: Int)? = nil) {
        guard newText != text else { return }
        var change = LiteralRanges.change(from: text, to: newText)
        if let edit {
            let replaced = Int(edit.range.end) - Int(edit.range.start)
            if text.utf16.count - replaced + edit.length == newText.utf16.count { change = edit }
        }
        literalRanges = LiteralRanges.shift(literalRanges, replacing: change.range, length: change.length)
        text = newText
        status = nil
    }

    /// Backspace with the caret at UTF-16 offset `offset` and nothing
    /// selected. A chip that ends there turns back into plain title text
    /// (spec: "a one-key fix for a wrong guess"); then the key deletes
    /// nothing. Returns false when no chip ends there, so the key deletes.
    ///
    /// Only a change to the parse counts. A reverted sub-task line is still
    /// a line, which the parser reads as notes, ending at the same place; a
    /// second Backspace there must delete, not revert the line again.
    func revertChip(endingAt offset: Int) -> Bool {
        guard offset > 0 else { return false }
        let before = result
        guard let token = before.tokens.last(where: { Int($0.range.end) == offset }),
              !literalRanges.contains(token.range)
        else { return false }
        let context = settings.quickAddContext(lists: lists.lists, literalRanges: literalRanges + [token.range])
        guard QuickAddParser.shared.parse(text: text, ctx: context) != before else { return false }
        literalRanges.append(token.range)
        status = nil
        return true
    }

    // MARK: - Showing and closing

    /// The panel is opening. Text left with Escape more than a minute ago is gone.
    func willShow() {
        if let keptUntil, now() >= keptUntil { clear() }
        keptUntil = nil
        status = nil
    }

    /// Escape, or a click elsewhere: the panel closes without saving, and the
    /// text waits a minute for it to open again.
    func dismiss() {
        keptUntil = text.isEmpty ? nil : now().addingTimeInterval(Self.keepTextFor)
    }

    private func clear() {
        text = ""
        literalRanges = []
        createdLists = [:]
    }

    // MARK: - Saving

    /// Return, with or without a modifier. An empty field just closes (or
    /// stays, with Option).
    func submit(_ how: Submit) async -> Outcome {
        if text.trimmed.isEmpty { return how == .keepOpen ? .stay : .close }
        guard let saved = await save() else { return .stay }
        switch how {
        case .close: return .close
        case .show: return .show(saved)
        case .keepOpen:
            status = .added(title: saved.title, listName: saved.listName)
            return .stay
        }
    }

    /// Saves the task and clears the field. Returns nil when nothing was
    /// saved; `status` then says why.
    func save() async -> Saved? {
        guard !isSaving else { return nil }
        let typed = text
        let result = self.result
        let title = result.title.trimmed
        guard !title.isEmpty else {
            status = .problem("Type a title too. Everything here reads as dates, lists or other details.")
            return nil
        }
        guard let list = targetList(for: result) else {
            status = .problem("There’s no list to save to.")
            return nil
        }
        isSaving = true
        defer { isSaving = false }
        do {
            let id = try await tasks.createFromQuickAdd(result, fallbackListId: list.id)
            // Typing that landed during the save stays.
            if text == typed { clear() }
            status = nil
            return Saved(taskId: id, listId: list.id, title: title, listName: list.name)
        } catch {
            status = .problem(error.localizedDescription)
            return nil
        }
    }

    /// Where the task goes: the list `@name` found, a list just made from the
    /// offer, or the default list (an unknown name too, as the widget does).
    private func targetList(for result: ParseResult) -> (id: String, name: String)? {
        let all = lists.lists
        if let match = result.list {
            switch onEnum(of: match) {
            case .found(let found):
                if let list = all.first(where: { $0.name == found.name }) { return (list.id, list.name) }
            case .unknown(let unknown):
                if let created = createdLists[unknown.name.lowercased()] { return created }
            }
        }
        return settings.defaultList(in: all).map { ($0.id, $0.name) }
    }

    /// The "Create list" offer: makes the list `@name` named, with the next
    /// unused colour, and leaves the main window's selection alone.
    func createList() async {
        guard let typed = unknownListName, let name = proposedListName else { return }
        let draft = ListDraft(name: name, color: lists.newDraft.color)
        guard let id = await lists.create(draft, selecting: false) else {
            status = .problem("Couldn’t create the list “\(name)”.")
            return
        }
        createdLists[typed.lowercased()] = (id, name)
    }
}

/// Literal ranges follow the text as it's edited.
enum LiteralRanges {
    /// The ranges after `range` (UTF-16, in the old text) is replaced by
    /// `length` units. One before the edit stays; one after it moves. Typing
    /// inside one widens it, so it stays plain text. An edit that removes or
    /// replaces any of it drops it, and the parser reads that text afresh.
    static func shift(_ ranges: [TextSpan], replacing range: TextSpan, length: Int) -> [TextSpan] {
        let editStart = Int(range.start), editEnd = Int(range.end)
        let delta = length - (editEnd - editStart)
        return ranges.compactMap { span in
            let start = Int(span.start), end = Int(span.end)
            if end <= editStart { return span }
            if start >= editEnd { return TextSpan(start: Int32(start + delta), end: Int32(end + delta)) }
            if editStart == editEnd { return TextSpan(start: span.start, end: Int32(end + delta)) }
            return nil
        }
    }

    /// The smallest single replacement that turns `old` into `new`: what's
    /// left once their common start and end are taken away.
    static func change(from old: String, to new: String) -> (range: TextSpan, length: Int) {
        let a = Array(old.utf16), b = Array(new.utf16)
        var prefix = 0
        while prefix < a.count, prefix < b.count, a[prefix] == b[prefix] { prefix += 1 }
        var suffix = 0
        while suffix < a.count - prefix, suffix < b.count - prefix, a[a.count - 1 - suffix] == b[b.count - 1 - suffix] {
            suffix += 1
        }
        return (TextSpan(start: Int32(prefix), end: Int32(a.count - suffix)), b.count - prefix - suffix)
    }
}
