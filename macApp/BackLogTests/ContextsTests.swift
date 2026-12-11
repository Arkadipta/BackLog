import AppKit
import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// Contexts and fields on the Mac (2.9), against a real database file:
/// quick-add's chips and suggestions, rows, the sidebar, a context's view,
/// the inspector's writes, Settings' rename, merge and delete, and C.
@MainActor
struct ContextsTests {
    let database: TestDatabase
    let data: LocalData
    let models: ReadyModels
    let settings: AppSettings
    let manager: UndoManager
    let work: String
    let home: String

    init() async throws {
        database = try TestDatabase()
        data = try await database.open()
        settings = AppSettings(defaults: scratchDefaults("ContextsTests"))
        models = ReadyModels(data: data, settings: settings)
        manager = UndoManager()
        manager.groupsByEvent = false
        models.undo.manager = manager
        work = try await data.lists.create(name: "Work", color: .sky, icon: nil).id
        home = try await data.lists.create(name: "Home", color: .rose, icon: nil).id
        models.navigation.go(to: .list(work))
        models.taskList.show(work)
        let models = models
        let work = work
        try await eventually { models.taskList.contents != nil && models.lists.lists.count == 3 && models.lists.list(work) != nil }
    }

    private var quickAdd: QuickAddModel { models.quickAdd }

    /// Types `text` at the end, as the field reports it, with the caret after it.
    private func type(_ text: String, into model: QuickAddModel? = nil) {
        let model = model ?? quickAdd
        let end = Int32(model.text.utf16.count)
        model.update(text: model.text + text, edit: (TextSpan(start: end, end: end), text.utf16.count))
        model.select(caret: model.text.utf16.count)
    }

    private func makeContexts(_ names: String...) async throws {
        for name in names { _ = try await data.contexts.create(name: name) }
        let contexts = models.contexts
        try await eventually { contexts.summaries.count == names.count }
    }

    private func detail(_ id: String) async throws -> TaskDetail {
        let other = try await database.open()
        for await detail in other.tasks.detail(taskId: id) { return try #require(detail) }
        throw TimedOut()
    }

    private func summary(_ name: String) -> ContextSummary? {
        models.contexts.summaries.first { $0.context.name == name }
    }

    // MARK: - Done when: a context typed in quick-add shows on the row, in the sidebar and in its view

    @Test func aContextTypedInQuickAddShowsOnTheRowInTheSidebarAndInItsView() async throws {
        quickAdd.update(text: "Buy milk @errands +work")
        let saved = try #require(await quickAdd.save())
        let contexts = models.contexts
        try await eventually { contexts.summaries.map(\.context.name) == ["errands"] }
        let errands = try #require(summary("errands"))
        #expect(errands.openCount == 1)

        let taskList = models.taskList
        try await eventually { taskList.contents?.open.first?.contexts.map(\.name) == ["errands"] }
        guard case .task(let row) = try #require(models.visibleRows.first) else {
            Issue.record("not a task row")
            return
        }
        #expect(row.task.id == saved.taskId)

        models.navigation.go(to: .context(errands.context.id))
        contexts.showContents(errands.context.id)
        try await eventually { contexts.contents?.tasks.map(\.task.id) == [saved.taskId] }
        #expect(models.visibleRows.compactMap(\.item?.title) == ["Buy milk"])
        #expect(models.title(of: .go(.context(errands.context.id))) == "Go to @errands")
    }

    @Test func aContextViewsAddFieldAttachesItsContextInOneUndoStep() async throws {
        try await makeContexts("Errands")
        let errands = try #require(summary("Errands")).context
        let field = models.addField
        field.defaults = .init(contextId: errands.id)
        type("Post the parcel tomorrow +home", into: field)
        await field.addFromRow()
        let contexts = models.contexts
        try await eventually { contexts.summaries.first?.openCount == 1 }
        contexts.showContents(errands.id)
        try await eventually { contexts.contents?.tasks.count == 1 }
        let task = try #require(contexts.contents?.tasks.first)
        #expect(task.task.title == "Post the parcel")
        #expect(task.task.listId == home)
        #expect(task.contexts.map(\.name) == ["Errands"])

        #expect(manager.undoActionName == "New Task")
        manager.undo()
        await models.undo.settle()
        try await eventually { contexts.contents?.tasks.isEmpty == true && contexts.summaries.first?.openCount == 0 }
    }

