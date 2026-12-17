import AppKit
import BackLogCore
import SwiftUI
import UniformTypeIdentifiers

/// The calendar (5.1, spec: Features › Calendar view): a month grid or a
/// week. All-day tasks sit in a band at the top of each day, timed ones at
/// their time in the week. Drag a task to another day to reschedule it.
/// Ghosts, the future repeats of recurring tasks, are faint and read-only
/// (D26). The Mac's own calendar events show too, read-only, in their
/// calendars' colours (5.26, D51): after the tasks in a month cell, before
/// them in the all-day band, and at their real length on the timeline.
///
/// Keys: arrows move between days (Up and Down by a week), J and K between a
/// day's tasks, T goes to today, Option+Left and Right move the selected task
/// a day, Page Up and Down page. The task keys (Space, D, R, E, P, M, C, S,
/// Cmd+Backspace) act on the selected task, as in a list.
struct CalendarView: View {
    let models: ReadyModels
    @FocusState private var focused: Bool
    @Environment(\.reducedMotion) private var reduced
    /// Which way the next month slides in: later months from the right (5.3).
    @State private var forward = true

    var body: some View {
        let model = models.calendar
        Group {
            if let range = model.range {
                switch model.mode {
                case .month:
                    // The month whose days are read, so a new one slides in whole.
                    let grid = monthGridRange(requested: range)
                    VStack(spacing: 0) {
                        // Every month has the same weekdays, so they stay put.
                        WeekdayHeader(start: grid.lowerBound, leading: 0)
                        Divider()
                        ZStack {
                            CalendarMonthGrid(models: models, range: grid, focus: takeFocus)
                                .id(grid.lowerBound)
                                .transition(reduced ? .opacity : .push(from: forward ? .trailing : .leading))
                        }
                        .animation(Motion.or(Motion.placement, reduced: reduced), value: grid.lowerBound)
                        .clipped()
                    }
                    // Set as the month is asked for, a moment before its days
                    // arrive, so the month going out has its direction too.
                    .onChange(of: range.lowerBound) { _, start in forward = start > grid.lowerBound }
                case .week: CalendarWeekView(models: models, range: range, focus: takeFocus)
                }
            } else {
                Color.clear
            }
        }
        .focusable()
        .focusEffectDisabled()
        .focused($focused)
        .onKeyPress(phases: .down, action: handle)
        .navigationTitle("Calendar")
        .navigationSubtitle(model.title)
        .toolbar { CalendarToolbar(model: model) }
        .onAppear { model.show() }
        .onDisappear { model.stop() }
        // Today isn't known for a moment after launch.
        .onChange(of: models.dateViews.currentDate?.toEpochDays()) { model.refresh() }
        .onChange(of: models.navigation.wantsListFocus, initial: true) { takeFocusIfWanted() }
        // Swapping the grid for the week drops the keyboard; take it back
        // once the new one is in place.
        .onChange(of: model.mode) { DispatchQueue.main.async { focused = true } }
        .onChange(of: models.navigation.fieldEditor) { _, editor in
            if editor == nil { models.navigation.wantsListFocus = true }
        }
    }

    private func takeFocus() { focused = true }

    /// The read days, while they're a month's grid; else the range asked for
    /// (the first read, or a switch from the week).
    private func monthGridRange(requested: ClosedRange<Int64>) -> ClosedRange<Int64> {
        guard let loaded = models.calendar.loadedRange, loaded.count > 7 else { return requested }
        return loaded
    }

    private func takeFocusIfWanted() {
        guard models.navigation.wantsListFocus else { return }
        models.navigation.wantsListFocus = false
        focused = true
    }

