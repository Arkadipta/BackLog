import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// The inspector's repeat menu and custom builder against quick-add: the
/// same repeat, set either way, stores the same rule and reads the same.
@MainActor
struct RepeatTests {
    /// What the inspector does to set a repeat.
    enum Choice {
        /// A preset from the menu, by the label it shows.
        case menu(String)
        /// The custom builder, opened with the task's defaults and then changed.
        case custom((inout RepeatDraft) -> Void)
    }

    struct Case {
        let phrase: String
        let due: String
        let choice: Choice
    }

    // Friday 29 January 2027 is the month's last Friday; Sunday 31 January its last day;
    // Tuesday 9 February 2027 the month's second Tuesday.
    static let cases: [Case] = [
        Case(phrase: "daily", due: "2027-01-29", choice: .menu("Daily")),
        Case(phrase: "every weekday", due: "2027-01-29", choice: .menu("Weekdays")),
        Case(phrase: "weekly", due: "2027-01-29", choice: .menu("Weekly on Fri")),
        Case(phrase: "every fri", due: "2027-01-29", choice: .menu("Weekly on Fri")),
        Case(phrase: "monthly", due: "2027-01-29", choice: .menu("Monthly on day 29")),
        Case(phrase: "every month on 29", due: "2027-01-29", choice: .menu("Monthly on day 29")),
        Case(phrase: "every last fri", due: "2027-01-29", choice: .menu("Monthly on the last Fri")),
        Case(phrase: "every month on last day", due: "2027-01-31", choice: .menu("Monthly on the last day")),
        Case(phrase: "every month on last day", due: "2027-01-29", choice: .custom { $0.unit = .month; $0.monthlyKind = .lastDay }),
        Case(phrase: "yearly", due: "2027-01-29", choice: .menu("Yearly")),
        Case(phrase: "every 2 weeks on mon wed", due: "2027-01-29", choice: .custom {
            $0.interval = 2
            $0.weekdays = [.monday, .wednesday]
        }),
        Case(phrase: "every other week", due: "2027-01-29", choice: .custom { $0.interval = 2 }),
        Case(phrase: "every weekend", due: "2027-01-29", choice: .custom { $0.weekdays = [.saturday, .sunday] }),
        Case(phrase: "every 6 months", due: "2027-01-29", choice: .custom { $0.unit = .month; $0.interval = 6 }),
        Case(phrase: "every 2nd tue", due: "2027-02-09", choice: .custom { $0.unit = .month; $0.monthlyKind = .weekday }),
        Case(phrase: "every month on the 15th", due: "2027-01-29", choice: .custom { $0.unit = .month; $0.monthDay = 15 }),
        Case(phrase: "every 3 days after done", due: "2027-01-29", choice: .custom {
            $0.unit = .day
            $0.interval = 3
            $0.repeatFrom = .completion
        }),
        Case(phrase: "every 2 weeks after done", due: "2027-01-29", choice: .custom {
            $0.interval = 2
            $0.weekdays = []
            $0.repeatFrom = .completion
        }),
        Case(phrase: "monthly after done", due: "2027-01-29", choice: .custom {
            $0.unit = .month
            $0.monthlyKind = .sameDay
            $0.repeatFrom = .completion
        }),
        Case(phrase: "every year after done", due: "2027-01-29", choice: .custom { $0.unit = .year; $0.repeatFrom = .completion }),
    ]

    @Test func theInspectorStoresWhatQuickAddStores() async throws {
        let data = try await TestDatabase().open()
        let tasks = TasksModel(repository: data.tasks)
        let listId = try await data.lists.create(name: "Home", color: .mint, icon: nil).id
        let context = AppSettings(defaults: scratchDefaults()).quickAddContext(lists: [])

        for test in Self.cases {
            let label = "\(test.phrase) on \(test.due)"
            let parsed = QuickAddParser.shared.parse(text: "Chore \(test.due) \(test.phrase)", ctx: context)
            let quickAdded = try await data.tasks.createFromQuickAdd(result: parsed, fallbackListId: listId, fallbackDueDate: nil).id
            let expected = try await detail(quickAdded, in: data).task
            let due = try #require(expected.dueDate, "\(label): quick-add gave no date")
            #expect(expected.rrule != nil, "\(label): quick-add found no repeat")

            // The same task, dated, with the repeat set in the inspector.
            let draft = TaskDraft(title: "Chore", priority: .none, dueDate: due, dueTime: nil, reminder: nil,
                                  rrule: nil, repeatFrom: .due, notesMd: nil)
            let id = try await data.tasks.create(listId: listId, draft: draft).id
            let task = try await detail(id, in: data).task
            let (rule, from) = try choose(test.choice, for: task, label: label)
            await tasks.setRepeat(task, rule: rule, from: from, today: nil)
            let actual = try await detail(id, in: data).task

            #expect(actual.rrule == expected.rrule, "\(label)")
            #expect(actual.repeatFrom == expected.repeatFrom, "\(label)")
            // What the inspector's menu shows for each.
            #expect(shownRule(actual) == shownRule(expected), "\(label)")
            #expect(actual.dueDate == expected.dueDate, "\(label)")
        }
        #expect(tasks.errorMessage == nil)
    }