    @Test func theLastContextViewToGoDoesNotStopTheNextOne() async throws {
        quickAdd.update(text: "Buy milk @errands @phone")
        _ = await quickAdd.save()
        let contexts = models.contexts
        try await eventually { contexts.summaries.count == 2 }
        let errands = try #require(summary("errands")).context.id
        let phone = try #require(summary("phone")).context.id
        contexts.showContents(errands)
        // The phone view starts before the errands view has gone.
        contexts.showContents(phone)
        contexts.stopShowing(errands)
        try await eventually { contexts.contents?.context.id == phone && contexts.contents?.tasks.count == 1 }
        contexts.stopShowing(phone)
        #expect(contexts.contents == nil)
    }

    // MARK: - Chips and the parser's names

    @Test func aNewContextsChipSaysSoAndAnExistingOnesDoesNot() async throws {
        try await makeContexts("Errands")
        quickAdd.update(text: "Buy milk @ERRANDS @gym")
        let chips = quickAdd.chips.filter { $0.tint == .context }
        #expect(chips.map(\.label) == ["Errands", "New context “gym”"])
        #expect(chips.map(\.symbol) == ["at", "at.badge.plus"])
    }

    @Test func fieldsTypedInQuickAddCanBeEditedInTheInspector() async throws {
        quickAdd.update(text: "Call plumber ref:HX-42 floor:2")
        let saved = try #require(await quickAdd.save())
        #expect(try await detail(saved.taskId).fields.map { "\($0.key)=\($0.value)" } == ["floor=2", "ref=HX-42"])

        await models.tasks.setField(saved.taskId, key: "ref", value: "HX-43", replacing: "ref")
        #expect(manager.undoActionName == "Set Field")
        await models.tasks.setField(saved.taskId, key: "Level", value: "2", replacing: "floor")
        await models.tasks.setField(saved.taskId, key: "notes", value: "side door")
        #expect(try await detail(saved.taskId).fields.map { "\($0.key)=\($0.value)" } == ["Level=2", "notes=side door", "ref=HX-43"])

        // A change of case only renames the key too.
        await models.tasks.setField(saved.taskId, key: "Ref", value: "HX-43", replacing: "ref")
        await models.tasks.setField(saved.taskId, key: "notes", value: " ", replacing: "notes")
        #expect(manager.undoActionName == "Remove Field")
        await models.tasks.removeField(saved.taskId, key: "level")
        #expect(try await detail(saved.taskId).fields.map { "\($0.key)=\($0.value)" } == ["Ref=HX-43"])

        manager.undo()
        await models.undo.settle()
        #expect(try await detail(saved.taskId).fields.map(\.key) == ["Level", "Ref"])
    }

    // MARK: - Suggestions after @

    @Test func suggestionsFindTheStartOfAContextsNameAtTheCaret() {
        let names = ["calls", "Deep work", "errands", "errands-big", "Work", "workout"]
        func find(_ text: String, caret: Int? = nil) -> ContextSuggestion? {
            ContextSuggestion.find(in: text, caret: caret ?? text.utf16.count, names: names)
        }
        #expect(find("Buy milk @er")?.name == "errands", "the shorter of two that start the same")
        #expect(find("Buy milk @er")?.ghost == "rands")
        #expect(find("Buy milk @er")?.replacement == "@errands")
        #expect(find("@ER")?.ghost == "rands", "ignoring case")
        #expect(find("Review @dee")?.replacement == "@\"Deep work\"", "quoted when the name needs it")
        #expect(find("Review @dee")?.ghost == "p work")
        #expect(find("@errands") == nil, "typed in full")
        #expect(find("@work") == nil, "a whole name, though a longer one starts with it")
        #expect(find("@wor")?.name == "Work")
        #expect(find("a@er") == nil, "not the start of a word")
        #expect(find("\\@er") == nil, "escaped")
        #expect(find("@") == nil, "nothing typed yet")
        #expect(find("@zzz") == nil, "no such context")
        #expect(find("@er done", caret: 3)?.name == "errands", "before a space")
        #expect(find("@errx", caret: 3) == nil, "inside a word")
        #expect(find("@\"de") == nil, "a quoted name isn't completed")
        let suggestion = find("Buy @er")
        #expect(suggestion?.start == 4)
        #expect(suggestion?.end == 7)
    }