    private func handle(_ press: KeyPress) -> KeyPress.Result {
        if NSApp.keyWindow?.firstResponder is NSText { return .ignored }
        let model = models.calendar
        let modifiers = press.modifiers.intersection([.command, .control, .option])
        if modifiers == .option {
            switch press.key {
            case .leftArrow: model.moveSelectedTask(byDays: -1, tasks: models.tasks); return .handled
            case .rightArrow: model.moveSelectedTask(byDays: 1, tasks: models.tasks); return .handled
            default: return .ignored
            }
        }
        guard modifiers.isEmpty else { return .ignored }
        switch press.key {
        case .leftArrow: model.moveSelection(byDays: -1); return .handled
        case .rightArrow: model.moveSelection(byDays: 1); return .handled
        case .upArrow: model.moveSelection(byDays: -7); return .handled
        case .downArrow: model.moveSelection(byDays: 7); return .handled
        case .pageUp: model.page(forward: false); return .handled
        case .pageDown: model.page(forward: true); return .handled
        case .return:
            if model.selectedEntry != nil { models.navigation.showsInspector = true }
            return .handled
        case .space: return run(.complete)
        case .tab: return run(press.modifiers.contains(.shift) ? .outdent : .indent)
        default: break
        }
        if press.characters == "\u{19}" { return run(.outdent) }
        switch press.characters.lowercased() {
        case "t": model.goToToday(); return .handled
        case "j": model.moveEntrySelection(by: 1); return .handled
        case "k": model.moveEntrySelection(by: -1); return .handled
        case "n": return run(.newTask)
        case "d": return run(.field(.due))
        case "r": return run(.field(.reminder))
        case "e": return run(.field(.repeats))
        case "p": return run(.field(.priority))
        case "m": return run(.field(.list))
        case "c": return run(.field(.contexts))
        case "s": return run(.status(forward: !press.modifiers.contains(.shift)))
        default: return .ignored
        }
    }

    /// The task keys act on the selected task. On a ghost they say why not.
    private func run(_ command: Command) -> KeyPress.Result {
        if let entry = models.calendar.selectedEntry, entry.isGhost {
            models.navigation.show(notice: "That’s a future repeat. Select the task it repeats to change it.")
        } else if command == .newTask {
            models.navigation.show(notice: "Add a task with the quick-add panel, or in a list.")
        } else {
            models.perform(command)
        }
        return .handled
    }
}

/// ‹ Today ›, Month or Week, and the completed tasks' toggle.
private struct CalendarToolbar: ToolbarContent {
    let model: CalendarModel

    var body: some ToolbarContent {
        @Bindable var model = model
        ToolbarItemGroup {
            ControlGroup {
                Button("Previous", systemImage: "chevron.left") { model.page(forward: false) }
                    .help(model.mode == .month ? "Previous month (Page Up)" : "Previous week (Page Up)")
                Button("Today") { model.goToToday() }
                    .help("Go to today (T)")
                Button("Next", systemImage: "chevron.right") { model.page(forward: true) }
                    .help(model.mode == .month ? "Next month (Page Down)" : "Next week (Page Down)")
            }
            Picker("View", selection: $model.mode) {
                ForEach(CalendarModel.Mode.allCases) { Text($0.title).tag($0) }
            }
            .pickerStyle(.segmented)
            .help("Month (⌃⌘M) or week (⌃⌘W)")
            Toggle(isOn: $model.showsCompleted) {
                Label("Show Completed", systemImage: "checkmark.circle")
            }
            .help(model.showsCompleted ? "Hide completed tasks (⌃⌘H)" : "Show completed tasks (⌃⌘H)")
        }
    }
}

// MARK: - Month

private struct CalendarMonthGrid: View {
    let models: ReadyModels
    let range: ClosedRange<Int64>
    let focus: () -> Void

    var body: some View {
        let weeks = Array(stride(from: range.lowerBound, through: range.upperBound, by: 7))
        VStack(spacing: 0) {
            ForEach(weeks, id: \.self) { start in
                HStack(spacing: 0) {
                    ForEach(0..<7, id: \.self) { offset in
                        MonthCell(models: models, day: start + Int64(offset), month: range.lowerBound + 7, focus: focus)
                        if offset < 6 { Divider() }
                    }
                }
                .frame(maxHeight: .infinity)
                Divider()
            }
        }
    }
}

