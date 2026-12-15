import BackLogCore
import Foundation
import Observation

/// A quick-add field's text and what it means (spec, Quick-add syntax; Mac
/// app › Quick-add panel keys): the panel's, the menu bar's, and the task
/// add fields' in the main window (2.8). The shared parser reads the text on
/// every change. Its tokens become chips. Backspace on a chip turns it back
/// into title text by adding its range to `literalRanges`, which move with
/// later edits. AppKit stays out of here, in `QuickAddPanel`.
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

    /// What a field supplies when the text doesn't say (2.8). Typed tokens win.
    struct Defaults: Equatable {
        /// The list's own field files into it. Nil: Settings' default list.
        var listId: String?
        /// Today's and Planned's field: due today unless a date is typed.
        var dueToday = false
        /// N's field: just after `TasksModel.cursorAnchor`, when the task
        /// goes to `listId`. A `+other` task goes to the end of the other list.
        var atCursor = false
        /// A context view's field (2.9): the task gets this context too.
        var contextId: String?

        /// The panel and the menu bar: the default list, no date.
        static let quickAdd = Defaults()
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
    /// The empty field's hint: one of `QuickAddHints`, picked again each
    /// time the panel or the menu bar opens (dogfood.md item 13).
    private(set) var hint = QuickAddHints.shared.examples[0]
    /// The caret's UTF-16 offset while nothing is selected, for `suggestion`.
    private(set) var caret: Int?
    /// Where the `@` is whose suggestion Escape hid; it stays hidden while
    /// that word is typed on.
    private var dismissedSuggestionAt: Int?
    /// Set by the field that's showing the model; see `Defaults`.
    var defaults = Defaults.quickAdd {
        didSet { if defaults != oldValue { status = nil } }
    }

    /// Lists made from the "Create list" offer, by lowercased name. A save
    /// that comes before the list's Flow catches up still files the task there.
    private var createdLists: [String: (id: String, name: String)] = [:]
    /// When text left with Escape is cleared, if the panel hasn't opened by then.
    @ObservationIgnored private var keptUntil: Date?

    /// How long Escape keeps the text (spec: "in case it was an accident").
    static let keepTextFor: TimeInterval = 60

    private let tasks: TasksModel
    private let lists: ListsModel
    private let contexts: ContextsModel
    private let settings: AppSettings
    /// For the minute Escape keeps the text; tests move it.
    private let now: () -> Date
    /// Picks the hint, a value in 0..<1; tests fix it.
    private let random: () -> Double

    init(
        tasks: TasksModel, lists: ListsModel, contexts: ContextsModel, settings: AppSettings,
        now: @escaping () -> Date = Date.init, random: @escaping () -> Double = { Double.random(in: 0..<1) }
    ) {
        self.tasks = tasks
        self.lists = lists
        self.contexts = contexts
        self.settings = settings
        self.now = now
        self.random = random
    }

    private func parserContext(literalRanges: [TextSpan]) -> QuickAddContext {
        settings.quickAddContext(lists: lists.lists, contextNames: contexts.names, literalRanges: literalRanges)
    }

    // MARK: - Reading the text

    /// The parse of the text as it stands. It depends on the time of day too
    /// (`5pm` is today or tomorrow), so it isn't cached.
    var result: ParseResult {
        QuickAddParser.shared.parse(text: text, ctx: parserContext(literalRanges: literalRanges))
    }

    /// What the editor shows, from one parse (5.14).
    struct Display {
        /// The tokens, as chips, in text order.
        let chips: [QuickAddChip]
        /// Where the task would go; the panel's glyph takes its colour.
        let list: TaskList?
        /// The status it would start in, for the "Status:" chip; nil for a
        /// list that uses only TODO and DONE (D43).
        let status: TaskStatus?
    }

    var display: Display {
        let result = self.result
        let list = destination(of: result)
        return Display(chips: chips(for: result), list: list, status: startingStatus(in: list))
    }

    /// The tokens the parser lifted out, as chips, in text order.
    var chips: [QuickAddChip] { chips(for: result) }

    private func chips(for result: ParseResult) -> [QuickAddChip] {
        // The parser reads "today" from the system clock, so the chips do too.
        let chips = QuickAddChip.chips(for: result, lists: lists.lists, today: PickerDates.localDate(.now))
        // The word a suggestion would finish isn't a new context yet: its
        // chip says what Tab or Return adds.
        guard let suggestion else { return chips }
        return chips.map { chip in
            guard chip.tint == .context, Int(chip.range.start) == suggestion.start, Int(chip.range.end) == suggestion.end
            else { return chip }
            return QuickAddChip(
                id: "suggestion:" + suggestion.name, label: "⇥ " + suggestion.name, symbol: "at", tint: .context,
                range: chip.range
            )
        }
    }

    /// The name `+name` gave when no list starts with it: the panel offers to
    /// create it. Without the list, the task goes to `fallbackList`.
    var unknownListName: String? {
        guard let match = result.list, case .unknown(let unknown) = onEnum(of: match) else { return nil }
        return createdLists[unknown.name.lowercased()] == nil ? unknown.name : nil
    }

    /// What "Create list" names it: as typed, with a capital first letter if
    /// it was typed all in lower case (`+finance` makes "Finance"). `+name`
    /// ignores case, so the typed name still matches it.
    var proposedListName: String? {
        guard let name = unknownListName else { return nil }
        guard name == name.lowercased() else { return name }
        return name.prefix(1).uppercased() + name.dropFirst()
    }

    /// Where a task goes when the text names no list, or an unknown one: the
    /// field's own list, or the default list.
    var fallbackList: TaskList? {
        let all = lists.lists
        if let id = defaults.listId, let list = all.first(where: { $0.id == id }) { return list }
        return settings.defaultList(in: all)
    }

    /// The list a save would file the task into, as the text stands. Nil
    /// while a list just made from the offer hasn't reached `lists` yet.
    func destination(of result: ParseResult) -> TaskList? {
        guard let target = targetList(for: result) else { return nil }
        return lists.lists.first { $0.id == target.id }
    }

    /// A new task's status: TODO, a list's first Open status. Nil when the
    /// list uses only TODO and DONE, which shows no status UI (D43).
    func startingStatus(in list: TaskList?) -> TaskStatus? {
        guard let list, let statuses = lists.statuses, statuses.usesStatuses(list.id) else { return nil }
        return statuses.set(ofList: list.id).first { $0.isBuiltIn && $0.category == .open }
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
        // Typing leaves the caret after what it typed; the field confirms it.
        caret = Int(change.range.start) + change.length
        if let at = dismissedSuggestionAt, !newText.utf16.dropFirst(at).starts(with: "@".utf16) {
            dismissedSuggestionAt = nil
        }
        text = newText
        status = nil
    }

    // MARK: - Suggesting a context

    /// The field's selection changed: a caret at this UTF-16 offset, or nil
    /// for a selection.
    func select(caret: Int?) {
        if self.caret != caret { self.caret = caret }
    }

    /// The existing context that the `@word` before the caret could be
    /// (2.9). Tab or Return takes it; typing on ignores it.
    var suggestion: ContextSuggestion? {
        guard let caret,
              let found = ContextSuggestion.find(in: text, caret: caret, names: contexts.names),
              found.start != dismissedSuggestionAt
        else { return nil }
        return found
    }

    /// Escape with a suggestion showing hides it, and leaves the text be.
    func dismissSuggestion() {
        dismissedSuggestionAt = suggestion?.start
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
        let context = parserContext(literalRanges: literalRanges + [token.range])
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
        pickHint()
    }

    /// Another example than the last, when there's more than one.
    private func pickHint() {
        let examples = QuickAddHints.shared.examples
        var next = QuickAddHints.shared.pick(random: random())
        if next == hint, examples.count > 1, let index = examples.firstIndex(of: next) {
            next = examples[(index + 1) % examples.count]
        }
        hint = next
    }

    /// Escape, or a click elsewhere: the panel closes without saving, and the
    /// text waits a minute for it to open again.
    func dismiss() {
        keptUntil = text.isEmpty ? nil : now().addingTimeInterval(Self.keepTextFor)
    }

    /// An add field closed, or opened for somewhere else: its text goes.
    func reset() {
        clear()
        status = nil
    }

    private func clear() {
        text = ""
        literalRanges = []
        createdLists = [:]
        caret = nil
        dismissedSuggestionAt = nil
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

    /// Return in a task add field (2.8): saves, and the field stays open for
    /// the next. A task filed into another list says where it went, since it
    /// won't show here.
    func addFromRow() async {
        guard let saved = await save(), let own = defaults.listId, saved.listId != own else { return }
        status = .added(title: saved.title, listName: saved.listName)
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
        // N's anchor counts only for a task that stays in the field's list.
        let atCursor = defaults.atCursor && list.id == defaults.listId
        // The system clock's today, as the parser and the chips read it.
        let dueDate = defaults.dueToday ? PickerDates.localDate(.now) : nil
        isSaving = true
        defer { isSaving = false }
        do {
            let id = try await tasks.createFromQuickAdd(
                result, fallbackListId: list.id, fallbackDueDate: dueDate, atCursor: atCursor,
                contextId: defaults.contextId
            )
            // Typing that landed during the save stays.
            if text == typed { clear() }
            status = nil
            return Saved(taskId: id, listId: list.id, title: title, listName: list.name)
        } catch {
            status = .problem(error.localizedDescription)
            return nil
        }
    }

    /// Where the task goes: the list `+name` found, a list just made from the
    /// offer, or the fallback list (an unknown name too, as the widget does).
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
        return fallbackList.map { ($0.id, $0.name) }
    }

    /// The "Create list" offer: makes the list `+name` named, with the next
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
