import AppKit
import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// The quick-add panel's model (2.5), against a real database file.
@MainActor
struct QuickAddTests {
    let database: TestDatabase
    let data: LocalData
    let models: ReadyModels
    let settings: AppSettings
    /// Held here: `UndoModel` keeps it weakly, as it does the window's.
    let manager: UndoManager
    let clock = TestClock()
    let quickAdd: QuickAddModel
    let finance: String
    let home: String

    /// A clock the test moves, for the minute Escape keeps the text.
    final class TestClock: @unchecked Sendable {
        var now = Date(timeIntervalSince1970: 1_800_000_000)
    }

    init() async throws {
        database = try TestDatabase()
        data = try await database.open()
        settings = AppSettings(defaults: scratchDefaults("QuickAddTests"))
        models = ReadyModels(data: data, settings: settings)
        manager = UndoManager()
        manager.groupsByEvent = false
        models.undo.manager = manager
        finance = try await data.lists.create(name: "Finance", color: .mint, icon: nil).id
        home = try await data.lists.create(name: "Home", color: .rose, icon: nil).id
        let lists = models.lists
        try await eventually { lists.lists.count == 3 }
        let clock = clock
        quickAdd = QuickAddModel(tasks: models.tasks, lists: models.lists, contexts: models.contexts, settings: settings) { clock.now }
    }

    /// Types `text` at the end, as the field reports it.
    private func type(_ text: String) {
        let end = Int32(quickAdd.text.utf16.count)
        quickAdd.update(text: quickAdd.text + text, edit: (TextSpan(start: end, end: end), text.utf16.count))
    }

