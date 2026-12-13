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

**Notes:** _(filled in by the session)_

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