    @Test func theModelSuggestsAtTheCaretAndEscapeHidesItWhileTheWordIsTyped() async throws {
        try await makeContexts("errands", "Deep work")
        type("Buy milk @er")
        #expect(quickAdd.suggestion?.name == "errands")
        #expect(quickAdd.chips.map(\.label) == ["⇥ errands"], "the chip says what Tab adds, not a new context")
        quickAdd.select(caret: 3)
        #expect(quickAdd.suggestion == nil, "the caret moved away")
        quickAdd.select(caret: nil)
        #expect(quickAdd.suggestion == nil, "a selection")
        quickAdd.select(caret: quickAdd.text.utf16.count)
        quickAdd.dismissSuggestion()
        #expect(quickAdd.suggestion == nil)
        #expect(quickAdd.chips.map(\.label) == ["New context “er”"])
        type("r")
        #expect(quickAdd.suggestion == nil, "still hidden for this word")
        type(" @de")
        #expect(quickAdd.suggestion?.replacement == "@\"Deep work\"", "a new word suggests again")
        // Typing on, past the suggestion, keeps what was typed: contexts match exactly (D31).
        quickAdd.reset()
        type("Buy @err ")
        #expect(quickAdd.suggestion == nil)
        #expect(quickAdd.result.contexts.map(\.name) == ["err"])
    }