    /// The task as a relaunch would read it.
    private func stored(_ id: String) async throws -> TaskDetail {
        let other = try await database.open()
        for await detail in other.tasks.detail(taskId: id) { return try #require(detail) }
        throw TimedOut()
    }

    private func date(daysFromToday days: Int) -> Kotlinx_datetimeLocalDate {
        PickerDates.localDate(Calendar.current.date(byAdding: .day, value: days, to: .now)!)
    }

    // MARK: - Saving

    @Test func theSpecExampleSavesEveryField() async throws {
        type("Call bank tomorrow 5pm !high +finance")
        let saved = try #require(await quickAdd.save())
        #expect(saved.title == "Call bank")
        #expect(saved.listId == finance)
        #expect(saved.listName == "Finance")
        let task = try await stored(saved.taskId).task
        #expect(task.title == "Call bank")
        #expect(task.listId == finance)
        #expect(task.priority == .high)
        #expect(task.dueDate == date(daysFromToday: 1))
        #expect(task.dueTime == Kotlinx_datetimeLocalTime(hour: 17, minute: 0, second: 0, nanosecond: 0))
        // The field is ready for the next task, and Undo takes this one back.
        #expect(quickAdd.text.isEmpty)
        #expect(manager.undoActionName == "New Task")
    }

    /// The spec's other four examples. Android's `QuickAddTest` expects the same of them (4.3).
    @Test func theSpecsOtherExamplesSaveEveryField() async throws {
        func save(_ text: String) async throws -> TaskDetail {
            type(text)
            return try await stored(try #require(await quickAdd.save()).taskId)
        }
        let today = date(daysFromToday: 0)

        let card = try await save("Pay credit card every month on 5 ^9am").task
        #expect(card.title == "Pay credit card")
        #expect(card.rrule == "FREQ=MONTHLY;BYMONTHDAY=5")
        #expect(card.repeatFrom == .due)
        let cardDue = try #require(card.dueDate)
        #expect(cardDue.day == 5)
        #expect(card.dueTime == nil)
        guard case .absolute(let reminder) = onEnum(of: try #require(card.reminder)) else {
            Issue.record("the reminder isn't absolute (D7)")
            return
        }
        let nine = Kotlinx_datetimeLocalTime(hour: 9, minute: 0, second: 0, nanosecond: 0)
        #expect(PickerDates.date(millis: reminder.atMillis) == PickerDates.instant(on: cardDue, at: nine))

        let plants = try await save("Water plants every 3 days after done").task
        #expect(plants.title == "Water plants")
        #expect(plants.rrule == "FREQ=DAILY;INTERVAL=3")
        #expect(plants.repeatFrom == .completion)
        #expect(plants.dueDate == today)

        let paper = try await save("Read Network Momentum paper fri // focus on the graph construction").task
        #expect(paper.title == "Read Network Momentum paper")
        #expect(paper.dueDate?.dayOfWeek == .friday)
        #expect(paper.notesMd == "focus on the graph construction")

        let personal = try await data.lists.create(name: "Personal", color: .sky, icon: nil).id
        let lists = models.lists
        try await eventually { lists.lists.count == 4 }
        let goa = try await save("Plan Goa trip +personal\n- book flights\n- book hotel")
        #expect(goa.task.title == "Plan Goa trip")
        #expect(goa.task.listId == personal)
        #expect(goa.checklist.items.map(\.title) == ["book flights", "book hotel"])
    }

    @Test func linesStartingWithADashBecomeSubtasksAndOtherLinesNotes() async throws {
        type("Plan Goa trip +home // book early\n- book flights\n- book hotel")
        let saved = try #require(await quickAdd.save())
        let detail = try await stored(saved.taskId)
        #expect(detail.task.title == "Plan Goa trip")
        #expect(detail.task.listId == home)
        #expect(detail.task.notesMd == "book early")
        #expect(detail.checklist.items.map(\.title) == ["book flights", "book hotel"])
    }

    @Test func contextsAndFieldsAreSavedWithTheTask() async throws {
        _ = try await data.contexts.create(name: "Phone")
        let contexts = models.contexts
        try await eventually { contexts.names == ["Phone"] }
        type("Call bank +finance @phone @garden ref:AC-12")
        #expect(quickAdd.chips.map(\.tint) == [.list(.mint), .context, .context, .field])
        // The existing context as it's spelled; the new one says it's new (2.9).
        #expect(quickAdd.chips.map(\.label).suffix(3) == ["Phone", "New context “garden”", "ref: AC-12"])
        let saved = try #require(await quickAdd.save())
        let detail = try await stored(saved.taskId)
        #expect(detail.task.title == "Call bank")
        // `@phone` attaches the existing context, and `@garden` makes one.
        #expect(detail.contexts.map(\.name) == ["garden", "Phone"])
        #expect(detail.fields == [TaskField(key: "ref", value: "AC-12")])
    }

    @Test func aTaskWithNoListGoesToTheDefaultList() async throws {
        type("Water plants")
        #expect(try #require(await quickAdd.save()).listName == "Inbox")
        settings.defaultListId = home
        type("Fix the tap")
        let saved = try #require(await quickAdd.save())
        #expect(saved.listId == home)
        #expect(try await stored(saved.taskId).task.listId == home)
    }

    @Test func aTitleIsNeeded() async throws {
        type("tomorrow 5pm !high")
        #expect(await quickAdd.submit(.close) == .stay)
        guard case .problem = quickAdd.status else { Issue.record("no problem shown"); return }
        #expect(quickAdd.text == "tomorrow 5pm !high")
        // Typing clears the message.
        type(" x")
        #expect(quickAdd.status == nil)
    }

    // MARK: - Return's modifiers

    @Test func eachReturnDoesWhatItsModifierSays() async throws {
        #expect(await quickAdd.submit(.close) == .close)
        #expect(await quickAdd.submit(.keepOpen) == .stay)

        type("Pay rent +finance")
        #expect(await quickAdd.submit(.keepOpen) == .stay)
        #expect(quickAdd.status == .added(title: "Pay rent", listName: "Finance"))
        #expect(quickAdd.text.isEmpty)

        type("Call mum")
        #expect(await quickAdd.submit(.close) == .close)

        type("Book dentist +home")
        guard case .show(let saved) = await quickAdd.submit(.show) else { Issue.record("not shown"); return }
        #expect(saved.listId == home)
        // What Cmd+Return does next: the task shows in its list, selected.
        models.open(taskId: saved.taskId, listId: saved.listId, parentId: nil)
        #expect(models.navigation.selection == .list(home))
        #expect(models.navigation.selectedTaskId == saved.taskId)
        #expect(models.navigation.showsInspector)
    }

    @Test func keysMapAsTheSpecSays() {
        func key(_ code: UInt16, _ modifiers: NSEvent.ModifierFlags = [], _ chars: String? = nil) -> QuickAddKey? {
            QuickAddKey.action(keyCode: code, modifiers: modifiers, characters: chars)
        }
        #expect(key(36) == .submit(.close))
        #expect(key(76) == .submit(.close))
        #expect(key(36, .command) == .submit(.show))
        #expect(key(36, .option) == .submit(.keepOpen))
        #expect(key(36, .shift) == .newLine)
        #expect(key(53) == .cancel)
        #expect(key(13, .command, "w") == .cancel)
        #expect(key(37, .command, "l") == .createList)
        // Caps Lock and the like don't count; other combinations are the text view's.
        #expect(key(36, [.capsLock]) == .submit(.close))
        #expect(key(36, [.command, .shift]) == nil)
        #expect(key(0, [], "a") == nil)
    }

    // MARK: - Chips

    @Test func chipsShowWhatEachTokenMeans() throws {
        type("Call bank tomorrow 5pm !high +finance every mon ^30m")
        let labels = quickAdd.chips.map(\.label)
        #expect(labels.contains { $0.hasPrefix("Tomorrow · ") })
        #expect(labels.contains("Finance"))
        #expect(labels.contains("High"))
        #expect(labels.contains { $0.hasPrefix("Remind 30") })
        #expect(quickAdd.chips.first { $0.label == "Finance" }?.tint == .list(.mint))
        // Text order, and each chip covers its words in the text.
        let starts = quickAdd.chips.map { Int($0.range.start) }
        #expect(starts == starts.sorted())
        let text = quickAdd.text as NSString
        let finance = try #require(quickAdd.chips.first { $0.label == "Finance" })
        let range = NSRange(location: Int(finance.range.start), length: Int(finance.range.end - finance.range.start))
        #expect(text.substring(with: range) == "+finance")
    }

    @Test func aReminderBeforeAMissingDueDateIsAWarning() {
        type("Stretch ^30m")
        #expect(quickAdd.chips.map(\.tint) == [.warning])
        #expect(quickAdd.result.reminder == nil)
    }

    // MARK: - Backspace on a chip

    @Test func backspaceOnAChipMakesItTitleText() async throws {
        type("Lunch with May tomorrow")
        #expect(quickAdd.result.dueDate != nil)
        // Not at a chip's end: the key deletes as usual.
        #expect(!quickAdd.revertChip(endingAt: 5))
        #expect(quickAdd.revertChip(endingAt: quickAdd.text.utf16.count))
        #expect(quickAdd.result.dueDate == nil)
        #expect(quickAdd.result.title == "Lunch with May tomorrow")
        #expect(quickAdd.chips.isEmpty)

        // Typing before it moves the range along, so it stays plain text.
        quickAdd.update(text: "Long " + quickAdd.text, edit: (TextSpan(start: 0, end: 0), 5))
        type(" 5pm")
        #expect(quickAdd.result.title == "Long Lunch with May tomorrow")
        #expect(quickAdd.result.dueTime != nil)
        let saved = try #require(await quickAdd.save())
        #expect(try await stored(saved.taskId).task.title == "Long Lunch with May tomorrow")
        // A save starts the next task afresh.
        type("Lunch tomorrow")
        #expect(quickAdd.result.dueDate != nil)
    }

    @Test func backspaceAfterARevertedSubtaskLineDeletes() {
        type("Plan trip\n- book hotel")
        let end = quickAdd.text.utf16.count
        #expect(quickAdd.result.subtasks == ["book hotel"])
        #expect(quickAdd.revertChip(endingAt: end))
        // The line is plain text now, which the parser reads as notes, ending
        // at the same place. The next Backspace deletes a character.
        #expect(quickAdd.result.subtasks.isEmpty)
        #expect(!quickAdd.revertChip(endingAt: end))
    }

    @Test func editsAreReadFromTheTexts() {
        // How turned-back text follows them is shared (`LiteralRangesTest`).
        let change = TextChange.between("Call bank", "Call the bank")
        #expect(change.range == TextSpan(start: 5, end: 5))
        #expect(change.length == 4)
        let paste = TextChange.between("abc", "aXYc")
        #expect(paste.range == TextSpan(start: 1, end: 2))
        #expect(paste.length == 2)
    }

    /// The real field, in a window, wired to the model as `QuickAddView` wires
    /// it, taking keys as events.
    @MainActor private final class KeyedField {
        let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 600, height: 80), styleMask: [.titled], backing: .buffered, defer: false)
        let textView = QuickAddTextView(usingTextLayoutManager: false)
        let coordinator: QuickAddField.Coordinator
        /// Keys pressed since the last reset.
        var presses = 0

        init(_ model: QuickAddModel) {
            coordinator = QuickAddField(
                metrics: .panel, text: "", chips: [], height: .constant(30),
                onChange: { text, edit in model.update(text: text, edit: edit) }, onKey: { _ in },
                onBackspace: { model.revertChip(endingAt: $0) }
            ).makeCoordinator()
            textView.delegate = coordinator
            textView.coordinator = coordinator
            coordinator.textView = textView
            textView.isRichText = false
            textView.isAutomaticSpellingCorrectionEnabled = false
            textView.isAutomaticTextReplacementEnabled = false
            textView.isContinuousSpellCheckingEnabled = false
            window.contentView = textView
            window.makeFirstResponder(textView)
        }

        /// One key, made as a real key event is (CLAUDE.md: a `CGEvent` wrapped in an `NSEvent`).
        private func press(_ keyCode: CGKeyCode, _ character: String) throws {
            let cg = try #require(CGEvent(keyboardEventSource: nil, virtualKey: keyCode, keyDown: true))
            let units = Array(character.utf16)
            cg.keyboardSetUnicodeString(stringLength: units.count, unicodeString: units)
            if character.first?.isUppercase == true || character == "+" { cg.flags = .maskShift }
            let event = try #require(NSEvent(cgEvent: cg))
            textView.keyDown(with: event)
            presses += 1
        }

        func backspace(_ times: Int = 1) throws {
            for _ in 0..<times { try press(51, "\u{7f}") }
        }

        func type(_ text: String) throws {
            let codes: [Character: CGKeyCode] = [
                "a": 0, "s": 1, "d": 2, "f": 3, "h": 4, "g": 5, "z": 6, "x": 7, "c": 8, "v": 9, "b": 11, "q": 12, "w": 13,
                "e": 14, "r": 15, "y": 16, "t": 17, "o": 31, "u": 32, "i": 34, "p": 35, "l": 37, "j": 38, "k": 40,
                "n": 45, "m": 46, " ": 49, "+": 24,
            ]
            for character in text {
                let code = try #require(codes[Character(character.lowercased())], "no key for \(character)")
                try press(code, String(character))
            }
        }
    }

