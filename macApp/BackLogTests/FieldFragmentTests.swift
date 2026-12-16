import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// What the D, R, E, P and M popovers make of quick-add words. Each value is
/// checked against what the shared parser gives the same words in a full
/// quick-add, so the popovers and quick-add agree.
@MainActor
struct FieldFragmentTests {
    let context = QuickAddContext(
        timeZone: Kotlinx_datetimeTimeZone.companion.currentSystemDefault(), dateOrder: .dayMonth,
        listNames: ["Inbox", "Work", "Home admin", "Home"], contextNames: [], literalRanges: []
    )
    let lists: [TaskList] = ["Inbox", "Work", "Home admin", "Home"].enumerated().map { index, name in
        TaskList(id: "list-\(index)", name: name, color: .sky, icon: nil, sortKey: "a\(index)", isInbox: index == 0, clearCompleted: nil)
    }
    let dueDate = Kotlinx_datetimeLocalDate(year: 2027, month: 3, day: 10)

    private func task(due: Kotlinx_datetimeLocalDate? = nil, time: Kotlinx_datetimeLocalTime? = nil) -> TaskItem {
        TaskItem(
            id: "t", listId: "list-1", parentId: nil, title: "T", notesMd: nil, priority: .none, dueDate: due,
            dueTime: time, reminder: nil, rrule: nil, repeatFrom: .due, seriesId: nil, completedAt: nil, sortKey: "a0"
        )
    }

    private func parse(_ text: String, _ kind: FieldKind, _ task: TaskItem) -> FieldFragment.Outcome {
        FieldFragment.parse(text, for: kind, task: task, lists: lists, context: context)
    }

    private func value(_ text: String, _ kind: FieldKind, _ task: TaskItem) throws -> FieldFragment {
        guard case .value(let fragment, _) = parse(text, kind, task) else {
            Issue.record("“\(text)” as \(kind): \(parse(text, kind, task))")
            throw TimedOut()
        }
        return fragment
    }

    private func isInvalid(_ text: String, _ kind: FieldKind, _ task: TaskItem) -> Bool {
        if case .invalid = parse(text, kind, task) { true } else { false }
    }

    private func quickAdd(_ text: String) -> ParseResult {
        QuickAddParser.shared.parse(text: text, ctx: context)
    }

    @Test func emptyTextIsNothingAndClearWordsClear() throws {
        #expect(parse("  ", .due, task()) == .empty)
        #expect(try value("none", .due, task(due: dueDate)) == .due(date: nil, time: nil))
        #expect(try value("None", .reminder, task()) == .reminder(nil))
        #expect(try value("never", .repeats, task()) == .repeats(rule: nil, from: .due))
        #expect(try value("clear", .priority, task()) == .priority(.none))
        #expect(isInvalid("none", .list, task()))
    }

    @Test func dueTakesDatesAndTimesAsQuickAddDoes() throws {
        for words in ["fri 5pm", "tomorrow", "5 dec", "2027-06-01 09:30", "in 3 days", "next mon evening"] {
            let expected = quickAdd("Task " + words)
            #expect(try value(words, .due, task()) == .due(date: expected.dueDate, time: expected.dueTime), "\(words)")
        }
    }

    @Test func aTimeAloneKeepsTheDueDate() throws {
        let five = Kotlinx_datetimeLocalTime(hour: 17, minute: 0, second: 0, nanosecond: 0)
        #expect(try value("5pm", .due, task(due: dueDate)) == .due(date: dueDate, time: five))
        // Undated: today or tomorrow, as quick-add.
        let expected = quickAdd("Task 5pm")
        #expect(try value("5pm", .due, task()) == .due(date: expected.dueDate, time: five))
    }

    @Test func dueRefusesOtherWords() {
        #expect(isInvalid("fri lunch", .due, task()))
        #expect(isInvalid("fri !high", .due, task()))
        #expect(isInvalid("every mon", .due, task()))
        #expect(isInvalid("lunch", .due, task()))
    }

    @Test func reminderOffsetsCountBackFromTheDueTime() throws {
        let dated = task(due: dueDate)
        #expect(try value("30m", .reminder, dated) == .reminder(.beforeDue(minutes: 30)))
        #expect(try value("^1h", .reminder, dated) == .reminder(.beforeDue(minutes: 60)))
        #expect(try value("1 day", .reminder, dated) == .reminder(.beforeDue(minutes: 1440)))
        #expect(try value("0m", .reminder, dated) == .reminder(.beforeDue(minutes: 0)))
        // Nothing to count back from.
        #expect(isInvalid("30m", .reminder, task()))
    }

    @Test func reminderTimesAreOnTheDueDateOrTheTypedOne() throws {
        let nine = Kotlinx_datetimeLocalTime(hour: 9, minute: 0, second: 0, nanosecond: 0)
        let onDue = PickerDates.millis(PickerDates.instant(on: dueDate, at: nine))
        #expect(try value("9am", .reminder, task(due: dueDate)) == .reminder(.at(millis: onDue)))
        let other = Kotlinx_datetimeLocalDate(year: 2027, month: 3, day: 12)
        let onOther = PickerDates.millis(PickerDates.instant(on: other, at: nine))
        #expect(try value("9am 12 mar 2027", .reminder, task(due: dueDate)) == .reminder(.at(millis: onOther)))
        // Undated: as quick-add's `^9am`, today or tomorrow.
        let quick = try #require(quickAdd("Task ^9am").reminder as? QuickAddReminderAt)
        let expected = PickerDates.millis(PickerDates.instant(on: quick.date, at: quick.time))
        #expect(try value("9am", .reminder, task()) == .reminder(.at(millis: expected)))
        #expect(isInvalid("9am !high", .reminder, task()))
    }