/// The weekdays' names over the grid's or the week's columns.
private struct WeekdayHeader: View {
    let start: Int64
    let leading: CGFloat
    /// The week shows each day's number too.
    var withDates = false
    var today: Int64?
    var onSelect: ((Int64) -> Void)?

    var body: some View {
        HStack(spacing: 0) {
            Color.clear.frame(width: leading, height: 1)
            ForEach(0..<7, id: \.self) { offset in
                let day = start + Int64(offset)
                let date = CalendarDays.date(day)
                HStack(spacing: 4) {
                    Text(date.formatted(Date.FormatStyle(timeZone: .gmt).weekday(withDates ? .abbreviated : .wide)))
                        .foregroundStyle(.secondary)
                    if withDates {
                        DayNumber(day: day, isToday: day == today, inMonth: true, font: .title3)
                    }
                }
                .font(.callout.weight(.medium))
                .frame(maxWidth: .infinity)
                .frame(height: withDates ? 34 : 26)
                .contentShape(.rect)
                .onTapGesture { onSelect?(day) }
            }
        }
    }
}

private struct DayNumber: View {
    let day: Int64
    let isToday: Bool
    let inMonth: Bool
    var font: Font = .callout

    var body: some View {
        Text(CalendarDays.dayOfMonth(day), format: .number)
            .font(font.weight(isToday ? .semibold : .regular).monospacedDigit())
            .foregroundStyle(isToday ? AnyShapeStyle(.white) : inMonth ? AnyShapeStyle(.primary) : AnyShapeStyle(.tertiary))
            .padding(.horizontal, 6)
            .frame(minWidth: 24, minHeight: 22)
            .background { if isToday { Capsule().fill(Color.red) } }
    }
}

/// A day of the month grid: its number, then as many tasks and then events
/// as fit, then "n more". The selected task is always among those shown,
/// and events give way before tasks (D51).
private struct MonthCell: View {
    let models: ReadyModels
    let day: Int64
    /// A day of the grid's month, which may be sliding out (5.3).
    let month: Int64
    let focus: () -> Void
    @State private var targeted = false

    private static let rowHeight: CGFloat = 20
    private static let headerHeight: CGFloat = 28

    var body: some View {
        let model = models.calendar
        let entries = model.day(day)?.entries ?? []
        let events = model.events(on: day)
        let isSelected = model.selectedDay == day
        let inMonth = CalendarDays.isSameMonth(month, day)
        GeometryReader { geometry in
            let capacity = max(1, Int((geometry.size.height - Self.headerHeight - 4) / Self.rowHeight))
            let shown = MonthCellLayout.window(
                entries, events: events.count, capacity: capacity, selected: isSelected ? model.selectedEntryId : nil
            )
            VStack(alignment: .leading, spacing: 0) {
                HStack {
                    Spacer(minLength: 0)
                    DayNumber(day: day, isToday: day == model.today, inMonth: inMonth)
                }
                .frame(height: Self.headerHeight)
                ForEach(shown.entries, id: \.id) { entry in
                    CalendarEntryView(models: models, entry: entry, style: .compact, focus: focus)
                        .frame(height: Self.rowHeight)
                }
                ForEach(events.prefix(shown.events), id: \.key) { event in
                    EventView(onDay: event, style: .line, events: models.events)
                        .frame(height: Self.rowHeight)
                }
                if shown.hidden > 0 {
                    Text("\(shown.hidden) more")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                        .padding(.leading, 6)
                        .frame(height: Self.rowHeight)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 4)
        }
        .background(DayBackground(isSelected: isSelected, targeted: targeted, dimmed: !inMonth))
        .contentShape(.rect)
        .onTapGesture {
            model.select(day: day)
            focus()
        }
        .dropDestination(for: String.self) { ids, _ in
            guard let id = ids.first else { return false }
            return model.drop(id, on: day, tasks: models.tasks)
        } isTargeted: { targeted = $0 }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(CalendarDays.date(day).formatted(Date.FormatStyle(timeZone: .gmt).weekday(.wide).day().month(.wide)))
    }
}

/// Which of a month cell's tasks and events show.
enum MonthCellLayout {
    /// At most `capacity` rows: the entries and then the first `events`, or
    /// all but one row's worth of them and a "more" row. Events go first
    /// (D51); among the tasks, the window slides so the selected one shows.
    static func window(
        _ entries: [CalendarEntry], events: Int = 0, capacity: Int, selected: String?
    ) -> (entries: [CalendarEntry], events: Int, hidden: Int) {
        let total = entries.count + events
        guard total > capacity else { return (entries, events, 0) }
        let fit = max(capacity - 1, 1)
        guard entries.count >= fit else { return (entries, fit - entries.count, total - fit) }
        let index = selected.flatMap { id in entries.firstIndex { $0.id == id } } ?? 0
        let start = min(max(index - fit + 1, 0), entries.count - fit)
        return (Array(entries[start..<(start + fit)]), 0, total - fit)
    }
}

/// A day's background: selected, under a drag, or outside the month.
private struct DayBackground: View {
    let isSelected: Bool
    let targeted: Bool
    var dimmed = false