    @Test func tabAndReturnTakeTheSuggestionInTheField() throws {
        let field = QuickAddField(
            metrics: .row, text: "", chips: [], height: .constant(20), onChange: { _, _ in }, onKey: { _ in },
            onBackspace: { _ in false }
        )
        let coordinator = field.makeCoordinator()
        let textView = QuickAddTextView(usingTextLayoutManager: false)
        textView.coordinator = coordinator
        for (keyCode, character) in [(UInt16(48), "\t"), (36, "\r")] {
            textView.string = "Buy @er"
            textView.setSelectedRange(NSRange(location: 7, length: 0))
            coordinator.field = QuickAddField(
                metrics: .row, text: "Buy @er", chips: [], height: .constant(20), onChange: { _, _ in }, onKey: { _ in },
                onBackspace: { _ in false },
                suggestion: ContextSuggestion.find(in: "Buy @er", caret: 7, names: ["errands"])
            )
            let event = try #require(NSEvent.keyEvent(
                with: .keyDown, location: .zero, modifierFlags: [], timestamp: 0, windowNumber: 0, context: nil,
                characters: character, charactersIgnoringModifiers: character, isARepeat: false, keyCode: keyCode
            ))
            textView.keyDown(with: event)
            #expect(textView.string == "Buy @errands ", "key \(keyCode)")
            #expect(textView.selectedRange() == NSRange(location: 13, length: 0))
        }
    }

    // MARK: - Settings: rename, merge and delete

    @Test func renamingOntoAnotherNameAsksThenMerges() async throws {
        try await makeContexts("Errands", "shopping")
        let shopping = try #require(summary("shopping")).context
        let errands = try #require(summary("Errands")).context
        quickAdd.update(text: "Buy milk @shopping")
        _ = await quickAdd.save()
        quickAdd.update(text: "Post parcel @errands")
        _ = await quickAdd.save()
        models.navigation.go(to: .context(shopping.id))
        let contexts = models.contexts

        #expect(await contexts.rename(shopping, to: "errands") == false)
        let pending = try #require(contexts.pendingMerge)
        #expect(pending.existing == errands)
        #expect(contexts.summaries.count == 2, "nothing written yet")

        await contexts.confirmMerge(pending)
        #expect(contexts.pendingMerge == nil)
        try await eventually { contexts.summaries.count == 1 }
        let merged = try #require(contexts.summaries.first)
        #expect(merged.context.name == "errands")
        #expect(merged.openCount == 2)
        #expect(models.navigation.selection == .context(merged.context.id), "the view follows the merge")
        #expect(manager.undoActionName == "Merge Contexts")

        manager.undo()
        await models.undo.settle()
        try await eventually { contexts.summaries.count == 2 }
        #expect(Set(contexts.summaries.map(\.context.name)) == ["Errands", "shopping"])
    }

    @Test func aRenameThatTakesNoOtherNameJustRenames() async throws {
        try await makeContexts("errands")
        let errands = try #require(summary("errands")).context
        #expect(await models.contexts.rename(errands, to: "Errands"))
        #expect(models.contexts.pendingMerge == nil)
        let contexts = models.contexts
        try await eventually { contexts.summaries.first?.context.name == "Errands" }
        #expect(manager.undoActionName == "Rename Context")
    }

    @Test func deletingSaysHowManyTasksLoseItAndLeavesThem() async throws {
        quickAdd.update(text: "One @errands")
        let one = try #require(await quickAdd.save())
        quickAdd.update(text: "Two @errands")
        _ = await quickAdd.save()
        await models.tasks.setCompleted(try await detail(one.taskId).task, true)
        let contexts = models.contexts
        try await eventually { contexts.summaries.first?.openCount == 1 }
        let summary = try #require(contexts.summaries.first)
        #expect(summary.taskCount == 2, "the completed task counts")
        #expect(summary.deletionMessage == "2 tasks lose it. The tasks stay.")

        models.navigation.go(to: .context(summary.context.id))
        contexts.requestDeletion(summary)
        #expect(contexts.pendingDeletion == summary)
        await contexts.delete(summary.context.id)
        try await eventually { contexts.summaries.isEmpty }
        #expect(contexts.pendingDeletion == nil)
        #expect(models.navigation.selection == .today)
        #expect(try await detail(one.taskId).contexts.isEmpty)
        #expect(try await detail(one.taskId).task.title == "One")
    }

    // MARK: - The inspector and C

    @Test func theInspectorAttachesAndDetachesContexts() async throws {
        try await makeContexts("errands")
        let id = try #require(await models.tasks.create(title: "Buy milk", listId: work))
        await models.contexts.attach(named: "ERRANDS", to: id)
        await models.contexts.attach(named: "  phone ", to: id)
        #expect(manager.undoActionName == "Add Context")
        var contexts = try await detail(id).contexts
        #expect(contexts.map(\.name) == ["errands", "phone"])
        await models.contexts.detach(contexts[0].id, from: id)
        #expect(manager.undoActionName == "Remove Context")
        contexts = try await detail(id).contexts
        #expect(contexts.map(\.name) == ["phone"])
    }

    @Test func cOpensTheContextsPopoverOnATaskButNotOnASubTask() async throws {
        let id = try #require(await models.tasks.create(title: "A", listId: work))
        let taskList = models.taskList
        try await eventually { taskList.contents?.open.count == 1 }
        models.navigation.selectedTaskId = id
        #expect(models.title(of: .field(.contexts)) == "Edit Contexts…")
        #expect(Command.field(.contexts).shortcut == "C")
        #expect(Command.all.contains(.field(.contexts)), "in the palette")
        models.perform(.field(.contexts))
        #expect(models.navigation.fieldEditor == FieldEditor(kind: .contexts, taskId: id))

        models.navigation.fieldEditor = nil
        models.tasks.startAddingSubtask(to: id)
        await models.tasks.createSubtask(of: id, title: "one")
        let tasks = models.tasks
        try await eventually { tasks.checklists[id]?.items.count == 1 }
        models.navigation.selectedTaskId = try #require(tasks.checklists[id]?.items.first?.id)
        models.perform(.field(.contexts))
        #expect(models.navigation.fieldEditor == nil)
        #expect(models.navigation.notice?.contains("top-level") == true)
    }

    // MARK: - The rotating hint (dogfood.md item 13)

    @Test func everyHintExampleParsesCleanlyInTheApp() {
        let context = settings.quickAddContext(lists: models.lists.lists, contextNames: models.contexts.names)
        for example in QuickAddHints.shared.examples {
            let result = QuickAddParser.shared.parse(text: example, ctx: context)
            #expect(!result.tokens.contains { $0.kind == .warning }, "\(example)")
            #expect(!result.title.trimmed.isEmpty, "\(example)")
            #expect(!result.title.contains { "+@:^!".contains($0) }, "\(example) leaves \(result.title)")
        }
    }

    @Test func eachOpeningShowsAnotherHint() {
        var values = [0.0, 0.0, 0.5, 0.99]
        let model = QuickAddModel(
            tasks: models.tasks, lists: models.lists, contexts: models.contexts, settings: settings,
            random: { values.removeFirst() }
        )
        let examples = QuickAddHints.shared.examples
        #expect(model.hint == examples[0])
        model.willShow()
        #expect(model.hint == examples[1], "never the same twice running")
        var seen = [model.hint]
        for _ in 0..<3 {
            model.willShow()
            #expect(model.hint != seen.last)
            seen.append(model.hint)
        }
        #expect(seen.last == examples[examples.count - 1])
    }
}