    @Test func repeatsReadAsQuickAddReadsThemOnTheDueDate() throws {
        let dated = task(due: dueDate)
        for words in ["every mon", "daily", "weekly", "monthly", "every weekday", "every 2 weeks on mon wed",
                      "every last fri", "every month on last day", "every 3 days after done"] {
            let expected = quickAdd("Task \(words) 10 mar 2027")
            #expect(try value(words, .repeats, dated) == .repeats(rule: expected.repeat, from: expected.repeatFrom), "\(words)")
        }
        // `weekly` on a Wednesday is weekly on Wednesdays.
        guard case .repeats(let rule?, _) = try value("weekly", .repeats, dated) else { return }
        #expect(rule.toRRule() == "FREQ=WEEKLY;BYDAY=WE")
        #expect(isInvalid("every mon 5pm", .repeats, dated))
        #expect(isInvalid("fri", .repeats, dated))
        #expect(isInvalid("sometimes", .repeats, dated))
    }

    @Test func priorityTakesWordsAndMarks() throws {
        #expect(try value("high", .priority, task()) == .priority(.high))
        #expect(try value("!!", .priority, task()) == .priority(.medium))
        #expect(try value("med", .priority, task()) == .priority(.medium))
        #expect(try value("!low", .priority, task()) == .priority(.low))
        #expect(isInvalid("urgent", .priority, task()))
        #expect(isInvalid("high +work", .priority, task()))
        #expect(isInvalid("high @work", .priority, task()), "a context isn't a priority")
    }

    @Test func listMatchesTheStartOfANameWithOrWithoutASigil() throws {
        #expect(try value("wor", .list, task()) == .list(lists[1]))
        #expect(try value("+work", .list, task()) == .list(lists[1]))
        #expect(try value("@work", .list, task()) == .list(lists[1]), "`@` out of habit still picks a list here")
        #expect(try value("home", .list, task()) == .list(lists[3]), "an exact name beats a longer one")
        #expect(try value("home ad", .list, task()) == .list(lists[2]))
        #expect(try value("+\"Home admin\"", .list, task()) == .list(lists[2]))
        #expect(try value("@\"Home admin\"", .list, task()) == .list(lists[2]))
        #expect(isInvalid("errands", .list, task()))
    }
}

/// The palette's fuzzy matching and ranking.
@MainActor
struct PaletteTests {
    @Test func lettersMustAppearInOrder() {
        #expect(FuzzyMatch.score("grc", in: "Groceries") != nil)
        #expect(FuzzyMatch.score("sg", in: "Groceries") == nil)
        #expect(FuzzyMatch.score("", in: "Anything") == 0)
        #expect(FuzzyMatch.score("cafe", in: "Café visit") != nil, "ignores diacritics")
        #expect(FuzzyMatch.score("CALL bank", in: "call the bank") != nil, "ignores case and spaces")
        #expect(FuzzyMatch.score("toolong", in: "tool") == nil)
    }

    @Test func wordStartsAndRunsRankHigher() throws {
        let groceries = try #require(FuzzyMatch.score("gr", in: "Groceries"))
        let scattered = try #require(FuzzyMatch.score("gr", in: "Get the car repaired"))
        #expect(groceries > scattered)
        let initials = try #require(FuzzyMatch.score("cb", in: "Call bank"))
        let inside = try #require(FuzzyMatch.score("cb", in: "Dicey bits"))
        #expect(initials > inside)
        // The best alignment wins, not the first one found.
        let later = try #require(FuzzyMatch.score("rep", in: "Car report"))
        let early = try #require(FuzzyMatch.score("rep", in: "Rare pears"))
        #expect(later > early)
    }

    private func task(_ id: String, _ title: String, done: Bool = false) -> TaskItem {
        TaskItem(
            id: id, listId: "l", parentId: nil, title: title, notesMd: nil, priority: .none, dueDate: nil,
            dueTime: nil, reminder: nil, rrule: nil, repeatFrom: .due, seriesId: nil,
            completedAt: done ? KotlinLong(value: 1) : nil, sortKey: "a0"
        )
    }

    @Test func itemsRankCommandsListsAndTasks() {
        let lists = (0..<8).map { TaskList(id: "l\($0)", name: "List \($0)", color: .sky, icon: nil, sortKey: "a\($0)", isInbox: $0 == 0, clearCompleted: nil) }
        let commands: [(Command, String)] = [(.complete, "Complete"), (.delete, "Delete")]
        let tasks = [task("1", "Compile report", done: true), task("2", "Compile notes"), task("3", "Walk dog")]

        let idle = PaletteModel.items(query: "", commands: commands, lists: lists, tasks: tasks)
        #expect(idle.map(\.id) == ["command:complete", "command:delete"] + lists.map { "list:" + $0.id })
        guard case .list(_, let shortcut) = idle[2], case .list(_, let none) = idle[9] else { return }
        #expect(shortcut == "⌘4")
        #expect(none == nil, "only the first six lists have keys")

        let found = PaletteModel.items(query: "comp", commands: commands, lists: lists, tasks: tasks)
        // Equal scores: the command, then the open task, then the completed one.
        #expect(found.map(\.id) == ["command:complete", "task:2", "task:1"])
        #expect(PaletteModel.items(query: "dog", commands: commands, lists: lists, tasks: tasks).map(\.id) == ["task:3"])
    }

    @Test func manyMatchingTasksAreCut() {
        let tasks = (0..<200).map { task("\($0)", "Task \($0)") }
        let found = PaletteModel.items(query: "task", commands: [], lists: [], tasks: tasks)
        #expect(found.count == PaletteModel.taskLimit)
    }
}