    var body: some View {
        ZStack {
            if dimmed { Color.primary.opacity(0.025) }
            if isSelected { Color.accentColor.opacity(0.08) }
            if targeted {
                Color.accentColor.opacity(0.18)
                Rectangle().strokeBorder(Color.accentColor, lineWidth: 2)
            }
        }
        .animation(.easeOut(duration: 0.12), value: targeted)
    }
}

// MARK: - Week

struct CalendarWeekView: View {
    let models: ReadyModels
    let range: ClosedRange<Int64>
    let focus: () -> Void

    static let gutter: CGFloat = 56
    static let hourHeight: CGFloat = 44

    var body: some View {
        let model = models.calendar
        let days = (0..<7).map { range.lowerBound + Int64($0) }
        VStack(spacing: 0) {
            WeekdayHeader(start: range.lowerBound, leading: Self.gutter, withDates: true, today: model.today) {
                model.select(day: $0)
                focus()
            }
            Divider()
            AllDayBand(models: models, days: days, focus: focus)
            Divider()
            ScrollViewReader { proxy in
                ScrollView {
                    HStack(alignment: .top, spacing: 0) {
                        HourLabels()
                            .frame(width: Self.gutter)
                        ForEach(days, id: \.self) { day in
                            Divider()
                            TimelineColumn(models: models, day: day, focus: focus)
                        }
                    }
                    .frame(height: Self.hourHeight * 24)
                }
                // A scroll bar would narrow the timeline's columns, and they'd
                // no longer line up with the header's and the all-day band's.
                .scrollIndicators(.never)
                // The working day first; earlier hours are a scroll away.
                .onAppear { proxy.scrollTo(HourLabels.anchor(7), anchor: .top) }
            }
        }
    }
}

/// Each day's all-day events and tasks, over the timeline.
private struct AllDayBand: View {
    let models: ReadyModels
    let days: [Int64]
    let focus: () -> Void

    private static let rowHeight: CGFloat = 22
    private static let maxRows = 4

