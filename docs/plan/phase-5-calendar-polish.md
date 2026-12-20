# Phase 5: calendar and polish

This phase adds the calendar views, the spec's animated moments, and a dark-mode pass on both platforms. It's the spec roadmap's phase 5.

Tasks 5.5–5.9 (added 13 Dec 2026) build your Android redesign ([handoff](../design/android-redesign/HANDOFF.md), D41) before 5.4 animates it. Order: 5.5, 5.6, 5.7, 5.8, 5.9, then 5.4.

Tasks 5.10–5.14 (added 14 Dec 2026) build your Mac redesign ([handoff](../design/mac-redesign/HANDOFF.md), D43) the same way, before 5.3 animates it. Order: 5.10, 5.11, 5.12, 5.13, 5.14, then 5.3. They come after the Android tasks in this file.

Tasks 5.15–5.22 (added 15 Dec 2026) come from using both apps ([dogfood.md](dogfood.md) items 16–26, D44–D49). Fixes first: 5.15, 5.16, 5.17; then sorting, 1.13, 5.20, 5.21; then 5.18 and 5.19; last, 1.14 and 5.22. Item 22 is part of 5.4's phone check.

Tasks 5.23 and 5.24 (added 16 Dec 2026) build your widget redesign ([handoff](../design/widget-redesign/HANDOFF.md), D50): 5.23 the widgets' theme and the list widget, then 5.24 the quick-add widgets and the new smart-lists widget. They replace the widget's look that 5.4 checked. 5.4's phone check doesn't need to look at the widget; 5.23's and 5.24's do.

Tasks 5.25–5.27 (added 17 Dec 2026) show the device's calendar events, read-only, in the calendar and in Today (D51). 5.25 builds the shared model and day layout. Then 5.26 (Mac) and 5.27 (Android) can run in either order, or side by side. They sit in this phase, not after CalDAV, because the two don't touch (D51).

Task 5.28 (added 17 Dec 2026) fixes the Mac menu bar window ([dogfood.md](dogfood.md) items 27–28, D52): rows cut off in Today and Planned, and the views it steps through. It depends only on done tasks, so it can run any time.

Tasks 5.29–5.31 (added 17 Dec 2026) restyle Android's events to match the task rows ([handoff](../design/android-redesign/HANDOFF-today.md), D53). 5.29 adds the reply and "in progress" to the shared model. 5.30 does Today, and 5.31 the calendar. Order: 5.29, 5.30, 5.31. They can run alongside 5.28, which touches only the Mac's menu bar.

---

### 5.1 Calendar data and Mac calendar
**Depends on:** 2.4, 1.6 · **Spec:** Features › Calendar view; Mac app › Main window keys (calendar row) · **Decisions:** D26

**Build**
- In shared code, `calendarRange(from, to, showCompleted)` returns each day's all-day and timed tasks, plus ghost occurrences computed with `occurrences()` from 1.6. Add a reschedule call that takes a date and an optional time.
- On the Mac:
  - A month grid and a week view. All-day tasks sit in a band at the top; timed tasks sit at their time in the week view.
  - Drag a task to another day to reschedule it, with the day under the drag highlighted as a drop target.
  - Ghosts are drawn faint and are read-only (D26).
  - A toggle shows or hides completed tasks.
  - Keys: arrows, T, and Option+Left/Right; Cmd+3 opens the calendar.
  - The menu bar window's views include the calendar, after Planned (2.12's Notes say where).

**Done when**
- A drag-reschedule is saved and syncs.
- Ghosts match the repeat rule for the next three months.
- The calendar can be used from the keyboard alone.

**Notes:**
- **Where things are.**

  | Item | File |
  | --- | --- |
  | `DateViewRepository.calendarRange(from, to, showCompleted)` and `upcoming(days, showCompleted)`, emitting `List<CalendarDay>` | `shared/…/repo/DateViewRepository.kt` |
  | `CalendarLayout`: real tasks on their days, ghosts, the order within a day | `shared/…/repo/Calendar.kt` |
  | `CalendarDay` (`allDay`, `timed`, `entries`) and `CalendarEntry` (`summary`, `date`, `isGhost`, `id`) | `shared/…/model/Views.kt` |
  | `calendarTasks`, `progressOfCalendar`, `tagsOfCalendar` | `View.sq` |
  | `TaskRepository.reschedule(taskId, date, time)` | `shared/…/repo/TaskRepository.kt` |
  | `CalendarModel` (`ReadyModels.calendar`): mode, range, selection, keys, drops; `CalendarDays`, day arithmetic on epoch days | `macApp/BackLog/Calendar/CalendarModel.swift` |
  | `CalendarView`: the month grid, the week (all-day band and timeline), entries, drag and drop, keys | `macApp/BackLog/Calendar/CalendarView.swift` |
  | The menu bar window's Calendar | `MenuBarModel` and `MenuBarView` |

- **Shared.**
  - `calendarRange` lists every day of the range, empty ones included, and follows writes and the current date (ghosts start at today). It throws for a range that ends before it starts.
  - Top-level tasks only, as in Today and Planned (D10). A day lists open tasks, then ghosts, then completed ones, each in D10's order. Timed tasks are also sorted by time.
  - Ghosts (D26) are refined below and in decisions.md. They come only from each series' current instance, which is its latest open one. None is drawn before today. An overdue repeat-from-completion task counts its ghosts from today, because that's when completing it would make the next one.
  - `reschedule` takes a date and an optional time. Without a time the task keeps its own, so an all-day task stays all-day. Otherwise it behaves as `setDue` does: an offset reminder follows, and an absolute one stays put (D7).
  - The query also returns every open recurring task, whatever its date, because a series' ghosts can come from an instance due outside the range. That's a handful of rows.
- **Mac: views.**
  - Month: whole weeks around the selected day's month. A cell shows as many tasks as fit, then "n more", and slides to keep the selected task in view (`MonthCellLayout`).
  - Week: an all-day band over a 24-hour timeline that opens at 07:00. Tasks have no length, so a timed task is a 30-minute block, and blocks that overlap sit side by side (`TimelineLayout`). A red line marks the current time in today's column.
  - Weeks start on the locale's first weekday, as D10's do. All day arithmetic is on epoch days in UTC, so it never passes through the device's zone (D6).
  - The month or week and the Show Completed toggle are kept in UserDefaults (`calendarMode`, `calendarShowsCompleted`).
- **Mac: drag and drop.** A real task is `.draggable` with its id.
  - Dropping it on a month cell keeps its time.
  - Dropping it on the week's timeline sets the time under the pointer, to the quarter hour. A marker shows that time while dragging.
  - Dropping it on the all-day band makes it all-day.
  - The day under the drag is tinted and outlined. Ghosts aren't draggable, and text dragged in from another app is refused (`CalendarModel.drop` only takes a real task that's on screen). Undo names it "Reschedule".
- **Mac: keys.**
  - Left and Right move a day, and Up and Down move a week.
  - J and K step through the day's tasks, and a day's first task is selected along with the day.
  - T goes to today. Page Up and Page Down move a month or a week.
  - Option+Left and Option+Right move the selected task a day, at the same time, and the selection goes with it.
  - Return opens the inspector.
  - Space, D, R, E, P, M, C, S and Cmd+Backspace act on the selected task, as in a list. `visibleRows` returns the selected day's real tasks.
  - On a ghost, a key says it can't change one. Tab, N and Cmd+Up/Down each give a notice saying why.
  - The View menu has Show Month (⌃⌘M), Show Week (⌃⌘W) and Show/Hide Completed Tasks (⌃⌘H), and the palette has them too. The toolbar has ‹ Today ›, a Month/Week control and the completed toggle.
  - **Pitfall:** swapping the grid for the week drops the keyboard focus. `CalendarView` takes it back on the next turn of the run loop after the mode changes.