    /// D45 (dogfood item 16): one key turns the chip back, then one key per character.
    @Test func backspaceThroughATurnedBackListThenTypeAnother() async throws {
        let personal = try await data.lists.create(name: "Personal", color: .sky, icon: nil).id
        let work = try await data.lists.create(name: "Work", color: .amber, icon: nil).id
        let lists = models.lists
        try await eventually { lists.lists.count == 5 }
        let field = KeyedField(quickAdd)
        try field.type("Something +Personal")
        #expect(quickAdd.text == "Something +Personal")
        #expect(quickAdd.display.list?.id == personal)
        field.presses = 0

        try field.backspace()
        #expect(field.textView.string == "Something +Personal", "the key only undid the guess")
        #expect(quickAdd.display.list?.name == "Inbox")
        for _ in 0..<8 {
            try field.backspace()
            #expect(quickAdd.display.list?.name == "Inbox", "\(quickAdd.text)")
        }
        #expect(quickAdd.text == "Something +")
        #expect(field.presses == 9)

        try field.type("Work")
        #expect(quickAdd.display.list?.id == work)
        #expect(field.presses == 13)
        let saved = try #require(await quickAdd.save())
        #expect(try await stored(saved.taskId).task.listId == work)
        #expect(try await stored(saved.taskId).task.title == "Something")
    }

