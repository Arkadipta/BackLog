# Phase 5: calendar and polish

This phase adds the calendar views, the spec's animated moments, and a dark-mode pass on both platforms. It's the spec roadmap's phase 5.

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
**Depends on:** 5.1 · **Spec:** Visual design and animation (whole section)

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

**Notes:** _(filled in by the session)_

---

### 5.4 Motion and polish: Android
**Depends on:** 5.2 · **Spec:** Visual design and animation (whole section)

**Build**
- The same table in Compose, using `animateItem` in lazy lists, plus haptics.
- When the system's "Remove animations" setting is on, every animation becomes a crossfade.
- A dark-mode pass, a check on your phone that it looks right in One UI, and empty states.

**Done when** the 5.3 checklist passes on your phone.

**Notes:** _(filled in by the session)_