- **Mac: menu bar window.** Calendar is after Planned in the ‹ › order. It shows the next 7 days that have open tasks or ghosts, under "Today", "Tomorrow", then "Tuesday, 15 December". A ghost is faint, with a dashed circle and no checkbox. Rows show a time, not a due chip, because the heading gives the day.
- **Evidence, 13 Dec 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :shared:verifySqlDelightMigration :androidApp:assembleDebug`: BUILD SUCCESSFUL. 439 tests on jvm and the Android host, and 441 on macosArm64, with 0 failures. The 10 new tests are in `CalendarTest`.
  - `xcodebuild … test`: 200 Swift Testing tests in 26 suites pass. The 18 new ones are in `CalendarTests`, and `MenuBarViewsTests` was updated for the Calendar view and section titles. Debug and Release build with no Swift warnings.
  - **A drag-reschedule is saved and syncs.**
    - `CalendarTest.aRescheduleSyncsToTheOtherDevice`: two devices, with encryption, through the real `CloudflareTransport` and `FakeWorker`, converge, and the other device's calendar shows the task on its new day with its time.
    - `CalendarTests.aDropReschedulesTheTaskKeepingItsTimeAndUndoes` and `aDropOnTheTimelineSetsTheTimeAndOnTheBandMakesItAllDay` call the drop handlers the views call, and check the saved row and the undo.
    - The mouse gesture itself can't be scripted: posted events can't start a drag session, and Accessibility is off. **You checked it on 13 Dec 2026** in the installed build: dragging a task to another day worked in both the month and the week, and the task moved on your Android phone after its next sync.
  - **Ghosts match the repeat rule for the next three months.** `ghostsMatchTheRepeatRuleForTheNextThreeMonths` takes 13 rules, each with both repeat modes. It completes every instance on its due date for three months and compares the instances created with the ghosts drawn beforehand. Four rules are also checked against dates worked out by hand.
  - **The calendar can be used from the keyboard alone.** A temporary Debug-only walkthrough, now deleted, ran in the real app on the scratch profile, as in 2.4. It posted `CGEvent` key events with `NSApp.postEvent`, and 34 of 34 steps passed:
    - Cmd+3, then J and K;
    - Right onto a ghost, and Option+Right refused on it;
    - Option+Right and Option+Left on a timed task, with the selection following;
    - Down, Up, Left, Page Down, Page Up and T;
    - Space with the selection moving on, Ctrl+Cmd+H twice and Cmd+Z;
    - Ctrl+Cmd+W and Page Down in the week;
    - D's popover and Escape, then J again;
    - Return to the inspector, and Cmd+I;
    - Cmd+1, then Cmd+3 with the keys still working, and Ctrl+Cmd+M;
    - the hosted menu bar window stepping to Calendar.

    Its first run found the focus pitfall above.
  - Screenshots of the month, the week, Show Completed, the D popover, the inspector over the week and the hosted menu bar window, in light and dark mode, were checked by eye. They found the week's columns out of line with the header, which was fixed by hiding the timeline's scroll bar.
  - The Release build was `ditto`ed over `/Applications/BackLog.app` and reopened. Its binary matches the build, and `codesign --verify` passes.
  - Not checked: VoiceOver, and macOS 14 or 15.

---

### 5.2 Android calendar
**Depends on:** 5.1, 4.3 · **Spec:** Features › Calendar view; Android app › Screens (Calendar) · **Decisions:** D26

**Build**
- A month grid with dots on days that have tasks, and an agenda list under it for the selected day.
- Long-press and drag a task onto another day to reschedule it.
- Ghost occurrences, and a toggle for completed tasks.

**Done when** the same data shows the same days, ghosts and reschedules as on the Mac.

**Notes:**
- **Where things are:** `androidApp/…/ui/calendar/`.

  | Item | File |
  | --- | --- |
  | `CalendarScreen`: the month pager, the day cells and their dots, the agenda, ghost rows, the lifted copy | `CalendarScreen.kt` |
  | `CalendarViewModel`: the selected day, the month read, Show completed, drops | `CalendarViewModel.kt` |
  | `CalendarDrag`: the long-press drag, the day under the finger, turning the page from the arrows | `CalendarDrag.kt` |
  | `CalendarMonths`: pages, six-week grids, the days read, month steps (unit-tested in `CalendarMonthsTest`) | `CalendarMonths.kt` |

  Home's top bar has a Calendar button (`CalendarRoute`), between the sync dot and Search.
- **Shared:** `DateViewRepository.firstDayOfWeek`, a Flow of the locale's first weekday from the same ticker as D10's weeks, so the grid's columns start where Planned's "This week" does. Everything else is 5.1's `calendarRange` and `reschedule`, unchanged, which is why the phone and the Mac show the same days, ghosts and reschedules.
- **The grid.**
  - A month is always six weeks from the week of its 1st, so the agenda under it never jumps. Swipe it, or use ‹ and ›, for other months. The view model reads the month on screen and the months either side, so a page half swiped in already has its dots.
  - A day shows up to three dots, open tasks first, in their list's colour, then ghosts as rings, then completed tasks in grey. Today has a ring, the selected day is filled, and days outside the month are faint. TalkBack reads each day as "Monday, December 14, today, 2 tasks, 1 future repeat".
  - On a wide screen (a phone on its side) the agenda sits beside the grid, and the rows share the height; the day's circle shrinks so the dots still fit.
  - Turning the page takes the selection to the same day of that month, or its last day, as the Mac's Page Up and Down do. **Today** in the top bar goes back. A tap on a day outside the month turns to its month.
- **The agenda** lists the selected day's tasks in 5.1's order: open, ghosts, completed. Rows are the list screens' `TaskRow`, with the list and only the time (the heading gives the day; `showsDate = false`). Tapping, ticking, swiping and the long-press menu work as on Today.
- **Ghosts** (D26) are faint, with a dashed circle and no checkbox. A tap opens the task they repeat; a long press says, as the Mac does, "A future repeat can’t be moved. It follows the task it repeats."
- **Dragging** (`TaskRow`'s new `drag` slot): a long press that moves lifts a copy of the task, which floats above the finger so the day under it stays in sight, and says "Move to Wed, Dec 16". The day glows (tinted and outlined) and the phone ticks as the finger crosses days. Letting go reschedules with the shared `reschedule`, keeping the time, as a drop on the Mac's month does, with a confirm haptic and a snackbar with Undo. A long press that doesn't move opens the row's menu, as elsewhere.
  - Held over ‹ or › for 0.6 s, the grid turns a page, then another every 0.9 s.
  - The agenda's day stays put during a drag, because its row is the one under the finger: a turned page doesn't move the selection until the finger lifts. A drop in another month then selects the day the task went to; one on the same month leaves the selection alone, so a day can be emptied task by task.
  - If the row leaves the screen mid-drag (a sync removed it), the drag is cancelled.
  - Completed tasks can be dragged too, as on the Mac. TalkBack users have the row's Reschedule action.
- **Show completed** is in the ⋮ menu ("Show completed tasks" / "Hide completed tasks", as the Mac's View menu says), and is kept per phone in `AppSettings.calendarShowsCompleted`.
- **New task** on the calendar is due on the selected day unless the text gives a date (`QuickAddDefaults.dueDate`; `QuickAddModel.defaults` can now change while the screen is up).
- **synctest:** `synctest device` has two new commands for checking a client's calendar: `calendar FROM TO` prints each day as the calendars show it (`~` marks a ghost, `[x]` a completed task), and `reschedule ID DATE [TIME]` moves a task as a calendar drag does.
- **Flaky on API 31:** `ListWidgetHostTest.aSecondTapTakesTheTickBack` failed once in the full run on a freshly booted API 31 emulator ("Timed out waiting for the task; the widget shows []") and passed in both reruns of its class. This task doesn't touch the widget.
- **Evidence, 13 Dec 2026.**
  - `:shared:allTests :shared:testAndroidHostTest`: 439 on jvm and the Android host, 441 on macosArm64, 0 failures. `DateViewsTest.theWeekEndsOnTheDayBeforeTheLocalesFirstWeekday` now checks `firstDayOfWeek` too.
  - `:androidApp:testDebugUnitTest`: 60 pass (54 before); `CalendarMonthsTest` is the new 6. `lintDebug`: 0 errors, and 1 warning for the missing icon.
  - `:androidApp:connectedDebugAndroidTest`: 110 pass on API 36 (102 before), and 110 on API 31 once the flaky widget test above passed on a rerun. `CalendarTest` is the new 8:
    - `everyDayShowsWhatTheSharedCalendarGives`: each of the 42 cells says what the shared `calendarRange` gives for its day (open tasks, ghosts and completed), with a daily and a weekly repeat, a timed task, an overdue one and a completed one; tomorrow's agenda shows the timed task with its time and the daily task's ghost.
    - `aDragMovesATaskToAnotherDayKeepingItsTimeAndUndoRestoresIt`: a long-press drag by touch moves a 17:00 task two days on, with its offset reminder following (D7); Undo restores every value.
    - `aTaskHeldOverTheNextArrowTurnsThePageAndDropsInThatMonth`, `aGhostCantBeMoved`, `aLongPressThatDoesntMoveOpensTheMenu`, `showCompletedShowsTheDaysCompletedTasksAndIsKept`, `theArrowsAndTodayTurnTheMonth` and `quickAddOnTheCalendarIsDueOnTheSelectedDay`.
  - The first run found that turning the page mid-drag moved the selection, which took away the row under the finger, so the drop was lost. The selection now waits for the drag to end.
  - Mac: `xcodebuild … test`, 200 tests pass. No Swift changed.
  - **The same days, ghosts and reschedules as on the Mac,** on the API 36 emulator against a throwaway local `wrangler dev` (never the deployed Worker), with `synctest device` standing in for the Mac. It runs the same shared calendar code, and the new `calendar` command prints it:
    - after both synced, every one of December's 42 grid days had the same open tasks, ghosts and completed tasks on the phone (read from the cells with `uiautomator`) as on the other device: 0 differences;
    - `synctest device reschedule` (what the Mac's drop calls) moved "Book flights" to 24 Dec 11:00, and the phone's 24th showed it after its sync;
    - a long-press drag on the phone moved "Dentist" from the 18th to the 22nd, and the other device's calendar had it on the 22nd at 15:00 after its sync;
    - ticking a daily task on the phone, with Show completed on, gave the same 42 days on both (completed on the 13th, the next instance on the 14th, ghosts from the 15th).
  - Checked by screenshot on API 36: light, dark, landscape, 1.5× text, a drag partway (twice: the first had the copy covering the day under the finger, so it now floats above it) and the ghost rows. Landscape first clipped the dots; the day's circle now shrinks to fit.
  - **Not yet tried on your phone,** and not side by side with the Mac app itself: the Mac couldn't be paired with the local Worker without Accessibility, so `synctest` stood in for it.

---

### 5.3 Motion and polish: Mac
**Depends on:** 5.1, 5.11, 5.12, 5.13, 5.14 · **Spec:** Visual design and animation (whole section) · **Decisions:** D42, D43

The moments follow D42's timings and rules, which Android built first, on the redesigned screens (5.10–5.14).

**Build**
- Every row of the Animated moments table:
  - Complete: the checkbox fills, the tick draws itself and a strike-through sweeps across. After 600 ms the row glides into the Completed group with `matchedGeometryEffect`.
  - The "all clear" empty state, shown at most once per day.
  - Sub-tasks expand on a height spring while the progress count counts up.
  - A dragged row lifts with a soft shadow.
  - Month pages slide.
  - The sync dot pulses.
- With Reduce Motion on, every animation becomes a crossfade.
- A dark-mode pass, an audit that every count and date uses tabular figures, and an empty state for every list and view.

**Done when** each animated moment has been checked in light mode, in dark mode and with Reduce Motion on, and no count or date jitters as it changes.

**Notes:**
- **The rules are D42**, with the Mac's refinements under it and D43. This note says where things are.
- **Where:**

  | What | Where |
  | --- | --- |
  | Timings (`Motion`), `\.reducedMotion` and `.followsReduceMotion()`, `Motion.rowChange`, the strike-through (`.struckThrough`), rolling counts (`RollingText`, `RollingCount`) | `Components/Motion.swift` |
  | The checkbox's fill, tick and bump (`StatusGlyph`'s state, drawn by `GlyphDrawing`) | `Components/StatusGlyph.swift` |
  | The 600 ms linger: `ClosingTasks` (`TasksModel.closing`, shared with the date views, contexts and the menu bar), `Lingering.rows` and `.sections`; the once-a-day record (`AllClearRecord`, `AppSettings.claimAllClear`) and `ReadyModels.claimAllClear` / `showsAllClear` | `Tasks/Closing.swift` |
  | The all clear (`AllClearView`, `AllClearDrawing`), a list's empty row (`ListEmptyRow`), the gallery preview | `Tasks/AllClearView.swift` |
  | A dragged row's card (`LiftedDrag`) | `Tasks/LiftedDrag.swift` |
  | A list's rows as one sequence (`ListItem`) | `Tasks/TaskListView.swift` |
  | The month slide | `Calendar/CalendarView.swift` (and `CalendarModel.previousDays`) |

- **The linger is display only.** `TasksModel.setCompleted(_:_:on:row:)` and `setStatus(…, row:)` take a `RowOrigin` when the change comes from a row (its checkbox, Space, ⌘↩, Mark Done on the selected row, S's closed step, the row's menu); they call `ClosingTasks.close` and then write. Each surface computes its rows through `Lingering`, keeping the last rows it showed (`previousOpen`, `previous`) so a closing row keeps its place; the models compute the lingered rows once more before new data replaces the old, or a row that closed with nothing on screen reading it would have no place. Lists, Today, Planned, contexts and the menu bar's views linger, each on its own surface; the calendar's chips change in place. Search and a task closed elsewhere (another device, a notification, the inspector's Mark Done on a task that isn't the selected row) move at once.
- **The glide.** SwiftUI's `List` can't use `matchedGeometryEffect` across its cells, so a list's open rows, its empty row, the add row, the Completed header and the completed rows are one `ForEach` (`ListItem`), and the table animates the change as a move: the row slides down into Completed in about 200 ms on the no-bounce spring. With two `ForEach`es it faded out and in. Drags still reorder within their own group (`ListItem.move`). In Today, Planned and a context the row leaves and its neighbours close up on the spring.
- **The selection moves on at once.** Space, ⌘↩, Mark Done and S's closed step on the selected row select the next row straight away, not after the row leaves, so the keys keep working while it waits (3 tests changed for this).
- **Reduce Motion.** Views read `\.reducedMotion`: `.followsReduceMotion()` on each window's root sets it from SwiftUI's `accessibilityReduceMotion`; models read `Motion.isReduced` (`NSWorkspace`). On the Mac, Reduce Motion doesn't make SwiftUI's animations instant, so the crossfades simply run. But a table slides rows for *any* animation, even a crossfade, so rows it inserts or removes (sub-tasks, the Completed group) change with no animation under Reduce Motion (`Motion.rowChange`), and a closing row fades out, moves with animations disabled, then fades in (`ClosingTasks.arriving`, `isHidden`). The month crossfades, the all clear fades in, the drag's gap doesn't open (`.regular` feedback, the card still drawn), the sync dot doesn't breathe, and quick-add only fades. A Debug build takes `BACKLOG_REDUCE_MOTION=1`; tests set `Motion.forcedReduced`.
- **Strike-through** is drawn, not `.strikethrough()`, so it can sweep: a line of the font's underline thickness at half the x-height above the first baseline, measured within 0.5 pt of the system's at 13 pt. The title greys with it.
- **Rolling counts** are on the title's "N open · N done", the sidebar tiles, the Completed header, Today's and Planned's section counts, a row's progress chip and the inspector's sub-task count. The sidebar's per-list badges are the system's `.badge`, which doesn't roll; they are tabular.
- **A drag lifts** through `LiftedDrag`: SwiftUI's `onMove` has no hook for the drag image, so the `List`'s `NSTableView` is given a `draggingSession(_:willBeginAt:)` (added to its class since 8.1; before that each table got a subclass of its own class, which clashed with KVO and crashed) that redraws each item as a card on the window's background with rounded corners, a hairline and a soft shadow. The drop target opens a gap (`.gap`) that follows the pointer.
- **The month** is a grid keyed by its first day, pushed in from the side it comes from; the weekday names stay still above it. `CalendarModel` keeps the last month's days, so the outgoing month is still drawn, and the new one waits for its days (about 200 ms), so it slides in whole.
- **Audits.** Dark: every moment was recorded in dark, and the contact sheet below draws them in both. Tabular figures were already used for every count, time and date that changes in place (sidebar tiles and badges, titles, section and Completed counts, chips, the inspector, the calendar's day numbers and times, quick-add, the menu bar's label); `RollingText` keeps them. Empty states: every list ("No tasks yet", "No open tasks"), a filter that matches nothing, Today, Planned, a context, search, the sidebar's filter, the inspector and the menu bar's views have one; the calendar shows its grid.
- **Evidence:**
  - `xcodebuild … test`: 244 tests pass (232 before). New `MotionTests` (12): `Lingering` keeps a closing row in place and its section; `ListItem` makes one sequence and keeps drags in their group; counts roll only their numbers; the all clear is claimed once per view per day; a ticked row waits 560–1500 ms then moves to Completed; reopening it while it waits keeps it open; closing a list's last task shows the all clear, and not a second time that day; with Reduce Motion the row fades out, then moves; the checkbox fills then draws its tick (pixels); the strike sits where the system's does. With `TEST_RUNNER_BACKLOG_PREVIEWS=1` it saves `Motion.png`, the moments frame by frame in light, dark and Reduce Motion.
  - In the app (Debug, scratch profile, seeded), with a temporary driver that read commands from a file (deleted before the commit), recorded with a ScreenCaptureKit stream of the window at 60 fps and cut into contact sheets: completing (fill, tick, strike, the 600 ms wait, the glide into Completed), the all clear (disc with overshoot, tick, rays, 900 ms), sub-tasks expanding with the count rolling 0/1 → 1/1, the month sliding, quick-add's chips popping in, the sync dot breathing, and a drag (posted mouse events) lifting the card, opening the gap and reordering. Then again in light mode with `BACKLOG_REDUCE_MOTION=1`: each a crossfade, nothing sliding.
  - The recordings found three bugs, fixed here: the row faded rather than glided (two `ForEach`es), the weekday names slid with the month, and with Reduce Motion rows still slid when they moved or sub-tasks opened.
  - A window stream works while the window is behind other apps or on another display, where `screencapture -R` and `-l` of an occluded window don't; quick-add's own open (an AppKit window fade and scale, checked in 5.14) isn't in it.
  - **Checked by you (15 Dec 2026)** in the Release build: dragging a row with the mouse is smooth, and with the system's Reduce motion on the moments crossfade. These were the two things the scripted checks couldn't cover: with posted events the card followed the real pointer, and the Debug override stood in for the system switch.
  - `/Applications/BackLog.app` was updated to this Release build.

---

### 5.4 Motion and polish: Android
**Depends on:** 5.2, 5.6, 5.8, 5.9 · **Spec:** Visual design and animation (whole section) · **Decisions:** D41

**Build**
- Every row of the spec's Animated moments table in Compose, using `animateItem` in lazy lists, plus haptics. 5.4 comes before 5.3, so it sets the timings and the "all clear" state that the Mac will follow. Animate the redesigned components (5.5–5.9), such as `StatusCheckbox`'s fill and the segmented group's corners as rows join and leave it.
- When the system's "Remove animations" setting is on, every animation becomes a crossfade.
- A dark-mode pass that includes the black background (D41), a check on your phone that it looks right in One UI, and empty states.
- Bring the list widget's colours in line with the redesign's list accents, in Glance's limits.
- Planned's icon in dark mode ([dogfood.md](dogfood.md) item 22): on your phone, the Planned page's badge, Home's Planned tile and the all clear, with wallpaper colours on and off. Choose a pair that keeps contrast in both, and check Today's the same way.

**Done when**, on your phone:
- each animated moment has been checked in light mode, in dark mode, with the black background, and with "Remove animations" on (as a crossfade);
- no count or date jitters as it changes;
- every list and view has an empty state;
- Planned's badges have clear contrast in dark mode, with wallpaper colours on and off.

**Notes:**
- **The rules are D42.** Timings, what lingers, when the all clear shows and what "Remove animations" does are there, for 5.3 to follow. This note says where things are.
- **Where:**

  | What | Where |
  | --- | --- |
  | Timings and specs (`Motion`), `LocalReducedMotion`, `motionSpeed`, `animateSwitch`, `animateMotionColor`, `animateMotionDp`, quick-add's `panelEntrance` and the chips' `popIn` | `ui/common/Motion.kt` |
  | The checkbox's fill, tick and bump (`rememberGlyphMotion`, `Glyph`) | `ui/tasks/StatusCheckbox.kt` |
  | The strike-through sweep, drawn over the title (`Modifier.strikeThrough`), replacing `TextDecoration.LineThrough` | `ui/tasks/Strike.kt` |
  | The 600 ms linger: `ClosingTasks` (in `TaskActionsViewModel`, `actions.closing`), `lingering` and `rememberLingering` | `ui/tasks/Closing.kt` |
  | The all clear (`AllClear`, `AllClearPreview`) and its once a day (`AppSettings.claimAllClear`) | `ui/lists/AllClear.kt`, `data/AppSettings.kt` |
  | Rolling counts (`RollingText`) | `ui/common/Counts.kt` |
  | Corners easing as a group changes (`SegmentPosition.animatedShape`) | `ui/common/Segmented.kt` |

- **Remove animations.** `rememberReducedMotion()` reads `Settings.Global.ANIMATOR_DURATION_SCALE` and follows it with a `ContentObserver`; `BackLogTheme` provides it as `LocalReducedMotion`. With the scale at 0 Compose makes every animation instant, so the crossfades run inside `motionSpeed(reduced)`, which supplies a `MotionDurationScale` of 1. Anything new that must still crossfade there goes through `animateSwitch`, `animateMotionColor` or `motionSpeed`.
- **The linger is display only.** The write happens on the tap. `ClosingTasks.add` is called from `TaskActionsViewModel.close` (checkbox, swipe, a closed status from the row's picker) and released when the task is reopened. Each screen passes its open and completed rows through `rememberLingering`, which keeps a closing task in its old place drawn done, then lets it go to its new place (`animateItem`), or with Remove animations fades it out and back in. Its `onCleared` fires when the last open row has gone, and claims the screen's all clear. Lists, Today, Planned, contexts and the calendar's agenda linger; the calendar has no all clear. Today and Planned regroup their sections from the lingered rows, so a task that waits keeps its section.
- **Rolling counts** are on the list and context titles' "N open · N done", Home's tiles and list rows' badges, the Completed pill, the sub-task header and a row's progress chip. Only the digits move, and the digits are tabular (Roboto Flex, 5.5), so the words beside a count don't shift. Dates on chips don't change while a row moves.
- **Quick-add.** The sheet's own slide still runs, and the editor scales from 0.96 inside it (until 8.2, which took the slide out and fades the card and the scrim in instead); the see-through window (`QuickAddWindow`) scales its card. Chips are keyed by kind and order, so one pops in when its token is first recognised, and changes in place after that.
- **Calendar.** `MonthTurner` turns the month: `animateScrollToPage`, or with Remove animations a jump and a 150 ms fade in. The day under a dragged task glows in over 120 ms (tint and outline), and the selected day's fill eases.
- **Sync dot.** Its colour eases, and it breathes (alpha and scale, 700 ms each way) while syncing, but not with Remove animations.
- **Widget.** The header's icon sits in a 26 dp badge on the list's container in its accent (Today: the theme's primary on primary container, round), as on Home. The checkboxes are in the row's list accent, ticked or not, as the app's rings; `WidgetUnticked` is gone. `ListColor.light` and `.dark` now return a `ListPalette` (accent and container). The badge is small because the widget can be 110 dp wide; at 30 dp "Garden" was cut short at 190 dp.
- **Empty states**, audited: every list, Today, Planned, a context, the calendar's agenda, Home's lists and contexts (and their searches), search, Settings' contexts, a filter that matches nothing, and the widget all have one. The all clear replaces a screen's "No open tasks" once a day.
- **Not done here:** navigation, sheets and menus keep the system's transitions, which Remove animations makes instant. Sub-tasks don't collapse on Android (no such control exists), so "expand/collapse" is rows added and removed with `animateItem` and the rolling "N of M".
- **Evidence (emulator, API 36):**
  - `:androidApp:testDebugUnitTest :androidApp:lintDebug`: 81 tests pass (72 before), lint 0 errors (the known `MissingApplicationIcon` warning). New `MotionTest` (unit, 9): `lingering` keeps a closed row in place, reinserts one the list dropped after the row that was above it, leaves others alone; `numberRuns`; `allClearClaimed` once per screen per day.
  - `:androidApp:connectedDebugAndroidTest` on API 36: 133 pass (129 before), no existing test changed. New `MotionTest` (4): a ticked row stays in place, drawn done, for 600 ms and then moves to Completed (on the test clock, with the write checked at once); unticking while it waits keeps it open; closing the last task shows "All clear" and the next time that day "No open tasks"; with `animator_duration_scale` 0 a row still moves and the all clear still shows. `PreviewsTest` draws `AllClearPreview` in three tones.
  - Frame-by-frame contact sheets (a throwaway test, `captureToImage` on the paused test clock) in light, dark, black, and dark with Remove animations: completing (fill 0–170 ms, tick to 340 ms, strike-through sweep, the glide at 600 ms, counts rolling at 680 ms); the all clear (disc 650–800 ms, tick by 1000 ms, rays fading by 1600 ms); quick-add's open and a chip popping in; sub-tasks; drag to reorder; the month turn and the drop glow. With Remove animations each was a crossfade and nothing slid. Home, Today, Planned, a list, task details, the all clear, the calendar and search were checked in black: cards stay distinct from the background, and nothing is lost.
  - The widget, bound in a host in the test process, in light and dark: mint badge and rings for a mint list, primary for Today.
  - **Your check on the phone, 17 Dec 2026**, in One UI: ticking tasks in light, dark, the black background and with Remove animations on; a list's last task closed for the all clear; quick-add, reordering, turning the calendar's months; Planned's badges in dark mode with wallpaper colours on and off; and the widget on One UI's launcher.

---

The redesign tasks share these rules:
- Read [HANDOFF.md](../design/android-redesign/HANDOFF.md), and the screen's `designs/*.html` for exact sizes. D41 overrides the handoff where they disagree.
- Don't change the data layer, sync or quick-add parsing. A value a screen needs that its view model doesn't expose yet goes in the view model, and the Notes say so.
- Check every Expressive API against material3 1.5.0 before using it. Where one is missing or unstable, build the shape with `RoundedCornerShape` and say so in the commit.
- Keep every behaviour the screen has today: swipes, drag to reorder, long-press menus, TalkBack actions, Undo. Change connected tests only where text or structure changed, never to drop a check.
- Every **Done when** includes:
  - a screenshot on the API 36 emulator next to the handoff's screenshot (dark, 390 dp), plus light, black and 1.3× text, with nothing clipped;
  - `@Preview`s with fake data;
  - `:androidApp:testDebugUnitTest :androidApp:lintDebug` and `connectedDebugAndroidTest` on API 36 passing;
  - no `Color(0x…)` outside `ui/theme/`.

---

### 5.5 Android redesign A: theme and shared components
**Depends on:** 5.2 · **Spec:** Android app; Visual design and animation › Shared tokens · **Decisions:** D41, D33 · **Design:** Theme tokens; Shared components

**Build**
- `MaterialExpressiveTheme` with BackLog's own light and dark schemes. Wallpaper colours stay the default.
- The Black background switch in Settings › Theme (D41).
- Roboto Flex in `res/font`, and a type scale with the handoff's sizes, weights and widths. Counts and dates keep tabular figures.
- The handoff's shapes: 28 dp tiles, the segmented group's corners, icon containers, chips and FABs.
- The eight list colours as accent and tonal-container pairs for light, dark and black (D41), and the purple pair for contexts.
- The shared components, each with previews: `SegmentedGroup` and `SegmentedRow`, `ListIconBadge`, `CountBadge`, `StatusCheckbox` (with Stalled's glyph) and `MetaChip`.
- `TaskRow` rebuilt on them: the checkbox, a 17 sp title, then chips for the due date, reminder time, sub-task progress and contexts, and the status pill on the right. A long press on the checkbox picks a status. Today, Planned, context views, search and the calendar's agenda take the new row.

**Done when**
- The shared rules above hold. Screenshots cover a list, Today and the calendar's agenda, with wallpaper colours on and off, in light, dark and black.
- The `StatusCheckbox` preview shows all five categories.

**Notes:**
- **Where things are:** `androidApp/…/ui/`.

  | Item | File |
  | --- | --- |
  | `BackLogTheme`: `MaterialExpressiveTheme` with `MotionScheme.expressive()`, BackLog's light and dark schemes, `Tone` (light, dark, black) in `LocalTone`, `ColorScheme.blackened()` | `theme/Theme.kt` |
  | Roboto Flex families and `BackLogTypography` | `theme/Type.kt` |
  | `BackLogShapes`: tiles, the segmented group's corners, icon containers, chips, pills, FABs | `theme/Shapes.kt` |
  | `ListPalette` (accent and container) for the eight colours in each tone, `contextPalette`, `fieldColor`, the widget's unticked grey | `theme/ListStyle.kt` |
  | `SegmentPosition`, `SegmentedRow`, `SegmentedGroup`, `LazyListScope.segmentedItems` | `common/Segmented.kt` |
  | `IconBadge`, `ListIconBadge`, `ContextIconBadge`, `CountBadge` | `common/Badges.kt` |
  | `PreviewSurface` and `PreviewTones`, for previews in one tone or all three | `common/Previews.kt` |
  | `StatusCheckbox`, its `TaskItem` overload, `plainCategory` | `tasks/StatusCheckbox.kt` |
  | `MetaChip` (plain, today, overdue, context) and `StatusPill` | `tasks/MetaChip.kt` |
  | `TaskRow`, `TaskRowActions`, `DueChip`, and `PreviewTasks`, the previews' fake data | `tasks/TaskRow.kt` |

- **Material 3 1.5.0** (Compose BOM 2026.11.01), checked with `javap` before use: `MaterialExpressiveTheme`, `MotionScheme.expressive()`, the emphasized type styles and `Shapes`' new sizes are all there. It also has `SegmentedListItem` and `ListItemDefaults.segmentedShapes`, but `TaskRow` needs its own layout for the swipes, the drag and the two long presses, so the group's corners are built with `RoundedCornerShape` (24 dp outside, 6 dp inside, 3 dp gaps), as the commit says.
- **Colours.**
  - The dark scheme is the handoff's. Its values are Material's tonal-spot scheme from a seed of hue 261, chroma 36 (checked with the `materialyoucolor` Python library), so the light scheme is generated from the same seed.
  - Wallpaper colours stay on by default; off uses these schemes.
  - **Black background** (D41) is under Settings › Appearance, kept in `AppSettings.blackBackground`, and greyed out while the theme is Light. In dark it applies `blackened()`, which works on the wallpaper's scheme too: background and surface go to black, and each container is blended toward black by a fixed step (0.6 to 0.85) so cards still stand out from the background and chips from the cards (`ThemeTest`).
  - The list colours are HCT tones of each colour's hue: dark accents at tone 78 and containers at 23 (the handoff's sky, mint, rose and amber are exactly these), light accents at 45 (amber 50, or it turns olive) and containers at 90, and black keeps the dark accents with containers at 16. Contexts are purple, hue 298, in the same tones. **Violet (hue 297) and the context purple look nearly alike;** the badge's shape tells them apart (rounded square for a list, circle for a context). If that's not enough, violet could move toward indigo.
  - The app's window background (`res/values*/colors.xml`) now matches the schemes, so a cold start doesn't flash another shade.
- **Roboto Flex** is `res/font/roboto_flex.ttf`, 889 KB. It's cut from Google Fonts' `RobotoFlex[GRAD,opsz,slnt,wdth,wght].ttf` (1.7 MB) with fontTools' `varLib.instancer`, pinning GRAD, slnt and the parametric axes to their defaults and keeping opsz, wght and wdth. The licence is OFL with no Reserved Font Name, so the cut can keep the name; it's in `assets/licenses/roboto_flex_OFL.txt`, and the name table still carries it.
  - `RobotoFlex` (width 100) and `RobotoFlexWide` (115, for the 32 sp titles and Home's counts) have a face per weight the handoff uses, each with the weight and width set as variation settings.
  - The font has no `tnum` feature, but its default figures are already tabular, so `tabular()` changes nothing for it and stays for the system-font fallback.
  - At 115 % the 32 sp test string is only 3.6 % wider than at 100 % (the font's own advances say the same), so the handoff's wide titles are a subtle change.
- **`StatusCheckbox`** draws each category on a 24-unit grid: Open a ring, Active a ring with its right half filled, Stalled a ring with two bars, Done a filled disc with a tick, Cancelled a filled disc with a cross. It's the list's accent, and the mark is the surface colour. It reads as a checkbox to TalkBack ("Not done", "Done", "Cancelled"), and with `onToggle = null` it's display only (search, the calendar's lifted copy) and takes just its own size instead of 48 dp. `ic_cancel_fill` went, since nothing else used it.
- **`TaskRow`.**
  - The chips, in order: the due date (a sun when it's today, the calendar's clock when the day's in the heading; tonal for today and red for overdue), a reminder bell, sub-task progress, the list (on Today, Planned and the agenda) and up to two contexts and "+n". The status pill is on the right for any status other than TODO and DONE, and opens the status picker, as before.
  - A reminder at the due time doesn't get a chip of its own; the due chip shows a bell instead ("Today 6:30 PM 🔔 ⟳"), and TalkBack says "reminder at the due time". The first screenshots had "Today 6:30 PM" next to "6:30 PM".
  - **The two long presses.** A long press on the checkbox picks a status, or opens the row's menu in a list with only TODO and DONE. Anywhere else it opens the menu, or starts the drag in a list that reorders or on the calendar. The row's own gestures sit on an inner `Row` that leaves the checkbox out, so the two never both fire; the ripple is on the outer row, through a shared `MutableInteractionSource`, so a press shows across the whole card.
  - `TaskActionsViewModel` implements the new `TaskRowActions`, so previews can give the row fake actions.
- **Groups everywhere already.** Lists, Today, Planned (each section its own group), contexts, search and the calendar's agenda all show their rows in segmented groups through `segmentedItems`, which works out each row's place from its index. `SwipeActions` takes the row's shape, so a swipe's colour is clipped to the card. 5.7 still does the title blocks, the Completed pill and the FAB; this task left them as they were, except that Today's and Planned's section headings are now in the primary colour.
- **Previews** are in every new file, with fake data, in one tone or all three; `TaskRow`'s are dark, light (with lists), black and 1.3× text. `PreviewsTest` draws each one on the device at 390 dp and checks it shows what it's for, and that the `StatusCheckbox` preview has all five categories in each tone at both sizes. It also saves them as PNGs under the app's external files (`previews/`); run that class with `adb shell am instrument -w -e class com.backlog.app.PreviewsTest com.backlog.app.test/androidx.test.runner.AndroidJUnitRunner` and `adb pull /sdcard/Android/data/com.backlog.app/files/previews`, because `connectedAndroidTest` uninstalls the app and them with it.
- **Evidence, 13 Dec 2026.**
  - `:androidApp:testDebugUnitTest`: 60 pass. `lintDebug`: 0 errors, and 1 warning for the missing icon (its first run also flagged the now unused `ic_cancel_fill`, which went).
  - `:androidApp:connectedDebugAndroidTest` on API 36: 117 pass (110 before). New: `ThemeTest` (3: Roboto Flex loads with its weights and widths rather than falling back silently, black applies only while dark, `blackened()` keeps the surface steps in order on the wallpaper's scheme), `PreviewsTest` (2) and, in `TaskScreensTest`, `aLongPressOnTheCheckboxPicksAStatus` and `withoutStatusesALongPressOnTheCheckboxOpensTheMenu`. No existing test changed: the checkbox keeps its old descriptions and states.
  - No `Color(0x…)` outside `ui/theme/`. The widget's two greys moved there (`WidgetUnticked`), and quick-add's field colour (`fieldColor`).
  - The shared module, sync and quick-add parsing are untouched.
  - **Screenshots** on the API 36 emulator at 390 dp (density 443), with seeded lists, statuses, contexts, reminders, repeats and sub-tasks: a list (Inbox), Today and the calendar's agenda, each in light, dark and black, with wallpaper colours on and off (18), plus dark at 1.3× text. The dark Inbox sits next to the handoff's `task-list.png` and its rows match: the checkbox glyphs, 17 sp titles, chip colours, the status pills and the group's corners. Its title block, quick chips, Completed pill and FAB differ, as they're 5.7's. At 1.3× nothing is clipped: two-line titles ellipsize and chips wrap. The screenshots found the repeated reminder time above; the previews' PNGs found a badge row too wide for 390 dp, which now wraps.
  - Not tried on your phone, and not on API 31.

---

### 5.6 Android redesign B: task details
**Depends on:** 5.5 · **Spec:** Android app › Screens (Task detail) · **Decisions:** D41, D31, D32, D33 · **Design:** Screen specs › 4. Task details

**Build**
- Top bar: back, the status split button and More (Move to list, Delete). The split button's leading part steps to the list's next status, wrapping, as the Mac's S does. Its chevron opens the list's statuses. The split button is hidden for sub-tasks and for lists that use only TODO and DONE.
- The title row (a 44 dp `StatusCheckbox` and the editable 32 sp title), with the list chip under it that opens the list picker.
- Property tiles in a 2×2 grid: Due, Reminder, Priority and Repeat. A set tile has a clear (×), and a tap opens today's picker.
- The Contexts and Fields card, with chips before the dashed add chips. Top-level tasks only (D31).
- The Sub-tasks card: the count, the rows (drag still works) and the inline add field.
- The Notes card, with the Edit/Preview toggle.
- A "Mark done" extended FAB, which reopens a closed task instead.

**Done when**
- The shared rules above hold. Previews cover a task with every property set, a task with nothing set, and a sub-task.
- A connected test sets and clears each tile's value, and steps the split button through a list's statuses back to the first.

**Notes:**
- **Where things are:** `androidApp/…/ui/detail/`.

  | Item | File |
  | --- | --- |
  | `TaskDetailScreen` (view models, prompts), `TaskDetailPage` (the screen without them, for previews), the title block, More, Mark done, `PreviewDetails` and the previews | `TaskDetailScreen.kt` |
  | `TaskDetailEdits`: what the screen changes, which `TaskDetailViewModel` implements and previews fake | `TaskDetailViewModel.kt` |
  | `StatusSplitButton` and `statusAfter`, the step (unit-tested in `TaskDetailTextTest`) | `StatusSplitButton.kt` |
  | `PropertyTiles`, `PropertyTile`, `TileTone` | `PropertyTiles.kt` |
  | `TagsCard` (contexts and fields), the sub-tasks' header, rows and add line, `cardSlice`, `dashedBorder`, `TitleChip` | `DetailCards.kt` |
  | `NotesModeToggle` (now connected toggle buttons), the field and the preview | `NotesSection.kt` |
  | `reminderWords` (the tile's two lines) and `reminderWarning` (what doesn't fit in it) | `Reminders.kt` |

- **Material 3 1.5.0**, checked with `javap`: `SplitButtonLayout` with `SplitButtonDefaults.TonalLeadingButton` and `TonalTrailingButton`, `ToggleButton` with `ButtonGroupDefaults.connectedLeadingButtonShapes()`/`connectedTrailingButtonShapes()` and `ToggleButtonDefaults.colors(…)` (not `toggleButtonColors`), and `ExtendedFloatingActionButton` are all there. The tiles, cards and chips are built by hand with `RoundedCornerShape`; Material has no tile grid.
- **The status split button.** The leading part shows the status's glyph and name and steps to the list's next status, wrapping at the end (`statusAfter`, as the Mac's S). A status the list doesn't use steps to the first. The chevron opens the list's statuses, with a tick on the current one. Both go through `TaskRowActions.setStatus` (new on the interface; `TaskActionsViewModel` already had it), so a closed status still asks about open sub-tasks first. Hidden for sub-tasks and for TODO + DONE lists. TalkBack names the step on the leading part ("Set DONE").
- **The title block.** A long press on the 44 dp checkbox opens the status picker, as on a row. The chip under the title is the list (tap: Move to list); on a sub-task it's "Sub-task of <parent>" and opens the parent, as the old row did. A sub-task's screen has only the title block and Mark done.
- **More** has Move to list and Delete (D41 drops Duplicate). Delete is no longer a top-bar icon, so tests that waited on "Delete task" wait on "More".
- **The tiles.**
  - Due shows the date ("Tomorrow") over "Due · All day" or "Due · 3:00 PM", `primaryContainer`, or `errorContainer` when it's overdue. The tile holds both the date and the time, so the date picker has a third button, **Time**, which goes on to the time picker with the picked date, and the time picker has **All day**, which clears the time (`ExtraButton` in `DateDialogs.kt`). The old screen's separate Time row is gone.
  - Reminder shows the time it rings over "1 hour before", or "Rings Mon 14 Dec" (Rang once past), on `tertiaryContainer`. What the old note said that doesn't fit (an offset on an all-day task counts back from 9:00; notifications are off) shows under the grid.
  - Priority and Repeat use `secondaryContainer` when set; the handoff only gives their unset look. A repeat from completion says "Repeat · from when done".
  - A set tile's × clears it (Priority to None). The tile is one TalkBack node: value, label, then "Change reminder" and so on, because a set reminder's label doesn't name it. Tests find tiles by that click label.
  - Two tiles in a row share a height (`IntrinsicSize.Min`), at least 120 dp; with large text the taller one sets it.
- **Contexts and fields** are one card of chips: a context is a purple pill with a ×, and a tap takes it off as before; a field is `key:value` (the key in the field colour) and a tap edits it. The dashed add chips are "+ @context" and "+ key:value", which TalkBack reads as "Add a context" and "Add a field". Chips are 36 dp in 48 dp touch targets.
- **Sub-tasks** stay lazy items, so drag to reorder works as before: each item draws its slice of the card (`cardSlice`), and the rows and the add line form a segmented group inside it, with 20 dp outer corners to sit in the card's 28. The count is "none yet" or "1 of 3" (was "1/3").
- **Notes** keep Edit/Preview, now a connected `ToggleButton` pair.
- **Mark done** is a 64 dp extended FAB on `primary`; on a closed task it says **Reopen** and unticks it. Material's extended FAB hides its text from TalkBack (`clearAndSetSemantics` inside), so the button has its label as a content description, and tests find it by that.
- **View model:** nothing new is read. `DetailPrompt.PickDueTime` now carries the date picked.
- **Icon:** `ic_check` (Material Symbols Rounded `check`, as 4.1's Notes say) for Mark done and the status menu's current status.
- **Previews** (`TaskDetailScreen.kt`): every property set (dark, black, 1.3× text), nothing set (dark, light) and a sub-task. `PreviewsTest` draws all six and checks their text; it now saves each PNG before checking it, so a failing preview can still be looked at.
- **Evidence, 13 Dec 2026.**
  - `:androidApp:testDebugUnitTest`: 61 pass (60 before); new `theSplitButtonStepsToTheNextStatusAndWraps`, and `remindersSayWhenTheyRing` now checks `reminderWords` and `reminderWarning`. `lintDebug`: 0 errors, and the 1 known warning for the missing icon.
  - `:androidApp:connectedDebugAndroidTest` on API 36: 120 pass (117 before). New in `TaskDetailTest`:
    - `theSplitButtonStepsThroughTheListsStatusesBackToTheFirst`: taps the leading part through the Inbox's set (TODO, ONGOING, DONE, CANCELLED) back to TODO, checking the stored status and `completed_at` at each step, and answers "Leave open" for the open sub-task once;
    - `markDoneClosesTheTaskAndReopensIt` and `aSubtaskShowsItsParentAndNoStatus` (no split button, tiles, contexts or notes; Mark done ticks it; the chip opens the parent).
  - Changed where text or structure changed, with no check dropped: tiles found by their click label; "Due · All day" for "All day"; the time set and cleared through the date picker's Time and the time picker's All day (was the Time row and its ×); Clear priority added; Move to list from the chip and from More; statuses from the chevron's menu; Delete from More; "1 of 3" for "1/3"; `field:value` chips; the add chips by description. `SearchTest` and `RemindersTest` wait on "More" and "Priority" instead of "Delete task" and "Due date", and look for the reminder warning's new words.
  - Each tile's set and clear: Due (date, time, All day, ×), Reminder (offset, fixed, ×), Priority (Medium, ×) and Repeat (preset, builder, ×) in `titleListStatusAndPriority`, `dueDateTimeAndReminder` and `repeatPresetsAndTheBuilder`.
  - No `Color(0x…)` outside `ui/theme/`. The shared module, sync and quick-add parsing are untouched.
  - **Screenshots** on the API 36 emulator at 390 dp (density 443), BackLog's own colours, seeded with a throwaway instrumented class (not committed) and cleared afterwards: "Hello Test Task." (due tomorrow, a 3:00 PM reminder, ONGOING) in dark next to the handoff's `task-details.png`, and a task with every property set in dark, light, black and 1.3× text, top to bottom, plus the status menu and the date picker. The dark one matches the handoff's layout, sizes and colours, except the title checkbox, which shows ONGOING's half-filled glyph as D41 says, and "Rang" because 15:00 had passed. At 1.3× nothing clips: the tiles grow together and the chips wrap. Android's non-linear font scaling keeps the 32 sp title nearly the same size.
  - Not tried on your phone, and not on API 31.


---

### 5.7 Android redesign C: task list
**Depends on:** 5.5 · **Spec:** Android app › Screens (List) · **Decisions:** D41 · **Design:** Screen specs › 2. Task list

**Build**
- Top bar: back and More (Edit list, which has the name and statuses, and Delete list). No Sort (D41). 5.8 adds Filter.
- The title block: the list's icon in a 52 dp tonal badge, its name at 32 sp, and "N open · M done".
- Tasks in a `SegmentedGroup`, the collapsible "Completed N" pill under it, and a medium FAB for a new task in this list.
- Today, Planned and context views use the same title block and group. Each of Planned's sections is its own group.

**Done when**
- The shared rules above hold. Previews cover an empty list and a list with 300 tasks.
- Drag to reorder and both swipes work inside the group, and the existing tests for them pass.

**Notes:**
- **Where things are:** `androidApp/…/ui/`.

  | Item | File |
  | --- | --- |
  | `TaskScreen` (the frame the list, Today, Planned and context screens share), `TitleBlock` and `TitleBlockView`, `countsLine`, `GroupHeader`, `NoTasks`, `TitleBlocksPreview` | `lists/TaskScreen.kt` |
  | `ListScreen` (view models, prompts), `ListPage` (the screen without them, for previews), `CompletedPill`, `ListMenu`, the list previews | `lists/ListScreen.kt` |
  | `QuickAddButton(defaults, medium)` and `NewTaskButton`, its look without the sheet | `quickadd/QuickAddSheet.kt` |
  | `MEDIUM_BUTTON_SPACE` (112 dp), the room under the rows for the 80 dp button | `common/Scaffold.kt` |

- **Material 3 1.5.0**, checked with `javap`: `MediumFloatingActionButton` is there (Expressive, opted in). Its default is 20 dp corners on `primaryContainer`; the task screens pass the handoff's 28 dp (`BackLogShapes.MediumFab`) and `primary`/`onPrimary`, with a 32 dp icon. Nothing else here needed a new API.
- **The frame.** `TaskScreen` takes a `TitleBlock` (the badge, drawn at the size it's given, the name and a line of counts), and puts it as the lazy column's first item, so it scrolls with the rows. The top bar has no title until the block has scrolled away (`firstVisibleItemIndex > 0`), then fades the name in; the item is gone from the tree by then, so tests never see the name twice. Nothing shows under the bar until the header is known.
  - **List:** its `ListIconBadge` at 52 dp, the name in `headlineLargeEmphasized` (32 sp, wide, 2 lines then an ellipsis) and "5 open · 1 done", where done is the Completed group, cancelled tasks included.
  - **Today and Planned:** the badges Home's tiles will use (5.9): Today a circle in `primary` on `primaryContainer`, Planned a rounded square in `tertiary` on `tertiaryContainer`; the counts are "N open". The first section's heading has no space above it (`GroupHeader(top = 0.dp)`); the rest keep 20 dp.
  - **Contexts:** `ContextIconBadge` and "N open · across all lists".
- **The group** was already segmented (5.5). Drag, the swipes, the menus and TalkBack's move actions are unchanged: `ListPage` keeps `ListScreen`'s reorder state and `RowReorder`, and the title block is just one more item before the keys the reorder uses.
- **Completed N** is a 52 dp pill on `surfaceContainerLow`, as wide as its content: a chevron that turns down when open, "Completed" at 15 sp and a 24 dp `CountBadge`. It's one TalkBack node, a heading with "Expanded" or "Collapsed", as before. Open, the completed tasks are their own group under it.
- **The new-task button** is the medium one on the four task screens. Home and the calendar keep the standard one; 5.9 can switch Home with `medium = true`.
- **Empty list:** "No open tasks" now also says "Tap + to add one.", in the list's accent.
- **Previews** take a snackbar host from `PreviewSurface` now, so a whole screen can be previewed; the details previews' own host went. `ListPage` previews: the handoff's Inbox in dark, light (Completed open), black and 1.3× text, an empty list and 300 tasks; `TitleBlocksPreview` shows a list, Today, Planned, a context and a two-line name in each tone. `PreviewTasks.inbox` is internal now, for them. `PreviewsTest` draws all seven and checks their text, and that the 300-task list composes only what fits.
- **Evidence, 14 Dec 2026.**
  - `:androidApp:testDebugUnitTest`: 61 pass. `lintDebug`: 0 errors, and the 1 known warning for the missing icon.
  - `:androidApp:connectedDebugAndroidTest` on API 36: 121 run, 120 pass (120 before). New: `TaskScreensTest.theTitleCountsTasksAndTheBarTakesItOverOnceScrolled` (counts after a swipe, the bar's title once scrolled to the Completed pill, and back). `ListWidgetHostTest.aSecondTapTakesTheTickBack` failed once in the second full run, the timing flake 5.2's Notes describe, and passed in both reruns of its class; the first full run passed it. No existing test changed: drags in both groups, both swipes, the menu and the checkbox's long press pass as they were.
  - No `Color(0x…)` outside `ui/theme/`. The shared module, sync and quick-add parsing are untouched.
  - **Screenshots** on the API 36 emulator at 390 dp (density 443), seeded through a throwaway instrumented class (not committed), app data cleared afterwards: Inbox, Today, Planned and the `home` context in dark, light and black with BackLog's own colours, dark with wallpaper colours, and dark at 1.3× text, plus Planned scrolled. The dark Inbox next to the handoff's `task-list.png` matches: the badge, the 32 sp title and counts, the rows, the Completed pill and the 80 dp button. What differs is planned: there's no Filter (5.8), no Sort (D41), and no quick chips (5.8). At 1.3× nothing clips: chips wrap and the title block grows. Scrolled, the bar shows "Planned" and the last row clears the button.
  - Not tried on your phone, and not on API 31.

---

### 5.8 Android redesign D: filter sheet
**Depends on:** 5.7 · **Spec:** none (new) · **Decisions:** D41, D10, D33 · **Design:** Screen specs › 3. Filter sheet

**Build**
- A Filter button in the list's top bar opens a `ModalBottomSheet`. It has:
  - "Filter <list>" and Reset at the top;
  - Status: a connected button group of the list's statuses, multi-select;
  - Due: Overdue, Today, This week and No date, single-select. This week is D10's week, starting on the locale's first weekday;
  - Context: a search field over all contexts, with the matches as chips, multi-select. It never lists every context at once;
  - "Show N tasks", with a live count, which applies the filter and closes the sheet.
- The quick status chips under the title (D41).
- The filter runs in `ListViewModel` over the list's rows, and is kept per list in `AppSettings`. While it's on, the Filter button is filled with `secondaryContainer`. A filter that matches nothing says so and offers to clear it.

**Done when**
- The shared rules above hold.
- Unit tests cover the filter's rules: alternatives within a group and all groups together, due dates around midnight and the week's boundary, and closed statuses.
- A connected test sets a filter, checks the count against the rows shown, leaves the list and comes back to the same filter, then resets it.

**Notes:**
- **Where things are:** `androidApp/…/ui/lists/`.

  | Item | File |
  | --- | --- |
  | `TaskFilter` (match, `within`, `withQuickStatus`, `encode`/`decode`), `DueFilter`, `FilterDays`, `filtered`, `shownCount`, `contextChoices`, `filteredCountsLine` | `TaskFilter.kt` |
  | `FilterButton`, `FilterSheet` and `FilterSheetContent` (the sheet without the modal, for previews), the status buttons and `packLines`, `FilterOption` (the 36 dp chip), `QuickStatusChips`, `PreviewFilters` and the sheet's previews | `FilterSheet.kt` |
  | `ListState` (now with `filter`, `days`, `contexts` and `shown`), `setFilter`, `taskMove` | `ListViewModel.kt` |
  | `AppSettings.listFilters` and `setListFilter`: one `listFilter.<list id>` preference per list | `data/AppSettings.kt` |

- **Material 3 1.5.0**, checked with `javap`: `ToggleButton` with `ButtonGroupDefaults.connectedLeading/Middle/TrailingButtonShapes()` and a hand-made `ToggleButtonShapes` for a button alone on its line, `FilterChip` with `FilterChipDefaults.filterChipColors`/`filterChipBorder`, `ModalBottomSheet` with `rememberBottomSheetState(Hidden, {Hidden, Expanded})` (`rememberModalBottomSheetState` is deprecated), and `IconButtonDefaults.filledTonalIconButtonColors()` for the Filter button. Material's `ButtonGroup` puts what doesn't fit in an overflow menu, which a multi-select filter can't use, so the status group wraps itself (below).
- **The rules** (D41's 5.8 refinement has them in full):
  - Groups: any status chosen, the one Due option, any context chosen; every group that's on must match. Statuses match `summary.status.id`, so TODO and DONE are their fixed ids.
  - **Overdue** is open tasks due before today, as the row's red chip. **Today** is the date alone. **This week** is today to the end of the week (`FilterDays.of(today, firstDayOfWeek)`, from `DateViewRepository.firstDayOfWeek`), so it includes Today and Tomorrow but not the overdue days earlier in the week. **No date** has no due date. Today comes from `RowContext.today`, so the filter rolls over at midnight with the rows.
  - The filter applies to the open tasks and the Completed group alike. A filter with a closed status opens the Completed group (it can be folded again).
  - **"Show N tasks"** is the open tasks that match, plus the completed ones when a closed status is chosen: the rows the list then shows. The connected test checks N against the checkboxes on screen.
  - A status the list no longer uses, or a deleted context, drops out of the filter as it's read (`within`), so nothing is hidden for a reason the sheet can't show. A group left empty is off.
- **The sheet** edits a copy (kept across rotation as its encoded string). "Show N tasks" applies it and slides away; dismissing it changes nothing; Reset clears the copy, so Reset then Show takes the filter off. TalkBack hears the Filter button's state as "Off", "1 group on" or "2 groups on".
  - **Status** is hidden in a list with only TODO and DONE (D33). The buttons are measured with their tick's room counted, so choosing never reflows; they pack into as few lines as fit (358 dp at 390), spread evenly when that fits, each line a connected group of its own. The Inbox's TODO, ONGOING, WAITING and DONE fit one line, as in the handoff; at 1.3× they're two lines of two. Names show as stored (capitals for the seeds), as the split button and Settings show them; the handoff's "Ongoing" is placeholder text.
  - **Context** never lists every context: the chosen ones, then up to 8 others. With nothing typed, those are the contexts the list's tasks carry; typed, names that contain the text (an `@` is ignored), those that start with it first, and "N more. Keep typing to narrow them down." past 8. With no contexts at all, a line says how to make one. The field is a `TextFieldState`; its keyboard key is Done, which hides the keyboard.
  - Chips are `heightIn(min = 36.dp)`, not a fixed height, which would stop Material growing the touch target to 48 dp.
- **The list.** The Filter button is left of More, filled with `secondaryContainer` while a filter is on. The quick chips are a lazy item under the title block (lists with statuses beyond TODO and DONE only), a horizontally scrolling row: All, then the list's other statuses. A tap chooses that status alone; tapping the only chosen one, or All, goes back to all. With a filter on, the counts read "1 of 5 open · 0 of 1 done". A filter that leaves no open rows says "No tasks match the filter" (or "No open tasks match the filter" when completed ones do) with **Clear filter**, except when a closed status was asked for and the Completed group answers it.
- **Reorder while filtered** keeps working (the shared rules ask to keep it): `taskMove` puts the task after the row shown above it, or, dropped above every shown row, just before the one shown below it, so hidden rows keep their places. TalkBack's move up/down steps among the shown rows. Home's search (5.9) turns its drag off instead; a filter is kept across visits, so turning drag off would hide it for good.
- **Icons:** `ic_filter_alt` and `ic_filter_alt_off` (Material Symbols Rounded, as 4.1's Notes say). The download's `android:tint` line also closed the `<vector>` tag; the `>` had to go back on the line before.
- **View model:** `ListState` reads `contexts.contexts()` (every live context, for the search) and `dates.firstDayOfWeek`. Nothing in the shared module changed.
- **Not cleaned up:** a deleted list's filter stays in the preferences. It's a few bytes and is never read again.
- **Evidence, 14 Dec 2026.**
  - `:androidApp:testDebugUnitTest`: 72 pass (61 before). New `TaskFilterTest` (11): alternatives within a group, every group together, due dates either side of midnight (Sunday 13 → Monday 14 Dec), the week's end for Monday-, Sunday- and Saturday-first locales, closed statuses and the count, the quick chips, gone statuses and contexts, the stored text, the context choices, a filtered drop, and line packing. `lintDebug`: 0 errors, and the 1 known warning for the missing icon.
  - `:androidApp:connectedDebugAndroidTest` on API 36: 125 pass (121 before). New `ListFilterTest` (4): `setsAFilterKeepsItForTheListAndResetsIt` (ONGOING and @phone from the sheet, "Show 1 task" against the rows shown, the counts and the button's state, Back to Home and in again with the filter still on, All from the quick chips, then Reset and the stored filter gone), `aFilterThatMatchesNothingOffersToClearIt`, `aClosedStatusOpensTheCompletedGroup` and `dismissingTheSheetChangesNothing`. Changed where structure changed, no check dropped: `TaskScreensTest` picks statuses inside the status dialog (the quick chip "ONGOING" now shares the text), checks the row's pill is gone by its "Status: ONGOING" description, and scrolls the list by `hasScrollToIndexAction()` (the chips' row also scrolls). `PreviewsTest` draws six new previews.
  - No `Color(0x…)` outside `ui/theme/`. The shared module, sync and quick-add parsing are untouched.
  - **Screenshots** on the API 36 emulator at 390 dp (density 443), BackLog's own colours, seeded through a throwaway instrumented class (not committed), app data cleared afterwards: the sheet with ONGOING chosen in dark next to the handoff's `task-list-filter-sheet.png`, plus light, black, wallpaper colours and 1.3× text; the filtered list in each; the context search with the keyboard up; and the empty filter state. The dark sheet matches the handoff's layout, sizes and colours. What differs: status names in capitals; no Sort (D41); the quick chips under the title (the handoff's sheet screenshot predates them); and Material's drag handle sits about 16 dp higher above the title. The screenshots found the first status chrome too wide (DONE wrapped alone at 1× text) and a greedy wrap that left DONE alone at 1.3×; both fixed. At 1.3× nothing clips and the sheet fits without scrolling.
  - Not tried on your phone, and not on API 31.

---

### 5.9 Android redesign E: Home
**Depends on:** 5.5 · **Spec:** Android app › Screens (Home) · **Decisions:** D41, D31 · **Design:** Screen specs › 1. Home

**Build**
- The header: "BackLog" at 32 sp, the sync line under it (the dot and its state in words), and Calendar, Search and Settings buttons.
- The Today and Planned tiles.
- The Lists | Contexts toggle with counts, over a `HorizontalPager` that follows it both ways. Only the pager scrolls, under the tiles. The page shown is kept when you come back.
- Each page has a search pill that filters names, and a New list or New context button (`ContextRepository.create`), then its rows in a `SegmentedGroup`.
  - Lists keep drag to reorder, which is off while the search has text, and their Edit and Delete menu.
  - Contexts show "Across all lists", and the quick-add hint when there are few.
- A medium FAB for a new task.

**Done when**
- The shared rules above hold for both tabs. It also works in landscape. Previews cover no lists, 300 lists and many contexts.
- A connected test swipes and taps between the pages, searches each one, and reorders a list.

**Notes:**
- **Where things are:** `androidApp/…/ui/home/`.

  | Item | File |
  | --- | --- |
  | `HomeScreen` (view models, the New context dialog), `HomeActions`, `HomePage` (the screen without them, for previews), the header and sync line, the tiles, `PreviewHome` and the previews | `HomeScreen.kt` |
  | `HomeTabs` (the toggle), `ListsPage`, `ContextsPage`, the search pill and New button, `matching`, `FEW_CONTEXTS` | `HomePages.kt` |
  | `HomeViewModel.createContext` (new) | `HomeViewModel.kt` |

- **Material 3 1.5.0:** nothing new. The toggle is hand-built: the handoff's is a track with a sliding pill, and Material's connected `ButtonGroup` has gaps between separate buttons. `HorizontalPager` and `rememberPagerState` are foundation's. `SyncDotButton` went (only Home used it); `SyncDot` takes a size.
- **Layout.** Home has its own `Scaffold` with no top bar: the header is content. Header, tiles and toggle are fixed and only the pager's pages scroll, each a `LazyColumn` under its search row. The pager state, both searches (`rememberTextFieldState`) and both columns' scroll are saveable and hoisted, so coming back keeps the page, the search text and the scroll. A window at least 600 dp wide and wider than tall (a phone in landscape) puts the header, tiles and toggle in a left column (45 %, at most 420 dp, scrollable) and the pager beside it; stacked, the pager would get no room. A short *narrow* window (split screen) still stacks and leaves the pager little room.
- **The header.** "BackLog" in `headlineLargeEmphasized`, then the sync line: an 8 dp `SyncDot` and the Mac's words ("Up to date", "Syncing…", "Sync paused", "Waiting to sync"), not the handoff's "Synced". The dot keeps the spec's amber for a failure, not the handoff's error colour. It shows only once the phone is paired, as the old dot did (`SyncTest` checks that), and taps through to Settings › Sync; TalkBack reads "Sync: Up to date". Calendar, Search and Settings are `onSurfaceVariant` icon buttons.
- **Tiles:** 128 dp minimum, equal height (`IntrinsicSize.Min`), Today on `primaryContainer` with a round `primary` badge, Planned on `tertiaryContainer` with a rounded-square `tertiary` badge, the count in `displaySmallEmphasized` (40 sp). Their TalkBack labels are unchanged ("Today, 2 tasks").
- **The toggle.** The pill's offset follows `currentPage + currentPageOffsetFraction` in the layout phase, and the labels' and badges' colours blend by the same fraction, so a swipe and a tap look the same. Each side is a `selectable` with `Role.Tab`; the counts are lists and contexts, not tasks.
- **Pages.** A 48 dp search pill (`TextFieldState`, keyboard key Search hides the keyboard, × clears) and a 48 dp New button (16 dp corners). Search keeps names that contain the text, ignoring case; the Contexts page ignores a leading `@`. Nothing matching says "No lists match “x”." Rows are 60 dp minimum: badge, 17 sp name, and the `CountBadge` (hidden at 0, as before; TalkBack reads "5 tasks").
  - **Lists** keep drag to reorder, the long-press menu (Edit list, Delete list) and TalkBack's actions. While the search has text, a long press only opens the menu and Move up/down are gone: the rows shown aren't all the lists. Lifted, a row takes `surfaceContainerHigh` and a 6 dp shadow, as task rows do.
  - **Contexts:** the badge, the name over "Across all lists", the count; a tap opens the context. The hint shows under them while there are at most 3 (`FEW_CONTEXTS`) and nothing is typed. **New context** asks for a name (a leading `@` dropped), makes it with `ContextRepository.create` and opens its screen; a name that exists, ignoring case, opens that context instead of failing. Renaming and deleting stay in Settings.
- **FAB:** the medium one (`QuickAddButton(medium = true)`), and the pages leave `MEDIUM_BUTTON_SPACE` under the last row, or the keyboard's height while it's up.
- **View model:** `createContext` is the one addition. Nothing in the shared module changed.
- **Tests that changed** (structure, no check dropped): Home's New list is an icon now, so `AppHarness.onHome()`/`newListButton()` find it by description, replacing `isShown("New list")` in six classes. Home has a text field now, so `AppTest`'s list editor field is `hasText("Name")` and `QuickAddTest`'s is the one described "New task". `AppTest.showsCounts`, `QuickAddTest.eachScreenSuppliesItsDefaults` and `TaskScreensTest.aContextShowsItsTasksFromEveryList` tap Contexts before a context. The pager keeps the neighbouring page composed off screen, so `HomeTest` checks what's *displayed*, not what exists.
- **Previews:** Lists dark (the handoff's data), Contexts dark, Lists light, Contexts black, 1.3× text, no lists and not paired (the Inbox alone), no contexts, 300 lists, 20 contexts, a search that matches nothing, and landscape (844 × 390). `PreviewsTest` draws all eleven; a preview wider than the screen is drawn at a lower density so it gets its whole width.
- **Evidence, 14 Dec 2026.**
  - `:androidApp:testDebugUnitTest`: 72 pass. `lintDebug`: 0 errors, and the 1 known warning for the missing icon.
  - `:androidApp:connectedDebugAndroidTest` on API 36: 129 pass (125 before). New `HomeTest` (4): `swipesAndTapsBetweenThePagesAndKeepsThePage` (swipe both ways, tap both tabs, each time checking the page shown and the tabs' selected state, then into a context and Back to the same page), `searchesEachPage` (lists by name, nothing matching, ×, contexts with `@`, the hint hidden while searching, each page keeping its own search), `reordersAListButNotWhileSearching`, and `makesAContextAndOpensIt` (also a taken name in another case). `PreviewsTest` draws eleven new previews.
  - No `Color(0x…)` outside `ui/theme/`. The shared module, sync and quick-add parsing are untouched.
  - **Screenshots** on the API 36 emulator at 390 dp (density 443), BackLog's own colours, seeded with the handoff's lists and context through a throwaway instrumented class (not committed), app data cleared afterwards: both tabs in dark, light and black, Lists at 1.3× text, landscape, and wallpaper colours. Dark Lists next to the handoff's `home-lists-tab.png` matches its layout, sizes and colours: header, 128 dp tiles, the 56 dp toggle, the search row, 60 dp rows with 3 dp gaps, the 80 dp button. What differs: no sync line on the emulator, which isn't paired (the previews show it, "Up to date"). Contexts matches `home-contexts-tab.png`, hint included. At 1.3× nothing clips.
  - Not tried on your phone, and not on API 31.

---

The Mac redesign tasks (5.10–5.14) share these rules:
- Read [HANDOFF.md](../design/mac-redesign/HANDOFF.md), and the screen's `designs/*.html` for exact sizes. D43 overrides the handoff where they disagree. The mockups draw glass by hand; use the system's materials instead.
- Check every Liquid Glass API against the SDK in Xcode 27.2 before using it, and say in the commit where one didn't fit.
- Don't change the data layer, sync or quick-add parsing. The exception is 5.13's move of `TaskFilter` into `shared`. A value a screen needs that its model doesn't expose yet goes in the model, and the Notes say so.
- Keep every behaviour the screen has today: the main window keys, the palette, drag to reorder, context menus, Undo, the menu bar window. Every action has a menu item with its key (D43), and works with Full Keyboard Access on. Change tests only where text or structure changed, never to drop a check.
- Every **Done when** includes:
  - screenshots in a scratch profile (`BACKLOG_PROFILE=uitest`) next to the handoff's screenshot, in dark and light, with sample data like the handoff's;
  - SwiftUI previews with fake data. If Xcode's canvas can't load the static Kotlin framework, the Notes say so, and a hosted test renders each preview to a PNG in both appearances instead;
  - the Mac app tests passing, and `:shared:allTests :shared:testAndroidHostTest` when `shared` changed;
  - no hex colours outside the list colour mapping.

---

### 5.10 Mac redesign A: platform, colours and shared components
**Depends on:** 5.1 · **Spec:** Mac app; Visual design and animation › Shared tokens · **Decisions:** D43, D33 · **Design:** Ground rules; Shared visual language; Shared components

**Build**
- The deployment target goes to macOS 26 in `project.yml` (D43). Remove any `#available` checks it makes dead.
- The list colour mapping and the purple for contexts (D43), wherever the app draws a list or context colour today: sidebar, rows, chips, calendar, quick-add, menu bar window.
- The shared components, each with previews: `StatusGlyph(category, size)` (16 pt in rows, 20 pt in the inspector), `MetaChip`, `ListIcon`, a `FlowLayout` that wraps, and `PropertyTile`.
- The preview harness: fake lists, statuses (2 and 10+), contexts and tasks, for this and later tasks.

**Done when**
- The shared rules above hold. Previews show every glyph and chip tint, in both appearances.
- The app builds and runs on macOS 26 as before; the Release copy in `/Applications` is updated at the end.

**Notes:**
- **Where things are:** `macApp/BackLog/`.

  | Item | File |
  | --- | --- |
  | `StatusGlyph(category:size:tint:)`, sizes `.chip` 12, `.row` 16, `.inspector` 20; its shapes `GlyphRing`, `GlyphHalf`, `GlyphPause`, `GlyphDisc`, `GlyphTick`, `GlyphCross` | `Components/StatusGlyph.swift` |
  | `MetaChip` and its kinds (`.status`, `.due`, `.context`, `.reminder`, `.progress`, `.priority`, `.list`), `Color.context`, `Color.chipText` | `Components/MetaChip.swift` |
  | `ListIcon(colorKey:symbol:)` and `ListIcon(list:)` | `Components/ListIcon.swift` |
  | `FlowLayout` and its pure `arrange`, now also quick-add's and the context editor's | `Components/FlowLayout.swift` |
  | `PropertyTile(icon:value:label:tint:onClear:action:)` | `Components/PropertyTile.swift` |
  | `ListColor.color` (system colours) and `ListColor.fillOpacity` (0.22) | `Lists/ListStyle.swift` |
  | `PreviewData` (values), `PreviewAppearances` (light and dark side by side) | `Previews/PreviewData.swift` |
  | `PreviewModels.make()` and `WithPreviewModels { models in … }` (a seeded database behind real `ReadyModels`) | `Previews/PreviewModels.swift` |

- **Platform.** `project.yml` targets macOS 26.0. The three `#available` checks went (the title icon's glass, the hard scroll edge, Writing Tools in the quick-add field). The bump surfaced one deprecation, `Text + Text` in Sync settings, now an interpolation. The asset catalog held only the list colours, so it went with them.
- **Colours.** `ListColor.color` returns the D43 system colours, so every place that already drew a list's colour (sidebar, rows, checkboxes, calendar, quick-add's chips and tokens, menu bar window, palette, search, list editor) follows without further edits. `Color.context` is `.purple` and replaces quick-add's indigo everywhere a context is drawn. Quick-add's repeat token was purple, so it's now cyan; 5.14 restyles the tokens anyway.
- **Status categories** (`StatusChip.swift`): Cancelled's tint is red, as the handoff has it (it was grey). Menus can't show SwiftUI shapes, so `StatusCategory.symbol` stays for them, now the SF Symbols closest to the glyphs: `circle.righthalf.filled` (the glyph fills the right half, like Android's) and the filled check and cross.
- **`StatusGlyph`** draws on a 24-unit grid: the ring is 2.4 units (1.6 pt in a row, 2 pt in the inspector, as the mockup). Done and Cancelled are D41's filled discs, not the handoff's outlined check, with the tick or cross cut out (`destinationOut` in a compositing group), so on a selected row the accent shows through. Rows pass the list's colour as `tint` (the spec's checkbox); the filter passes none and gets the category's colour. The tick is drawn left to right, so 5.3 can `trim` it in.
- **`MetaChip`**: 20 pt, 6 pt corners, 11 pt tabular figures. A tinted chip's fill is the tint at 0.22. In dark mode its text is the tint mixed 40 % toward white, as the mockup's `#8EC5FF` on blue is; without that, blue on dark blue was hard to read. An Open status, whose colour is grey, gets a plain chip, as does any status on a closed task. Priority shows quick-add's marks as the icon and the name as text ("!!! High" in orange; Medium and Low plain), not the handoff's "!! High", because `!!` is Medium in quick-add.
- **`FlowLayout`**: quick-add already had one. They're merged, keeping its behaviour (it takes the offered width, and offers each chip the whole width so a long one truncates), plus `lineSpacing` and vertical centring on a line. `ContextEditor` and `QuickAddView` use it unchanged.
- **`PropertyTile`**: a nil `tint` means unset (quinary fill, secondary text). The × is a separate button over the tile, not inside its label, so both are keyboard stops. 5.12 wires the actions.
- **Preview harness.** `PreviewData` has a list in each of the eight colours (Inbox first), 12 statuses in category order (the nine seeds plus SOMEDAY, REVIEW, PARKED) with `twoStatuses` and `defaultStatuses` subsets, 12 contexts, and the mockup's Inbox rows. `PreviewModels.make()` writes the same into a new database in the temporary directory: Work uses all 12 statuses, Personal only TODO and DONE, the Inbox the default set plus WAITING; it opens on the Inbox. Use `#Preview { WithPreviewModels { MainView(models: $0) } }` for screens (5.11 onwards). All of it is `#if DEBUG`.
- **Each `#Preview` shows a named gallery view** (`StatusGlyphGallery`, …), so `ComponentsTests.previewsDrawInBothAppearances` can render them with `ImageRenderer`. To look at them: `TEST_RUNNER_BACKLOG_PREVIEWS=1 xcodebuild … test -only-testing:BackLogTests/ComponentsTests` saves PNGs to `~/Library/Containers/com.backlog.app/Data/tmp/BackLogPreviews/` (xcodebuild passes only `TEST_RUNNER_`-prefixed variables, and the sandboxed host can write only in its container).
- **Evidence, 14 Dec 2026.**
  - `xcodebuild … test`: 209 pass in 27 suites. New: `ComponentsTests` (9, with 5 preview cases): the colour mapping and context purple, the category tints and symbols, each glyph's shape read from its pixels (the tick and cross are cut out), three `FlowLayout.arrange` cases, the previews drawing light on the left and dark on the right, the fake data's coverage, and `PreviewModels` seeding (12 and 2 statuses, contexts, fields, sub-tasks, a cancelled task).
  - The five previews' PNGs, checked by eye in both appearances: every glyph at 12, 16, 20 and 48 pt, in a list colour and on a selected row; every chip tint (today, overdue, plain, context, High, Active, Stalled, Open, closed, selected); the eight list colours and purple with their fills; the status chips wrapping with 12 statuses; the tiles set and unset.
  - The Debug build launches on macOS 26.2 in the scratch profile and looks as before, with the Inbox in system blue.
  - Not done: opening the previews in Xcode's canvas (no CLI). They compile in the Debug build; `ImageRenderer` draws the same views.
  - The shared module, sync and quick-add parsing are untouched.

---

### 5.11 Mac redesign B: main window
**Depends on:** 5.10 · **Spec:** Mac app › Main window · **Decisions:** D43, D31, D33 · **Design:** Screen specs › 1. Main window (sidebar, toolbar, content)

**Build**
- Sidebar: the Today and Planned tiles (count, selected state), the Lists | Contexts picker, a search field once a section has more than 15 rows, rows with icon, name and count, and a bottom bar with New List or New Context and the sync line. The Calendar row moves to the toolbar (D43).
- Toolbar: one glass group with Filter (disabled until 5.13) and Calendar, the search field (⌘F) and the inspector toggle (⌘I).
- Content: the title (list icon and name, 28 pt bold) with "N open · M done", 40 pt rows rebuilt on 5.10's components (chips right-aligned, in the handoff's order), the selected row's style, the add row with its muted syntax hint (⌘N focuses it), and the Completed disclosure.
- Planned and Today: date sections with counts, and each row's list as an icon and name under its title. Context views, search and the menu bar window take the new rows.

**Done when**
- The shared rules above hold. The sidebar stays usable with 300 lists and 50 contexts.
- Previews cover the window with a list, with Planned, and with an empty list.

**Notes:**
- **Where things are:** `macApp/BackLog/`.

  | Item | File |
  | --- | --- |
  | `SidebarView`: `SmartTiles`/`SmartTile`, the Lists \| Contexts picker (`NavigationModel.sidebarSection`), `SidebarFilter` (the search, `searchThreshold` 15), `SidebarRow`, the bottom bar | `Sidebar/SidebarView.swift` |
  | The toolbar (Filter, Calendar, `ToolbarSearchField`), `titleInContent`, `NewContextSheet`, the main window previews (`MainWindowPreviewKind`, `PreviewModels.show`, `addMany`) | `App/MainView.swift` |
  | `TitleHeader`, `SectionHeading`, `NoTableHighlight`, the add row's hint, the Completed header | `Tasks/TaskListView.swift` |
  | `TaskRowView`, `RowChips`, `RowListLabel`, `Checkbox` (now a `StatusGlyph`), `DueChip`, `ReminderChip`, `RepeatMark`, `PriorityMark` (all `MetaChip`s now) | `Tasks/TaskRowView.swift` |
  | `ReminderLabel` (a row's reminder text) | `Tasks/DueLabel.swift` |
  | `ContextsModel.isCreating`, `startCreating()`, `create(named:)` | `Contexts/ContextsModel.swift` |
  | `MainWindowTests` | `BackLogTests/` |

- **Sidebar.** A `VStack`: the tiles, the segmented picker, the search field once the section shown has more than 15 rows, the `List`, then the bottom bar. The bar sits under the list, not in a `safeAreaInset`: in the split view's sidebar column the list ignored the inset and its rows ran under the bar (seen with 300 lists). The tiles are buttons running `.go(…)` (so they also end search), 62 pt, 14 pt corners, Today `.blue` and Planned `.purple` at 0.22, the shown one at 0.38 with a 1.5 pt edge; `ViewIcon.today`/`.planned` took those colours, so the titles match. Choosing a list or a context anywhere (a chip, the palette, ⌘4) flips the picker to its side, and switching clears the search. The search keeps names containing the text (`localizedStandardContains`, so case and accents are ignored); contexts ignore a leading `@`. Drag to reorder lists is off while it has text. Rows keep the system `Label` and `.badge` (count hidden at 0, as before). The calendar row went; ⌘3 and the toolbar open it.
- **New Context.** New: the bar's "+ New Context" on the Contexts side, File › New Context… and the palette (`Command.newContext`, no key). A sheet asks for the name; `create(named:)` drops a leading `@`, opens an existing context with that name ignoring case, or makes one (undoable as "New Context") and opens it, as Android's Home does.
- **Sync line.** `SyncDotButton(showsWords:)`: the dot and `SyncStatusLabel.title(of:)` ("Up to date", "Syncing…", "Sync paused" in amber, "Waiting to sync"), with the last sync time as the tooltip. Still shown only once paired, so the scratch screenshots don't have it.
- **Toolbar.** A `ToolbarItemGroup` of Filter (`line.3.horizontal.decrease`, disabled until 5.13) and Calendar, a fixed `ToolbarSpacer`, the search field, another fixed spacer, then the inspector's own toggle. On the four task views the title moves into the content and `.toolbar(removing: .title)` drops it from the bar; a flexible `ToolbarSpacer` then keeps the items at the trailing edge (without it they went to the leading edge). Search and the calendar keep the bar's title and icon.
- **Search field.** `.searchable` doesn't let Up and Down move the results from the field, which 2.3's search does, so the field is a plain `TextField` in a `ToolbarItem` (which gets the glass). ⌘F (`focusRequest`) or a click opens search; it shows the query only while search is open, which keeps "the query stays for next time". Up/Down, Return and Escape do what the old field in `SearchView` did, and × closes search. `SearchView` lost its own field and Done button.
- **Selection.** SwiftUI has no way to restyle a `List`'s selection on the Mac (checked in the 27.2 SDK). `NoTableHighlight`, a probe in the title row, finds the `NSTableView` above it and sets `selectionHighlightStyle = .none`; selection, keys, drags and the context menu are the table's as before. `TaskRowView` draws the handoff's style (accent at 0.16, 1 pt accent edge at 0.35, 10 pt corners) from `navigation.selectedTaskId`, and its content sets `backgroundProminence` back to `.standard`, so glyphs and chips keep their colours on it. Search's list keeps the system highlight.
- **Rows.** 40 pt minimum (`rowHeight()`, also the add fields'), 2 pt apart. The checkbox is `StatusGlyph` in the list's colour, showing the Active and Stalled shapes (`Checkbox(category:)`); the inspector and the menu bar window use the same `Checkbox`. Chips are right-aligned in the handoff's table order, with priority and repeat (which the table doesn't place) where the Planned mockup draws them: status, priority, reminder, sub-tasks, contexts (two, then "+N"; a click opens the context), repeat (icon-only chip), due. The handoff's Inbox mockup puts `@home` before `0/1`; the table's order wins. The reminder chip is new on the Mac: an open task's reminder, as the time alone on its due day (or today without a date) and with the day otherwise; one ringing at the due time puts a bell in the due chip instead, as Android does. The title is semibold-ish (`.medium`) when selected, as the mockup. Today, Planned and context rows show their list (`RowListLabel`, 11 pt) under the title.
- **Content.** `TitleHeader` is the list's first row, so it scrolls with the tasks: the view's icon, its name at 28 pt bold, and "6 open · 2 done" (list; done counts cancelled), "Monday, 14 December · 7 open" (Today), "12 tasks across 3 lists" (Planned) or "2 open · across all lists" (context). Today's and Planned's sections are `SectionHeading`s with counts. The end-of-list add field shows `@context +list due:` in monospaced tertiary and ⌘N when closed. "Completed N" is 12 pt. 5.13 puts its quick chips and capsules to the right of `TitleHeader`'s text.
- **Keys.** ⌘N is New Task in File (D43); N still works in the list. Every new control is a button, picker or field, so Full Keyboard Access reaches it. ⌘I, ⌘F, ⌘1–⌘3, S, ⌘⌫ and the rest are unchanged.
- **Previews.** `#Preview`s of the main window on `PreviewModels`: the Inbox with "Hello Test Task." selected and the inspector open, Planned, an empty list (Wishlist), 300 lists, 50 contexts (on `@home`), search and the calendar. `MainWindowTests.previewsDrawInAWindow` opens each in a real `NSWindow` in both appearances and, with `TEST_RUNNER_BACKLOG_PREVIEWS=1`, saves `MainWindow-<kind>-<appearance>.png` beside the components'. `cacheDisplay` doesn't draw the sidebar's glass or its selection, so use the scratch profile for screenshots that need them:
  - **Scratch screenshots.** Debug builds with a profile take `BACKLOG_SEED=preview` (fills an empty database with `PreviewData`) and `BACKLOG_SHOW=<kind>` (opens on that preview's screen). For light mode, pass `--args -NSRequiresAquaSystemAppearance YES` to `open`, which changes only that process. The seed has reminders, so quit the real BackLog first (CLAUDE.md).
- **Model additions:** `ReadyModels.data` (previews add lists through it), `NavigationModel.sidebarSection`, `ContextsModel`'s create, and `SyncStatusLabel.title(of:)`. Nothing in `shared`.
- **Evidence, 14 Dec 2026.**
  - `xcodebuild … test`: 214 pass in 28 suites (209 before). New `MainWindowTests` (5): the previews draw in a window in both appearances; the sidebar search over 300 lists and 50 contexts; New Context (a leading `@`, an existing name in another case, an empty name); ⌘N's and New Context's commands; the reminder chip's text (due day, undated, another day, at the due time, closed). No existing test changed.
  - **Screenshots** in the scratch profile at 1496 × 880 (window), seeded with `PreviewData` (the handoff's Inbox rows), next to the handoff's: the Inbox with the selected row, dark and light, and with the inspector; Planned dark and light; an empty list; 300 lists and 50 contexts (the search field shows, the bar stays under the rows); search; the calendar. They match the handoff's layout, sizes and colours: tiles, picker, 40 pt rows with right-aligned chips, the tinted selected row, the 28 pt title and counts, the add row's hint, Completed, Planned's sections with counts and the list under each title. What differs is planned: Filter is disabled (5.13), no quick chips (5.13), no Group/Sort (D43), the inspector is the old one (5.12), and the sidebar's glass and selection are the system's. Deleted afterwards as CLAUDE.md says, and the real BackLog reopened.
  - Not tried: real key presses and Full Keyboard Access (Accessibility is off here), and the sync line (the scratch profile isn't paired). The Release copy in `/Applications` isn't updated; it can wait for 5.12.
  - No hex colours added. The shared module, sync and quick-add parsing are untouched.

---

### 5.12 Mac redesign C: inspector
**Depends on:** 5.10 · **Spec:** Mac app › Inspector · **Decisions:** D43, D31, D32, D33 · **Design:** Screen specs › 1. Main window (Inspector)

**Build**
- 340 pt wide. Header: the status pop-up button (glyph and name, the list's statuses grouped by category; hidden for sub-tasks and lists that use only TODO and DONE), the list pop-up button and a "…" menu (Move to List, Delete ⌘⌫; no Duplicate, D43).
- The title with its 20 pt glyph as the checkbox, 20 pt bold and editable.
- The 2×2 `PropertyTile`s: Due, Reminder, Priority, Repeat. A click opens a popover with today's editor for that field; × clears it.
- Contexts and Fields: chips, then dashed "+ @context" and "+ key:value" tokens. Top-level tasks only (D31).
- Sub-tasks with the inline add field, and Notes with Edit / Preview.
- A prominent glass "Mark Done ⌘↩" button, which reads "Mark Not Done" for a closed task.

**Done when**
- The shared rules above hold. Previews cover a task with every property set, a task with nothing set, a sub-task, and a list with 10+ statuses.
- Each tile sets and clears its value from the keyboard alone.

**Notes:**
- **Where things are:** `macApp/BackLog/`.

  | Item | File |
  | --- | --- |
  | `InspectorView` (340 pt, `InspectorView.width`), its header (`StatusMenu`, the list pop-up, the "…" menu), `TitleField`, `ParentLink`, the sub-tasks group, `MarkDoneButton`, `InspectorBox`/`InspectorHeading`, `FillingStack`, the previews (`InspectorPreviewKind`, `PreviewModels.show(_:in:)`) | `Inspector/InspectorView.swift` |
  | `PropertyTiles` (the 2×2 grid, `content(of:task:today:)`), `TileEditor` (a tile's popover), `DueSection`, `PrioritySection` | `Inspector/PropertyTiles.swift` |
  | `TagRows`: the Contexts and Fields rows, their chips, the dashed `TagToken`s, `FieldEntry` (`key:value`) | `Inspector/TagSections.swift` |
  | `NotesBox` (Edit / Preview), `NotesLinks` | `Inspector/NotesBox.swift` (was `NotesEditor.swift`) |
  | `FieldWords`: the quick-add words line, now shared by D/R/E/P/M's row popover and the tiles' popovers; `Priority.name` | `Keys/FieldPopover.swift` |
  | `ReadyModels.perform(_:on:)` (Mark Done and Delete) | `Keys/Commands.swift` |
  | `InspectorViewTests` | `BackLogTests/` |

- **Layout.** A fixed header (status, list, "…"), a scroll view, and Mark Done pinned under it. The scroll view's content is a `FillingStack`: a stack at least the panel's height whose Notes group takes the spare height, as the mockup's `flex: 1` does. (A `VStack` in a scroll view is offered no height, so it can't.) Long content scrolls the panel; long notes scroll inside their editor. The inspector column is `min 300, ideal 340, max 560`; it was 420 ideal, wide enough for the old side-by-side notes preview, which Edit / Preview replaces.
- **Header.** Glass `Menu`s (`.buttonStyle(.glass)`). Status shows its 14 pt `StatusGlyph` and name in the category's colour (the chip's dark-mode lightening), and lists the list's statuses in `Section`s by category, the current one ticked; shown only when the list uses more than TODO and DONE, and never for a sub-task (its `statuses` is empty). Choosing one is `TasksModel.setStatus`, as before. The list pop-up ticks the task's list and moves it through `apply(.list…)`, so in a list the selection moves on, as M does; for a sub-task it's disabled ("A sub-task moves with its parent"). "…" has Move to List (the same lists, as a submenu) and Delete. Menu items can't show SwiftUI views, so the status items carry `StatusCategory.symbol`; macOS 26 drew no icon beside the system tick in these toggles, so the names stand alone.
- **No key in the "…" menu.** A `keyboardShortcut` on a menu in a view is checked before the menu bar's, including while a text field is being edited, so ⌘⌫ there would delete the task instead of the text. The menu bar's Delete keeps ⌘⌫ with its text-field handling; the inspector's item is plain "Delete". The same goes for Mark Done: its "⌘↩" is a label, and the key is the menu bar's.
- **⌘↩ (D43).** Task › Complete has ⌘↩ (and the palette shows ⌘↩ for it, not Space; Space still works in the list). Quick-add's fields, the panel's and the add rows', take ⌘↩ first as Add and Show, because a view's key equivalent comes before the menu's: checked in the app, ⌘↩ in the add field added the task and completed nothing. In the title or notes field it completes the task.
- **Mark Done** (`.glassProminent`, full width) runs `perform(.complete, on:)`: the Complete command when the inspector shows the task the commands act on (the selected row, or search's result), so in a list the selection moves on, as Space's does; otherwise (a completed task whose row is hidden, a calendar day's task) the write alone. A closed task reads "Mark Not Done" with an undo arrow, and reopens. Delete works the same way.
- **Title.** `Checkbox` at `StatusGlyph.inspector` (20 pt), in the list's colour with the status's shape, then the 20 pt bold field. A sub-task shows "Sub-task of <parent>" (a link) and nothing else but Mark Done, as before: it has only a title.
- **Tiles.** `PropertyTiles.content` decides each tile's text and tint: Due "Tomorrow" over "Due · 15:00" or "Due · All day" in blue, red once overdue (not when done); Reminder its time over its day in purple (the handoff's; the tile's tooltip says "Rings 30 minutes before" for an offset); Priority its name in orange; Repeat `describe()` in teal, "Repeat · after done" when it counts from completion. Unset: "None"/"Never" over the field's name, the quinary fill. A click (or Space) opens a popover: `FieldWords` at the top, focused, so typing `fri 5pm`, `1h`, `high`, `every mon` or `none` and Return sets or clears it and closes; under it, the inspector's editor from before 5.12 for that field (Due's toggles and pickers, `ReminderSection`, a segmented priority, `RepeatSection` with Custom…). The ×, a separate button, clears it, and hands focus back to its tile (`PropertyTile`'s `@FocusState`): without that, focus fell out of the panel when the × went.
- **Contexts and Fields.** A 58 pt label, then a `FlowLayout` of chips and the dashed token. A context chip (`@home`, purple capsule) shows the context, as on a row; a field chip (`key: value`, monospaced, 6 pt corners) opens `FieldEntry` on it. Each chip's × removes it. "+ @context" opens C's `ContextEditor` in a popover; "+ key:value" opens `FieldEntry`, one line split at the first colon (`time:10:30` is time = 10:30): Return sets it, says when it replaces an existing key's value, and an existing field with its value emptied is removed (D32). The old two-field key/value rows went; their behaviour (keys keep their casing, a change of case replaces) is `TasksModel.setField`'s, unchanged. Chips cap at 240 pt and truncate in the middle.
- **Sub-tasks and Notes** are rounded groups (12 pt, the quinary fill at 0.7). Sub-task rows and the add field are as before. Notes' segmented Edit / Preview is `InspectorModel.notesPreviewing`, kept from task to task for the session; switching to Preview saves typed notes at once. Preview of empty notes says "No notes".
- **Keyboard (Full Keyboard Access).** Tab order in the panel: status, list, "…", checkbox, title, then each tile and its ×, the context chips, their ×s and the token, the field chips and token, the sub-tasks, the add field, Edit / Preview, the notes, Mark Done. From the task list, Ctrl+Tab leaves the list (Tab there is Make Sub-task).
- **Previews.** `InspectorPreviewKind`: every property set ("Prepare the quarterly review" in Work: ONGOING, due tomorrow 15:00 with a reminder 30 minutes before, High, weekly on Thursday, @office and @computer, two fields, three sub-tasks with one done, notes with a link), nothing set ("Read a book" in Personal, TODO + DONE, so no status button), a sub-task, a Work task with 12 statuses, and a done task. `PreviewData`/`PreviewModels` seed the two new tasks. A Debug build with a scratch profile takes `BACKLOG_SHOW=inspector-<kind>` (e.g. `inspector-everything`) beside 5.11's kinds. `cacheDisplay` draws the tiles' and groups' fills blank, so the hosted PNGs show layout only; use the scratch profile for the look.
- **Evidence, 14 Dec 2026.**
  - `xcodebuild … test`: 221 pass in 29 suites (214 before). New `InspectorViewTests` (7, 11 cases): each preview shows its task (every property; nothing and no status button; a sub-task; 12 statuses; done) and draws in a window in both appearances; unset and set tiles' text and tints (en_GB, London), overdue red only while open; the status menu's groups for 12 statuses and for 2; `FieldEntry`'s parsing; Mark Done completes through the command for the selected row and only writes otherwise, then reopens, and Delete; Preview saves typed notes and stays on for the next task. No existing test changed.
  - **Keyboard alone, in the real app** (scratch profile, Debug, Full Keyboard Access on). A temporary Debug-only driver, deleted before the commit, posted `CGEvent` key events with `NSApp.postEvent`, read from a file in the container, and logged the inspector's task after each; screenshots with `screencapture -R`. On "Read a book" (nothing set): Ctrl+Tab twice from the list, Tab to the Due tile, Space, `tomorrow 9am`, Return (due set); Tab Tab, Space, `1h`, Return (reminder at 08:00); `high` (priority); `every mon` (Weekly on Mon). Then each ×, from Tab and Shift+Tab and Space: repeat, priority, reminder and due cleared, with focus back on each tile. `fri` then `none` in the Due popover set and cleared it; Escape closed a popover. On the every-property task the Due popover took `fri 5pm` and its 30-minute reminder followed. The status pop-up opened with Space on a 12-status task, grouped Open, Active, Stalled, Done, Cancelled, and arrows and Return set PARKED; the list pop-up moved a task. "+ @context" took `travel`, "+ key:value" took `size:L`, the chip's popover changed it to `size:XL`, and its × removed it. ⌘↩ completed the selected task and the selection moved on; ⌘↩ in the add field added "Ship it" and completed nothing.
  - **Screenshots** in the scratch profile, dark and light, next to the handoff's: every property, nothing set, a sub-task, 12 statuses with the status menu open, a done task with Mark Not Done, Notes in Preview, the Due and Repeat popovers. They match the mockup's layout, sizes and tints: glass pop-ups, the 20 pt glyph and bold title, tinted tiles with ×, unset tiles in the quinary fill, purple context capsules and dashed tokens, the rounded Sub-tasks and Notes groups with Notes taking the rest, the prominent Mark Done. Differences: the status and list pop-ups sit under the toolbar, not in it, and a done task's title isn't greyed or struck through (the text field ignores those styles; it was so before).
  - The Release build is in `/Applications` (5.10's and 5.11's changes with it) and reopened. `ditto` over the old copy left `Contents/Resources/Assets.car`, from the asset catalog 5.10 removed, so `codesign --verify` failed until it was deleted; the binary matches the build. Scratch profiles were relaunched empty once and deleted.
  - Not tried: VoiceOver. The shared module, sync and quick-add parsing are untouched; no hex colours.


---

### 5.13 Mac redesign D: filter
**Depends on:** 5.11 · **Spec:** none (new) · **Decisions:** D43, D41, D10, D33 · **Design:** Screen specs › 2. Smart list + filter popover

**Build**
- Move `TaskFilter` from `androidApp` into `shared`, with its unit tests, and add the Priority group (D43). Android uses the shared one and its filter sheet gets a Priority group; its tests pass unchanged apart from that.
- The Filter toolbar button (⇧⌘F) opens a glass `.popover` on list screens: Reset; Status, Priority, Due and Context groups (D43); Cancel and "Show N tasks" with a live count. The popover edits a copy.
- The quick status chips beside the title (D41's rule), the removable capsules for active groups, and the filled Filter button. A filter that matches nothing says so and offers to clear it.
- The filter is kept per list in UserDefaults (per profile).

**Done when**
- The shared rules above hold. The Status group works with 2 statuses, with 10+, and is absent for a TODO + DONE list.
- Shared unit tests cover the rules on all three targets, Priority included. A Mac test sets a filter, checks the count against the rows shown, leaves the list and comes back to the same filter, then resets it.
- Android's unit and connected tests pass, and its sheet's screenshot shows the Priority group.

**Notes:**
- **Where things are.**

  | Item | File |
  | --- | --- |
  | `TaskFilter` (now with `priority`, `groups`, `without`, `togglingStatus`/`togglingContext`, `withDue`/`withPriority`), `DueFilter`, `FilterDays`, `FilterGroup`, `filtered`, `shownCount`, `contextChoices`, `ListContents.contextIds`, `groupOf`, `taskMove`/`TaskMove` | `shared/…/com/backlog/model/TaskFilter.kt` (moved from `androidApp/…/ui/lists/`) |
  | Their tests (12, on all three targets) | `shared/src/commonTest/…/model/TaskFilterTest.kt` |
  | `FilterPopover`, `TitleFilterBar` (quick chips and capsules), `QuickStatusChips`, `FilteredEmptyRow`, `ListContents.usesStatuses`/`statusesByCategory`, `FilterPopoverPreviewKind` and its previews | `macApp/BackLog/Tasks/FilterViews.swift` |
  | `TaskListModel.filter`, `shown`, `setFilter`, `shownCount(for:)`, `contextChoices(for:query:)` | `macApp/BackLog/Tasks/TaskListModel.swift` |
  | `AppSettings.listFilters`, `filter(forList:)`, `setFilter(_:forList:)` | `macApp/BackLog/Settings/AppSettings.swift` |
  | `Command.filter` (⇧⌘F) and `.clearFilter`, `ReadyModels.canFilter` | `macApp/BackLog/Keys/Commands.swift` |
  | The toolbar's `FilterButton` and its popover; preview kinds `filterPopover`, `filterManyStatuses`, `filterTwoStatuses`, `filtered`, `filteredToNothing` | `macApp/BackLog/App/MainView.swift` |
  | `FilterTests`; `makeTaskListModel` for tests that build a list model alone | `macApp/BackLogTests/` |

- **Shared.** Everything in Android's `TaskFilter.kt` moved except `filteredCountsLine` (UI text, now in `ListScreen.kt`). `within` takes `List`s, not `Collection`s, which Kotlin/Native doesn't bridge to Swift arrays. `taskMove` is an extension now (`contents.taskMove(id, order)`), so Swift calls it as a method; Android's `ListViewModel` and `TaskRowsTest` call it that way. The Mac uses it for every drop and ⌘↑/⌘↓, not only filtered ones: with nothing hidden it gives what `ListMove` gave.
- **Priority** matches exactly: High is High, not "High or above", and Low isn't unset. `null` is Any; `Priority.NONE` isn't offered but survives if stored. It's stored as `;p=high` after 5.8's text, which still reads as Any. Android's group is Low, Medium and High as `FilterOption` chips, one at a time, like its Due group (no Any chip; clicking the chosen one is Any).
- **The popover** (340 pt, `.popover` from the toolbar button, so ⇧⌘F anchors it there too) edits a copy, as the sheet does: Reset clears the copy, Cancel or Escape leaves the list's filter, "Show N tasks" (Return) applies it. Groups in D43's order:
  - **Status**: `StatusToggle` capsules in a `FlowLayout`, in category order (`statusesByCategory`, the list's own order within a category), each with its 12 pt `StatusGlyph` in the category's colour; chosen ones get the accent fill and edge. "Any" or "N chosen" on the right of the label. Hidden for TODO + DONE lists.
  - **Priority**: a segmented `Picker`, Any, Low, Medium, High, as the handoff draws it.
  - **Due**: Android's four as chips, one at a time. As five segments (Any first) they didn't fit 340 pt, so they're chips; "Any" shows on the label's right when none is chosen.
  - **Context**: a search field and up to 8 more purple chips (`contextChoices`), ticked when chosen, then "N more. Keep typing…" or "No context matches…"; with no contexts, the quick-add hint.
- **Beside the title.** `TitleHeader` takes an accessory: the quick chips (All plus the list's statuses other than TODO and DONE; chosen ones filled with the accent, the glyph white) above a capsule per group that's on ("Status: ONGOING" or "Status: 3 chosen", "Priority: High", "Due: Overdue", "@home"; × takes that group off). A `ViewThatFits` puts them right of the title at their full width, or else under it, where the chips scroll sideways and the capsules wrap: Work's 10 quick chips go under the title at 1496 pt. The handoff's segmented picker by the title can't hold 10 statuses (D43: any number), so they're chips, as on Android.
- **The list.** Rows, counts ("3 of 8 open · 0 of 0 done"), the Completed group and its count, J/K, Space's next selection and the menus all work on `TaskListModel.shown`. A closed status opens the Completed group. Nothing open matching shows `FilteredEmptyRow` ("No tasks match the filter", or "No open tasks…" when completed ones do) with Clear Filter, unless a closed status was asked for and the Completed group answers it. A task opened from search or quick-add that the filter hides is selected and shown in the inspector, and a notice says the filter hides its row.
- **Filter button.** In the toolbar's glass group, on list screens only (`canFilter`: a list shown, search closed); Today, Planned, contexts, the calendar and search have none. While a filter is on it's the icon on an accent capsule (`FilterButtonStyle`), inside the group; VoiceOver hears "Off", "1 group on", "2 groups on". Edit › Filter… (⇧⌘F) and Edit › Clear Filter, both in the palette too.
- **Kept per list** in the profile's UserDefaults, one dictionary under `listFilters` (list id → `encode()`), so a scratch profile has its own. A deleted list's entry stays, as on Android.
- **Model additions:** `DateViewsModel.firstDayOfWeek` and `filterDays` (from `DateViewRepository.firstDayOfWeek`); `TaskListModel` now takes the settings, date views, contexts and navigation; `NavigationModel.showsFilter`. Nothing else in `shared` changed.
- **One behaviour kept by hand:** a drag of a task deleted mid-drag still reaches `reorder`, whose refusal shows the error (`TasksModelTests.aMoveOfATaskDeletedMeanwhileShowsAnError`); `taskMove` alone would have dropped it silently.
- **Evidence, 15 Dec 2026.**
  - `:shared:allTests :shared:testAndroidHostTest`: 451 jvm, 451 Android host, 453 macosArm64, all pass. `TaskFilterTest` (12): Android's 10 rules tests, moved, plus `priorityMatchesExactly` and `aGroupComesOffAlone`; the stored text test also covers `p=`.
  - `xcodebuild … test`: 228 pass in 30 suites (221 before). New `FilterTests` (7, 10 cases): `setsAFilterKeepsItForTheListAndResetsIt` (@home and High on the Inbox, N against the rows shown, the counts line and stored text, J/K's rows, Work and back with the same filter, a new `AppSettings` reading it, then Clear Filter and nothing stored), the Status group for 2, 5 and 12 statuses in category order and a quick chip on and off, a closed status opening Completed, gone statuses and contexts, ⌘↑ among filtered rows with a hidden row kept in place, ⇧⌘F on lists only, and the popover's four previews drawn in both appearances. `MainWindowTests` draws the five new window kinds. `TasksModelTests` builds its list model through `makeTaskListModel` (structure only).
  - `:androidApp:testDebugUnitTest`: 71 pass (the rules tests moved to `shared`; `FilterSheetTest` keeps `packLines`). `lintDebug`: 0 errors, the 1 known warning. `:androidApp:connectedDebugAndroidTest` on API 36: 133 pass, `ListFilterTest` unchanged.
  - **Screenshots** in the scratch profile at 1496 × 880, seeded with `PreviewData`, dark and light, next to the handoff's `planned-filter-popover.png`: the Inbox with Priority: High and the popover open (`filterPopover`), Work's 12 statuses in the popover, Personal's popover without Status, Work filtered (quick chips under the title, three capsules), and Personal filtered to nothing. They match the handoff's popover: title and Reset, the label with "Any", wrapping status chips with glyphs, the segmented priority, the context field and purple chips, Cancel and the prominent "Show N tasks", the filled Filter button. What differs is planned: the list is a list, not Planned (D43: lists only), the Due group (D43), the popover's glass is the system's, and wide quick-chip rows sit under the title. Scratch profile relaunched empty and deleted afterwards; the real BackLog reopened.
  - **Android screenshot** on the API 36 emulator: the Inbox's sheet with High chosen, Priority between Status and Due, the whole sheet fitting without scrolling. App data cleared afterwards.
  - Not tried: real key presses with Full Keyboard Access (Accessibility is off here). With it on, the popover opens with focus on its first status chip (seen in the screenshots), and every control is a button, picker or field. Not tried on your phone or API 31. The Release copy in `/Applications` isn't updated.
  - No hex colours. Sync and quick-add parsing are untouched.

---

### 5.14 Mac redesign E: quick-add panel
**Depends on:** 5.10 · **Spec:** Mac app › Quick-add panel · **Decisions:** D43, D30, D33 · **Design:** Screen specs › 3. Quick add panel

**Build**
- The panel restyled: 26 pt corners, glass, centred on the active screen as now, a 22 pt field with an Open glyph before it.
- Live token colours: `+list` in the list's colour, `due:` in the accent, `!` in orange, `@context` in purple.
- The chips under the field: list, the date with its weekday, priority, and "Status: Todo" only when the list uses more than TODO and DONE (D43). They keep 2.8's behaviour.
- The footer: the syntax hints on the left; ↩ Add, ⌘↩ Add and Show, ⌥↩ Add Another, ⇧↩ New Line and esc on the right. ⌘↩ now also opens the inspector on the new task.
- The add fields in the main window share the editor (2.8), so check they still look right in rows.

**Done when**
- The shared rules above hold. The panel opens and saves as fast as before, from another app.
- Previews cover an empty panel and one with every chip.

**Notes:**
- **Where things are:** `macApp/BackLog/QuickAdd/`.

  | Item | File |
  | --- | --- |
  | `QuickAddView` (the 680 pt glass card), `QuickAddEditor` (glyph, field, chips, status line, shared with the menu bar and the add rows), `QuickAddChipStyle` (`.panel` 24 pt, `.menuBar` 22 pt, `.row` 20 pt), `KeyHints` (the footer), `QuickAddPreviewKind`, `QuickAddPreview` and the `#Preview`s | `QuickAddView.swift` |
  | `QuickAddModel.display` (chips, destination list and starting status from one parse), `destination(of:)`, `startingStatus(in:)` | `QuickAddModel.swift` |
  | `QuickAddChip.dateLabel` ("Tomorrow · Wed, 16 Dec"); priority chips now "High" with the marks as the icon | `QuickAddChip.swift` |
  | `Metrics.panel` (22 pt medium), `Metrics.chips`, token colours (`Tint.color`: dates the accent, priority orange) | `QuickAddField.swift` |
  | The panel's window shadow (`hasShadow`, `invalidateShadow()` as it changes height) | `QuickAddPanel.swift` |
  | `QuickAddViewTests` | `BackLogTests/` |

- **Glass.** `.glassEffect(.regular, in: .rect(cornerRadius: 26))` on the card (checked in the 27.2 SDK's SwiftUICore interface). It samples what's behind the borderless panel, over other apps too. The hand-drawn translucent card, its `NSVisualEffectView` and its 28 pt shadow margin went: the panel is now exactly the card, and the window draws the shadow around the glass's rounded shape, refreshed with `invalidateShadow()` when the panel opens or changes height. The 2.5 open animation is unchanged.
- **Field.** 22 pt medium (the menu bar stays 15 pt, rows the system size). Before it, the Open `StatusGlyph` at the field's size, in the colour of the list the task would go to (the typed `+list`, a list just created from the offer, or the default list); the accent while a just-made list hasn't loaded. Rows keep their plain plus.
- **Token colours.** Each token's text is coloured, with no fill behind it, as the mockup draws them, in the panel, the menu bar and the add rows. `+list` in the list's colour, dates and times in the accent (was blue), priority orange (was red), `@context` purple, repeats cyan, reminders pink, fields brown, warnings orange.
- **Chips.** Still one per token, in text order, with 2.8's pop-in and Backspace behaviour. Each is a rounded rectangle in its token's colour on a 0.22 fill, with dark mode's lightened text (`chipText`), like a row's `MetaChip`; notes are plain. Sizes per surface: the panel's are the handoff's 24 pt with 12 pt text, the menu bar's 22 pt, a row's 20 pt like the rows' own chips. The date says its weekday: "Tomorrow · Wed, 16 Dec" near today, "Sat, 19 Dec" further off, the year when it isn't this one (the comma is the locale's). Priority is "!!! High" with the marks as the icon, as on rows (D43: `!!` is Medium).
- **Status chip.** "Status: TODO", plain, after the token chips, in the panel and the menu bar while there's text and the destination list uses more than TODO and DONE (D43). A new task always starts as TODO (stored as no status), so the chip names the list's TODO. Not in the add rows: they file into the list on screen, whose rows show their statuses. It follows the text: `+personal` takes it away.
- **Footer.** Keycaps then words: `@` context, `+` list, `fri` date, `!` priority on the left; `↩` Add, `⌘↩` Add and Show, `⌥↩` Add Another, `⇧↩` New Line, `esc` on the right. All nine don't fit one line of 640 pt, so a `ViewThatFits` puts the keys on a second line, right-aligned; at 680 pt it always takes two lines. The handoff's `due:` isn't quick-add syntax: `due:fri` is the field `due` with the value `fri` (D32), and parsing stays as it is, so the date's hint is `fri`. 5.11's add row hint said `@context +list due:` and now says `@context +list fri !high`, with a matching tooltip.
- **⌘↩** (Add and Show) already opened the inspector on the new task: `ReadyModels.open` shows it by default, and `QuickAddTests.eachReturnDoesWhatItsModifierSays` checks `showsInspector`. Unchanged.
- **Previews.** `QuickAddPreviewKind`: `empty`, `handoff` ("Exercise +Inbox tomorrow !!!": list, date, High, Status: TODO), `everyChip` (list, date, time, priority, repeat, reminder, a known and a new context, a field, a sub-task, notes and the status, on three lines), `unknownList` (the warning chip and the Create offer) and `noStatuses` (Personal: no Status chip). Each is a `#Preview` on `WithPreviewModels`, light and dark side by side. `QuickAddViewTests` checks each one's chips, list and status and draws it in a window; `TEST_RUNNER_BACKLOG_PREVIEWS=1` saves `QuickAdd-<kind>-<appearance>.png`. Off screen, the glass and the hierarchical fills don't draw and the multi-line field scrolls, so those PNGs show layout only. For the look, a Debug build with a scratch profile takes `BACKLOG_SHOW=quickadd-<kind>`: it types the kind's text into the panel's model and opens the real panel.
- **Model additions:** `QuickAddModel.display`, `destination(of:)`, `startingStatus(in:)` (through `ListsModel.statuses`). Nothing in `shared`.
- **Evidence, 15 Dec 2026.**
  - `xcodebuild … test`: 232 pass in 31 suites (228 before). New `QuickAddViewTests` (4, 8 cases): each preview's chips, list and status, drawn in both appearances; the date label's weekday (en_GB: today, tomorrow, yesterday, 4 days on, next year); the hints' words parse as list, context, date and priority, and `due:fri` as a field; a list made from the offer gives the glyph its colour and the Status chip, and a TODO + DONE list gains the chip when it takes a status. `QuickAddTests.chipsShowWhatEachTokenMeans` now expects "Tomorrow · …" and "High" (text only).
  - **Screenshots** of the real panel in the scratch profile, seeded with `PreviewData`, each kind in dark and light, next to the handoff's `quick-add-panel.png`: 680 pt, 26 pt glass corners with the window's shadow, the 22 pt ring in the list's colour, the 22 pt medium field with coloured tokens and no fills, the 24 pt chips (list with its icon, the date with its weekday, "!!! High" in orange, the plain "Status: TODO"), the edge-to-edge divider, the keycap footer. Differences: the glass is the system's (lighter than the mockup's dark tint over a light or busy backdrop), the footer is two lines, `fri` replaces `due:`, and the High chip says "!!! High" (D43). Also checked: the main window's add row with `Call bank tomorrow 5pm !high @phone +work` (coloured tokens, 20 pt chips matching the rows'), and the menu bar window hosted in an ordinary window (15 pt ring, 22 pt chips, the Status chip).
  - **Speed, from another app** (TextEdit in front): a temporary Debug-only driver, deleted before the commit, opened the panel on a distributed notification, typed `Call bank tomorrow 5pm !high +work` with posted key events and pressed Return. Five runs before and after the restyle: first open (the panel built) 51 → 52 ms until the field had the keyboard, later opens 2.5–2.8 → 2.3–2.8 ms; Return to saved and closed 12–13 → 14–18 ms. TextEdit stayed the frontmost app throughout.
  - Scratch profile relaunched empty and deleted. The Release build is in `/Applications` (`codesign --verify` passes, same binary as the build) and reopened.
  - Not tried: a real press of the hotkey, VoiceOver, Reduce Motion. No hex colours. The shared module, sync and quick-add parsing are untouched.

---

### 5.15 Quick-add: Backspace through a turned-back token
**Depends on:** 5.14 · **Source:** [dogfood.md](dogfood.md) item 16 · **Decisions:** D45, D30

**Build**
- Move the literal-range rules into `shared` (`com.backlog.parse`): how ranges move with an edit, by D45 as revised on 16 Dec. Port the cases in Android's `QuickAddTextTest` and the Mac's `QuickAddTests` to `commonTest`.
- Android's `QuickAddModel` and the Mac's `QuickAddModel` use them, and drop `shifted` and `LiteralRanges.shift`.
- The same on every quick-add field: the Mac's panel, the menu bar and the add rows; Android's sheet, the quick-add window and the calendar's.

**Done when**
- Shared tests cover D45's four rules, including "Something +Personal": Backspace once turns the chip back, then each Backspace deletes one character; deleting back to `+` and typing `Work` gives a `+Work` chip; `+Persomal`, four Backspaces and `n` gives `+Personal`; `+Per`, Backspace, `sonal` gives `+Personal`; `Email +Personal`, Backspace, ` about rent` stays text.
- A Mac test and an Android connected test type that sequence into the real field and count the key presses.
- Existing quick-add tests pass on both apps.

**Notes:**
- **D45 revised before building (16 Dec, your call):** no parsing after a deletion, parsing again after typing. Typing a non-whitespace character on a turned-back word reads it again even if nothing was deleted from it, so `+Per`, Backspace, `sonal` is now a `+Personal` chip, and the "deleted from" mark isn't needed. Whitespace typed at its end keeps it plain, which is how a word such as `+Personal` stays in a title (or `\+Personal`).
- **Where things are:**

  | What | File |
  | --- | --- |
  | `LiteralRanges.edited(ranges, start, end, length, text)` (the rules) and `LiteralRanges.words(text)` | `shared/…/com/backlog/parse/LiteralRanges.kt` |
  | Their tests, and the key-by-key sequences through the parser (a small field in the test that turns chips back as the apps do) | `shared/src/commonTest/…/parse/LiteralRangesTest.kt` |
  | Android: `QuickAddModel.replace` and `prefill` call them; `shifted` is gone | `androidApp/…/ui/quickadd/QuickAddModel.kt`, `QuickAddText.kt` |
  | Mac: `QuickAddModel.update` calls them; `LiteralRanges.shift` is gone, and what's left of the Mac's enum (the text diff) is `TextChange.between` | `macApp/BackLog/QuickAdd/QuickAddModel.swift` |

- **The rules** (`edited`), for each range: an edit at or before its start moves it; one after its end leaves it; a deletion that overlaps shrinks it (dropped when empty); text with a non-whitespace character typed in it, or starting at its end, drops it; whitespace typed at its end leaves it, inside widens it; any other replacement that overlaps drops it. The text after the edit is passed in so the rules can see what was typed. Every quick-add field goes through the two models, so the Mac's panel, menu bar and add rows and Android's sheet, window and calendar all follow them.
- **Shared titles** (Android's share target): the title was one range, so typing a letter at its end would now have freed the whole headline. `prefill` makes a range per word instead (`LiteralRanges.words`), so typing on the last word frees only that word.
- **Mac test in the real field:** `QuickAddTests.KeyedField` hosts a `QuickAddTextView` in a window with `QuickAddField`'s coordinator wired to the model as `QuickAddView` wires it, and sends each key as a `CGEvent` wrapped in an `NSEvent` (Backspace is key code 51, through `deleteBackward`). For that, `Coordinator.textView` is internal now (was `fileprivate`).
- **Checks** (16 Dec 2026):
  - Shared: 462 pass on jvm and the Android host, 464 on macosArm64. New `LiteralRangesTest` (11): the edit rules one by one, a shared title word by word, and the sequences: "Something +Personal" (1 key turns it back, 8 delete one character each with no chip, `Work` makes a `+Work` chip: 13 keys, and one more Backspace turns that back), "Buy Groceries +Persomal" (4 Backspaces and `n`: `+Personal` in 5 keys), `+Per`, Backspace, `sonal` (a chip at each letter), `Email +Personal`, Backspace, ` about rent` (stays text), and a turned-back date read again after deleting and retyping `ow`.
  - Mac `xcodebuild … test`: 246 pass in 32 suites (244 before). New in `QuickAddTests`: `backspaceThroughATurnedBackListThenTypeAnother` (the Something sequence as key events, counting 9 then 13 keys, checking the destination list after each, then saving to Work) and `typingOnATurnedBackWordReadsItAgain` (the typo in 5 keys, and the space case). `literalRangesFollowEdits` went to `shared`; `editsAreReadFromTheTexts` keeps the diff's checks.
  - Android: `testDebugUnitTest` 70 pass (`literalRangesFollowEdits` moved to `shared`); `lintDebug` 0 errors, the 1 known warning. `connectedDebugAndroidTest` on API 36: 135 pass (133 before). New in `QuickAddTest`: `backspaceThroughATurnedBackListThenTypeAnother` (the same sequence with Backspace key presses and one-character inputs, 9 then 13, "Goes to …" after each, saved to Work) and `typingOnATurnedBackWordReadsItAgain`. `backspaceTurnsAChipBackIntoTextThenDeletes` and the share-target tests pass unchanged.

---

### 5.16 Android: Undo only where it helps, and swipe to delete a completed task
**Depends on:** 4.3 · **Source:** [dogfood.md](dogfood.md) items 17 and 25 · **Decisions:** D44, D48, D15

**Build**
- Quick-add in the app saves without a snackbar. When the new task lands where the screen behind the sheet doesn't show it, a message without Undo says where (D44).
- The quick-add window's toast stays as it is.
- A completed task's right-to-left swipe deletes it, with the Undo snackbar (D48).

**Done when**
- Connected tests: adding in a list shows no snackbar; adding from Home, or with `+other` from a list, shows the message with no Undo; deleting a task still offers Undo.
- A connected test swipes a completed task left, sees it and its sub-tasks gone, taps Undo and sees them back; an open task's left swipe still asks to reschedule.
- Existing tests pass.

**Notes:**
- **Which screens show a new task** (`QuickAddScreen` in `ui/quickadd/QuickAddModel.kt`; D44's 5.16 refinement): `Home` none; `OfList(id)` its own; `OfContext` every one, since each gets the context; `Today` due today or before; `Planned` any dated task; `Calendar(selected)` due in the selected day's month. `QuickAddButton(screen, defaults, medium)` sets it on the model with the defaults, and each screen passes its own. The quick-add window has no screen (`screen = null`), so it always says where the task went, as before.
- **The message:** "Added “Swim” to Inbox"; plus ", due Fri 27 Nov" (`DateFormats.weekdayAndDay`, the calendar drop's wording) when Today or the calendar doesn't show the task because of its date; plus ". No list starts with “travel”" for an unknown `+name`, which always gets the message, even on the list it falls back to. No Undo: `Writes.launch` takes `undo = false`, and the app shows a message without Undo as a short snackbar.
- **Not counted:** a list's filter (5.8). A new task the filter hides gets no message. Say if that should change.
- **Swipe to delete (D48):** `TaskRow`'s left action for a completed task is Delete (`ic_delete`, `error`/`onError`), calling `actions.delete`, the menu's Delete, which tombstones the task with its live sub-tasks and shows "Deleted “…”" with Undo. `TaskRow` is the only swiping row, so every screen with swiping rows gets it. Sub-tasks in task details don't swipe. TalkBack already had Delete as an action.
- **Checks** (16 Dec 2026, API 36 emulator):
  - `connectedDebugAndroidTest`: 136 pass (135 before). New in `QuickAddTest`: `addingSaysWhereOnlyWhenTheScreenDoesNotShowTheTask` (from Home, "Added “Buy milk” to Inbox" with no Undo; in Work, no message; `+inbox` from Work, the message with no Undo; `+travel` from Work, filed in Work with "… No list starts with “travel”"). `eachScreenSuppliesItsDefaults` now checks no message in a list, in Today for a task due today and in a context, and ", due …" for `Swim fri` from Today. `anUnknownListIsOfferedAndCreated` checks the message has no Undo. In `TaskScreensTest`, `aCompletedTaskSwipesBackToOpen` (which checked that the left swipe did nothing) became `aCompletedTaskSwipesLeftToDeleteWithItsSubtasksAndRightToOpen`: the left swipe deletes the task and its two sub-tasks (one open, one done), "Deleted “Call bank”" offers Undo, which restores every value; then it swipes right to reopen; and an open task's left swipe still opens Reschedule. Deleting still offers Undo in `deletesAndMovesWithUndo`, unchanged.
  - The no-message checks aren't vacuous: with the old behaviour put back for a run (a message with Undo after every add), 3 `QuickAddTest` tests failed ("no message", "no Undo after adding").
  - `testDebugUnitTest` 70 pass; `lintDebug` 0 errors, the 1 known warning.

---

### 5.17 Mac motion fixes: menu-bar sub-tasks and the strike-through
**Depends on:** 5.3 · **Source:** [dogfood.md](dogfood.md) items 23 and 24 · **Decisions:** D42

**Build**
- Record the jitter first (5.3's Notes say how to stream a window), with a short list and with one at the 420 pt cap, and confirm the cause in item 23's finding.
- Make expanding and collapsing smooth. Likely: change the window's height at once, not animated, and animate only the rows inside it (on collapse, the rows go first, then the window shrinks); hide the scroller unless the list is at its cap.
- Reduce Motion stays instant.
- The strike-through (`StrikeLine` in `Components/Motion.swift`) in the text's greyed colour, not the full foreground (item 24), on task rows and the menu bar. Its sweep is unchanged.

**Done when**
- Screenshots, light and dark, of a completed row before and after: the line is the same grey as its text, as the inspector's system strike-through is.
- A recording, before and after, of expanding and collapsing a task with 3 and with 10 sub-tasks, in a short list and at the cap: the scroller doesn't flicker and the rows don't jump.
- Existing tests pass.

**Notes:**
- **Cause (item 23), confirmed by recording.** Expanding ran inside `withAnimation(Motion.rowChange)`, so the list's `frame(height:)` animated, and SwiftUI's `NSHostingView` animates its window's size with it (`updateAnimatedWindowSize`), resizing the window on every frame. The recording showed three things. The window grew at about 22 fps. The new rows appeared at full height at once, so for those frames they were taller than the list and the scroller showed; in a short list (3 sub-tasks, well under the cap) it flashed on expanding and again after collapsing. And the sub-task rows faded in at their final places while the rows under them slid down through them. At the cap the window doesn't resize, but the rows still slid through each other.
- **The fix.**
  - **Window.** The list's height is a `@State` set in a transaction of its own with animations disabled, so the window changes height in one step. `MenuBarListHeight.change` says when: at once when the list grows (the rows then move into the room), and after `Motion.placementSettle` (450 ms) when it shrinks, so the rows move out first. Stepping to another view and Reduce Motion change it at once. A scoped `.animation(nil) { $0.frame(…) }` isn't enough: the window still animated, because it follows the transaction of the update that changed the size.
  - **Rows.** A task's sub-tasks are one block that unfolds from its row (`Unfolding`, a clipped height from 0 to the rows' height, as an insertion transition), pushing the rows under it down. Collapsing folds it back up: `MenuBarModel.collapsing` keeps the rows, drawn folding, for `placementSettle`, and leaves them out of the list's height at once (`openSubtasks`), so the window shrinks as the fold ends. Expanding again while they fold keeps them. A removal transition didn't work for the fold: the rows under it moved up, but the rows themselves were drawn at full height until they went. `Unfolding` sets no height when fully open; otherwise the transition's resting state, wrapping the fold, held the rows' room open.
  - **Scroller.** `.never` unless the rows are taller than the 420 pt cap, then `.visible`, so it appears when the window jumps rather than partway through the spring.
  - The same rule covers a task closed from a row: it waits its 600 ms, leaves, the rows close up, and then the window shrinks. With the first version (shrinking at once) the row under it was clipped for a few frames.
- **Strike-through (item 24).** `StruckThrough` now sets the grey (`Color.primary.opacity(0.5)`) outside `StrikeLine`, so the line's `.foreground` is the text's grey, as the system's strikethrough is. Task rows and the menu bar both use it.
- **Found, not fixed:** the inspector's completed title and completed sub-tasks are `TextField`s, which draw neither `.strikethrough` nor the `.secondary` style. A done sub-task in the inspector shows in full colour with no line. The finding in item 24 assumed the inspector draws the system's strikethrough; search and the calendar (plain `Text`) do.
- **Evidence:**
  - `xcodebuild … test`: 249 tests pass. New: `theStrikeLineIsTheTextsGrey` (light and dark: the drawn line's colour matches a system strikethrough's and the text's own grey, within 0.03 luminance; it fails on the old order with the line at full white in dark mode); `theListGrowsAtOnceAndShrinksOnceTheRowsHaveMoved` (the height rule, and that 450 ms is within half a point of rest); `rowsFoldingAwayCanBeExpandedAgain`; `expandingShowsSubtasksThatCanBeTicked` now checks the fold, then that the rows go.
  - Recordings, before and after, of expanding and collapsing a task with 3 and with 10 sub-tasks, in a short list (3 tasks) and in one at the cap (13 tasks), dark mode: a ScreenCaptureKit stream of the window at 60 fps, cut into contact sheets. A temporary driver in a Debug build (deleted before the commit) read commands from a file in the app container's `tmp`: the sandbox can't read the scratchpad. The window's height per changed frame, short list with 10 sub-tasks: before 251 → 334 → 400 → 465 → 499 → 514 → 522 → 526 → 528 → 529 → 530 and back down the same way; after 250 → 530 at once, and back to 250 once, about 450 ms after the collapse began. After: no frame with the scroller in the short list, no row drawn over another, and at the cap the rows under the block move with it both ways. Then a task closed from a row (it waits, leaves, the rows close up, the window shrinks), and with `Motion.forcedReduced` on: expanding and collapsing each change in one frame.
  - The real `MenuBarExtra` couldn't be opened from the app either: its status item's button has no action, and `performClick`, a synthesised mouse down and up sent to its window, and the same posted to `NSApp` all do nothing. The recordings host `MenuBarView(app:)` as the content view of a borderless `NSPanel`, which resizes to its content through the same `NSHostingView` path. (As an `NSHostingController` with `.preferredContentSize`, expanding crashed with a layout recursion in `updateAnimatedWindowSize`.)
  - Screenshots, light and dark, before and after, of the completed rows in a list (`BACKLOG_SHOW=inspector-done`): before, the line was white over grey text in dark mode and black in light; after, it is the text's grey. A ticked sub-task in the menu bar and under its task in the list, after, in both.
  - **Checked by you (16 Dec 2026)** in the Release build, in the real menu bar, which the scripted checks couldn't open: expanding a task's sub-tasks no longer stutters or jitters, and a completed task's strike-through is less jarring.
  - `/Applications/BackLog.app` was updated to this Release build.

---

### 5.18 Android: expand sub-tasks in task rows
**Depends on:** 5.7, 5.4 · **Source:** [dogfood.md](dogfood.md) item 19 · **Decisions:** D47, D42

**Build**
- The progress chip expands and collapses a row's sub-tasks (D47), on every screen that shows task rows. The chevron turns, and rows come and go with `animateItem` (D42); with Remove animations, a crossfade.
- Sub-task rows: indented, a checkbox and the title. Ticking one writes at once; tapping one opens its parent's details.
- TalkBack: the chip says "Show sub-tasks" or "Hide sub-tasks" and whether it's expanded.

**Done when**
- Connected tests: expanding shows the sub-tasks in their order, ticking one changes the `N/M` chip, collapsing hides them, and a screen keeps what's open across a rotation.
- Screenshots in light and dark of a list with one task expanded.

**Notes:**
- **Where things are:** `androidApp/…/`.

  | Item | File |
  | --- | --- |
  | `ExpandedTasks` (`graph.expanded`): each screen's expanded task ids, kept for the process | `data/ExpandedTasks.kt` |
  | `Expansions` (ids, checklists, folding), `GroupRow` (a task or a sub-task), `withSubtasks`, `SubtaskRow` | `ui/tasks/Subtasks.kt` |
  | `TaskActionsViewModel(graph, screen)`: `expansions` (each expanded task's `checklist` flow), `toggleExpanded`, `toggleSubtask` | `ui/tasks/TaskActionsViewModel.kt` |
  | `ProgressChip`, the chip as the control; `TaskRow(expanded = …)`; `MetaChip`'s `trailing` slot | `ui/tasks/TaskRow.kt`, `ui/tasks/MetaChip.kt` |
  | Previews `ListExpanded`, `ListExpandedLight` (`PreviewTasks.expanded`) | `ui/lists/ListScreen.kt` |
  | `SubtaskRowsTest` (connected 4, unit 6); `AppHarness.launchToRecreate` and `recreate` | `androidTest/…`, `test/…` |

- **Screens and keys.** A list (`list:<id>`), Today (`today`), Planned (`planned`), a context (`context:<id>`) and the calendar's agenda (`calendar`) pass their key to `TaskActionsViewModel`. Search doesn't expand: its rows are search hits with no progress chip, and a hit can be a sub-task (D47's 5.18 refinement). Expanded ids live in `AppGraph`, not the view model, so they outlast a rotation and a visit to another screen, until the process ends. A task stays in its screen's set when it loses its sub-tasks (`withSubtasks` shows nothing without a `progress`), as on the Mac.
- **Rows.** Each screen builds its group from `tasks.withSubtasks(expansions)`: a task, then its sub-tasks in checklist order, keyed `subtask:<id>`, content type `subtask`. They're rows of the task's segmented group, so `SegmentPosition` and the corners (5.4) include them, and `animateItem` slides the rows under them. In a list, `rows()` applies the reorder order first, then the sub-tasks, and leaves out the lifted row's (`hidden = reorder.draggedKey`); the calendar does the same for a task dragged onto a day. `ReorderState` only moves keys it was given, so sub-task rows sit between peers without taking part; moving up past an expanded task needs the lifted row above that task's own middle.
- **The sub-task row** is 48 dp at least: its 20 dp checkbox glyph centred in a 48 dp target 44 dp in, so the glyph's left edge is under the task's title (58 dp in), then the title in `bodyMedium`, struck through and greyed with the row's sweep (`strikeThrough`, D42). The tick calls `toggleSubtask`: `complete`/`uncomplete` with no snackbar, as `TaskDetailViewModel.toggleSubtask`. A tap opens the parent's details (TalkBack: "Open “Trip”"). No swipe, drag or menu.
- **The chip.** Where `expanded` isn't null, `ProgressChip` adds a 16 dp chevron in the chip's colour, -90° folded, 0° open (`animateFloatAsState`, as the Completed pill). It's its own TalkBack node: "2 of 5 sub-tasks done", state "Collapsed"/"Expanded", a button whose action is "Show sub-tasks"/"Hide sub-tasks". The chip is 26 dp high; Compose widens a small target's touch area to 48 dp, so it isn't padded.
- **Remove animations.** `animateItem` is instant then, so `SubtaskRow` fades itself in (150 ms at full speed, `motionSpeed`). Folding fades the rows out first: `toggleExpanded(fade = true)` marks the task `folding` for `CROSSFADE_MILLIS`, during which its rows are `leaving` and the chip already says Collapsed; a second tap meanwhile keeps them. A row composed while Remove animations is on also fades in when it scrolls into view; prefetching usually composes it before then.
- **Rotation in tests.** `AppHarness.recreate(container)` calls `ActivityScenario.recreate()` and sets the app on the new activity in its `onCreate` (an activity lifecycle callback), as `MainActivity` does. Content set with the rule's `setContent` saves its state under another key, so a test that rotates starts with `launchToRecreate()`, which shows the app the same way. The test clock doesn't drive that content. The rule is now `createAndroidComposeRule<ComponentActivity>()`, which `createComposeRule()` wraps. A rotation of the real app on the emulator kept the open list, as expected.
- **Evidence, 16 Dec 2026.**
  - `:androidApp:testDebugUnitTest`: 76 pass (70 before). New unit `SubtaskRowsTest` (6): rows unchanged with nothing expanded; an expanded task followed by its sub-tasks in order; nothing until the checklist is read, nothing for a task no longer expanded or with no sub-tasks left; a lifted task's left out; folding rows marked `leaving` with the chip collapsed; a row that can't expand (a ghost) shows none. `lintDebug`: 0 errors, the 1 known warning (no app icon). No `Color(0x…)` outside `ui/theme/`.
  - `ANDROID_SERIAL=emulator-5554 :androidApp:connectedDebugAndroidTest` on `BackLog_API_36`: 143 pass (139 before), no existing test changed. New `SubtaskRowsTest`:
    - `expandingShowsTheSubtasksInOrderAndTickingOneChangesTheChip`: the chip says Collapsed and "Show sub-tasks", no sub-tasks shown; a tap shows them under the task in order, before the next task, the glyph's left edge within 1 dp of the task title's; ticking "Book hotel" writes it at once, the chip reads 1 of 3 and the rows stay in place; unticking gives 0 of 3 and no snackbar either way; a tap on the chip hides them.
    - `aSubtaskOpensItsParentAndCantBeSwiped`: swiping a sub-task either way changes nothing and asks nothing; a tap opens Trip's details.
    - `eachScreenKeepsWhatsOpenAcrossARotationAndAVisitElsewhere`: expanded in the Inbox, kept through a recreate; Today has its own set (folded there), kept through a recreate; back in the Inbox after Today, still expanded.
    - `aTaskClosedWithItsSubtasksShowsThemDoneInCompleted`: ticking all three sub-tasks gives 3 of 3; the closed task shows them under it in the Completed group, still expanded.
    - `PreviewsTest` draws `ListExpanded` and `ListExpandedLight` and checks the order "Do laundry", its open sub-tasks, and the chip.
  - Mutation check: with a store per view model instead of the app's, the rotation test fails where it comes back to the Inbox.
  - **Screenshots** on the API 36 emulator, BackLog's own colours, dark and light, seeded through a throwaway instrumented class (not committed, its in-memory database gone with it): the Inbox with "Plan the Goa trip" expanded (1/4, one done and struck through), the next rows under its sub-tasks, and "Do laundry" folded with its chevron pointing right.
  - Not tried on your phone, and not on API 31.

---

### 5.19 Notes and fields on task rows
**Depends on:** 5.7, 5.11 · **Source:** [dogfood.md](dogfood.md) item 20 · **Decisions:** D47, D41, D43

**Build**
- The notes mark and the fields chip on both apps' rows (D47), in the menu bar's rows too.
- A new Material Symbols drawable on Android, from the same source as the others (4.1's Notes).

**Done when**
- Rows with notes, fields, both and neither, in light and dark, on both platforms: Mac previews in `ComponentsTests` or `MainWindowTests`, Android previews in `PreviewsTest`.
- A long row still fits its due chip on the Mac, and wraps as before on Android.

**Notes:**
- **Where things are.**

  | Item | File |
  | --- | --- |
  | `TaskItem.hasNotes` (white space alone doesn't count), `TaskItemTest` | `shared/…/model/Entities.kt`, `commonTest/…/model/TaskItemTest.kt` |
  | `NotesMark`, `FieldsChip` (`spoken`), `RowChips.Fit` and `titleMinWidth` | `macApp/BackLog/Tasks/TaskRowView.swift` |
  | `MetaChip.notes`, `MetaChip.fields(count:)`, both in the gallery | `macApp/BackLog/Components/MetaChip.swift` |
  | The menu bar's row (`MenuBarTaskRow`, now internal so a test can host it) and its `chips(_:)` | `macApp/BackLog/MenuBar/MenuBarView.swift` |
  | `NotesMark`, `FieldsChip`, `spokenFields`; `MetaChip` with empty text draws the icon alone | `androidApp/…/ui/tasks/TaskRow.kt`, `MetaChip.kt` |

- **No new drawable.** The build list asked for one, but `ic_notes` and `ic_sell` were already in `res/drawable` (quick-add's notes and field tokens use them), so the rows use those.
- **What shows** is D47 with its 5.19 refinements in decisions.md: the order, the tag and count, the help tag and spoken labels ("Has notes"; "Fields: ticket, BL-42; room, 4.12"), and why search hits don't get them.
- **A busy Mac row gives way.** Before 5.19 a row with every chip already needed 684 pt (590 pt of chips), more than a 490 pt list (the 720 pt minimum window less the 230 pt sidebar); the due chip went out of view. D47's two chips made it 762 pt. Now `RowChips` is a `ViewThatFits` over `Fit`'s six steps (all; one context and a count; no notes or fields; no reminder, contexts or repeat; status and due; due alone), and the title's column has a 120 pt minimum, so chips drop before the title is cut below that. The menu bar's row uses the same steps for its status, notes, fields, repeat, due and priority, with a 90 pt title. Rows with room show every chip, as before. Android's chips are in a `FlowRow`, so they wrap and nothing drops.
- **Preview data.** On both platforms the Inbox's rows now have fields alone ("Hello Test Task."), notes alone ("Do laundry"), both ("Ship the redesign" on the Mac, the landlord row on Android), neither, and notes of white space alone ("Sync from android"). Android's landlord row got no contexts: with `@home` it would match `ListFilteredToNothing`'s filter.
- **Evidence, 16 Dec 2026.**
  - `:shared:allTests :shared:testAndroidHostTest`: 479 on jvm, 481 on macosArm64 and 479 on the Android host pass, with `TaskItemTest.notesThatAreOnlyWhiteSpaceDontCount` (null, empty, spaces, newlines and tabs, no-break and em spaces don't count; text, a heading and `-` do).
  - `xcodegen generate && xcodebuild -scheme BackLog -destination 'platform=macOS,arch=arm64' test`: 254 tests in 33 suites pass (252 before). New in `MainWindowTests`:
    - `rowsShowNotesAndFields`: on the seeded Inbox, fields alone, notes alone, both, neither and white-space notes; each chip widens the row's chips by its own width plus the 6 pt gap, white-space notes add nothing; the spoken fields.
    - `aLongRowStillFitsItsDueChip`: a row with a long title and every chip. `Fit`'s steps get narrower one by one, the chips take each step when offered just its width, never go below the due chip alone, and show all with room. The whole row is over 700 pt with room and fits 490 pt; the menu bar's row fits 360 pt. Before the steps, this test failed at 762 pt.
  - `MainWindowTests` and `ComponentsTests` draw the Inbox (`MainWindow-list-light/dark.png`) and the chip gallery with the new chips, in light and dark. Checked by eye: the mark and the tag sit between the contexts and the due date, and the white-space row is bare.
  - `:androidApp:assembleDebug :androidApp:testDebugUnitTest :androidApp:lintDebug` pass, lint with only the known `MissingApplicationIcon` warning.
  - `ANDROID_SERIAL=emulator-5554 ./gradlew :androidApp:connectedDebugAndroidTest`: 143 tests pass on `BackLog_API_36`.
  - `PreviewsTest` on the same emulator (run with `am instrument`): the task-row previews (dark, light, black, 1.3× text) have two "Has notes" chips, "Fields: ticket, BL-42" and "Fields: flat, 4B; landlord, Mr Rao". Checked by eye in dark, light and 1.3× text: the chips come last and wrap onto a new line as before.
  - Not checked: the menu bar's steps with a mutation (the main window's were), and the Release copy in `/Applications` isn't updated.

---

### 5.20 Sorting on the Mac
**Depends on:** 1.13, 5.13 · **Source:** [dogfood.md](dogfood.md) item 21 · **Decisions:** D46, D43

**Build**
- A Sort button in the toolbar's capsule beside Filter, on list screens, with a menu: the six sorts and the direction. It shows when a sort other than Manual is on.
- `TaskListModel.shown` applies the sort after the filter; keys, counts and the selection work on the sorted rows.
- With a sort on, rows can't be dragged, and a new task appears where the sort puts it (D46).
- Kept per list in UserDefaults (per profile), next to the filter.

**Done when**
- A Mac test sets each sort on a seeded list and checks the rows' order, leaves the list and comes back to the same sort, and checks drag is off.
- Screenshots in light and dark.

**Notes:**
- **Where things are.**

  | Item | File |
  | --- | --- |
  | `SortButton` (the toolbar's menu, lit with the accent while a sort is on), `SortMenu` (the six sorts, then the two directions, default first), `TaskSort.summary` ("Sort: Title, A–Z") | `macApp/BackLog/Tasks/SortViews.swift` |
  | `TaskListModel.sort`, `setSort`, `canDrag(_:)`; `shown` is `filtered(…).sorted(sort:)` | `macApp/BackLog/Tasks/TaskListModel.swift` |
  | `AppSettings.listSorts`, `sort(forList:)`, `setSort(_:forList:)` | `macApp/BackLog/Settings/AppSettings.swift` |
  | The sort's capsule after the filter's, in `TitleFilterBar` | `macApp/BackLog/Tasks/FilterViews.swift` |
  | ⌘↑/⌘↓ and Tab under a sort (a notice), N at the end | `macApp/BackLog/Keys/Commands.swift` |
  | Preview kinds `sorted` (Inbox, Title A–Z, Completed open) and `sortedAndFiltered` (Work, High, Due date) | `macApp/BackLog/App/MainView.swift` |
  | `SortTests` (3) | `macApp/BackLogTests/SortTests.swift` |

- **The button.** In the toolbar's glass group, right of Filter, on list screens only (`canFilter`). It's a `Menu`: a "Sort By" section of `SortBy`'s six labels with a tick on the one that's on, then, for a sort other than Manual, a "Direction" section with its two `directionLabel`s, the default first ("Newest first", "Oldest first"; "A–Z", "Z–A"; "Soonest first", "Latest first"). Picking a sort starts it in its default direction; picking the one that's on changes nothing. With a sort on, the icon (`arrow.up.arrow.down`) sits on an accent capsule as Filter's does; help and VoiceOver say which ("Sort: Title, A–Z"; value "Title, A–Z" or "Manual"). No menu-bar item or key: D46 asks for neither.
- **Which sort is on** shows as a capsule beside the title, after the filter's ("Sort: Due date, Soonest first"), whose × goes back to Manual. The counts line doesn't change with the sort.
- **The list.** `shown` sorts after the filter, so rows, J/K, Space's next row, the Completed group and the counts all follow it. Sub-tasks stay in manual order under their task.
- **Moving is off under a sort** (D46): task rows get `moveDisabled`; sub-task rows still drag within their checklist, since that order is still the one shown. `move` refuses a task's drop too. ⌘↑/⌘↓ on a task and Tab show a notice ("The list is sorted by title. Choose Manual in Sort to move a task here."), as Tab under a sort would otherwise put the task under the one above it in manual order, which may not be the row above. N with a row selected opens the field at the end instead of under the row; the new task takes the manual end and shows where the sort puts it.
- **Kept per list** in the profile's UserDefaults, a dictionary under `listSorts` (list id → `encode()`) next to `listFilters`. Manual removes the entry.
- **Evidence, 16 Dec 2026.**
  - `xcodegen generate && xcodebuild -scheme BackLog -destination 'platform=macOS,arch=arm64' test`: 252 tests in 33 suites pass (249 before). `SortTests`:
    - `eachSortOrdersTheListAndIsKeptForIt`: a list seeded with tasks made, edited, closed and reopened 5 ms apart, so each date sort has one answer, with accents and case in the titles and two tasks due the same day (all-day and 9:00). All six sorts in both directions are checked against hand-written orders for the open rows, the Completed group and J/K's rows; then Title Z–A is stored as `title:desc`, the Inbox has none, coming back gives Z–A again, a new `AppSettings` reads it, and Manual removes it.
    - `theSortOrdersWhatTheFilterKeeps`: Overdue keeps two rows, Title Z–A orders them, and the counts stay "2 of 5 open · 0 of 2 done".
    - `dragIsOffUnderASort`: every row drags in manual order; under Title, task rows don't and sub-task rows do; a drop that got through writes nothing; ⌘↑ and Tab show the notice and change nothing; N opens the end field; a new task "avocado" takes the manual end and shows second, by title; back to Manual, rows drag again.
  - Mutation check: without the sort in `shown`, `eachSortOrdersTheListAndIsKeptForIt` fails on every sort but Manual.
  - `MainWindowTests` draws the two new window kinds.
  - **Screenshots** in the scratch profile (1200 × 760 window), seeded with `PreviewData`, dark and light: the Inbox by Title A–Z with the Sort menu open (ticks on Title and A–Z), and Work filtered to High and sorted by Due date (both capsules, both buttons lit). For the open menu, a temporary Debug hook (not committed) posted a click on the button with `NSApp.postEvent`; posting Down ×6 and Return into the open menu (on a `.common`-mode timer, as the menu tracks) picked Due date, and the list showed it, overdue first and the undated tasks last. Switching sorts at runtime seven times redrew the rows in each order. Once, on the first seeded launch, the window kept the manual order under Title A–Z; four later launches, seeded and not, didn't repeat it, so it's noted, not fixed. Scratch profile relaunched empty and deleted afterwards; the real BackLog reopened.
  - Not tried: Full Keyboard Access on the toolbar menu (Accessibility is off here). The Release copy in `/Applications` isn't updated.

---

### 5.21 Sorting on Android
**Depends on:** 1.13, 5.8 · **Source:** [dogfood.md](dogfood.md) item 21 · **Decisions:** D46, D41

**Build**
- The Sort action in a list's top bar (the handoff's place), opening a menu or sheet with the six sorts and the direction.
- The list screen applies the sort after the filter, the Completed group included. With a sort on, long-press drag is off and the screen says which sort is on.
- Kept per list in the app's settings, next to the filter.

**Done when**
- Connected tests: each sort orders a seeded list, the sort survives leaving the list, and drag is off under a sort.
- Screenshots in light and dark.

**Notes:**
- **Where things are:** `androidApp/…/ui/lists/`.

  | Item | File |
  | --- | --- |
  | `SortButton` (the top bar's button, filled with `secondaryContainer` while a sort is on), `SortMenu` (the six sorts, then the two directions), `SortChip` ("Sort: Title, A–Z", tap for Manual), `TaskSort.words`, previews `SortMenuDark/Light/Black` | `SortMenu.kt` |
  | `ListState.sort`; `shown` is `filtered(filter, days).sorted(sort)`; `setSort`; `moveTask` refuses a drop under a sort | `ListViewModel.kt` |
  | The button between Filter and More, the chip after the quick chips, rows without `reorder` under a sort; previews `ListSorted`, `ListFilteredAndSorted` | `ListScreen.kt` |
  | `AppSettings.listSorts` and `setListSort`: one `listSort.<list id>` preference per list, as `TaskSort.encode()` | `data/AppSettings.kt` |
  | `ListSortTest` (3) | `androidTest/…/ListSortTest.kt` |
  | `ic_sort` (Material Symbols Rounded `sort`, the handoff's three lines) | `res/drawable/` |

- **The button** sits between Filter and More, the handoff's place. It opens Material 3 1.5's expressive grouped menu (`DropdownMenuPopup`, `DropdownMenuGroup`, `SelectableDropdownMenuItem`, `@ExperimentalMaterial3ExpressiveApi`; parameter names checked with `javap`): a "Sort by" group with `SortBy`'s six labels, then, for any sort but Manual, a "Direction" group with its two `directionLabel`s, the default first. The chosen ones are ticked on `secondaryContainer`, as the filter's chosen options; Material's default there is the tertiary container, which in BackLog's own scheme reads as a context's purple. Picking a sort starts it in its default direction, picking the one that's on keeps its direction, and every pick closes the menu, as on the Mac. TalkBack hears the button's state as "Manual" or "Title, A–Z". The button is in a `Box` of its own, so the menu opens under it rather than at the end of the bar.
- **Which sort is on** shows as a chip under the title block, after the quick status chips: the sort icon, "Sort: Due date, Soonest first" and a ×, on `secondaryContainer`. A tap goes back to Manual, as the Mac capsule's × does. The counts line doesn't change with the sort.
- **The list.** `ListState.shown` sorts after the filter, so both groups follow it, the Completed group included; Undo, the linger (5.4) and the all clear work on the sorted rows unchanged. Under a sort, rows get no `RowReorder`: a long press opens the row's menu (as Home's search does, 5.9), TalkBack has no Move up and Move down, and `moveTask` refuses a drop anyway. A new task takes the manual end (the repository already does) and shows where the sort puts it.
- **Kept per list** in the app's settings, next to the filter. Manual removes the preference. As with filters, a deleted list's sort stays behind, unread.
- **A test fixed from 1.13:** `TaskScreensTest.swipingRightCompletesAndUndoRestoresEverything` compared whole `ListContents` before and after an Undo. Since 1.13 that includes `times`, and an Undo is an edit, so Modified moves on and the test timed out. It now compares without `times`. 1.13 ran no connected tests, which is how it slipped by.
- **Evidence, 16 Dec 2026.**
  - `:androidApp:testDebugUnitTest`: 70 pass. `lintDebug`: 0 errors, the 1 known warning (no app icon).
  - `ANDROID_SERIAL=emulator-5554 :androidApp:connectedDebugAndroidTest` on `BackLog_API_36`: 139 tests. The first full run failed only the Undo test above; after the fix `TaskScreensTest` passes (15), and `ListSortTest` and `PreviewsTest` pass again after the last change. `ListSortTest`:
    - `eachSortOrdersTheListAndIsKeptForIt`: four open tasks made a second apart on the test clock, then a note, a status and a note, so each date sort has one answer; titles with case and an accent (`éclair`); two due the same day, all-day and 9:00. All five sorts in both directions are picked from the menu and checked against hand-written orders of the rows on screen, the Completed group in each default direction, plus the chip's text and the button's state. Then Title Z–A is stored as `title:desc`, Back to Home and in again keeps it, the chip goes back to Manual and removes it, and so does Manual in the menu.
    - `theSortOrdersWhatTheFilterKeeps`: Title A–Z, then a TODO-only filter keeps three rows in title order, counts "3 of 4 open · 0 of 2 done".
    - `dragIsOffUnderASort`: in manual order a drag moves a row and rows have Move up/down; under Title a long-press drag opens the row's menu and moves nothing (on screen or in `sort_key`), and the actions are gone; a new task "Avocado" takes the manual end and shows first; back to Manual, the actions return.
  - `PreviewsTest` draws five new previews and checks `ListSorted`'s open rows are A–Z.
  - Mutation checks: without `.sorted(sort)` in `ListState.shown` all three `ListSortTest`s fail; with drag left on under a sort, `dragIsOffUnderASort` fails.
  - **Screenshots** on the API 36 emulator, BackLog's own colours, dark and light, seeded through a throwaway instrumented class (not committed), app data cleared afterwards: the Inbox in manual order with the menu open (one group, Manual ticked), by Title A–Z with the menu open (both groups), and by Due date (overdue, today, tomorrow, Friday, 25 Dec, then the undated task). The first pass showed the menu's ticks in purple, which led to the `secondaryContainer` fix above.
  - Not tried on your phone, and not on API 31.

---

### 5.22 The list setting to delete completed tasks
**Depends on:** 1.14 · **Source:** [dogfood.md](dogfood.md) item 26 · **Decisions:** D49

**Build**
- "Delete completed tasks" in the Mac's sidebar context menu for a list and in Android's list More menu: Never, After a day, After a week, After a month, After a year. A checkmark on the current one.
- Turning it on, or shortening it, asks first when it would delete tasks now, with the count (D49).
- The sweep runs where D49 says: at launch, after a sync, at midnight, and in Android's `SyncWorker` (`AppContainer.syncInBackground()`), followed by a reminder re-plan and a widget refresh there, as CLAUDE.md asks of background work.

**Done when**
- A Mac test and an Android connected test set the setting on a list with old and new completed tasks, move the clock (`clockOffset` on Android), and see only the old ones go.
- The setting syncs: set on the Mac, seen on the phone (or between two `synctest device`s, against `wrangler dev`).

**Notes:**
- **Where things are.**

  | Item | File |
  | --- | --- |
  | Mac: `CompletedSweep` (`ReadyModels.completedSweep`): `start()` sweeps when the date emits (at once, then each midnight), `sweep()` logs and never throws | `macApp/BackLog/Lists/CompletedSweep.swift` |
  | Mac: `ListsModel.chooseClearCompleted(_:for:)`, `pendingClearing`, `confirmClearing(_:)`; `ClearCompletedRequest` (the dialog's words); `ClearCompleted.choices`, `.span`, `menuTitle` | `macApp/BackLog/Lists/ListsModel.swift` |
  | Mac: the sidebar list menu's "Delete Completed Tasks" submenu and the confirmation dialog | `macApp/BackLog/Sidebar/SidebarView.swift` |
  | Mac: `SyncModel.onCycle`, run after each cycle that ran | `macApp/BackLog/Sync/SyncModel.swift` |
  | Android: `LocalData.sweepCompleted()` (logs, never throws) | `androidApp/…/data/CompletedSweep.kt` |
  | Android: the sweeps at opening and midnight (`currentDate`), with the daily alarm (`handle(Daily)`), and `SyncController(afterCycle = …)` | `androidApp/…/data/AppContainer.kt`, `sync/SyncController.kt` |
  | Android: `ListActionsViewModel.chooseClearCompleted`, `pendingClearing`, `confirmClearing`, `cancelClearing`; `ClearCompletedRequest` and the dialog's words; the dialog in `ListActionsHost` | `androidApp/…/ui/lists/ListActionsViewModel.kt`, `ListActionsHost.kt` |
  | Android: `ListMenu`'s item and `ClearCompletedChoices` | `androidApp/…/ui/lists/ListScreen.kt` |
  | `ic_auto_delete` (Material Symbols Rounded `auto_delete`) | `androidApp/src/main/res/drawable/` |
  | Tests: `ClearCompletedTests` (Mac, 6), `ClearCompletedTest` (Android, 5), `SyncTest.theMacsDeleteCompletedSettingSyncsAndTheBackgroundSyncSweeps` | |

- **The menus.** On the Mac, the sidebar's list menu has a "Delete Completed Tasks" submenu after Edit List…: Never, After a Day, After a Week, After a Month, After a Year (title case, as Mac menus are), a checkmark on the current one. On Android the list's More menu has "Delete completed tasks" with the current choice under it ("Never") and a chevron; tapping it turns the menu into the choices, under a header row with a back arrow, with a check on the current one (TalkBack: radio buttons, selected). Material 3's `DropdownMenu` has no submenus, hence the page. The Inbox has it too (D49). Home's long-press menu for a list doesn't.
- **Asking.** Any choice other than Never first asks `completedToClear(listId, period)`; above 0, a dialog says how many, and only Delete saves. That covers turning it on and shortening it, and also lengthening it when an earlier sweep hasn't run yet: whatever would delete tasks now asks. "Delete completed tasks after a day?" / "3 completed tasks in “Groceries” were completed more than a day ago, and will be deleted now. From then on, completed tasks are deleted a day after they’re completed." / "Delete 3 tasks" (Mac: "Delete 3 Tasks"), destructive. Never and a choice that deletes nothing are saved at once.
- **The sweep runs** (D49 as refined in 5.22):
  - when the database opens and at each midnight: both apps collect `DateViewRepository.currentDate`, which emits when collected and then on each new day;
  - after each sync cycle that ran, even a failed one (a pull may have applied part of a page): the Mac's `SyncModel.onCycle`, Android's `SyncController`'s `afterCycle`, inside `sync()`, so `SyncWorker`'s `syncInBackground()` has swept before its re-plan and widget refresh;
  - on Android, with the daily alarm (`ReminderEvent.Daily`) before its re-plan and widget refresh, since the process is rarely alive at midnight;
  - once a choice is saved, so the tasks the confirmation counted go at once, even on an unpaired device.
  Swept tasks leave the screens through the Flows; Android's reminders and widgets follow the database in a running process, and its background paths call `replan` and `refresh` after.
- **No snackbar, Undo only on the Mac.** Android saves the choice with `writes.launch` and no message: the menu shows it, and an Undo couldn't bring back what the sweep deleted. The Mac's write goes to Edit › Undo as "Delete Completed Tasks Setting", like any list edit; it puts the setting back, not the deleted tasks.
- **Evidence, 16 Dec 2026.**
  - Mac, `xcodegen generate && xcodebuild -scheme BackLog -destination 'platform=macOS,arch=arm64' test`: 260 tests pass, 6 of them new. `ClearCompletedTests`, on a `ManualClock`:
    - `turningItOnAsksWithTheCountThenOnlyOldTasksGoAndTheRestAtMidnight`: "Old" completed at noon on 2 Dec, "New" at noon on the 4th; After a Day asks with a count of 1 and the dialog's words, saves nothing until confirmed, then only "Old" goes. Midnight on the 5th leaves "New" (12 hours short); midnight on the 6th, through `timeChanged()`, takes it.
    - `cancellingTheConfirmationChangesNothing`; `aChoiceThatDeletesNothingNowIsSavedWithoutAsking` (After a Week saves at once, shortening to a day asks, Never saves at once); `theSweepRunsAtLaunch` (a month, 31 days on); `theSweepRunsAfterASyncCycle` (paired with `http://127.0.0.1:9`, so the cycle runs and fails at once, and `onCycle` sweeps); `menuTitles`.
  - Android: `:androidApp:testDebugUnitTest` 76 pass; `lintDebug` 0 errors and the known warning (no app icon). `ANDROID_SERIAL=emulator-5554 :androidApp:connectedDebugAndroidTest` on `BackLog_API_36`: 149 pass, 6 of them new. `ClearCompletedTest`, moving `clockOffset`:
    - `turningItOnAsksWithTheCountThenOnlyTheOldTasksGo`: through the real More menu: Never checked, After a day asks ("Delete 1 task", the full message), nothing saved before Delete, then only "Old" goes; the menu shows "After a day" under the item and checks it in the choices; a day later, `timeChanged()` (the date-changed broadcast) sweeps "New".
    - `cancellingTheConfirmationChangesNothing`, `aChoiceThatDeletesNothingNowIsSavedWithoutAskingAndNeverToo`, `aNewProcessSweepsWhenItOpens`, `theDailyAlarmSweepsBeforeItReturns`.
  - **The setting syncs** (Done when): `SyncTest.theMacsDeleteCompletedSettingSyncsAndTheBackgroundSyncSweeps`, against the in-memory `TestWorker`: the phone's "Old" was completed 8 days ago; a second database standing in for the Mac sets After a week on the Inbox and syncs; a new phone process's `syncInBackground()` returns with the setting read as `WEEK` and "Old" deleted. With 1.14's `theSettingSyncsAndTurnsOffAgain` (sealed, over `FakeWorker`), that's the setting crossing devices. Not done between the real Mac app and a phone, or with `synctest device`, which has no command for the setting.
  - Mutation check: without the daily alarm's sweep `theDailyAlarmSweepsBeforeItReturns` fails, and without `afterCycle` the sync test fails.
  - **Screenshots** on the API 36 emulator, dark: the More menu ("Delete completed tasks", "Never" under it, chevron) and the choices page (Never checked). App data cleared afterwards. The Mac submenu wasn't looked at: a context menu can't be opened by script without Accessibility.
  - Not tried on your phone or Mac, and not on API 31 (nothing version-sensitive: the queries are 1.14's).

---

The widget tasks (5.23, 5.24) share these rules:
- Read [HANDOFF.md](../design/widget-redesign/HANDOFF.md), its screenshots and `designs/widgets.html` for exact sizes, and D50, which overrides the handoff where they disagree. Read 4.6's and 4.7's Notes first: they explain the receivers, `ListWidgets`, ticks, the midnight alarm and Glance's pitfalls.
- Check every Glance API against Glance 1.2.0 (`javap` on the jar, as 5.5 did for material3) before using it: `background(ImageProvider, colorFilter)` for tinted shapes, `SizeMode.Responsive`, `providePreview` and the `@Preview` support. Where one is missing, say so in the commit and in the Notes, and use the closest workaround from the handoff's table.
- Don't change the data layer, sync or quick-add parsing. A value a widget needs that `widgetData()` doesn't give yet goes in `WidgetContent.kt`, and the Notes say so.
- Keep every behaviour the widgets have today, as D50's "Unchanged" lists it. Change tests only where text or structure changed, never to drop a check.
- No `Color(0x…)` outside `ui/theme/`. The widgets take the app's schemes and list palettes from there.
- One widget per commit, in the handoff's order.
- Every **Done when** includes:
  - each widget on the API 36 emulator's home screen next to the handoff's screenshot, in dark with Wallpaper colours off (to match it), then in light, and with Wallpaper colours on;
  - generated previews in the widget picker, and Glance `@Preview`s for every widget and size;
  - `:androidApp:testDebugUnitTest :androidApp:lintDebug` and `ANDROID_SERIAL=emulator-5554 :androidApp:connectedDebugAndroidTest` on API 36 passing.

---

### 5.23 Widget redesign A: theme, shapes and the list widget
**Depends on:** 4.7, 5.5 · **Spec:** Android app › Widgets (List) · **Decisions:** D50, D40, D41 · **Design:** Ground rules; Glance constraints and workarounds; 1. List widget

**Build**
- **The widgets' theme** (D50), for all four widgets to use: Glance's wallpaper scheme while the app's Wallpaper colours setting is on, and BackLog's light and dark schemes while it's off. Light or dark follows the phone. Turning the setting on or off redraws every placed widget. The quick-add widgets move to it in 5.24.
- **Drawables:**
  - the five status glyphs, matching `StatusCheckbox` (Open, Active, Stalled, Done, Cancelled);
  - the grouped rows' shapes: top (20 dp corners above, 6 dp below), middle (6 dp), bottom (the reverse of top) and single (20 dp all round).
- **Planned as a target** (D50): `WidgetTarget.Planned`, the third choice in `ListWidgetConfigureActivity`, its rows from `dates.planned()`, its `+` with no preset, and its badge and title.
- **`WidgetView`:**
  - the header's "N open · M overdue";
  - one tag per row, in D50's order;
  - "All clear" for an empty target.

  Unit tests in `WidgetViewTest` cover each tag, the Today widget's time-only tag, and the counts.
- **The layouts** with `SizeMode.Responsive`: compact, medium and large as the handoff draws them, with D50's narrow, tall case. The breakpoints are in dp, in the Notes.
- **Rows:** the glyph ticks through `TickAction` (D40), and the rest of the row opens the task. Large rows scroll in a `LazyColumn` of grouped shapes. The medium layout shows two rows and doesn't scroll.
- **Previews:** `providePreview` for the picker on Android 15 and later, `widget_preview_list.xml` redrawn in the new look for 12–14, and `@Preview`s for the three layouts, Today and Planned, and the empty, not-set-up and deleted-list states.

**Done when**
- Resizing one placed widget on the emulator between 2×2, 4×2 and 4×3 or larger switches its layout, and each matches the handoff's screenshot. An empty list shows "All clear".
- Ticking a glyph shows Done at once and completes the task 3 s later, and a second tap within the 3 s takes it back. The app shows the change, and a sync from `synctest device` (against `wrangler dev`) shows in the widget.
- A connected test (`ListWidgetHostTest`) binds the widget at each layout's size and finds the right rows and tags, ticks through the glyph, and shows Planned.
- Turning Wallpaper colours off and on redraws a placed widget in the other scheme.
- After the clock passes midnight, overdue tags and Today are right without opening the app: the existing midnight alarm, checked once with the new layout.

**Notes:**
- **Where things are.**

  | Item | File |
  | --- | --- |
  | `WidgetTheme(wallpaperColors)`, `WidgetSchemes` (wallpaper, BackLog), `WidgetColors` (`WidgetTheme.colors`), `WidgetSurface` and its `background` modifiers, `ListColor.widgetAccent` and `widgetContainer` | `androidApp/…/widget/WidgetTheme.kt` |
  | `WidgetPalette`: the widgets' fixed colours (surfaces, overdue tag), as `DayNight` pairs; `LightPalette` and `DarkPalette` are now `internal` for the widgets | `androidApp/…/ui/theme/WidgetPalette.kt`, `Theme.kt` |
  | `widget_wallpaper_background`, `_row`, `_tag`: the wallpaper scheme's surfaces | `res/values{,-night}{,-v34}/colors.xml` |
  | `ListWidgetLayout` (the three layouts, `sizes`, `compactRows`), `ListWidgetContent`, the rows, tags, header, badge and `StatusGlyph` | `androidApp/…/widget/ListWidgetContent.kt` |
  | `ListWidget` (`sizeMode`, `providePreview`), `AndroidWidgetSystem.restyle()` and `publishPreviews()` | `androidApp/…/widget/ListWidget.kt` |
  | `WidgetTarget.Planned`, `WidgetView` (`overdue`, `total`, `ALL_CLEAR`), `WidgetRow` (`tag`, `category`), `WidgetTag`, `TagKind` | `androidApp/…/widget/WidgetContent.kt` |
  | `ListWidgetSamples` and the Glance `@Preview`s | `androidApp/…/widget/ListWidgetPreviews.kt` |
  | `widget_status_open`, `_active`, `_stalled`, `_done`, `_cancelled`; `widget_row_top`, `_middle`, `_bottom`, `_single` (filled with `widget_wallpaper_row`) | `res/drawable/` |
  | `widget_preview_list.xml` (Android 12–14's picker), with `widget_preview_list_card`, `_badge`, `_add`, `_tag` | `res/layout/`, `res/drawable/` |

- **Glance 1.2.0, checked with `javap`:** `GlanceModifier.background(ImageProvider, contentScale, colorFilter)` (tinted shapes), `SizeMode.Responsive`, `GlanceAppWidget.providePreview(context, category)` with `previewSizeMode`, `GlanceAppWidgetManager.setWidgetPreviews(receiver, categories)`, and `colorProviders(…)` for a custom scheme all exist. Glance `@Preview` needs two artifacts the app didn't have: `glance-preview` (the annotation, `implementation`) and `glance-appwidget-preview` (`debugImplementation`), both 1.2.0. A `Box`, `Row` or `Column` holds at most ten children, so the compact layout shows at most ten rows. **Missing:** a public `ColorProvider` from a colour resource. `ColorProvider(@ColorRes)` and `ResourceColorProvider` are `@RestrictTo(LIBRARY_GROUP)` (lint's RestrictedApi error), and `DynamicThemeColorProviders` has no surface containers: its `widgetBackground` is `accent2_800` in dark and its `surface` `neutral1_900`, so rows would sit darker than the background. The workaround is `WidgetSurface`: the wallpaper scheme's surfaces stay colour resources, drawn with the public `background(@ColorRes)`, or as the fill of the rows' shapes, untinted; BackLog's are day and night pairs, tinted onto the same shapes. Resources matter because the launcher resolves them when it shows the widget, so a new wallpaper or dark mode needs no redraw.
- **The theme (D50).** `WidgetTheme(wallpaperColors)` gives `GlanceTheme` either Glance's `DynamicThemeColorProviders` or a scheme built from `LightPalette` and `DarkPalette` as day and night pairs, and provides `WidgetTheme.colors` for what Glance has no role for: the background, the grouped rows, neutral tags and the overdue tag. The widget collects `settings.wallpaperColors` in its composition, and `ListWidgets` follows the setting too: on a change it calls `WidgetSystem.restyle()`, which draws every BackLog widget again (the quick-add ones as well, though they take the theme only in 5.24). List badges and glyphs use the list's accent and container (`widgetAccent`, `widgetContainer`) in both schemes.
- **Glyphs.** The shapes are `StatusCheckbox`'s, on its 24-unit grid, tinted with the list's accent. Done and Cancelled are a disc with the tick or cross cut out (`fillType="evenOdd"`), as `StatusCheckbox` cuts the mark out of its fill, so the row or background shows through in either scheme. The marks are the outlines of `StatusCheckbox`'s 2.4-wide round-ended strokes (the tick `M7,12.5 L10.5,16 L17,8.5`, the cross two diagonals as one outline, since even-odd would fill their overlap again), computed once and written into the drawables' comments. On top lies Glance's `CheckBox` with clear colours, the size of the touch area (44 dp; 26 dp in the compact layout, round a 16 dp glyph), so a tap still goes through `TickAction` with `ToggleableStateKey`. Glance puts a checkbox's content description on a wrapper `FrameLayout` that TalkBack doesn't focus, so the checkbox carries the title as its own text, 1 sp and clear: TalkBack reads "<title>, not checked, checkbox" (D50 refined).
- **Breakpoints** (dp). Of the sizes a widget is drawn for, Android shows the nearest that fits, by squared distance (`RemoteViews`' own rule), or the smallest when none fits. So:
  - compact: width 110, heights 84 + 26 × rows, for 1–8 and 10 rows (110, 136, 162, …, 292, 344): a narrow widget shows as many rows as fit, then "+N more";
  - medium: width 240, heights 110 and 200;
  - large: width 240, heights 280 and 420.

  A widget narrower than 240 dp is compact, a wider one shorter than 280 dp medium, and the rest large. The extra heights keep a wide widget nearer a wide size than a compact one at every height (`WidgetViewTest.theLayoutFollowsTheSize` walks 110–900 dp at five widths). On the API 36 emulator's Pixel launcher the cells are 2×2 = 172 × 234, 3×3 = 266 × 359, 4×2 = 360 × 234 and 4×3 = 360 × 359 dp, so its 4×2 is taller than the handoff's 201: a first try at 230 dp for large drew the large layout there. The medium layout is centred, so a 4×2 taller than the handoff's has the space above and below.
- **Tags** (D50): the first of overdue, today, a later date, sub-task progress. Dates are `DateFormats.due` without the time, then " · " and the time ("14 Dec · 1:00 pm", "Today · 5:00 pm", "Fri · 9:30 am"); Today's own widget gives only the time, and nothing for an untimed task due today, which then falls to progress. Overdue tags take `WidgetPalette.overdueTag`, Today tags the app's Today chip colours, the rest the neutral tag. A ticked task counts neither as open nor as overdue.
- **Planned** is `WidgetTarget.Planned` (`"planned"` in Glance state), the configuration screen's second choice with Home's Planned count, its rows `dates.planned()` flattened, its badge Home's Planned tile (`ic_calendar_clock` on tertiaryContainer), its `+` quick-add with no preset, and its header tap `PlannedRoute`.
- **Previews.** `providePreview` draws `ListWidgetSamples.inbox` (the handoff's sample) at the handoff's three sizes, in the scheme the setting picks. `ListWidgets` publishes it with `setWidgetPreviews` at start and when the setting changes, only on Android 15 and later, and only when the app's version or the scheme differs from what was last published (`widgets` preferences), because Android rate-limits it. Android 12–14 show `widget_preview_list.xml`, the large layout drawn in plain views. The Glance `@Preview`s: large, medium, compact, narrow and tall, Today, Planned, empty (medium and compact), deleted list, not set up.
- **Not changed:** the data layer, sync and parsing; `widgetData()` only gained Planned's case. D40's tick, the midnight alarm, reconfiguring, the intents.
- **Android 12 and resizing.** Android 12 switches between a widget's drawn sizes by applying the new size's views onto the old ones, and doesn't add views on the way: compact layouts with different numbers of rows kept their old rows when the widget grew (136 → 300 dp tall kept 2 rows; found by `eachSizeShowsItsLayoutAndEachRowItsTag` on `BackLog_API_31`; API 36 inflates afresh). So every compact size draws the same ten row slots and the "+N more" line, hiding what it doesn't fill (`Visibility.Gone`); the sizes then differ only in what's shown. The medium sizes already draw the same rows, and the large layout is a `LazyColumn`. A data change that adds rows was fine on Android 12 (1 → 5 → 8 rows plus "+2 more").
- **The hosted tests** (`ListWidgetHostTest`) size the `AppWidgetHostView` inside its padding (8 dp a side, which a plain host adds and a launcher on Android 12 and later doesn't) and resize it as a launcher does: new bounds plus `updateAppWidgetSize`. A row's glyph is found by its checkbox's text, the title; while the list redraws a row there's a moment with none, so the second-tap test waits for it, within D40's 3 s.
- **Evidence, 17 Dec 2026.**
  - `:androidApp:testDebugUnitTest` 80 pass (`WidgetViewTest` 10: targets, every tag in order with UK 24-hour formats, header counts, Today's time-only tag, Planned's order, glyphs and ticks, All clear, "+N more", a deleted list, and the layout per size with `RemoteViews`' nearest-size rule over the Pixel launcher's cells and 110–900 dp). `lintDebug`: 0 errors and the known warning (no app icon).
  - `ANDROID_SERIAL=emulator-5554 :androidApp:connectedDebugAndroidTest` on `BackLog_API_36`: 154 pass after the last change, 5 of them new (3 in `ListWidgetHostTest`, 2 in `ListWidgetTest`). New or changed: `ListWidgetHostTest.eachSizeShowsItsLayoutAndEachRowItsTag` (large at 358×378 with every tag and "5 open · 1 overdue", medium at 358×201 with two rows, compact at 171×171 with three rows and "+2 more", then all five at 171×300), `aCompactGlyphTicksToo`, `plannedShowsEveryDatedTask`, the earlier tests through the glyph's checkbox with "N open" and "All clear"; `ListWidgetTest.turningWallpaperColoursOffAndOnRestylesEveryWidget` (restyle on each change, not at start; previews published for each scheme) and `plannedFollowsEveryDatedTask`.
  - `ListWidgetHostTest` and `ListWidgetTest` on `BackLog_API_31` (emulator-5556): 17 pass, after the compact slots and the test fixes above. In one of three runs the first test of the run saw a blank widget for 10 s after configuring, on a just-installed app; it passed on the other two, and the cause isn't known.
  - Mutation checks: putting progress before the date tag fails 2 of `WidgetViewTest`'s 10; skipping `restyle()` fails the Wallpaper colours test; `TALL` at 500 dp fails the layout test at the large size.
  - **On the home screen** (API 36, Pixel launcher, paired with `wrangler dev` and a `synctest device` standing in for the Mac): the 4×3 next to the handoff's screenshot, dark with Wallpaper colours off, then light, then both with it on; the same widget resized to 4×2 (medium) and 2×2 (compact, five rows and "+3 more"). "All clear" for an empty list is checked by the hosted tests (`tickingInTheWidgetCompletesTheTask` ends on it), not on the home screen. Today shows only times; Planned has its badge, rows from every list and a `+` with no preset. A tick shows Done with the tick cut out and the title struck through within a second, the row goes after 3 s, and the `synctest` device then has it completed; two taps 0.7 s apart leave it open. A task added on the `synctest` device showed after the app synced. Midnight: with the clock at 23:59 and the process killed, the alarm (inexact, so within its window) redrew at about 00:00, turning "Today" into "Yesterday" and "Tomorrow" into no tag on Today's widget.
  - API 31 (Pixel launcher, light and dark, Wallpaper colours on, a pink wallpaper): the surfaces from the neutral palettes, the tags and the Today tag in the wallpaper's primaryContainer; the picker shows `widget_preview_list.xml` with "A list, Today or Planned, with tasks to tick". That launcher draws previews without the wallpaper's colours, so the preview's `+` is blue, as the quick-add widgets' previews are.
  - The picker on API 36 shows the generated preview (`providePreview`).
  - TalkBack wasn't run; the accessibility tree has each glyph as a checkbox named after its task ("Pay rent", CheckBox), and each header as "<title>, N open. Opens in BackLog".
  - The Glance `@Preview`s compile but weren't rendered here; Android Studio draws them.
  - Not tried on your phone.


---

### 5.24 Widget redesign B: quick add, new task and smart lists
**Depends on:** 5.23, 4.6 · **Spec:** Android app › Widgets (Quick add) · **Decisions:** D50, D41 · **Design:** 2. Quick add; 3. Smart lists + new task; 4. New task 1×1

**Build**
- **Quick add (4×1):** the handoff's pill, `primaryContainer` circle with `+`, "New task" over the hint `@context +list fri` (D50, monospace), and the rounded-square mic. The mic opens the window listening, and any other tap opens it typing, as now. Same receiver.
- **New task (1×1):** the 9-lobed cookie (the mockup's path as a vector drawable) in `primary`, with `+` in `onPrimary`, sized to the cell. Same receiver.
- **Smart lists (4×1), new:**
  - a receiver, a provider file (4×1, horizontally resizable), an XML preview and a description in the picker;
  - three joined buttons: Today on `primaryContainer`, Planned on `tertiaryContainer` and `+` on `primary`, with shape drawables for the left, middle and right segments (32 dp at the outer ends, 12 dp at the joins);
  - the counts from `todayCount()` and Planned's tasks, as Home's tiles count them;
  - taps that open Today and Planned in the app (`WidgetIntents`, through `Route`) and quick-add with no preset;
  - refreshes through `ListWidgets` with the list widgets: when its counts change, at midnight and from the background paths. The midnight alarm runs while any data widget is placed.
- All three use 5.23's widget theme.
- **Previews:** `providePreview` for each on Android 15 and later, XML previews for 12–14, and `@Preview`s.

**Done when**
- Each widget matches its handoff screenshot on the emulator.
- A quick-add bar and a 1×1 placed before this task take the new look after an update, without being placed again.
- The quick-add bar's mic opens the window listening, and its other taps open it typing.
- Smart lists' counts match Home's tiles. Its counts change when a task is added in the app, completed in a list widget, or arrives by sync, and when the clock passes midnight. Its buttons open Today, Planned and quick-add.
- A connected test binds the smart-lists widget and checks its counts and its three taps' intents. `ListWidgetTest` covers its refreshes against `FakeWidgetSystem`.

**Notes:**
- **Where things are.**

  | Item | File |
  | --- | --- |
  | `QuickAddIconWidget` (the cookie, `IconContent`) and `QuickAddBarWidget` (`BarContent`, `HINT`), each with `providePreview`, and their Glance `@Preview`s | `androidApp/…/capture/QuickAddWidgets.kt` |
  | `SmartListsWidget`, `SmartListsWidgetReceiver`, `SmartListsLayout` (`NARROW`, `FULL`), `SmartListsContent` and its `@Preview`s | `androidApp/…/widget/SmartListsWidget.kt` |
  | `SmartCounts`, `LocalData.smartCounts()` and `plannedCount()`, which Home and the configuration screen now use too | `androidApp/…/widget/WidgetContent.kt` |
  | `WidgetSystem.smartListsPlaced()` and `redrawSmartLists()`; `ListWidgets`' `Placed` and `Snapshot` | `androidApp/…/widget/ListWidgets.kt` |
  | `AndroidWidgetSystem`: the two above, `restyle()` over all four widgets, `publishPreviews` per receiver | `androidApp/…/widget/ListWidget.kt` |
  | `widget_cookie` (the mockup's 9-lobed path, 64-unit grid); `widget_segment_start`, `_middle`, `_end` (32 dp outer ends, 12 dp joins), white and tinted | `res/drawable/` |
  | `smart_lists_widget.xml` (4×1, `minResizeWidth` 180 dp, across only); `widget_preview_smart_lists.xml`, and `widget_preview_bar.xml` and `widget_preview_icon.xml` redrawn, for Android 12–14 | `res/xml/`, `res/layout/` |
  | `widget_preview_hint` and the tertiary preview colours | `res/values{,-night}/colors.xml` |

- **Placed widgets keep their receivers** (D50): `QuickAddIconWidgetReceiver` and `QuickAddBarWidgetReceiver` and their provider files are unchanged, so an update redraws them in the new look. Checked on the emulator: a 1×1 and a bar placed from `main`'s build (the old circle and pill), then this branch installed over it with `adb install -r`: both showed the cookie and the new bar within seconds, without being placed again. Android sends placed widgets' providers an update after the package is replaced, and Glance draws them afresh.
- **Quick add bar.** 72 dp pill, 36 dp corners, on `WidgetTheme.colors.background`; the 52 dp `primaryContainer` circle; "New task" (17 sp, onSurface) over `@context +list fri` (12 sp, `FontFamily.Monospace`, outline); the 52 dp mic in a 16 dp rounded square on `WidgetTheme.colors.tag` (the handoff's `#2A2D33`, surfaceContainerHigh). The whole pill opens the window typing (`QuickAddActivity.intent(context)`), the mic listening (`voice = true`); TalkBack reads "New task" and "Speak a new task".
- **New task 1×1.** The cookie fills the cell (`ContentScale.Fit`, `fillMaxSize`), tinted primary, with a 34 dp `+` in onPrimary; on the Pixel launcher's cell it's about 68 dp across. The mockup's cookie isn't centred in its 64-unit box (x 5.1–60.6), and the drawable keeps it as drawn.
- **Smart lists.** An 80 dp pill (40 dp corners) of three joined buttons 64 dp tall, 6 dp apart: Today on primaryContainer with the sun in a primary circle, Planned on tertiaryContainer with the calendar in a tertiary 13 dp rounded square, `+` a 64 dp primary segment. Counts 22 sp bold over the name, 12 sp. Taps: `WidgetIntents.openTarget(Today)` and `(Planned)`, which `MainActivity` routes as the list widget's header does, and `QuickAddActivity.intent(context)`.
  - **Layouts** (`SizeMode.Responsive`): sizes 180 × 56 and 330 × 56 dp. A widget narrower than 330 dp (the Pixel launcher's 3×1 is 266) shows the narrow layout, without the icons; a phone's 4×1 (360) and wider, the full one. `WidgetViewTest.theSmartListsLayoutFollowsTheWidth` checks it with `RemoteViews`' nearest-size rule.
  - **Counts** are `smartCounts()`: `dates.todayCount()` and `plannedCount()`, Planned's sections' tasks, which Home's tiles and the configuration screen now read through the same function. From the database, so a list widget's tick changes them once it's written (D50 refined).
- **Refreshing.** `ListWidgets` follows a `Placed` (the list widgets' targets, and whether a smart-lists widget is there) and a `Snapshot` (the list widgets' data, and the counts while one is placed). A change redraws only what changed: `redraw()` for the list widgets, `redrawSmartLists()` for the counts; a new process redraws both once. The midnight alarm runs while either is placed. A smart-lists widget placed while the process runs is found when it's first drawn: its `provideGlance` calls `targetsChanged()`. Background paths (`syncInBackground`, `handle`, the midnight receiver, a tick's write) already call `refresh()`, which now covers the counts.
- **Theme.** All three draw inside `WidgetTheme(wallpaperColors)`, collecting the setting in their composition, and `restyle()` now draws all four widgets again.
- **Picker previews.** Android 15 and later: each widget's `providePreview`, published by `publishPreviews` per receiver (one `widgets` preference key each; the list widget keeps 5.23's). The key was the version code, but an update drops generated previews and every debug build is version 1, so after an update the picker fell back to the XML previews and they were never set again. It's now the package's `lastUpdateTime`, so each install publishes once. Android 12–14: the XML previews, in the wallpaper's tones.
- **Not changed:** `QuickAddActivity` and its intents, D39's taps, the list widget, the data layer and sync.
- **Left for later:** on API 36 the list widget's generated preview (5.23) is drawn in its compact layout, stretched into the picker's 3×3 box (about 172 × 230 dp, where only `previewSizes`' 171 × 171 fits), with empty space under "+2 more". A preview size for that box would fix it.
- **Evidence, 17 Dec 2026.**
  - `:androidApp:testDebugUnitTest` 81 pass, 1 new (`WidgetViewTest.theSmartListsLayoutFollowsTheWidth`). `lintDebug`: 0 errors and the known warning (no app icon).
  - `ANDROID_SERIAL=emulator-5554 :androidApp:connectedDebugAndroidTest` on `BackLog_API_36`: 167 pass, 13 of them new.
    - `SmartListsWidgetHostTest` (5) binds the real widgets in a host of its own (`WidgetHost`): the smart-lists widget shows `smartCounts()` and follows two new dated tasks; its three taps start `MainActivity` with `TodayRoute` and `PlannedRoute` and `QuickAddActivity` with no preset; at 266 dp it keeps its counts; the bar's pill opens the window typing and its mic listening; the 1×1 opens the window.
    - `ListWidgetTest` (7 new, against `FakeWidgetSystem`): the counts are Home's tiles' (`HomeViewModel`'s state); they redraw the smart-lists widgets only, and only when they change; a list widget's tick changes them once written; they roll over at midnight; a widget placed later is followed; a reminder's Complete redraws them before it returns; Wallpaper colours restyle them.
    - `SyncTest.aBackgroundSyncRedrawsTheSmartListsBeforeItReturns`: a task from the Mac, through the test Worker, changes the counts and redraws them before the job returns.
  - Mutation checks: redrawing the smart-lists widget only on a new process's first draw fails 5 of `ListWidgetTest`'s; the mic opening the window typing fails the bar's hosted test.
  - **On the home screen** (API 36, Pixel launcher, dark): the bar and 1×1 placed from `main` took the new look after the update (above). Then, with Wallpaper colours on, then off, the three widgets beside the handoff's screenshots; light mode with it off. Through the widgets: four tasks typed into the bar's window and one into the 1×1's moved the counts to Today 2, Planned 3, the same as Home's tiles; the mic opened Google's speech input over the window; a tick in a Today list widget moved Today from 2 to 1 three seconds later; Today, Planned and `+` opened Today, Planned and the window. Midnight: with the clock set to 23:59:20 (`cmd alarm set-time`; `date` needs root, which the Play image lacks) and the process killed, the alarm woke it at about 00:00:30, Today went from 1 to 2 (a task due the next day), and the next alarm was set for the following midnight.
  - The picker on API 36 shows the three generated previews; Android 12–14's XML previews were seen only on API 36 after the update, before the preview fix (the smart-lists one matches the widget).
  - A sync arriving on the home screen (with `wrangler dev` and `synctest device`) wasn't tried; `SyncTest` covers it with the test Worker, and the widget draws a synced change as it does a local one.
  - Not run on `BackLog_API_31`, and not tried on your phone. TalkBack wasn't run; the views carry the descriptions above.

---

The device-event tasks (5.25–5.27) share these rules:
- Read D51 first. It says what events are, where they show and where they don't, with your answers to its open questions (17 Dec 2026).
- Events never reach the database, sync, export or the Worker. A change to a `.sq` or `.sqm` file, `FieldRegistry`, `com.backlog.sync` or `worker/` is out of scope.
- `calendarRange`, `today()`, `todayCount()`, `CalendarLayout` and `CalendarEntry` stay as they are, and their tests pass unchanged. Events reach the screens as a separate input, so code that walks a day's entries can't reach one.
- Tests and previews use a fake event source. Only the manual checks read a real OS calendar. Nothing ever writes to a calendar on your phone or your Mac.
- Never name a public Kotlin type `Calendar` or `Event`. Foundation has `Calendar`, and SKIE exports the name to Swift. Use `DeviceCalendar` and `DeviceEvent`.

---

### 5.25 Device events: shared model and day layout
**Depends on:** 5.1 · **Spec:** Features › Calendar view · **Decisions:** D51, D6, D10, D26

**Build**
- In `com.backlog.model`, next to `TaskFilter` and `TaskSort`, as D43 and D46 did:
  - `DeviceCalendar`: id, title, account name and colour (ARGB `Int`). It's what each app's picker lists.
  - `DeviceEvent` has these fields:
    - an id that's unique per occurrence (the OS's event id plus the occurrence's start);
    - its calendar's id;
    - the title and an optional location;
    - the colour (ARGB), the event's own or its calendar's, as the OS resolves it;
    - its timing: all-day, as an inclusive first and last `LocalDate`, or timed, as a start and end in epoch ms;
    - whether you've declined it (`declined`), for D51's "Hide declined invitations".

    Use epoch ms, not `Instant`, as `reminder_at` does, so Swift passes plain numbers.
- `DeviceEventLayout`, pure functions with no database:
  - `window(from, to, zone)`: the epoch-ms range an app asks its OS for, so that no day's events are cut off at a zone boundary.
  - `days(events, from, to, zone)` gives each day of `from..to` with the events that cover it, as `EventOnDay`:
    - the event and the date;
    - for a timed event, the minutes from that day's midnight, by the wall clock, where it starts and ends on that day (0 and 1440 where it carries over);
    - flags for "continues from the day before" and "continues to the next day".

    `zone` is a zone id string, so Swift can pass `TimeZone.current.identifier`.
  - The order within a day is all-day events, then timed ones by start, then by end, then by title (`foldForSort`, 1.13), then by id. Both apps use this order everywhere.
  - `schedule(events, today, nowMs, zone, hideEnded)` gives what Today's strip shows (D51): today's all-day events, then the timed events that cover today, in that order. Each timed one says whether it has ended at `nowMs`, so the apps fade it; with `hideEnded`, ended ones are left out. It also gives the next time the strip changes (the next end), so the apps set a timer instead of polling.
  - `shown(events, hiddenCalendarIds, hideDeclined)` drops hidden calendars, and declined events when `hideDeclined`, so both apps filter the same way.
- No change to `calendarRange`, `today()`, `CalendarDay` or `CalendarEntry` (D51).

**Done when** `:shared:allTests :shared:testAndroidHostTest` pass. Existing tests don't change. New tests in `DeviceEventLayoutTest` cover:
- a timed event from 23:00 to 01:00 covering two days, with its minutes on each;
- an event that ends exactly at 00:00 covering only its first day, and an event with no length covering the day it starts;
- a three-day all-day event covering each of its days, on the same dates in `Asia/Kolkata` and `America/Los_Angeles`;
- the same timed instant landing on different days in those two zones;
- events across both of Europe/London's DST changes, with minutes by the wall clock;
- events clipped to the range, empty days, and `window` covering a range's days in a zone far from UTC;
- the order within a day, ties included;
- the strip: all-day events first; an event that ended at `nowMs` kept and marked ended, or left out with `hideEnded`; one in progress kept and not ended; tomorrow's left out; the next change time;
- hidden calendars filtered out, and declined events kept unless `hideDeclined`.

**Notes:**
- Done 17 Dec 2026. Everything is in `shared/src/commonMain/kotlin/com/backlog/model/DeviceEvents.kt`; the tests are `DeviceEventLayoutTest` (19 tests). `:shared:allTests :shared:testAndroidHostTest` pass: 512 on jvm, 514 on macosArm64, 512 on the Android host, with no existing test changed. No schema, query, sync or export change, as D51 says.
- **Types.** `DeviceCalendar(id, title, accountName, color)`; `DeviceEvent(id, calendarId, title, location, color, timing, declined)`, where `timing` is the sealed `EventTiming`: `AllDay(first, last)` (both dates included) or `Timed(startMs, endMs)` (end excluded). Colours are ARGB `Int`s (`Int32` in Swift; on Android, `Color(argb)`). The readers build events with `DeviceEvent.allDay(…)` or `DeviceEvent.timed(…)`, so neither app has to construct an `EventTiming`.
- **Swift names** (checked in the linked framework's header): `DeviceEventLayout.shared.days(events:from:to:zone:)`, `.schedule(events:today:nowMs:zone:hideEnded:)`, `.shown(events:hiddenCalendarIds:hideDeclined:)`, `.window(from:to:zone:)`; `DeviceEvent.companion.timed(id:calendarId:title:location:color:startMs:endMs:declined:)` and `.allDay(…first:last:…)`; the timings are `EventTimingAllDay` and `EventTimingTimed` (switch with SKIE's `onEnum(of:)`). None of the new names clash with a Swift or app type.
- **Pipeline for both apps:** read the OS over `window(from, to, zone)`, filter with `shown(events, hiddenIds, hideDeclined)`, then `days(…)` for the calendar or `schedule(…)` for Today. `zone` must be a zone the device knows (`TimeZone.current.identifier`, `ZoneId.systemDefault().id`); an unknown id throws.
- **`window`** runs from the zone's midnight the day *before* `from` to its midnight two days after `to`, a day wider than the range at each end. Android keys all-day instances to UTC midnights, which can fall outside the range's local midnights in a zone far from UTC (Kiritimati, +14; Pago Pago, −11). `days` drops whatever lands outside the range, so the extra day costs only a few rows.
- **`days`** returns every date of `from..to`, empty ones included, so an app can index it by position. Each `EventOnDay` has `startMinute`/`endMinute` by the wall clock (0 and 1440 where it carries over; all-day events are 0–1440), `continuesFromPreviousDay`, `continuesToNextDay` and a `key` (`id@date`) for lists. Choices the task left open:
  - All-day events order by first date, then last date, then folded title, then id, the same keys as timed ones (start, end, title, id). A multi-day event that began earlier comes first, so its bar keeps its place across days.
  - On the day the clocks go back, an event in the repeated hour can end before it starts by the wall clock; `endMinute` is clamped to `startMinute`, so a timeline never gets a negative height.
  - An end before the start (bad OS data) is treated as an event with no length.
- **`schedule`** gives `Schedule(items, nextChangeMs)`; each `ScheduleItem` is an `EventOnDay` plus `ended` (a timed event whose end is at or before `nowMs`; never an all-day one). `nextChangeMs` is the earliest end after `nowMs` and no later than tonight's midnight, or null. An event that runs into tomorrow doesn't set it: the strip next changes at midnight, which the apps' date signal already covers. It's the same with `hideEnded` on or off.


---

### 5.26 Device events on the Mac
**Depends on:** 5.25, 5.11 · **Spec:** Features › Calendar view; Mac app › Main window · **Decisions:** D51, D26, D42, D43

**Build**
- **Access.** In `project.yml`, add the entitlement `com.apple.security.personal-information.calendars: true` and `INFOPLIST_KEY_NSCalendarsFullAccessUsageDescription` ("BackLog shows your calendars' events beside your tasks. It never changes them."). Check that the generated Info.plist has the key.
- **The event source** goes in `macApp/BackLog/Events/`. It's a protocol, with an EventKit implementation and a fake for tests and previews. The EventKit one:
  - calls `requestFullAccessToEvents()` when the setting is turned on;
  - lists the picker's calendars with `calendars(for: .event)`;
  - reads a range with `events(matching: predicateForEvents(withStart:end:calendars:))` off the main actor, over 5.25's `window`, and turns the results into `DeviceEvent`s, with `declined` from the current user's `EKParticipant` status;
  - reads again on `.EKEventStoreChanged`, and when the date or the zone changes (the signals that call `timeChanged()`);
  - turns an all-day event into its first and last date. Check how EventKit reports an all-day event's end (the last day's end, or the next midnight) and record it in the Notes.
- **Settings › Calendars**, a new tab:
  - D51's switch, then its "Hide events that have ended" and "Hide declined invitations" switches;
  - the access state, with "Open System Settings" when access is refused;
  - the calendars, grouped by account, with their colours and checkboxes.

  The hidden ids go in `AppSettings` (UserDefaults, per profile).
- **Calendar:**
  - **Month:** events come after a cell's tasks, as one-line items with a bar in the calendar's colour and the start time. "n more" counts them.
  - **Week:** all-day events go at the top of the all-day band, with a multi-day event as one bar on each day. Timed events go on the timeline at their real length, carrying over midnight. `TimelineLayout.columns` assumes every block lasts 30 minutes; it now takes each block's length, and events share the columns with timed tasks, so neither covers the other.
  - The keys, `visibleRows` and `CalendarModel.drop` never see an event. A click on one shows D51's read-only popover and doesn't select anything.
- **Today:**
  - The Schedule strip goes above Overdue and Today, from `schedule(…)`: one line per timed event, and chips for all-day ones.
  - An event that has ended is faded, or dropped with "Hide events that have ended". A timer at `schedule`'s next change time updates it, with no polling.
  - The counts, the sidebar tile, the menu bar and the all clear don't change.
- **VoiceOver** reads an event as "Event, Standup, 10:00 to 10:30, Work".
- **Previews:** `PreviewData` gets fake events, so `BACKLOG_SEED=preview` and `MainWindowPreviewKind` show the calendar and Today with events.

**Done when**
- `xcodebuild … test` passes. New tests against the fake source check that:
  - events show on the right days in 5.25's order, in the month and the week, and a timed event that crosses midnight shows on both days;
  - J and K step over a day's events, a key on a day that holds only events changes nothing, and a drop on a day with events reschedules onto that day;
  - Today's strip shows what `schedule` gives, and adding events changes neither Today's count nor the sidebar tile;
  - an event fades in the strip when the test's clock passes its end, and leaves it instead with "Hide events that have ended";
  - with the setting off, or access refused, no event shows anywhere;
  - a hidden calendar's events don't show, and a declined event shows until "Hide declined invitations" is on.
- Screenshots of the month, the week and Today with events, in light and dark mode, checked by eye.
- **You check, in a Release build of the real app:**
  - Turn the setting on and grant access. macOS asks once, and the prompt needs your click.
  - Your events show in the calendar and in Today.
  - Hiding a calendar removes its events.
  - An event added in Calendar.app appears without a relaunch.

  macOS keeps the Calendars grant per signed app, so a Debug build may ask again. Record what happens. Scratch profiles share the bundle id, so they share the grant.

**Notes:**
- Done 17 Dec 2026. Every Done when item is met, your check in the installed Release build included (below).
- **Where things are:** `macApp/BackLog/`.

  | Item | File |
  | --- | --- |
  | `EventSource` (protocol), `EventAccess`, `NoEventSource`, `FakeEventSource` (Debug), `EventColor` (ARGB ↔ `Color`) | `Events/EventSource.swift` |
  | `EventKitSource`, `EventKitConversion` (`EKEvent` → `DeviceEvent`, `allDayDates`) | `Events/EventKitSource.swift` |
  | `EventsModel` (`ReadyModels.events`: setting, access, calendars, `events(from:to:zone:)`, `whenChanged`), `TodaySchedule` (`ReadyModels.schedule`), `EventClock` | `Events/EventsModel.swift` |
  | `EventView` (month line, band line, timeline block), `EventDetails` (the popover), `ScheduleStrip`, `EventText` (times, VoiceOver) | `Events/EventViews.swift` |
  | Settings › Calendars | `Settings/CalendarsSettings.swift`; keys in `AppSettings` (`showsEvents`, `hidesEndedEvents`, `hidesDeclinedEvents`, `hiddenCalendarIds`) |
  | `CalendarModel.eventDays`, `events(on:)`; `MonthCellLayout.window(_:events:capacity:selected:)`, `TimelineLayout.Span`/`columns(_:)` | `Calendar/` |
  | `DateViewsModel.whenTimeChanges` (D10's signals and the date moving on) | `Sidebar/DateViewsModel.swift` |
  | `DeviceEventsTests` (14) | `BackLogTests/` |

- **Access.** `project.yml` adds `com.apple.security.personal-information.calendars` and `INFOPLIST_KEY_NSCalendarsFullAccessUsageDescription`; the built app's Info.plist has `NSCalendarsFullAccessUsageDescription` and its signature has the entitlement (checked with `plutil` and `codesign -d --entitlements`). `EventKitSource.access` maps `.fullAccess` to granted, `.notDetermined` to not asked, and anything else (denied, restricted, write-only) to refused. Only `EventsModel.setShowsEvents(true)` asks, and only when not asked yet; after a grant the store is `reset()`, since a store made before it sees no calendars. Access is checked again whenever BackLog becomes active, so turning it off in System Settings empties the screens quietly.
- **Reading.** `events(in:)` runs `predicateForEvents(withStart:end:calendars: nil)` over 5.25's `window` in a detached task (`EventKitReader`, `@unchecked Sendable` around the one `EKEventStore`). Ids are `eventIdentifier` (or `calendarItemIdentifier`) plus `@startMs`. Colours are the calendar's `cgColor` in sRGB as ARGB, at run time. `declined` is the `isCurrentUser` attendee's `.declined`. An empty title shows as "New Event", as Calendar.app does.
- **All-day ends.** `allDayDates` takes the first date from `startDate` and the last from `endDate` minus one second, in the event's zone or this Mac's (all-day events float). That gives the right last day whether EventKit ends one at 23:59:59 on its last day (what it's documented and known to do) or at the next midnight; `eventKitsAllDayEndGivesTheLastDayEitherWay` checks both. It wasn't seen on a real event here, because the hosted tests can't be granted access without your click.
- **When things are read again.** `EventsModel.changed()` (from `.EKEventStoreChanged`, a setting, or access) and `DateViewsModel.whenTimeChanges` (zone, clock, day change, wake, locale, and the date's first and later values) both make the calendar re-read its range (only while it's on screen) and Today's strip re-read today. Zones are `TimeZone.current.identifier` after `NSTimeZone.resetSystemTimeZone()`.
- **Calendar.**
  - Month: tasks, then events as one line each (a 3 pt bar in the calendar's colour, the start time unless it carried over, the title). `MonthCellLayout` fills with tasks first, so "n more" hides events before tasks, and counts both.
  - Week: all-day events lead the band, a multi-day one as a line on each day; the band's height counts them. Timed events sit on the timeline at their real length (5.25's minutes, 0 or 1440 across midnight), drawn at least 20 minutes long so a title shows. `TimelineLayout.columns` now takes `Span`s (start, end); a task's is 30 minutes. Events come before tasks in the input, so at the same start an event takes the left column; `CalendarTests`' old timeline test now passes task spans.
  - Events aren't `CalendarEntry`s, so the keys, `visibleRows`, `CalendarModel.drop` and the selection never see one. A click opens `EventDetails` (title, when, calendar and account, location, "You declined" if so) and selects nothing. Events have no drop target of their own, so a drop lands on the day underneath.
- **Today.** `ScheduleStrip` is the row after the title: a "Schedule" heading with no count, all-day chips in a `FlowLayout`, then a line per timed event (bar, `9:30 – 9:45`, title, location). Ended ones are at 45 % opacity, or gone with the setting. `TodaySchedule.update()` lays it out at `EventClock.now` and sleeps until `schedule`'s `nextChangeMs`; nothing polls. Its empty state is the old overlay, which sits under the strip. Counts, the tile, the menu bar and the all clear read `DateViewsModel`, which events never touch.
- **VoiceOver:** `EventText.spoken` gives "Event, Standup, 10:00 to 10:30, Work" ("all day" for all-day events; the strip adds "ended"). Each event is one button element whose action opens the popover.
- **Previews.** `PreviewData.calendars` (Work, Home, Birthdays, Travel in iCloud, Other and Google; colours from system colours at run time) and `PreviewData.events` (a week around today: a birthday, a three-day conference, a declined invitation, a flight across midnight, overlaps with tasks). `PreviewModels.make()` and `BACKLOG_SEED=preview` use `FakeEventSource` with the setting on, so scratch runs never read the Mac's own calendars. New `MainWindowPreviewKind`s: `calendarWeek` (adds three timed tasks beside the events) and `today`.
  - **Pitfall:** `MainWindowTests`' `cacheDisplay` doesn't draw the week's scroll views (the band and the timeline come out empty, tasks too), so take the week's screenshots from the scratch profile.
- **Evidence, 17 Dec 2026.**
  - `xcodebuild … test`: 274 tests in 35 suites pass, 14 of them new in `DeviceEventsTests`: events on their days in 5.25's order in the month and the week, with a timed event across midnight on both days and its timeline span on each; a multi-day all-day event on each day; timeline spans and columns shared with tasks; month cells hiding events before tasks; J and K stepping over events, and Space, D, R, S, ⌘⌫ and Option+Right doing nothing on a day of only events; a drop onto a day with events rescheduling; the strip matching `schedule` while Today's count and sections stay the same; fading when a manual `EventClock` passes an event's end, the timer set at the next end, and leaving with "Hide events that have ended" while the calendar keeps the whole day; nothing with the setting off or access revoked; asking once, and a refusal showing nothing; hidden calendars, a calendar added later showing, declined events until hidden; EventKit's all-day ends; ARGB; VoiceOver's text.
  - Debug and Release build. The only Swift warnings are three already there (`CalendarView.swift`'s `TimelineDropMinutes`, and two `KotlinLong` inits).
  - **Screenshots** of the month, the week and Today in dark and light mode, from the scratch profile with `BACKLOG_SEED=preview` at 1200 × 760, checked by eye: events in their colours with bars and no checkbox; the week's events at their lengths beside timed tasks (Standup next to "Send the agenda", Design review next to "Book a table"); the band with events first; the strip above Overdue with ended events faded; a month cell's "8 more" taking events first. The scratch profile was then emptied and relaunched once (to clear its reminders), deleted, and the real BackLog reopened.
  - The Release build was `ditto`ed over `/Applications/BackLog.app`; its binary matches the build and `codesign --verify --deep --strict` passes.
- **You checked it on 17 Dec 2026** in the installed Release build: turning on Show calendar events and granting access worked, your events showed in the calendar and in Today, choosing calendars hid the unticked ones' events, and an event added in Calendar.app showed in BackLog at once, with no relaunch. Not tried: whether a Debug build asks for access again.


---

### 5.27 Device events on Android
**Depends on:** 5.25, 5.2, 5.7 · **Spec:** Features › Calendar view; Android app › Screens (Calendar, Settings) · **Decisions:** D51, D26, D41, D42

**Build**
- **Access.** Add `READ_CALENDAR` to the manifest, and ask for it at runtime when the setting is turned on. The app gets no `WRITE_CALENDAR`.
- **The event source** goes in `androidApp/…/events/`, behind an interface with a fake for tests and previews.
  - The picker reads `CalendarContract.Calendars`: display name, account name and colour.
  - Events come from `CalendarContract.Instances`, over 5.25's `window`, off the main thread: `EVENT_ID`, `BEGIN`, `END`, `ALL_DAY`, `TITLE`, `EVENT_LOCATION`, `DISPLAY_COLOR`, `CALENDAR_ID` and `SELF_ATTENDEE_STATUS` (declined is `ATTENDEE_STATUS_DECLINED`).
  - An all-day instance's `BEGIN` and `END` are UTC midnights, and `END` is exclusive. Read them in UTC, never in the device's zone, or west of Greenwich the event moves to the day before. Unit-test the conversion.
  - It's a `callbackFlow` with a `ContentObserver` on `CalendarContract.CONTENT_URI` while a screen collects it. It reads again when the date or the zone changes (`currentDate`, `timeChanged()`).
  - When the permission is missing or revoked, it emits nothing and doesn't throw.
- **Settings:** a "Calendar events" section with:
  - D51's switch, then its "Hide events that have ended" and "Hide declined invitations" switches;
  - the access state, with a button to the app's system settings when access is refused;
  - the calendars by account, with their colours and checkboxes.

  The hidden ids go in `AppSettings`.
- **Calendar:**
  - The agenda shows the Schedule strip (the same component as Today's) above the selected day's tasks.
  - The month grid marks a day with events with D51's thin bar under the task dots, in its first event's colour.
  - An event has no checkbox, no swipe, no long-press menu and no drag, and `CalendarDrag` never starts on one. A tap opens it in the phone's calendar app (`ACTION_VIEW` on the event's URI, with `EXTRA_EVENT_BEGIN_TIME` and `EXTRA_EVENT_END_TIME`).
- **Today** (`DateScreen`'s Today) shows the strip above Overdue and Today, fading ended events, or dropping them with "Hide events that have ended", on a timer at `schedule`'s next change time. Planned doesn't. Home's Today tile, `todayCount()`, the widgets (D51) and the all clear don't change.
- **TalkBack** reads an event as "Event, Standup, 10:00 to 10:30, Work".
- **Previews:** `@Preview`s with fake events of the strip, the agenda and the grid.

**Done when**
- `:androidApp:testDebugUnitTest :androidApp:lintDebug` pass, with unit tests that read a cursor into `DeviceEvent`s: all-day in UTC, timed, and a missing colour.
- `ANDROID_SERIAL=emulator-5554 ./gradlew :androidApp:connectedDebugAndroidTest` passes on `BackLog_API_36` and `BackLog_API_31` (the minSdk). New tests run through `AppHarness` with the fake source:
  - the agenda and Today show the strip, and neither Today's count nor Home's tile changes;
  - an event can't be ticked, swiped or dragged, and dragging a task onto a day with events still reschedules it;
  - an ended event is faded in Today's strip (on `clockOffset`), and gone with "Hide events that have ended";
  - a hidden calendar's events are gone, a declined event shows until "Hide declined invitations" is on, and with the setting off, all events are gone.
- One connected test reads real instances from the emulator's calendar provider:
  - it adds a local calendar (`ACCOUNT_TYPE_LOCAL`) with a timed, an all-day and a repeating event, and a declined one, and finds each on the right days, with `declined` read right;
  - it doesn't give the app `WRITE_CALENDAR`: use the shell's identity through `UiAutomation`, or a debug-only manifest, and record which in the Notes;
  - it runs on the emulator only.
- Screenshots on API 36 of the calendar, the agenda and Today with events: light, dark, black background and 1.3× text.
- **You check, on your phone:**
  - Grant access, and your calendars' events show.
  - Hiding a calendar (Birthdays) removes its events.
  - An event added in the phone's calendar app appears without reopening BackLog.

  Nothing is written to the phone's calendars.

**Notes:**
- Built 17 Dec 2026. Every Done when item is met, including your check on the phone (below).
- **Where things are:** `androidApp/…/events/`, plus the screens.

  | Item | File |
  | --- | --- |
  | `EventSource` (interface), `NoEventSource`, `FakeEventSource` (tests, previews) | `events/EventSource.kt` |
  | `AndroidEventSource`: the provider, its `ContentObserver`, the permission check | `events/AndroidEventSource.kt` |
  | `InstanceRows`, `CalendarRows` (a row → `DeviceEvent`/`DeviceCalendar`), `ProviderRow`, `EventLink` (an id ↔ event id and `BEGIN`) | `events/ProviderRows.kt` |
  | `DeviceEvents` (`graph.events`): access, `calendars`, `calendarsById`, `days(from, to)`, `schedule()`, `timeChanged()` | `events/DeviceEvents.kt` |
  | `ScheduleStrip`, `EventText` (times, TalkBack), `openInCalendarApp`, the strip's previews | `events/EventViews.kt` |
  | `PreviewEvents`: made-up calendars and a week of events | `events/PreviewEvents.kt` |
  | Settings › Calendar events | `ui/settings/EventsSettings.kt`; keys in `AppSettings` (`showsEvents`, `hidesEndedEvents`, `hidesDeclinedEvents`, `hiddenCalendarIds`) |
  | `CalendarState.events`/`calendars`, the month's `EventBar`, the agenda's strip (`AgendaList`) | `ui/calendar/` |
  | Today's strip (`DateViewModel.events`) | `ui/lists/DateScreen.kt` |

- **Access.** The manifest asks for `READ_CALENDAR` only. Turning "Show calendar events" on asks at run time if it isn't granted; nothing else asks. Refused or revoked, every flow is empty, and Settings shows "Calendar access is off" with Open settings (the app's page). `DeviceEvents.checkAccess()` runs whenever the app comes to the front (`LifecycleResumeEffect` in `BackLogApp`), so a grant made in the phone's settings shows on return. Android kills the process when a permission is revoked, so a revocation is always seen at the next start.
- **Reading.** `AndroidEventSource` queries `Instances` over 5.25's `window`, leaving out cancelled occurrences (`STATUS = STATUS_CANCELED`), on `Dispatchers.IO`. Each flow is a `callbackFlow` with a `ContentObserver` on `CalendarContract.CONTENT_URI`, conflated, and reads again on every change while a screen collects it. Registering an observer without the permission throws, so it's caught and nothing is read.
  - All-day `BEGIN`/`END` are read in UTC: the first date is `BEGIN`'s, the last is the day before `END` (never before the first). `EventRowsTest` runs with the JVM's zone set to Los Angeles to prove it.
  - Colours: `DISPLAY_COLOR`, else `CALENDAR_COLOR`, else grey (`0xFF9E9E9E`), always made opaque, because some sync adapters store 24-bit RGB.
  - `declined` is `SELF_ATTENDEE_STATUS == ATTENDEE_STATUS_DECLINED`; tentative and unanswered show.
  - A blank title reads "(No title)", as the phone's calendar app says. Ids are `<event id>@<BEGIN>` (`EventLink`), which a tap uses to open the event.
  - The picker and events cover every calendar the provider has, whatever its `VISIBLE` flag in the calendar app: BackLog's checkboxes are the one control.
  - **Just after a grant, Android 12's provider can still refuse.** On API 31, `CalendarProviderTest` failed about one run in three when the permission was granted just before the first query: `checkSelfPermission` already passed, but the provider threw `SecurityException`, which the reader turned into an empty list. A user who has just tapped Allow would have seen no events until the calendar next changed. A refusal while access holds is now tried again, up to 10 times, 200 ms apart (`readGranted`); 5 runs in a row then passed. A refusal once access is gone still gives nothing at once.
- **When things are read again:** a provider change (observer), a setting, access, the date (`currentDate`) and every time signal. `forwardTimeChanges` now takes a callback and calls both `dates.timeChanged()` and `events.timeChanged()`, as does `ReminderEvent.TimeChanged`. `DeviceEvents` lays out again on every tick, not only when the zone id changes, so a clock set by hand still moves what has ended.
- **Today.** A "Schedule" group header and the strip go above Overdue and Today; `DateViewModel.events` is separate from the tasks' state, so the count, Home's tile, `todayCount()`, the widgets and the all clear never see events. The strip lays out again at `schedule`'s `nextChangeMs` with a `delay` (no polling). Ended events are at 45 % opacity, as on the Mac, or gone with "Hide events that have ended". Planned has no strip.
- **Calendar.** The agenda puts the strip under the day's heading, before the tasks, with the whole day and nothing faded: D51 fades and hides ended events only in Today's strip, as the Mac's calendar does. The month grid draws a 14 × 2 dp bar under the dots in the first event's colour; a day without events keeps the space, so rows line up. TalkBack adds "3 events" to a day.
- **Read-only.** An event has no checkbox, menu, swipe or drag. A tap opens it in the phone's calendar app (`ACTION_VIEW` on `Events/<id>` with `EXTRA_EVENT_BEGIN_TIME`, `EXTRA_EVENT_END_TIME` and `EXTRA_EVENT_ALL_DAY`), or says "No calendar app can open this event". The first test run found that a plain `clickable` also fires after a long press, and after a horizontal swipe that stays on the event, so both opened the calendar app. Now `combinedClickable(onLongClick = {})` takes the long press and a horizontal drag detector consumes the swipe, so neither does anything. The semantics (`clearAndSetSemantics`) come before the click modifiers, so no long-press action is announced.
- **TalkBack:** "Event, Standup, 10:00 to 10:30, Work" (the calendar's name), "all day" for all-day events, and ", ended" in Today's strip.
- **Settings** has the section after Organise. It was first under Appearance, which pushed Contexts and Statuses below the fold and broke two `AppTest`s that tap them without scrolling.
- **Pitfall for tests:** a test that taps or long-presses an event on the emulator opens Google Calendar, which then starts Google's sign-in, and the run hangs until it times out. Tests never tap an event; find events by their TalkBack words (`Event, <title>,`), since the strip's text is in the description, not in text nodes.
- **The real-provider test** (`CalendarProviderTest`) grants the app `READ_CALENDAR` with `UiAutomation.grantRuntimePermission`. It writes as the shell, through `adoptShellPermissionIdentity(WRITE_CALENDAR, READ_CALENDAR)` only while writing; the shell holds both on the emulator images. The app never declares `WRITE_CALENDAR`, and the test checks that. It runs only where `Build.HARDWARE` is `ranchu` (or `PRODUCT` starts `sdk`), adds a local calendar (`ACCOUNT_TYPE_LOCAL`, as a sync adapter) and deletes it afterwards. The declined event is an attendee row whose email is the calendar's owner account; the provider then sets `SELF_ATTENDEE_STATUS` itself.
- **Seeding the emulator's calendar by hand**, for screenshots: `adb shell content insert --uri 'content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=…&account_type=LOCAL' --bind …`, then events into `content://com.android.calendar/events` (an all-day one with `allDay:i:1`, UTC midnights and `eventTimezone:s:UTC`). `pm grant com.backlog.app android.permission.READ_CALENDAR`, and the setting can go in through `run-as com.backlog.app` into `shared_prefs/settings.xml`. Typing with `input text` on the API 36 image can open Gboard's stylus tutorial; `settings put secure stylus_handwriting_enabled 0` stops it.
- **Evidence, 17 Dec 2026.**
  - `:androidApp:testDebugUnitTest`: 90 pass, 9 of them new in `EventRowsTest`: an all-day instance read in UTC with its end excluded (the JVM's zone set to Los Angeles); one-day and zero-length all-day events; a timed event's instants, id, calendar, title and location; a missing colour falling back to the calendar's, then grey, and RGB made opaque; declined against accepted, tentative, invited, none and missing; blank titles and locations, and rows with no id or start; `EventLink`; calendars and their order; TalkBack's words. `lintDebug`: 0 errors, and the 1 warning already there (no app icon).
  - `ANDROID_SERIAL=emulator-5554 … connectedDebugAndroidTest` on `BackLog_API_36`: **174 pass**. New: `DeviceEventsTest` (5), `CalendarProviderTest` (2) and six previews in `PreviewsTest`.
    - `todayAndTheAgendaShowTheStripAndNoCountChanges`: Home's tile and `todayCount()` stay at 1 with events; Today's strip is above the task, with TalkBack's words; the agenda shows the strip above the task; today's cell says "1 task" and "2 events"; Planned has no strip.
    - `anEventCantBeTickedSwipedOrDraggedButADropOnItsDayReschedules`: no toggle state or long-press action, and a long press, two swipes and a long-press drag leave the database unchanged and lift nothing; then a task dragged onto a day with an event moves there.
    - `anEndedEventFadesInTodaysStripAndGoesWithHideEnded`: one event marked ended by the strip's timer, another once `clockOffset` passes its end and `timeChanged()` fires; both gone with "Hide events that have ended", and back without it; the count unchanged.
    - `settingsChooseCalendarsDeclinedInvitationsAndTheSwitch`: through Settings, unticking Birthdays hides its event, "Hide declined invitations" hides the declined one, and turning the switch off empties Today and the agenda.
    - `refusedAccessShowsNothingAndSettingsSaysSo`: nothing shows, Settings says access is off with Open settings, and a grant shows the calendars once the app is back in front.
    - `CalendarProviderTest`: on the emulator's provider, a 23:00–01:00 event, a two-day all-day event, a daily ×3 repeat and a declined invitation, each on the right days in the shared order, with the calendar's colour made opaque; and an event inserted while the flow is collected arrives through the observer.
  - On `BackLog_API_31` (Android 12, the minSdk): **173 of 174 pass**. The one failure is `PreviewsTest.everyPreviewDraws`'s list-light check (line 212, "Sync from Mac" shown in the Completed group). It fails the same way on `main` (line 199 there; this task added 13 lines above it), so it's an existing issue on API 31 that this task didn't cause. The first API 31 run also found the grant timing above; after the fix, both `CalendarProviderTest`s pass.
  - **Screenshots on API 36** of the real app, reading the emulator's own provider (three local calendars, nine events, seeded as the shell) with `READ_CALENDAR` granted: Today, the calendar and its agenda, in light, dark, black background and 1.3× text, plus Settings › Calendar events in dark. Checked by eye: the strip above Today's tasks, with the standup and design review faded at 13:15; the flight across midnight; all-day chips in their colours; the bars under the 15th to the 18th and the 20th; Today's count staying at "1 open". Previews (`ScheduleStripPreview`, `CalendarEvents*`) saved and checked the same way. The seeded calendars were deleted afterwards and the emulator's night mode set back to auto.
- **Your check on the phone, 17 Dec 2026** (the debug build from `main` at the merge): with access granted, your calendars and their events showed, and you could tick and untick calendars in Settings. An event added in the phone's calendar app showed up in BackLog at once, without reopening it. Nothing can be written to the phone's calendars: the app doesn't hold `WRITE_CALENDAR`, which `CalendarProviderTest` checks.

---

### 5.28 Mac menu bar: rows that fit, and only Today, Planned and lists
**Depends on:** 5.17, 5.19 · **Source:** [dogfood.md](dogfood.md) items 27 and 28 · **Decisions:** D52, D47, D42

**Build**
- **Views (item 28, D52).** `MenuBarModel.views` becomes Today, Planned, then the lists in the sidebar's order. Remove what only the calendar and context views used:
  - in `MenuBarModel`: the `.calendar` and `.context` branches of `show`, `title` and `loadedSections`; `calendarSections`, `calendarDays`, `Section(day:today:)` and its `title(of:today:)`, `upcomingDays`; the context observation; and `contextTasks`, `contexts` and `dates` from `init` if nothing else needs them;
  - in `MenuBarView`: the context prompt, the calendar's and the context's empty text, ghost rows (`isGhost`, `Section.ghostIds`, the dashed circle) and the calendar's time-only chip.
  - Keep `shown` falling back to Today when the selected list is deleted, and the window opening on Today.
  - `DateViewRepository.upcoming()` stays in `shared` (D52).
- **Rows that fit (item 27).** First reproduce and measure. Host `MenuBarView(app:)` as the content view of an `NSPanel` (5.17's Notes) on a scratch profile seeded with rows like the screenshots': short titles, list names, a timed due chip with a bell, priority, repeat, and a task with sub-tasks. Measure the content's width and each row's frame in Today and Planned, and compare a list's view. Confirm the cause in item 27's finding, or record the real one.
- Fix it so the window's content is never wider than 360 pt and every row stays inside it. The chevron and checkbox always show, the title keeps its 90 pt (`MenuBarTaskRow.titleMinWidth`), and the due chip stays (5.19). If the list's name is the cause, it gives way too: it truncates, or it goes as its own step before the chips' later steps. Choose from the measurement, and say which in the Notes.

**Done when**
- A test hosts the whole menu bar content, not one row, at 360 pt in Today and Planned, with rows like the screenshots'. Every row's frame lies within the window. Run it before the fix and record that it fails.
- Screenshots of the hosted window, light and dark, in Today, Planned and a list, before and after: chevrons and chips whole, and nothing shifted sideways.
- `MenuBarViewsTests` steps Today → Planned → each list → back to Today, forwards and backwards, with no calendar or context view. Checks that existed only for the removed views go; every other existing test passes.
- Checked by you in the real menu bar of the Release build, which scripted checks can't open (5.17's Notes). `/Applications/BackLog.app` is updated to it.

**Notes:**
- **Cause (item 27), measured.** Not quite the finding's guess. The window's content is a `VStack` held to 360 pt by `.frame(width:)`; its width is its widest row's, every row (the title is `maxWidth: .infinity`) then lays out at that width, and the frame centres it, so every row loses both ends. What made a row too wide was the list's name: a plain `Text` between the title (`minWidth: 90, maxWidth: .infinity`) and the chips (`ViewThatFits`, priority 1). `HStack` offered the chips the width left after the title's 90 pt and the name's minimum (about an ellipsis), so they took a wide step. Then it placed the name, the less flexible of the two, at its full width, which left the title under 90 pt, and the title's minimum held, so the row overflowed. A list's own view has no name, so it fit. Offered 360 pt, before the fix:
  - Today: "Call bank · Personal · Today 17:00 · !!! High" 376 pt, so the list was 375 pt (−7.5…367.5).
  - Planned: "Walking · Habits · ↻ · Today · !! Medium" 366, "Call bank" 376, the long-titled row 394 (the title stuck at 90 while the name and every chip took full width), so the list was 393 pt (−16…376), and the expanded task's "Hide sub-tasks" chevron spanned −8…8, off the window's edge.
  - Checkboxes sat at x = 26 in a list, 18.5 in Today and 10 in Planned.
- **The fix: the name is a step, shown whole or not at all.** It joins the chips in `ViewThatFits` (`MenuBarTaskRow.trailing`, `fixedSize`), so the title always keeps its 90 pt and the name never shows as a stub like "P…". The menu bar's steps are now: name and every chip; the name without the notes mark and fields; the name without the repeat; no name; no priority; the due chip alone. So the name goes after the repeat mark and before the priority and status. In the screenshots' rows the name shows for Walking, Clean up, Pillow, Trip and Pay rent. It goes for Call bank, whose timed due chip and High need the room, and for the long title. Truncating was the other choice; it would have cut short names like "Shopping" to a few letters on busy rows.
- **The test** (`MenuBarFitTests`, light and dark) hosts `MenuBarView(app:)` as a borderless `NSPanel`'s content on a fresh database (not a scratch profile: the test process's own database, as the other hosted tests use), seeded with the screenshots' rows: Walking (Habits, daily, !!), Pillow x3 (Shopping, !!!), Clean up Masala container (Home), Pay rent (Home, 3 days overdue, !), Call bank (Personal, 17:00, reminder, !!!), Trip with two sub-tasks, expanded, Dentist (tomorrow 09:00, reminder, !!) and a long weekly title. In Today, Planned, Habits and Personal it checks: the window is 360 pt; every element's frame in the accessibility tree lies inside it; every row offered 360 pt takes no more; and each task's checkbox has one x across the four views. Frames come from the in-process accessibility tree through `AnyObject`'s dynamic lookup (`accessibilityFrame?()`), because SwiftUI's `AccessibilityNode`s don't cast to `NSAccessibilityProtocol` and answer nothing through `accessibilityAttributeValue`; this needs no Accessibility permission. The system scroller's frame overhangs its scroll view by 1 pt, so scroll bars are skipped (the scroll area is checked). **Before the fix: 32 failures** (the figures above). After: passes.
- **Views (item 28, D52).** `MenuBarModel.views` is `[.today, .planned] + lists`; `init` takes only `tasks`, `lists`, `dateViews` and `quickAdd`. Gone: the calendar's sections (`calendarDays`, `calendarSections`, `Section(day:today:)`, `title(of:today:)`, `upcomingDays`), `Section.ghostIds`, the context observation, the context prompt, the calendar's and context's empty text, the ghost row and the calendar's time-only chip. `SidebarItem` still has `.calendar` and `.context`, so the switches in `title`, `loadedSections` and `empty` give them an empty value under a comment that they're never shown. `show` presets the list for a list's view and `.quickAdd` otherwise. `DateViewRepository.upcoming()` stays in shared with its tests, with no caller in either app.
- **Tests changed:** `steppingGoesThroughTodayPlannedAndTheListsAndWrapsEitherWay` (both ways, and no calendar or context), new `aNewListJoinsTheViews` (a list joins, a context doesn't), `eachViewShowsItsOpenTasks` without its context step, and `aTaskGoesToTheShownList` (Today and Planned use quick-add's defaults, a list's view its list, and `@errands` still files the context). `CalendarTests`' two menu-bar calendar tests went with the view.
- **Evidence:**
  - `xcodebuild … test`: 274 tests pass.
  - Screenshots of the hosted window, light and dark, in Today, Planned, Habits and Personal, before and after (`TEST_RUNNER_BACKLOG_PREVIEWS=1`, given a window background so dark mode's text draws). Before: Today's rows sit 7.5 pt left, with the chips against the right edge; Planned's sit 16 pt left, the "!!!" chips are cut off on the right and the sub-task chevron on the left. After: every view's rows line up with a list's, chevrons and chips whole.
  - The Release build succeeds.
  - **Checked by you (17 Dec 2026)** in the Release build, in the real menu bar: Today's and Planned's rows are whole and line up, and ‹ › step through Today, Planned and the lists.
  - `/Applications/BackLog.app` was updated to this Release build.

---

The Android event restyle tasks (5.29–5.31) share these rules:
- Read D53 first, then [HANDOFF-today.md](../design/android-redesign/HANDOFF-today.md), its screenshots, and `designs/today.html` for exact sizes. D53 overrides the handoff where they disagree. D51 still holds where D53 doesn't change it.
- Read 5.27's Notes first. They cover the event source, `DeviceEvents`, the tap, long-press and swipe handling, TalkBack's words, and the pitfall of tapping an event in a test, which opens Google Calendar's sign-in and hangs the run. Tests still never tap an event; they find events by their TalkBack words.
- Reuse the redesign's components: `SegmentedGroup`/`segmentedItems`, `SegmentedRow`, `MetaChip`, `GroupHeader` and the theme's tokens. Don't make parallel versions. A component that needs a new slot (such as a trailing button on `GroupHeader`) gets it, and its other callers don't change.
- Events still never reach the database, sync, export, counts or widgets (D51, and the out-of-scope list for 5.25–5.27). The one count is Today's header (D53).
- No `Color(0x…)` outside `ui/theme/`. Event colours come from the OS at run time (D51, D53).
- Every **Done when** includes:
  - screenshots on the API 36 emulator next to the handoff's (dark, 390 dp), plus light, black background and 1.3× text, with nothing clipped, reading the emulator's own calendar provider seeded as 5.27's Notes describe;
  - `@Preview`s with `PreviewEvents`;
  - `:androidApp:testDebugUnitTest :androidApp:lintDebug`, and `ANDROID_SERIAL=emulator-5554 ./gradlew :androidApp:connectedDebugAndroidTest` on `BackLog_API_36` and `BackLog_API_31`. 5.27's Notes record one known failure on API 31 (`PreviewsTest`'s list-light check). Say whether it's still there; it's not this task's to fix.

---

### 5.29 Device events: replies and events in progress
**Depends on:** 5.25, 5.26, 5.27 · **Decisions:** D53, D51

**Build**
- In `com.backlog.model` (`DeviceEvents.kt`):
  - Add `EventReply`: `NONE`, `ACCEPTED`, `TENTATIVE`, `NEEDS_ACTION`, `DECLINED`.
  - `DeviceEvent` takes `reply: EventReply` in place of `declined: Boolean`, and `declined` becomes a property derived from it. `allDay(…)` and `timed(…)` take `reply` too.
  - `DeviceEventLayout.shown` doesn't change.
- `ScheduleItem` gets `inProgress`: true for a timed event whose start is at or before now and whose end is after now; never for an all-day one. It's never true together with `ended`.
- `Schedule.nextChangeMs` becomes the next of today's starts or ends after now, up to midnight, so the strip's timer fires when an event starts as well as when one ends. Update its KDoc. With "Hide events that have ended" on, an ended event's start no longer counts, because the event is gone.
- **Android's reader** (`ProviderRows.kt`) maps `SELF_ATTENDEE_STATUS` as D53 says: `ATTENDEE_STATUS_NONE` (or missing) is none, `ACCEPTED` is accepted, `TENTATIVE` is tentative, `INVITED` is needs action and `DECLINED` is declined. `PreviewEvents` and `FakeEventSource` callers pass a reply, and the previews include one tentative and one needs-action event.
- **The Mac's reader** (`EventKitSource.swift`) maps the current user's `participantStatus`: `.accepted` is accepted, `.tentative` is tentative, `.pending` is needs action and `.declined` is declined. Anything else, and no current user, is none. The Mac's views stay as they are (D53): its popover's "You declined this invitation" reads `declined` as before. `PreviewData.swift` and `DeviceEventsTests.swift`, which build events, pass a reply.

**Done when**
- `./gradlew :shared:allTests :shared:testAndroidHostTest` passes, with new tests:
  - `declined` follows the reply, and `shown` with "Hide declined invitations" hides only declined events;
  - `inProgress` holds at the start and up to just before the end; it's false at the end, where `ended` is true; and an all-day event is never in progress;
  - `nextChangeMs` is the next start when that comes before every end, the next end otherwise, and null when nothing starts or ends before midnight; with "Hide events that have ended", an ended event doesn't count.
- `EventRowsTest` reads each `SELF_ATTENDEE_STATUS`, and a missing one, into the right reply.
- `:androidApp:testDebugUnitTest :androidApp:lintDebug` and the Mac app tests pass. The Mac's build and its event tests show the Swift side compiles against the new constructor.
- `CalendarProviderTest` (emulator only) still finds its declined invitation as declined. It also adds a tentative one and finds it as tentative.

**Notes:**
- Done 17 Dec 2026, on branch `task/5.29-event-replies`.
- **Model.** `EventReply` sits in `DeviceEvents.kt` beside `DeviceEvent`, whose last parameter is now `reply`; `declined` is `reply == DECLINED`. Swift sees it through SKIE as `EventReply` with cases `.none`, `.accepted`, `.tentative`, `.needsAction` and `.declined` (a non-optional `.none`, so no clash with `Optional.none`).
- **`ScheduleItem.inProgress`** defaults to `false`, so Android's `asSchedule()` (the agenda's whole-day strip) still builds items as before; the agenda never shows "Now" (D53). An event carried over from yesterday that hasn't ended is in progress. An event with no length is never in progress: at its start it's already ended.
- **`nextChangeMs`** takes the starts and ends of the strip's own items, after now and up to midnight. An ended event's start and end are both at or before now, so dropping it with "Hide events that have ended" can never change the answer; the test checks the outcome rather than a special case. An overnight event's start now counts; before, the strip set no timer for it.
- **Android.** `InstanceRows.reply(status)` maps `SELF_ATTENDEE_STATUS`; an unknown value is none, like a missing one. `DeviceEvents.schedule()` needs no change beyond its KDoc: its `distinctUntilChanged` sees `inProgress` flip at a start, so 5.30's "Now" comes on time. `PreviewEvents`: Standup accepted, Design review needs action, Lunch with Alex tentative, Budget sync declined. `CalendarProviderTest` adds "Offsite", a tentative invitation, through a `reply(event, status)` helper; the provider sets `SELF_ATTENDEE_STATUS` from the attendee whose email is the calendar's owner account.
- **Mac.** `EventKitConversion.reply(_:)` maps `EKParticipantStatus?`; `.unknown`, `.delegated`, `.completed` and `.inProcess` are none. The views don't change. `TodaySchedule` now also wakes at an event's start and lays out the same strip; `DeviceEventsTests` checks the timer moves from Review's start (11:00) to its end (12:00).
- **Checks.** `:shared:allTests :shared:testAndroidHostTest`: 520 tests on jvm and the Android host, 522 on macosArm64, none failing; `DeviceEventLayoutTest` has 27 (8 new: in progress at the edges, all-day never in progress, next start, next end, nothing before midnight, a hidden ended event, `declined` following the reply, "Hide declined" hiding only declined). `:androidApp:testDebugUnitTest :androidApp:lintDebug` pass, with `EventRowsTest.theReplyIsTheSelfAttendeeStatus` over all five statuses, a missing one and an unknown one. Mac tests: 275 in 36 suites pass, among them the new `eventKitsParticipantStatusGivesTheReply`. Connected on `BackLog_API_36` (`ANDROID_SERIAL=emulator-5554`): `CalendarProviderTest` (2) and `DeviceEventsTest` (5) pass, with the declined invitation read as declined and the new one as tentative.

---

### 5.30 Android Today: events as grouped rows
**Depends on:** 5.29 · **Spec:** Android app › Screens (Today) · **Decisions:** D53, D51, D41, D42

**Build**
- Three commits, as the handoff asks: the header and the label rows, then the event rows, then Hide and Show.
- **Header** (`DateScreen`'s Today only):
  - The badge is the 52 dp rounded square with 18 dp corners (`primary` on `primaryContainer`).
  - The line under the title is "EEE d MMM · N tasks · M events", from the app's `DateFormats` and the counts as D53 defines them. Use "1 task" and "1 event" for one. Leave the events part out when the Schedule is hidden.
  - Planned's header stays as it is.
- **Label rows.** "Schedule" with "N events", "Overdue" (in the error colour) with "N open", and "Today" with "N open". Each is `GroupHeader` with a count, in the handoff's sizes. Schedule's row also has the Hide ⌃ / Show ⌄ text button.
- **Event rows** (`events/EventViews.kt`), in a `SegmentedGroup` as D53 describes: the badge, the title, and the time, calendar and reply tags. Ended events are drawn at reduced emphasis. In-progress events read "Now – …". The tap, long-press and swipe handling and the semantics come from 5.27 unchanged. TalkBack's words gain the reply and the state (D53).
- **Colours.** An `EventColors` helper (in `ui/theme/`, or `events/` if it takes the scheme as input) turns an event's ARGB and the current scheme into its container and content colours, as D53 says. Use `androidx.core.graphics.ColorUtils` for contrast and blending, and cache by colour and scheme. With the black background, the container goes over that theme's `surfaceContainer`.
- **Hide and Show.** Add `AppSettings.schedulesCollapsed` (or a name that fits `AppSettings`'s other keys). The button toggles it. TalkBack reads "Hide schedule" or "Show schedule", and the label row is a heading. The change animates as other rows do (`animateItem`, D42) and is instant with reduced motion.
- **The section is hidden** in every case D53 lists. Today's empty state or all clear still shows under it, or alone when it's hidden.
- Remove `ScheduleStrip`, `AllDayChip`, `TimedLine` and `ENDED_ALPHA` only once 5.31 no longer uses them. Until then the agenda keeps the strip. If 5.30 and 5.31 run in one session, remove them in 5.31.
- **Previews,** as the handoff lists them: no events, 2 events, 6 events (one all-day, one in progress, one ended, one tentative), and Schedule collapsed. Each in dark, and the 6-event one in light and at 1.3× text. Also an `EventColors` preview of the light yellow and dark blue calendars in every scheme.

**Done when**
- The emulator's Today matches `today.png` and `today-schedule-hidden.png` in dark, within normal platform differences, apart from the "Today" label (D53). Seed the emulator's calendar with two "Tentative" events at 5:30–6:00 pm and 9:00–10:00 pm in a green calendar named "Test". Also take light, black and 1.3× screenshots.
- Unit tests for `EventColors`: a light yellow and a dark blue calendar, and the handoff's green, each reach 4.5:1 for the content colour on its container, in light, dark and black. The green comes close to the handoff's example in dark.
- Connected tests (`DeviceEventsTest`, updated where text changed):
  - Today shows the Schedule label with its count, and the event rows by their TalkBack words, in the shared order. The header line reads "… · 1 task · 2 events", and Home's tile and `todayCount()` don't change.
  - Hide leaves the label row only, and the setting is saved. A new container on the same settings opens Today collapsed. Show brings the rows back.
  - The section is gone, label and all, with no events, with access off, with the setting off and with every event ended under "Hide events that have ended". The header then has no events part.
  - With `clockOffset`, an event reads "now on" while it's on and "ended" after. The strip's timer changes it at the start, without a new emission from the source.
  - A tentative event reads "tentative", an invited one "not responded", and an accepted one neither.
  - The existing checks still pass: an event can't be ticked, swiped or dragged, hidden calendars and declined invitations go, and the all clear and the empty state still show under the section.
- **You check, on your phone:** Today with your real calendars, expanded and collapsed, with collapsed kept after the app is closed and reopened. Each calendar's tag is readable. Tapping an event opens it in the calendar app.

**Notes:**
- Built 17 Dec 2026 on `task/5.30-today-event-rows`, in the handoff's three commits (header and label rows, event rows, Hide and Show) plus a fix the previews found. Every Done when item is met, including your check on the phone (below).
- **Where things are:**

  | Item | File |
  | --- | --- |
  | `DateScreen` (state) and `DatePage` (drawn, for previews); `ScheduleToggle`; the Today previews | `ui/lists/DateScreen.kt` |
  | `GroupHeader`'s new `count`, `trailing` and `bottom`; `counted`, `todayLine` | `ui/lists/TaskScreen.kt` |
  | `EventRow`, `EventText.tag`/`reply`/`spoken`, `ENDED_TAG_ALPHA`, `EventColorsPreview` | `events/EventViews.kt` |
  | `EventColors`, `EventPair`, `eventColors(argb)` | `ui/theme/EventColors.kt` |
  | `MetaChip`'s `container`/`content` overrides and `leading` slot | `ui/tasks/MetaChip.kt` |
  | `DateFormats.timeSpan` | `ui/tasks/Dates.kt` |
  | `AppSettings.scheduleCollapsed` (key `scheduleCollapsed`) | `data/AppSettings.kt` |
  | `PreviewEvents.sixEvents()`, `handoffSchedule()`, `handoffCalendar`, `lightYellow`, `darkBlue`, `allById` | `events/PreviewEvents.kt` |
  | `ic_calendar_today` (Material Symbols Rounded, as 4.1's Notes say) | `res/drawable/` |

- **Header.** "Thu 17 Dec · 5 tasks · 2 events" is `todayLine(formats.weekdayAndDay(today), …)`, so the date is the locale's (`Thu, Dec 17` on the US-English emulator). "N tasks" is the open rows shown, as "N open" was; the events part is the Schedule's count and goes when the Schedule is gone, not when it's collapsed (the handoff's collapsed screenshot keeps it). The badge is `BackLogShapes.iconContainer(52.dp)`, 18.2 dp corners, the same shape as Planned's. Planned's header and its group names don't change.
- **Label rows** are `GroupHeader` with a `count` (rolling, `onSurfaceVariant`, regular weight), read with the name as one heading. Today's sit 22 dp below the group before and 10 dp above their rows, as `today.html`; the first, under the title block's 16 dp, 6 dp. With a trailing button the name and count take all the room it leaves: the first version split it with a spacer, and the 1.3× preview cut "6 events" to "6 eve".
- **Event rows** are laid out as `TaskRow` is (the 48 dp leading slot at 4 dp, title at 17 sp from 21 dp, chips 6 dp apart), so the two groups line up. Tags: the time tag is a `MetaChip` with the event's pair and `ChipEmphasis.TODAY`'s semibold weight; the calendar tag is a plain `MetaChip` with the dot in `leading`; the reply tag is a plain `MetaChip`. An event whose calendar isn't known has no calendar tag. Ended: title `onSurfaceVariant`, badge and tags at 60 %. `EventRow(live = false)` is for 5.31's agenda: nothing faded, no "Now", no state in TalkBack's words. The tap, long-press and swipe handling and `clearAndSetSemantics` are 5.27's, unchanged.
- **The time tag** says a shared am or pm once, as the handoff does: `DateFormats.timeSpan` formats both ends and drops the marker from the first when both end with it ("5:30 – 6:00 PM"), or from the second when the locale puts it first ("오후 5:30 – 6:00"). 24-hour locales get "17:30 – 18:00". An overnight event reads "10:30 PM – 6:15 AM".
- **Colours (`EventColors`).** Container: the event's colour at 22 % over the scheme's `surfaceContainer`, so the black theme's lower container is used. Content: the colour moved toward white (dark container) or black (light one) in 1 % steps of an sRGB mix until it reaches **6.5:1** on the container, and is lighter (or darker) than it. Pairs are cached by colour and `surfaceContainer`.
  - *Why 6.5 and not 4.5:* at 4.5:1 the handoff's green hardly moves (content `#1CBB62` against the handoff's `#6FDDA8`), because the bright green already has about 4.5:1 on its dark container. The handoff's own example has 6.8:1. At 6.5:1 the green gives container `#19412F` (the handoff's, exactly) and content `#79D7A2`. Every pair still clears WCAG's 4.5:1, which the tests check. D53 is refined to say so.
  - *Why not `ColorUtils`:* it calls `android.graphics.Color`, which is a stub that throws in plain JVM unit tests, and the app has no Robolectric. Compose's `Color.luminance()` is WCAG's relative luminance in pure Kotlin, so the same maths runs in the app and in `EventColorsTest`.
  - The pairs, on BackLog's own schemes:

    | Calendar | Light | Dark | Black |
    | --- | --- | --- | --- |
    | light yellow `#FFF59D` | `#575335` on `#F1EFE1`, 6.75:1 | `#FFF59D` on `#4F4F3F`, 7.45:1 (kept as it is) | `#FFF59D` on `#434231`, 9.12:1 |
    | dark blue `#1A237E` | `#1A237E` on `#BFC1DA`, 7.48:1 | `#A1A5CA` on `#1C2138`, 6.61:1 | `#9398C2` on `#11132A`, 6.53:1 |
    | green `#0BB656` | `#055227` on `#BBE1D1`, 6.60:1 | `#79D7A2` on `#19412F`, 6.56:1 | `#4AC982` on `#0D3421`, 6.51:1 |

    A light yellow's container in the light scheme is barely darker than the row; its content and dot carry the colour.
- **Hide and Show.** `ScheduleToggle` is a 32 dp pill (text 13 sp medium, a 16 dp chevron) in the label row. Compose stretches its touch area to 48 dp without moving the row (uiautomator reports 48 dp bounds). TalkBack reads "Hide schedule" or "Show schedule". Collapsed, the event rows leave the lazy column with `animateItem()`, which is instant with "Remove animations". The setting is SharedPreferences (`AppSettings`, D53), read on start.
- **Kept for 5.31:** `ScheduleStrip`, `AllDayChip`, `TimedLine`, `ENDED_ALPHA`, `asSchedule` and the strip's previews, which the agenda still uses. The strip's TalkBack words now include the reply too.
- **TalkBack:** "Event, Standup, 10:00 to 10:30, Work, tentative, now on"; "…, not responded"; "…, ended". Accepted, declined and none add nothing.
- **Previews** (in `PreviewsTest`): `TodayNoEvents`, `TodayTwoEvents` (the handoff's), `TodaySixEvents` (all-day, ended, in progress and unanswered, tentative, declined, overnight) in dark, light and 1.3× text, `TodayScheduleHidden`, and `EventColorsPreview` (light yellow, dark blue and the green, in light, dark and black).
- **Seeding the emulator for screenshots** (a throwaway instrumented class, not committed, wrote the handoff's lists and tasks to the real database):
  - `AppSettings` written from an instrumented process is lost: `edit {}` applies asynchronously and the process ends first. Write `shared_prefs/settings.xml` through `run-as` with the app stopped instead (`showsEvents`, `wallpaperColors`, `blackBackground`).
  - The emulator's clock can be set without root: `settings put global auto_time 0`, then `cmd alarm set-time <ms>`. Put `auto_time` back to 1 afterwards. A jump fires reminders that fall due.
  - `wm density 443` gives the handoff's 390 dp on the 1080-px screen; `wm density reset` afterwards.
- **Evidence, 17 Dec 2026.**
  - `:androidApp:testDebugUnitTest`: 99 pass. New: `EventColorsTest` (5): every calendar at least 4.5:1 and on the right side of its container in light, dark and black; the container is the colour at 22 %; the green within 3/255 of `#19412F` and 16/255 of `#6FDDA8` per channel; a colour that already reads is kept; pairs are cached. `EventRowsTest` (+3): the reply and the state in TalkBack's words, the time tag's "Now", and `timeSpan` in UK 12-hour, Korean and 24-hour. `TextsTest.todaysLine`. `lintDebug`: 0 errors, the 1 warning already there (no app icon).
  - `ANDROID_SERIAL=emulator-5554 … connectedDebugAndroidTest` on `BackLog_API_36`: **177 pass**. `DeviceEventsTest` has 8 (3 new):
    - `todayAndTheAgendaShowEventsAndOnlyTodaysLineCountsThem`: the Schedule label with "2 events"; the line reads "… · 1 task · 2 events" while Home's tile and `todayCount()` stay at 1; the all-day event above the timed one, both above the task, by TalkBack's words.
    - `hideLeavesTheLabelRowAndIsKeptOnThisPhone`: no events, no section and no events part; then Hide leaves the label row and its count, and the setting is saved; a new `AppSettings` and container on the same file (the activity recreated) open Today collapsed; Show brings the rows back.
    - `anEventReadsNowOnWhileItsOnThenEnded`: an event starting 3 s later turns "now on" on the strip's timer alone, with nothing new from the source; past its end on `clockOffset` and `timeChanged()`, "ended".
    - `tentativeAndUnansweredInvitationsSaySo`: "tentative", "not responded", and neither for an accepted one.
    - The existing ones, updated where text changed, still pass, and now also check the line has no events part with access off, the setting off and every event ended under "Hide events that have ended". `PreviewsTest` checks the six new previews.
  - On `BackLog_API_31` (Android 12): **176 of 177 pass**. The failure is still the known `PreviewsTest` list-light check (5.27's Notes; line 227 now). It stops `everyPreviewDraws` before the new previews, so they were also run there with the list checks skipped in a local edit, not committed: every Today and event-colour preview passes. That run then fails at the `calendar-events-*` check ("Water the plants" not found, though the PNG draws it), which `main` does too on API 31 (checked in a worktree): another existing API 31 issue the list-light failure had been hiding. Neither is this task's.
  - Screenshots on `BackLog_API_36` at 390 dp, reading the emulator's own provider (a local green calendar "Test" with two "Tentative" events, 5:30–6:00 pm and 9:00–10:00 pm), BackLog's own colours, the clock set to 16:00: Today expanded and collapsed in dark next to `today.png` and `today-schedule-hidden.png`, plus light, black and 1.3× text. They match the handoff's layout, sizes and colours: the 52 dp badge, the line, the label rows and their spacing (58 dp between the two collapsed label rows, as in the handoff), Hide ⌃ and Show ⌄, the 30 dp badges, the green time tags and the "Test" tags. What differs is D53's: no Filter button, and "Today" where the mockup says "Tasks". At 1.3× nothing clips. At 21:15 (clock moved) the first event is faded and the second reads "Now – 10:00 PM". The calendar, the tasks and the app's data were deleted afterwards and the emulator's clock, density and night mode put back.
- **Your check on the phone, 17 Dec 2026** (the debug build from `main` at the merge): Today with your real calendars looked right expanded and collapsed, collapsed was kept after closing and reopening the app, each calendar's tag was readable, and tapping an event opened it in the calendar app.

---

### 5.31 Android calendar: events as grouped rows
**Depends on:** 5.30 · **Spec:** Android app › Screens (Calendar) · **Decisions:** D53, D51, D26

**Build**
- **The agenda** (`AgendaList`): under the day's heading, a "Schedule · N events" label row with no Hide or Show, and the selected day's events in 5.30's event rows, in a `SegmentedGroup`. A "Tasks" label row comes before the day's tasks when the day has events, and not otherwise. The day's tasks, ghosts and sub-tasks are drawn as now, and the empty text stays.
- As D51 and D53 say, the agenda shows the whole day as it is: no row is faded and no "Now" appears. Give the event row a parameter for this rather than a second row.
- **The month grid's** `EventBar` takes the first event's content colour from `EventColors`.
- Remove `ScheduleStrip` and the code only it used (`AllDayChip`, `TimedLine`, `ENDED_ALPHA`, `asSchedule` if nothing else uses it), and its previews and their entries in `PreviewsTest`.
- **Previews:** `CalendarEvents*` updated, plus an agenda with an all-day event, two timed events and tasks.

**Done when**
- Screenshots of the agenda and the month grid with events from calendars of several colours (light yellow and dark blue among them), in dark, light, black and 1.3× text. Side by side with 5.30's Today, the event rows look the same, apart from what the agenda doesn't fade.
- Connected tests (updated where text changed):
  - the agenda shows the Schedule label row and the events by their TalkBack words, then the "Tasks" label row and the tasks;
  - a day without events has neither label row;
  - an event can't be ticked, swiped or dragged;
  - dragging a task onto a day with events still reschedules it;
  - a past event on today's agenda isn't faded and has no "ended" in its TalkBack words.
- Nothing named `ScheduleStrip` is left (`grep`).
- **You check, on your phone:** the calendar's agenda and month grid with your real calendars.

**Notes:**
- Built 17 Dec 2026 on `task/5.31-calendar-event-rows`. Every Done when item is met, including your check on the phone (below).
- **Where things are:**

  | Item | File |
  | --- | --- |
  | `AgendaList` (the label rows and `EventRow(live = false)`), `EventBar`, the `CalendarEvents*` and `CalendarAgenda*` previews | `ui/calendar/CalendarScreen.kt` |
  | `LABEL_TOP`, `LABEL_FIRST_TOP`, `LABEL_BOTTOM`, moved from `DateScreen.kt` and made `internal`, so Today and the agenda share them | `ui/lists/TaskScreen.kt` |
  | `PreviewEvents.agendaDays()`: today a birthday (all day) and two timed events in Navy (`#1A237E`) and Lemon (`#FFF59D`), and bars on other days in both | `events/PreviewEvents.kt` |

- **The agenda.** Under the day's heading: the "Schedule" label row with "N events" (`GroupHeader` with a `count`, 6 dp above and 10 below, as Today's first label row), the selected day's events as `EventRow(live = false)` in one `segmentedItems` group, keyed `event:<id>@<date>`, then a "Tasks" label row (22 dp above, 10 below) and the tasks, ghosts and sub-tasks as before. `ScheduleItem(event, ended = false)` wraps each `EventOnDay`; with `live = false` nothing is faded, the time tag never says "Now", and TalkBack's words have the reply but no state. The rows animate in and out with `animateItem()` as the tasks do.
  - "Tasks" has no count: the day's list holds open tasks, ghosts and completed ones, so "N open" would read wrong. D53 is refined to say so.
  - A day with events and no tasks shows "Tasks" above the empty text ("Nothing due. …"), so the text doesn't read as being about the events. A day without events has neither label row and looks as it did.
  - The agenda's rows sit 8 dp in from the screen (its `contentPadding`), as its task rows always have; Today's are 12 dp. The event rows themselves are Today's.
- **The month grid's bar** is `eventColors(color).content`, the same pair as the rows (on `surfaceContainer`, though the grid is on `surface`: close enough, and it's the colour the rows use). Navy's bar is light lavender on the dark grids and navy on the light one; Lemon's is yellow on the dark grids and a dark olive on the light one, where the raw `#FFF59D` barely showed.
- **Removed:** `ScheduleStrip`, `AllDayChip`, `TimedLine`, `ENDED_ALPHA`, `asSchedule`, `EventText.span` (only `TimedLine` used it; two `EventRowsTest` assertions on it went, `tag` covers the same), `ScheduleStripPreview` and `ScheduleStripLargePreview`, and their `PreviewsTest` entries. `grep -rn ScheduleStrip androidApp` finds nothing. The Mac's own `ScheduleStrip` (`macApp/BackLog/Events/EventViews.swift`) stays: D53 keeps the Mac's look.
- **Previews.** `CalendarEvents*` (the busy week: 7 events today) now draw the rows and are 1400 dp tall (1700 at 1.3×). New: `CalendarAgendaDark`, `…Light`, `…Black` and `…LargeText`, the agenda with an all-day event, two timed events (Navy and Lemon) and two tasks.
  - *Pitfall:* a `PreviewsTest` capture is cut at the emulator's screen (about 914 dp on the 1080 × 2400 image), whatever the preview's height, and the lazy agenda doesn't compose rows below it. So the calendar checks scroll the agenda (`performScrollToNode` on the vertical scroller; the month's pager scrolls across) before looking for the tasks. Event tags aren't text nodes (`clearAndSetSemantics`), so checks read TalkBack's words for the calendar and the reply.
- **Evidence, 17 Dec 2026.**
  - `:androidApp:testDebugUnitTest`: 99 pass. `lintDebug`: 0 errors, the 1 warning already there (no app icon).
  - `ANDROID_SERIAL=emulator-5554 … connectedDebugAndroidTest` on `BackLog_API_36`: **179 pass** (177 before). `DeviceEventsTest` has 10, 2 new:
    - `theAgendaShowsTheScheduleThenTheTasksAndADayWithoutEventsNeither`: the Schedule label row and "2 events", no Hide or Show; the events by their TalkBack words (a tentative one says "tentative" and no state); the label, the all-day event, the timed one, the "Tasks" label row and the task, top to bottom. Tomorrow, with no events, has neither label row. With an event added to tomorrow and only a task there, "1 event", then "Tasks" above the task.
    - `aPastEventOnTodaysAgendaIsntFadedAndSaysNoState`: ended, in-progress and later events in one calendar. In Today the ended one says "ended" and the on one "now on", and a pixel of the ended one's badge differs from the later one's (faded). In the agenda all three read `spoken(event, calendar)` with no state, and the badges' pixels are identical.
    - The existing ones still pass: `anEventCantBeTickedSwipedOrDraggedButADropOnItsDayReschedules` (on the agenda's new rows: no toggle or long-press action; a long press, two swipes and a long-press drag change nothing; a task dropped on a day with an event moves there), and `todayAndTheAgendaShowEventsAndOnlyTodaysLineCountsThem`.
    - `PreviewsTest` checks the eight calendar previews: the label rows and count, the events in the shared order above "Tasks", Navy's and Lemon's names and "tentative" in TalkBack's words, no "ended" or "now on", and today's cell counting tasks and events apart.
  - Not run on `BackLog_API_31` this time: nothing here is version-sensitive (no SQL, no new API), and 5.30's Notes list the two `PreviewsTest` failures already there on API 31.
  - **Screenshots** on `BackLog_API_36` of the real app, reading the emulator's own provider: three local calendars (Lemon `#FFF59D`, Navy `#1A237E`, Test `#0BB656`) and seven events, seeded as the shell (5.27's Notes), and two tasks added through the calendar's +. At 21:57, so Standup and Lunch had ended and "Call with Sam" (9:30–10:30 PM) was on. The calendar's top and its scrolled agenda in dark, light, black and 1.3× text, and Today beside the agenda in dark. Checked by eye: the event rows are Today's, apart from what the agenda doesn't fade (Today greys Standup and Lunch and says "Now – 10:30 PM"; the agenda shows all four at full strength with "9:30 – 10:30 PM"); "Schedule 4 events", then "Tasks" and Pay rent; the bars under the 15th (green), 17th, 18th (Lemon) and 20th (Navy), each visible in every scheme; at 1.3× nothing clips. The calendars, their events and the app's data were deleted afterwards, and night mode and font scale put back.
- *Seeding tip:* text shared to `QuickAddActivity` (`ACTION_SEND`) becomes the title as it is, with no date parsed, so for dated tasks use the calendar's + (its quick-add presets the selected day) with `adb shell input text`.
- **Your check on the phone, 17 Dec 2026** (the debug build from `main` at the merge): the calendar's agenda and month grid with your real calendars.