    /// Your example: a typo deleted back, then typing on is read again; a space
    /// after a turned-back word isn't.
    @Test func typingOnATurnedBackWordReadsItAgain() async throws {
        let personal = try await data.lists.create(name: "Personal", color: .sky, icon: nil).id
        let lists = models.lists
        try await eventually { lists.lists.count == 4 }
        let field = KeyedField(quickAdd)
        try field.type("Buy Groceries +Persomal")
        #expect(quickAdd.unknownListName == "Persomal")
        field.presses = 0
        try field.backspace(4)
        #expect(quickAdd.text == "Buy Groceries +Perso")
        #expect(quickAdd.result.list == nil)
        try field.type("n")
        #expect(quickAdd.display.list?.id == personal)
        #expect(field.presses == 5)

        quickAdd.reset()
        field.textView.string = ""
        try field.type("Email +Personal")
        try field.backspace()
        try field.type(" about rent")
        #expect(quickAdd.result.list == nil)
        #expect(quickAdd.result.title == "Email +Personal about rent")
    }

    // MARK: - Unknown lists

    @Test func anUnknownListIsOfferedAndCreatedWithoutChangingTheSelection() async throws {
        models.navigation.selection = .planned
        type("Renew passport +travel")
        #expect(quickAdd.unknownListName == "travel")
        #expect(quickAdd.proposedListName == "Travel")

        await quickAdd.createList()
        #expect(quickAdd.unknownListName == nil)
        // Saved before the lists' Flow has caught up, it still goes to the new list.
        let saved = try #require(await quickAdd.save())
        #expect(saved.listName == "Travel")
        let lists = models.lists
        try await eventually { lists.lists.contains { $0.name == "Travel" } }
        let travel = try #require(lists.lists.first { $0.name == "Travel" })
        #expect(saved.listId == travel.id)
        #expect(travel.color != .mint && travel.color != .rose)
        #expect(models.navigation.selection == .planned)
        #expect(try await stored(saved.taskId).task.listId == travel.id)
        // Now `+travel` finds it, and a name typed with capitals is kept as typed.
        type("Pack +travel")
        #expect(quickAdd.unknownListName == nil)
        quickAdd.update(text: "Pack +iPad")
        #expect(quickAdd.proposedListName == "iPad")
    }

    @Test func anUnknownListLeftAloneGoesToTheDefaultList() async throws {
        type("Renew passport +travel")
        let saved = try #require(await quickAdd.save())
        #expect(saved.listName == "Inbox")
        #expect(try await stored(saved.taskId).task.title == "Renew passport")
    }

    // MARK: - Escape

    @Test func escapeKeepsTheTextForAMinute() {
        type("Call bank tomorrow")
        _ = quickAdd.revertChip(endingAt: quickAdd.text.utf16.count)
        quickAdd.dismiss()
        clock.now += 59
        quickAdd.willShow()
        #expect(quickAdd.text == "Call bank tomorrow")
        #expect(quickAdd.result.dueDate == nil)

        quickAdd.dismiss()
        clock.now += 60
        quickAdd.willShow()
        #expect(quickAdd.text.isEmpty)
        // The literal range went with the text.
        type("Call bank tomorrow")
        #expect(quickAdd.result.dueDate != nil)
    }
}