    /// What the inspector would do, from the task's own state.
    private func choose(_ choice: Choice, for task: TaskItem, label: String) throws -> (RepeatRule, RepeatFrom) {
        let date = try #require(task.dueDate)
        switch choice {
        case .menu(let title):
            let offered = RepeatPresets.suggestions(for: date).map { $0.toRule() }
            let rule = try #require(offered.first { $0.describe() == title },
                                    "\(label): the menu offers \(offered.map { $0.describe() })")
            return (rule, task.repeatFrom)
        case .custom(let change):
            var draft = RepeatDraft(date: date)
            change(&draft)
            return (try draft.rule(), draft.repeatFrom)
        }
    }

    private func shownRule(_ task: TaskItem) -> String? {
        task.rrule.flatMap { RepeatRule.companion.parseOrNull(text: $0) }?.describe()
    }

    private func detail(_ id: String, in data: LocalData) async throws -> TaskDetail {
        for await detail in data.tasks.detail(taskId: id) {
            return try #require(detail)
        }
        throw TimedOut()
    }

    // MARK: - The builder on its own

    /// Every rule the builder can show comes back unchanged.
    @Test func theBuilderShowsARuleAndGivesItBack() throws {
        let date = Kotlinx_datetimeLocalDate(year: 2027, month: 1, day: 29)
        let rules = [
            "FREQ=DAILY", "FREQ=DAILY;INTERVAL=3;COUNT=4", "FREQ=WEEKLY", "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR",
            "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE;UNTIL=20271231", "FREQ=MONTHLY", "FREQ=MONTHLY;BYMONTHDAY=15",
            "FREQ=MONTHLY;BYMONTHDAY=-1", "FREQ=MONTHLY;BYDAY=2TU", "FREQ=MONTHLY;INTERVAL=3;BYDAY=-1FR",
            "FREQ=MONTHLY;BYDAY=5SU;COUNT=1", "FREQ=YEARLY", "FREQ=YEARLY;INTERVAL=2;UNTIL=20400101",
        ]
        for text in rules {
            let rule = try RepeatRule.companion.parse(text: text)
            for from in [RepeatFrom.due, .completion] {
                let draft = RepeatDraft(rule: rule, from: from, date: date)
                #expect(!draft.isApproximate, "\(text)")
                #expect(try draft.rule().toRRule() == text)
                #expect(draft.repeatFrom == from)
            }
        }
    }

    @Test func rulesTheBuilderCantShowAreFlagged() throws {
        let date = Kotlinx_datetimeLocalDate(year: 2027, month: 1, day: 29)
        for text in ["FREQ=MONTHLY;BYMONTHDAY=1,15", "FREQ=DAILY;BYDAY=MO", "FREQ=MONTHLY;BYDAY=FR", "FREQ=MONTHLY;BYDAY=MO;BYMONTHDAY=13"] {
            let draft = RepeatDraft(rule: try RepeatRule.companion.parse(text: text), from: .due, date: date)
            #expect(draft.isApproximate, "\(text)")
            // It still makes a valid rule, which saving would store.
            _ = try draft.rule()
        }
    }

    @Test func aNewDraftStartsFromTheDate() throws {
        // The fifth Friday of January 2027 is the 29th, so "last" rather than "fifth".
        let draft = RepeatDraft(date: Kotlinx_datetimeLocalDate(year: 2027, month: 1, day: 29))
        #expect(draft.unit == .week)
        #expect(draft.weekdays == [.friday])
        #expect(draft.monthDay == 29)
        #expect(draft.ordinal == -1)
        #expect(draft.ordinalWeekday == .friday)
        #expect(try draft.rule().toRRule() == "FREQ=WEEKLY;BYDAY=FR")
        let second = RepeatDraft(date: Kotlinx_datetimeLocalDate(year: 2027, month: 2, day: 9))
        #expect(second.ordinal == 2)
        #expect(second.ordinalWeekday == .tuesday)
    }

    @Test func aBadDraftThrowsInsteadOfCrashing() {
        var draft = RepeatDraft(date: Kotlinx_datetimeLocalDate(year: 2027, month: 1, day: 29))
        draft.interval = 0
        #expect(throws: (any Error).self) { try draft.rule() }
        draft.interval = 1
        draft.unit = .month
        draft.monthlyKind = .day
        draft.monthDay = 32
        #expect(throws: (any Error).self) { try draft.rule() }
    }

    @Test func weekdaysFollowTheLocale() {
        var monday = Calendar(identifier: .gregorian)
        monday.firstWeekday = 2
        var sunday = Calendar(identifier: .gregorian)
        sunday.firstWeekday = 1
        #expect(Weekday.inWeekOrder(monday).first == .monday)
        #expect(Weekday.inWeekOrder(sunday) == [.sunday, .monday, .tuesday, .wednesday, .thursday, .friday, .saturday])
        for day in Weekday.allCases {
            #expect(Weekday(day.kotlin) == day)
        }
    }
}