    var body: some View {
        let model = models.calendar
        let rows = days.map { (model.day($0)?.allDay.count ?? 0) + model.events(on: $0).count(where: \.isAllDay) }.max() ?? 0
        let height = CGFloat(min(max(rows, 1), Self.maxRows)) * Self.rowHeight + 8
        HStack(alignment: .top, spacing: 0) {
            Text("all-day")
                .font(.caption)
                .foregroundStyle(.secondary)
                .frame(width: CalendarWeekView.gutter, alignment: .trailing)
                .padding(.trailing, 6)
                .padding(.top, 6)
                .frame(width: CalendarWeekView.gutter)
            ForEach(days, id: \.self) { day in
                Divider()
                AllDayCell(models: models, day: day, focus: focus)
            }
        }
        .frame(height: height)
    }
}

private struct AllDayCell: View {
    let models: ReadyModels
    let day: Int64
    let focus: () -> Void
    @State private var targeted = false

    var body: some View {
        let model = models.calendar
        let entries = model.day(day)?.allDay ?? []
        let events = model.events(on: day).filter(\.isAllDay)
        ScrollView {
            VStack(alignment: .leading, spacing: 2) {
                // Events first, as Today's strip sits above its tasks (D51).
                // A multi-day event is a bar on each of its days.
                ForEach(events, id: \.key) { event in
                    EventView(onDay: event, style: .line, events: models.events)
                        .frame(height: 20)
                }
                ForEach(entries, id: \.id) { entry in
                    CalendarEntryView(models: models, entry: entry, style: .compact, focus: focus)
                        .frame(height: 20)
                }
            }
            .padding(4)
        }
        .scrollBounceBehavior(.basedOnSize)
        .frame(maxWidth: .infinity)
        .background(DayBackground(isSelected: model.selectedDay == day, targeted: targeted))
        .contentShape(.rect)
        .onTapGesture {
            model.select(day: day)
            focus()
        }
        // Dropped here, a task becomes all-day.
        .dropDestination(for: String.self) { ids, _ in
            guard let id = ids.first else { return false }
            return model.drop(id, on: day, allDay: true, tasks: models.tasks)
        } isTargeted: { targeted = $0 }
    }
}

/// The hours down the week's left edge.
private struct HourLabels: View {
    static func anchor(_ hour: Int) -> String { "hour-\(hour)" }

    var body: some View {
        VStack(spacing: 0) {
            ForEach(0..<24, id: \.self) { hour in
                Text(hour == 0 ? "" : DueLabel.text(Kotlinx_datetimeLocalTime(hour: Int32(hour), minute: 0, second: 0, nanosecond: 0)))
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .trailing)
                    .padding(.trailing, 6)
                    .offset(y: -7)
                    .frame(height: CalendarWeekView.hourHeight, alignment: .top)
                    .id(Self.anchor(hour))
            }
        }
    }
}

/// A day of the week: hour lines, its timed events at their times and
/// lengths and its timed tasks at their times, side by side where they
/// overlap, and the time a drag would give, shown under the pointer.
private struct TimelineColumn: View {
    let models: ReadyModels
    let day: Int64
    let focus: () -> Void
    /// Minutes after midnight under a drag; nil when there's none.
    @State private var dropMinutes: Int?

    private static let blockHeight: CGFloat = CalendarWeekView.hourHeight / 2

    var body: some View {
        let model = models.calendar
        let entries = model.day(day)?.timed ?? []
        let events = model.events(on: day).filter { !$0.isAllDay }
        let hour = CalendarWeekView.hourHeight
        // Events, then tasks: at the same start an event takes the left column.
        let spans = events.map(TimelineLayout.span(of:)) + entries.map { TimelineLayout.span(ofTaskAt: minutes(of: $0)) }
        GeometryReader { geometry in
            let placed = TimelineLayout.columns(spans)
            ZStack(alignment: .topLeading) {
                DayBackground(isSelected: model.selectedDay == day, targeted: false)
                ForEach(1..<24, id: \.self) { h in
                    Rectangle().fill(.separator).frame(height: 0.5).offset(y: CGFloat(h) * hour)
                }
                ForEach(Array(events.enumerated()), id: \.element.key) { index, event in
                    let slot = placed[index]
                    let span = spans[index]
                    let width = (geometry.size.width - 4) / CGFloat(slot.of)
                    EventView(onDay: event, style: .block, events: models.events)
                        .frame(width: max(width - 2, 10), height: max(CGFloat(span.end - span.start) / 60 * hour - 2, 10))
                        .offset(x: 2 + CGFloat(slot.column) * width, y: CGFloat(span.start) / 60 * hour + 1)
                }
                if day == model.today { NowLine(hourHeight: hour) }
                ForEach(Array(entries.enumerated()), id: \.element.id) { index, entry in
                    let slot = placed[events.count + index]
                    let width = (geometry.size.width - 4) / CGFloat(slot.of)
                    CalendarEntryView(models: models, entry: entry, style: .block, focus: focus)
                        .frame(width: max(width - 2, 10), height: Self.blockHeight - 2)
                        .offset(x: 2 + CGFloat(slot.column) * width, y: CGFloat(minutes(of: entry)) / 60 * hour + 1)
                }
                if let dropMinutes {
                    DropTimeMarker(minutes: dropMinutes)
                        .offset(y: CGFloat(dropMinutes) / 60 * hour - 9)
                }
            }
        }
        .contentShape(.rect)
        .onTapGesture {
            model.select(day: day)
            focus()
        }
        .onDrop(of: [.text], delegate: TimelineDrop(minutes: $dropMinutes) { id, minutes in
            let time = Kotlinx_datetimeLocalTime(hour: Int32(minutes / 60), minute: Int32(minutes % 60), second: 0, nanosecond: 0)
            model.drop(id, on: day, time: time, tasks: models.tasks)
        })
    }

    private func minutes(of entry: CalendarEntry) -> Int {
        guard let time = entry.task.dueTime else { return 0 }
        return Int(time.hour) * 60 + Int(time.minute)
    }
}

/// Where a timed task goes when it's dropped: the time under the pointer,
/// to the quarter hour.
private struct TimelineDrop: DropDelegate {
    @Binding var minutes: Int?
    let onDrop: @MainActor (String, Int) -> Void

    func validateDrop(info: DropInfo) -> Bool { info.hasItemsConforming(to: [.text]) }

    func dropUpdated(info: DropInfo) -> DropProposal? {
        minutes = TimelineDropMinutes.at(info.location.y)
        return DropProposal(operation: .move)
    }

    func dropExited(info: DropInfo) { minutes = nil }

    func performDrop(info: DropInfo) -> Bool {
        let at = TimelineDropMinutes.at(info.location.y)
        minutes = nil
        guard let provider = info.itemProviders(for: [.text]).first else { return false }
        let onDrop = onDrop
        _ = provider.loadObject(ofClass: String.self) { id, _ in
            guard let id else { return }
            Task { @MainActor in onDrop(id, at) }
        }
        return true
    }
}

/// The time under a drag on the timeline, to the quarter hour.
enum TimelineDropMinutes {
    static func at(_ y: CGFloat) -> Int {
        let quarter = Int((y / CalendarWeekView.hourHeight * 4).rounded(.down))
        return min(max(quarter, 0), 24 * 4 - 1) * 15
    }
}

/// The time a drop would give, as a line with its label.
private struct DropTimeMarker: View {
    let minutes: Int

    var body: some View {
        HStack(spacing: 4) {
            Text(DueLabel.text(Kotlinx_datetimeLocalTime(hour: Int32(minutes / 60), minute: Int32(minutes % 60), second: 0, nanosecond: 0)))
                .font(.caption2.monospacedDigit().weight(.semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 4)
                .frame(height: 18)
                .background(Color.accentColor, in: .rect(cornerRadius: 4))
            Rectangle().fill(Color.accentColor).frame(height: 2)
        }
        .allowsHitTesting(false)
    }
}

/// The current time across today's column.
private struct NowLine: View {
    let hourHeight: CGFloat

    var body: some View {
        TimelineView(.everyMinute) { context in
            let parts = Calendar.current.dateComponents([.hour, .minute], from: context.date)
            let y = CGFloat((parts.hour ?? 0) * 60 + (parts.minute ?? 0)) / 60 * hourHeight
            HStack(spacing: 0) {
                Circle().fill(.red).frame(width: 7, height: 7)
                Rectangle().fill(.red).frame(height: 1.5)
            }
            .offset(x: -3, y: y - 3.5)
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

/// Side by side columns for timed tasks and events whose blocks overlap.
enum TimelineLayout {
    struct Slot: Equatable {
        let column: Int
        /// How many columns its cluster of overlapping blocks needs.
        let of: Int
    }

    /// A block's place on the day, in minutes from midnight: `end` excluded.
    struct Span: Equatable {
        let start: Int
        let end: Int
    }

    /// A timed task has no length, so its block lasts 30 minutes (5.1).
    static let taskMinutes = 30
    /// An event shorter than this is drawn this long, so its title shows.
    static let shortestEvent = 20

    static func span(ofTaskAt start: Int) -> Span { Span(start: start, end: start + taskMinutes) }

    /// An event's block on its day: its real length, carried over midnight
    /// (5.25 gives 0 or 1440 where it does), and no shorter than `shortestEvent`.
    static func span(of event: EventOnDay) -> Span {
        let start = min(Int(event.startMinute), 24 * 60 - shortestEvent)
        return Span(start: start, end: max(Int(event.endMinute), start + shortestEvent))
    }

    /// `spans` in display order; a block's column, and how many its cluster
    /// of overlapping blocks needs.
    static func columns(_ spans: [Span]) -> [Slot] {
        var slots = [Slot?](repeating: nil, count: spans.count)
        let starts = spans.map(\.start)
        let order = starts.indices.sorted { (starts[$0], $0) < (starts[$1], $1) }
        var cluster: [Int] = []
        var columnEnds: [Int] = []
        var clusterEnd = Int.min
        func close() {
            for i in cluster { slots[i] = Slot(column: slots[i]!.column, of: max(columnEnds.count, 1)) }
            cluster = []
            columnEnds = []
        }
        for i in order {
            let start = starts[i]
            let end = max(spans[i].end, start + 1)
            if start >= clusterEnd { close() }
            let column = columnEnds.firstIndex { $0 <= start } ?? columnEnds.count
            if column == columnEnds.count { columnEnds.append(0) }
            columnEnds[column] = end
            slots[i] = Slot(column: column, of: 1)
            cluster.append(i)
            clusterEnd = max(clusterEnd == Int.min ? start : clusterEnd, end)
        }
        close()
        return slots.map { $0! }
    }
}

// MARK: - A task

/// A task on a day: a line in the grid and the all-day band, or a block at
/// its time in the week. Click selects it, double-click opens the
/// inspector, and a real one can be dragged to another day. A ghost is faint
/// and does neither (D26).
private struct CalendarEntryView: View {
    enum Style { case compact, block }

    let models: ReadyModels
    let entry: CalendarEntry
    let style: Style
    let focus: () -> Void

    var body: some View {
        let model = models.calendar
        let item = entry.task
        let isSelected = model.selectedEntryId == entry.id && model.selectedDay == entry.date.toEpochDays()
        let color = models.lists.list(item.listId)?.color.color ?? .secondary
        let content = HStack(spacing: 4) {
            mark(color: color, selected: isSelected)
            if let time = item.dueTime, style == .compact {
                Text(DueLabel.text(time))
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(isSelected ? AnyShapeStyle(.white.opacity(0.85)) : AnyShapeStyle(.secondary))
            }
            Text(item.title)
                .font(.caption)
                .lineLimit(1)
                .strikethrough(item.isCompleted)
                .foregroundStyle(isSelected ? AnyShapeStyle(.white) : item.isCompleted ? AnyShapeStyle(.secondary) : AnyShapeStyle(.primary))
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 4)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: style == .block ? .topLeading : .leading)
        .padding(.top, style == .block ? 2 : 0)
        .background(background(color: color, selected: isSelected), in: .rect(cornerRadius: 4))
        .overlay {
            if entry.isGhost {
                RoundedRectangle(cornerRadius: 4).strokeBorder(color.opacity(0.5), style: StrokeStyle(lineWidth: 1, dash: [3, 2]))
            }
        }
        .opacity(entry.isGhost ? 0.5 : 1)
        .contentShape(.rect)
        .help(help)
        .onTapGesture(count: 2) {
            select()
            if !entry.isGhost { models.navigation.showsInspector = true }
        }
        .onTapGesture { select() }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(accessibilityText)
        .accessibilityAddTraits(isSelected ? [.isSelected, .isButton] : .isButton)

        if entry.isGhost {
            content
        } else {
            content
                .draggable(item.id) {
                    Text(item.title)
                        .font(.callout)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(.regularMaterial, in: .rect(cornerRadius: 6))
                }
                .contextMenu { menu(item) }
                .popover(item: fieldEditor(for: item.id), arrowEdge: .bottom) { editor in
                    FieldPopover(kind: editor.kind, task: item, contexts: entry.summary.contexts, models: models)
                }
        }
    }

    private func select() {
        models.calendar.select(day: entry.date.toEpochDays(), entry: entry.id)
        focus()
    }

    /// A checkbox for a real task; a dashed circle for a ghost.
    @ViewBuilder
    private func mark(color: Color, selected: Bool) -> some View {
        let tint = selected ? Color.white : color
        if entry.isGhost {
            Image(systemName: "circle.dashed")
                .font(.system(size: 10))
                .foregroundStyle(tint)
        } else {
            Button {
                Task { await models.tasks.setCompleted(entry.task, !entry.task.isCompleted) }
            } label: {
                Image(systemName: entry.task.isCompleted ? "checkmark.circle.fill" : "circle")
                    .font(.system(size: 10))
                    .foregroundStyle(tint)
                    .frame(width: 14, height: 14)
                    .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(entry.task.isCompleted ? "Mark as not done" : "Complete")
        }
    }

    private func background(color: Color, selected: Bool) -> AnyShapeStyle {
        if selected { return AnyShapeStyle(Color.accentColor) }
        return AnyShapeStyle(color.opacity(style == .block ? 0.22 : 0.12))
    }

    @ViewBuilder
    private func menu(_ item: TaskItem) -> some View {
        Button(item.isCompleted ? "Mark as Not Done" : "Complete") {
            Task { await models.tasks.setCompleted(item, !item.isCompleted) }
        }
        Button("Show in List") { models.open(item) }
        Divider()
        Button("Delete", role: .destructive) { Task { await models.tasks.delete(item.id) } }
    }

    private var help: String {
        let time = entry.task.dueTime.map { DueLabel.text($0) + " " } ?? ""
        return entry.isGhost ? "\(time)\(entry.task.title) (repeats; it can’t be moved)" : time + entry.task.title
    }

    private var accessibilityText: String {
        var parts = [entry.task.title]
        if let time = entry.task.dueTime { parts.append(DueLabel.text(time)) }
        if entry.isGhost { parts.append("future repeat") }
        if entry.task.isCompleted { parts.append("done") }
        return parts.joined(separator: ", ")
    }

    /// The D/R/E/P/M/C popover, when it's open on this task.
    private func fieldEditor(for id: String) -> Binding<FieldEditor?> {
        let navigation = models.navigation
        return Binding(
            get: { navigation.fieldEditor?.taskId == id ? navigation.fieldEditor : nil },
            set: { editor in
                if editor == nil, navigation.fieldEditor?.taskId == id {
                    navigation.fieldEditor = nil
                } else if let editor {
                    navigation.fieldEditor = editor
                }
            }
        )
    }
}
