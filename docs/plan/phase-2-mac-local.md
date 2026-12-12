# Phase 2: Mac app, local only

This phase builds the Mac app on the local database, with no network yet. It's the spec roadmap's phase 2. Each task builds and tests from the terminal (`xcodegen generate`, then `xcodebuild`, per D3). For time-dependent behaviour such as midnight rollover, use the shared `Clock` rather than waiting for real time to pass. Use plain transitions throughout; the spec's table of animated moments is task 5.3.

Gate (spec): you use the app for a week in place of MS To Do on the Mac. Write down anything that gets in the way in `docs/plan/dogfood.md`. Anything that blocks daily use becomes a 2.x follow-up task before 3.5.

---

### 2.1 Mac app shell and lists
**Depends on:** 1.5 · **Spec:** Mac app › Three surfaces (1); Features › Lists and views; Visual design › Shared tokens, Look per platform · **Decisions:** D1, D3, D5

**Build**
- Replace the spike with:
  - the real app entry point;
  - database bootstrap, including the Inbox seed;
  - one `@Observable` model per feature, each wrapping the shared repositories. Shared code has no ViewModels.
- A `NavigationSplitView`:
  - The sidebar shows Today, Planned, a Calendar placeholder, and then the lists, each with icon, colour and open count, on the translucent sidebar material.
  - The middle column and the inspector are placeholders for now.
- List management:
  - create, rename, colour (the 8 named tokens, with light and dark values in the asset catalog) and icon (a curated SF Symbols picker);
  - drag to reorder;
  - delete, after a confirmation. The Inbox is protected.
- A Settings window scaffold with date order and default list, stored in UserDefaults. The date order is passed to the parser `ctx`.

**Done when**
- Lists and their order survive a relaunch.
- `xcodebuild test` runs a small Swift Testing suite for the models.
- The app builds from the terminal.

**Notes:**
- **Where things are.**

  | Item | Location |
  | --- | --- |
  | `LocalData`: the open database and all six repositories | `shared/…/LocalData.kt` (public class, internal constructor) |
  | `openLocalData(directory:)`, the Mac factory | `shared/…/LocalData.macos.kt`. Null is `Application Support/BackLog`; any other directory must exist |
  | `AppModel` (opens the database), `ReadyModels` (owns the feature models), `AppEnvironment`, `NavigationModel`, `RootView`, `MainView` | `macApp/BackLog/App/` |
  | `ListsModel`, `ListEditor`, `ListIcons`, `ListColor.color` | `macApp/BackLog/Lists/` |
  | `SidebarView`, `DateViewsModel` | `macApp/BackLog/Sidebar/` |
  | `AppSettings`, `SettingsView` | `macApp/BackLog/Settings/` |
  | `observe(flow, for: owner)`, `KotlinSendable.swift` | `macApp/BackLog/Support/` |
  | `TestDatabase`, `eventually`, `scratchDefaults` | `macApp/BackLogTests/` |

  4.1 adds `openLocalData(context)` in `androidMain`, through `LocalData.open(driver)`, and can then delete `DatabaseStatus`; the Mac half is already gone.
- **Models.** They live as long as the app, not the window, because the menu bar (2.6) needs them with the window closed. Each `start()`s its own observation tasks. 2.2 adds rows to `DateViewsModel`, which already forwards D10's time-change notifications to `timeChanged()`.
- **Every list write goes through `ListsModel.write`**, which shows the error and receives the `UndoSet`. 2.4 hands it to `UndoManager` there.
- **A Flow whose read fails crashes the app** (an uncaught Kotlin exception). The tests hit this by deleting a directory that was still being read. Don't delete or close a database while a model observes it; `LocalData` has no `close()` on purpose.
- **`observe` is concrete on `SkieSwiftFlow`.** A generic `AsyncSequence` version gave an isolated-conformance warning in Swift 6.
- **Reordering** shows at once and the Flow confirms it. Two moves within milliseconds can show the first order again for an instant, until the second emission arrives.
- **Lists.**
  - The Inbox can be renamed, recoloured, given an icon and reordered, but not deleted. The context menu, the Delete key and `ListsModel` all protect it.
  - `list.icon` holds an SF Symbol name from `ListIcons.all` (48 symbols). **4.1: map those names to Material icons.** An unknown name shows the default symbol (`tray` for the Inbox, else `list.bullet`).
  - Name, colour and icon are edited in one sheet, and only what changed is written.
  - A list deleted anywhere takes the selection back to Today, and closes its editor or its confirmation.
- **Additions to the task.** Planned has a count too. Cmd+Shift+N opens New List already; the rest of the key map is 2.4. The inspector has a toolbar button.
- **Settings.** The keys are `dateOrder` (`dayMonth`/`monthDay`) and `defaultListId` (absent = Inbox). A deleted default list falls back to the Inbox. `AppSettings.quickAddContext(lists:literalRanges:)` builds the parser `ctx`; 2.5 and 2.6 should use it, and pass `defaultList(in:)?.id` as `fallbackListId`.
- **The main window is a single `Window` scene**, so closing it quits the app for now. 2.6 changes that.
- **Test target.** It's hosted in the app. `AppEnvironment` keeps the host off the database. The first version linked a second copy of BackLogCore into the test bundle; CLAUDE.md has the fix. Release builds don't use `-force_load`.
- **Evidence, 1 Dec 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration`: BUILD SUCCESSFUL. 270 tests on jvm and the Android host, and 272 on macosArm64 (`LocalDataTest` 2 is Mac only), with 0 failures.
  - `xcodebuild … test`: TEST SUCCEEDED, 19 Swift Testing tests (`ListsModelTests` 12, `AppSettingsTests` 3, `DateViewsModelTests` 1, `AppModelTests` 3).
  - `xcodebuild -scheme BackLog build`: BUILD SUCCEEDED in Debug and Release.
  - Lists and their order survive a relaunch: `movedListsKeepTheirOrderAfterARelaunch` (a second connection to the same file) and `LocalDataTest.aFileDatabaseIsSeededOnceAndKeepsItsListsWhenReopened`. In the real app, with the scratch profile, four lists were created and one moved to the top through the models; the order was the same after each of several quits and relaunches.
  - Screenshots of the real app: the sidebar with icons, colours and counts; the editor for a new and an existing list; the delete confirmation; the inspector; and Settings. The editor was also checked in light mode.
  - **Not exercised by hand:** real mouse input (dragging a row, the context menu, clicking swatches and icons). Accessibility was off for Rex Server, so a temporary hook called the models instead. Check these the first time you use the app.

---

### 2.2 Task list, sub-tasks, Today and Planned
**Depends on:** 2.1 · **Spec:** Features › Lists and views, Tasks (sub-tasks); Data model › Integrity rules; Visual design › Shared tokens (44 pt rows, tabular figures) · **Decisions:** D8, D10

**Build**
- Task rows: a checkbox in the list colour, title, due chip (in tabular figures), a priority mark and `2/5` progress. Rows are 44 pt high and highlight on hover.
- An inline add button (the N key comes in 2.4), complete and uncomplete, delete, a collapsible Completed group, and drag to reorder.
- Sub-tasks:
  - shown under a disclosure triangle on the row;
  - can be added, ticked, renamed and reordered;
  - completing a parent that still has open sub-tasks offers to complete them too.
- The Today and Planned views, using the D10 groups and rolling over at midnight.

**Done when**
- Everything above works against the real database.
- A midnight rollover, driven by the shared clock, moves rows between groups without a relaunch.

**Notes:**
- **Where things are.**

  | Item | Location |
  | --- | --- |
  | `TasksModel`: every task write, the sub-task offer, and row state (expanded tasks and their checklists, `renamingId`, `adding`) | `macApp/BackLog/Tasks/TasksModel.swift` |
  | `TaskListModel`: the shown list's `ListContents`, `showsCompleted`, drag moves | `macApp/BackLog/Tasks/TaskListModel.swift` |
  | `TaskRow` (a flat row: task, sub-task or add field) and `RowMove` (what a drop means) | `macApp/BackLog/Tasks/TaskRow.swift` |
  | `TaskListView`, `DateTasksView` (Today and Planned) | `macApp/BackLog/Tasks/TaskListView.swift` |
  | `TaskRowView`, `Checkbox`, `DueChip`, `PriorityMark`, `AddField` | `macApp/BackLog/Tasks/TaskRowView.swift` |
  | `DueLabel`: the chip's text | `macApp/BackLog/Tasks/DueLabel.swift` |
  | `NavigationModel.selectedTaskId`: the selected task or sub-task, cleared when the sidebar selection changes | `macApp/BackLog/App/` |
  | `ManualClock` and `openLocalData(directory:clock:)`, for tests only | `shared/…/LocalData.macos.kt` |

- **For 2.3.** The inspector shows `selectedTaskId`. `Checkbox`, `DueChip` and `AddField` can be reused there. Priority, due date, reminder and repeat can't be set in the UI yet.
- **For 2.4.** Every task write goes through `TasksModel.write`, which receives the `UndoSet`. Until then a delete has no undo and asks nothing, so it's only in the row menu; there's no Delete key. Taking the sub-task offer is a second write, so 2.4 should join its set to the completion's with `then(earlier:)`. Return and double-click already rename, through `contextMenu(forSelectionType:)`'s primary action. `tasks.adding = .task` opens the add field, at the end of the list rather than at the cursor.
- **Rows are flat** (`TaskRow.rows`), because `onMove` needs all its rows in one `ForEach`. A task dropped among another's sub-tasks goes after that task. A sub-task can't leave its checklist. The Completed group can be reordered too; Today and Planned can't, because dates order them.
- **The sub-task offer comes after the completion**, as `Completion.openSubtaskIds` implies: the parent is done whichever button is pressed.
- **Adding.** Titles are plain text; quick-add syntax is 2.5. Today and Planned add to the default list, due on the shared `currentDate`. Return adds and keeps the field open; Escape or an empty field closes it.
- **Additions to the task.** Titles of tasks, not only sub-tasks, can be renamed on the row. Today and Planned rows name their list. The Completed group starts closed, and its state isn't kept across launches.
- **SKIE types a nullable Flow as `SkieSwiftOptionalFlow`**, so `observe` has an overload for it. Both check for cancellation before calling back, so a list that's no longer shown can't overwrite the new one.
- **Selected rows** turn the checkbox, chip and priority mark white through `backgroundProminence`; otherwise the blue Today chip disappears on the accent colour.
- **Driving the UI without Accessibility.** A temporary hosted test put `MainView` in an `NSWindow` subclass whose `isKeyWindow` is true. It clicked with `NSApp.postEvent` (mouse down and up), typed with `window.sendEvent`, and took snapshots with `cacheDisplay`. Buttons, double-clicks and typing work that way. Selecting a row doesn't, even in a bare `List`; call the table's `mouseDown(with:)` with the mouse-up already posted. The sidebar's material renders blank. This suits 2.4's scripted walkthrough.
- **Evidence, 2 Dec 2026.**
  - `xcodebuild … test`: TEST SUCCEEDED, 35 Swift Testing tests (16 new: `TasksModelTests` 9, `RowMoveTests` 3, `DueLabelTests` 2, and one each in `DateViewsModelTests` and `AppModelTests`). `xcodebuild -scheme BackLog build`: BUILD SUCCEEDED in Debug and Release.
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration`: BUILD SUCCESSFUL. 270 tests on jvm and the Android host, 272 on macosArm64, 0 failures.
  - Everything against a real database: `TasksModelTests` (add, complete, uncomplete, rename, delete, reorder across a relaunch, sub-tasks, the offer), on database files.
  - Rollover: `DateViewsModelTests.midnightMovesTasksBetweenGroups` moves the shared clock from 23:59 to 00:00 under running models; the groups, counts and date all move.
  - In the temporary UI test, with real events on the real views: the triangle, both kinds of checkbox, adding two sub-tasks in a row and then Escape, adding a task, double-click rename, the Completed group, and the offer's sheet. Rows measured 44 pt. Snapshots were checked in dark, light and selected colours. The table offers task rows for dragging, and not the add or Completed rows.
  - **Not exercised by hand:** dragging itself, hover highlights, the right-click menu, and the offer's buttons (the test called `accept`). Check these the first time you use the app.

---

### 2.3 Inspector, notes and search
**Depends on:** 2.2, 1.6 · **Spec:** Mac app › Three surfaces (inspector); Features › Tasks (notes, search), Reminders, Recurring tasks (UI presets) · **Decisions:** D7, D9, D23

**Build**
- The inspector (Cmd+I toggles it) holds:
  - title, list and priority;
  - due date, with an optional time;
  - reminder, either absolute or "before due";
  - repeat (presets plus the custom builder, including "last day"), with the repeat-from toggle;
  - sub-tasks and notes.
- Notes:
  - A plain-text editor with a live markdown preview on the right. Pick a maintained SwiftUI markdown renderer and record the choice.
  - Links open in the browser.
  - `- [ ]` renders but isn't clickable.
  - Notes are hidden for sub-tasks.
- Search (Cmd+F): full-text results across all lists with match highlighting; Enter opens the selected result.

**Done when**
- Every field round-trips through the database.
- A repeat set in the inspector reads the same as the equivalent quick-add phrase does.

**Notes:**
- **Where things are.**

  | Item | Location |
  | --- | --- |
  | `InspectorModel`: follows one task's `detail` Flow, and holds the notes draft (saved 0.7 s after typing stops, when the editor loses focus, and before another task shows) | `macApp/BackLog/Inspector/InspectorModel.swift` |
  | `InspectorView` (title, list, priority, due, sub-tasks), `ReminderSection`, `RepeatSection` with `RepeatBuilder`, `NotesEditor` with `NotesLinks` | `macApp/BackLog/Inspector/` |
  | `RepeatDraft` (the custom builder's state, as Swift values) and `Weekday` | `macApp/BackLog/Inspector/RepeatDraft.swift` |
  | `PickerDates`: floating dates and times (D6) to and from `Date` for SwiftUI's pickers | `macApp/BackLog/Inspector/PickerDates.swift` |
  | `SearchModel`, `SearchView`, `Highlights` | `macApp/BackLog/Search/` |
  | `ReadyModels.open(_:)`: shows a task in its list, selected and scrolled to, with the inspector open | `macApp/BackLog/App/AppModel.swift` |
  | `RepeatRule.firstDateFrom(start:)` (shared): the first date a rule picks from a start date | `shared/…/recur/RepeatRule.kt` |

- **Markdown renderer: MarkdownUI 2.4.1** (`gonzalezreal/swift-markdown-ui`), added as a Swift package in `project.yml`. It renders GitHub-flavoured markdown, task lists included, on macOS 12+. It's in maintenance mode: its author now develops Textual. Textual was rejected because it needs macOS 15 (the spec targets 14) and doesn't render task lists at all, so `- [ ]` would show as literal brackets. If the minimum ever moves to macOS 15, look at Textual again. The generated project's `Package.resolved` is gitignored, so `project.yml` pins MarkdownUI and its two dependencies (NetworkImage 6.0.1, swift-cmark 0.9.0) to exact versions. Known quirk: in a list that mixes `- [ ]` and plain `- ` items, MarkdownUI draws an empty box for the plain ones too.
- **Notes.** The preview sits to the right of the editor when the inspector is wide enough for two 150 pt columns, which it is at the default 420 pt width, and under it when narrower. The choice depends on the width only, never on the text. Boxes from `- [ ]` are drawn, not clickable. Only `http`, `https` and `mailto` links open, in their default apps; `file:` and other schemes do nothing. Notes are hidden for sub-tasks.
- **Fields.**
  - The due date's "on" is today (the shared `currentDate`); the time's is 09:00.
  - Reminder: "At a time" defaults to the due time (or 09:00 on the due date) if that's ahead, else the next whole hour. "Before due" defaults to 30 minutes, and is offered only with a due date. Offsets go from "At due time" to "1 week before"; another offset, such as quick-add's `^45m`, is added to the menu. The footer says when it rings.
  - Repeat: the menu lists `RepeatPreset.suggestions` for the due date, or for today on an undated task. It includes "Monthly on the last day" when the date is the month's last day; the builder has "The last day" always. **Repeating an undated task also dates it**, to `firstDateFrom(today)`, as quick-add dates `every mon`. That's one undo step (`then(earlier:)`).
  - The builder covers every unit and interval, weekly days, monthly by day / nth weekday / last day / "the due date's day" (a plain rule, which counts from completion when repeating from completion), and ends after a count or on a date. A rule it can't show exactly (several month days, `FREQ=DAILY;BYDAY=…`) opens with a warning, and saving replaces it. Kotlin constructors aren't `@Throws`, so a `RepeatRuleException` from `RepeatRule(…)` would crash Swift. `RepeatRule.Companion.make` builds RRULE text and goes through `parse(text:)`, which throws safely. **Use it for any rule built from user input.**
  - Sub-tasks: tick, rename (Return or leaving the field) and delete in the inspector. Reordering stays in the list (2.2). A selected sub-task shows only its title and a link to its parent; there's no due date, per D10.
  - Moving a task to another list leaves it selected, and the inspector keeps showing it.
- **Search** (Cmd+F, or the toolbar's magnifying glass) replaces the middle column; the inspector shows the selected result. Up and Down move the selection from the field. Return or a double-click opens the result: in its list, selected and scrolled to, with a sub-task's parent expanded, and the Completed group opened if the task or its parent is done. Escape, Done or choosing another sidebar item closes search, and the query stays for next time.
- **Menus.** Cmd+I is View › Show/Hide Inspector, which replaces `InspectorCommands` (Ctrl+Cmd+I). Cmd+F is Edit › Search Tasks…. A dump of the main menu found no other item on either key.
- **For 2.4.** Every inspector write goes through `TasksModel` (`setPriority`, `setDue`, `setReminder`, `setRepeat`, `setNotes`, `move`), so each one's `UndoSet` comes through `write`. `ReminderSpec` is a Kotlin interface that can't be sent to an async call, so `TasksModel.ReminderChoice` stands in for it. A notes save is one undo step per pause in typing. The inspector's add field is `AddTarget.inspectorSubtask(of:)`, separate from the row's.
- **Pitfall found:** a debounced save that calls a method which cancels the debounce task cancels itself, and SKIE then cancels the Kotlin write. `InspectorModel` clears the handle before saving.
- **Evidence, 2 Dec 2026.**
  - `xcodebuild … test`: TEST SUCCEEDED, 55 Swift Testing tests (20 new: `InspectorTests` 8, `RepeatTests` 6, `SearchTests` 6). `xcodebuild -scheme BackLog build`: BUILD SUCCEEDED in Debug and Release.
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration`: BUILD SUCCESSFUL. 271 tests on jvm and the Android host, and 273 on macosArm64, with 0 failures (1 new: `RepeatRuleTest.firstDateIsTheFirstDayTheRulePicksFromTheStart`).
  - Every field round-trips: `InspectorTests` writes title, list, priority, due date and time, both kinds of reminder (an offset following a new due time), repeat and repeat-from, notes and sub-tasks through the models. It reads each back through the inspector's Flow, and through a second connection to the file, which is what a relaunch sees.
  - Repeat matches quick-add: `RepeatTests.theInspectorStoresWhatQuickAddStores` runs 20 phrases. Each is quick-added on a fixed date and also set from the inspector's menu, by the label it shows, or from the builder. The stored RRULE, repeat-from, due date and the menu's text are equal every time, covering `daily`, `every weekday`, `weekly`, `monthly`, `every last fri`, `every month on last day`, `every 2 weeks on mon wed`, `every 2nd tue`, `every 3 days after done`, `monthly after done` and more.
  - A temporary hosted test put `MainView` in a window and captured the real window with `screencapture -l` (`cacheDisplay` draws the sidebar and inspector materials blank). Captured in dark and light: the inspector with every section and the rendered notes; search results with highlights; an opened result; and the builder. Real key events drove search: typing, Down/Up, Return opening the result, and Escape closing search.
  - **Not exercised by hand:** clicking a link in the preview, choosing from the inspector's menus and pickers with the mouse, typing in the title and notes fields, and the sheet opening from "Custom…". The models behind them are tested. Check these the first time you use the app.

---

### 2.4 Keyboard map, command palette, undo
**Depends on:** 2.3, 1.8 · **Spec:** Mac app › Main window keys · **Decisions:** D15

**Build**
- Every row of the main-window key table except the calendar row, which is in 5.1.
- The D/R/E/P/M popovers accept quick-add fragments through the shared parser, such as `fri 5pm`, `every mon`, `^30m`, `!high` and `@work`.
- Tab and Shift+Tab call indent and outdent and show the repository's refusal reason when there is one.
- Cmd+K: a command palette covering actions, lists, and tasks by fuzzy name.
- `UndoManager`, fed by the inverse change sets, with named menu items such as "Undo Complete".

**Done when**
- A scripted walkthrough of the whole key table works with no mouse.
- Undo and redo of complete, delete, move, indent and list delete each restore the previous state exactly.

**Notes:**
- **Where things are.**

  | Item | Location |
  | --- | --- |
  | `UndoModel`: registers each write's `UndoSet` with the window's `UndoManager`, and applies undo and redo in order | `macApp/BackLog/Undo/UndoModel.swift` |
  | `Command` (every keyed action, with its shortcut), and `ReadyModels.perform`, `canPerform` and `title(of:)` | `macApp/BackLog/Keys/Commands.swift` |
  | `FieldKind` and `FieldFragment.parse`: what the D/R/E/P/M popovers accept | `macApp/BackLog/Keys/FieldFragment.swift` |
  | `FieldPopover` | `macApp/BackLog/Keys/FieldPopover.swift` |
  | `PaletteModel`, `PaletteView`, `FuzzyMatch` | `macApp/BackLog/Palette/` |
  | `MenuStore`: the menu bar's titles and enabled items, kept in step with the models | `macApp/BackLog/App/MenuStore.swift` |
  | `MainCommands`: File, View, Edit, Task and Go menus | `macApp/BackLog/App/BackLogApp.swift` |
  | Bare-letter keys (`onKeyPress` on the task list) | `macApp/BackLog/Tasks/TaskListView.swift` |
  | `TaskRepository.allTasks()` (shared): every live task in a live list, open first, in sidebar and list order | `shared/…/repo/TaskRepository.kt`, `View.sq` (`liveTasksInLiveLists`) |

- **Undo (D15).**
  - Every write in `TasksModel` and `ListsModel` goes through `write("Name") { … }`. The name is the menu's: New Task, New Sub-task, Rename, Complete, Mark as Not Done, Delete, Make Sub-task, Make Top-level Task, Reorder, Set Priority, Set Due Date, Set Reminder, Set Repeat, Edit Notes, Move to List, New List, Edit List, Reorder Lists, Delete List. An empty `UndoSet` (a refused indent, a no-op) registers nothing.
  - `UndoManager` wants its opposite registered while undo runs, but the write is async. Each step therefore registers at once, holding a pending `Task` for the redo set. Steps run one after another on a `tail` task, so Cmd+Z pressed quickly three times undoes three steps in order. Each registration is its own group (with `groupingLevel == 0`), so steps registered in one run-loop turn don't merge.
  - Completing a task with open sub-tasks waits for the answer to the offer. Accepting registers the completion and the sub-tasks as one "Complete" step (`then(earlier:)`). Declining, or dismissing the dialog, registers the completion alone.
  - N at the cursor creates and then reorders; the two sets are joined into one "New Task".
  - `UndoModel.manager` is the main window's `undoManager`, held weakly. **A write made with no window (2.5's panel, 2.6's notification actions) has no undo manager and isn't undoable.** Decide there whether it should be.
- **Keys.**
  - Bare letters (N, J, K, D, R, E, P, M), Space, Tab and Shift+Tab are handled by `onKeyPress` on the focused task `List`. They are ignored while an `NSText` is first responder, so they never steal typing. Menu items with no modifier would steal it, so these have none; the Task menu shows the letters only in its titles.
  - Everything with Cmd is a menu item, so it shows its shortcut and greys out when it can't run. Cmd+Up, Cmd+Down and Cmd+Backspace forward to the text field (`moveToBeginningOfDocument:`, `moveToEndOfDocument:`, `deleteToBeginningOfLine:`) when one is editing.
  - Cmd+Up and Cmd+Down reorder within the row's group: top-level tasks, or one parent's sub-tasks. Today and Planned are in date order, so they show a notice instead. So do Tab in those views and field keys on a sub-task (D10).
  - N with an open task selected opens the add field under it, and each Return adds the next task below the last one. With a sub-task selected it adds a sub-task to the same parent. With nothing selected it opens the field at the end. If undo removes the anchor, the field moves to the end.
  - Completing or deleting the selected task selects the next row, or else the one before.
  - A refused indent shows `IndentRefusal.message` in a notice at the bottom of the window for 4 s.
  - After any popover, sheet, rename or add field closes, the list takes the keyboard back (`NavigationModel.wantsListFocus`).
- **Popovers.** The text goes through the shared quick-add parser, and only that field's token kinds are accepted; leftover words are invalid. The line under the field says what Return will do, or why it can't.
  - D: a date, a time, or both. A time alone keeps the task's date.
  - R: `30m` or `^30m` means before the due date; a time or a date and time is absolute. A time alone is on the due date. Without a due date, "before" is refused.
  - E: `every mon`, `daily`, `every 2 weeks after done`. A typed date is refused ("Set the date with D").
  - P: `high` or `!high`. M: a list's name or a fuzzy part of it.
  - `none`, `never`, `clear`, `no` and `off` clear D, R, E and P. A list can't be cleared.
- **Palette.** With an empty query it shows the commands that can run now and the lists (⌘4 to ⌘9 on the first six). A query matches commands, lists and up to 50 tasks by fuzzy subsequence. Matching ignores case and diacritics, and favours word starts and runs. Ties go commands, lists, open tasks, then done ones. Return on a task opens it in its list. Return on a command closes the palette, then runs the command on the selection. It reads `allTasks()` only while open.
- **Pitfall: SwiftUI `Commands` don't follow `@Observable`.** A `Commands` body, and views inside it, aren't re-evaluated when an `@Observable` model they read changes. Menus kept their launch-time titles and enabled state; the Go menu missed lists added later. `MenuStore` is an `ObservableObject`, held with `@ObservedObject`, which works. It recomputes a `MenuState` with `withObservationTracking`.
- **Pitfall: SwiftUI writes a menu's items only when AppKit asks its delegate**, on opening the menu. A key equivalent is matched against what the menu held when it was last opened. With no menu ever opened, Cmd+K stayed disabled from before the database opened, and Cmd+5 missed lists. `MenuStore` calls each top-level menu's `menuNeedsUpdate` after the state changes.
- **Pitfall: Return in the list opens the rename field while the list is still handling the key**, and the list keeps the keyboard. The typed letters then reached the list as keys, and E opened the repeat popover. The rename field asks for focus again 50 ms after appearing.
- **Evidence, 3 Dec 2026.**
  - `xcodebuild … test`: TEST SUCCEEDED, 92 Swift Testing tests in 14 suites (37 new: `UndoTests` 11, `CommandsTests` 12, `FieldFragmentTests` and `PaletteTests` 13, and `AppModelTests.theMenuStateFollowsTheModels`). `xcodebuild -scheme BackLog build`: BUILD SUCCEEDED in Debug and Release, with no warnings.
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration`: BUILD SUCCESSFUL. 272 tests on jvm and the Android host, and 274 on macosArm64, with 0 failures (1 new: `ViewQueriesTest.allTasksListsLiveTasksOpenFirstInSidebarAndListOrder`).
  - Undo restores state exactly: `UndoTests.checkUndoable` snapshots every list with its counts and every live task with every field, through a second connection to the file. It undoes and redoes twice, comparing the snapshot each time, along with the menu's action name. This covers complete (including a repeating task's next instance, and the sub-task offer as one step), delete with sub-tasks, move to another list, reorder, indent, outdent and list delete with its done and sub-tasks.
  - **The scripted walkthrough: 53 of 53 steps passed in the real app**, on the scratch profile with no mouse. A temporary Debug-only file, now deleted, posted key events into the app's own queue. They were `CGEvent`s from key codes, turned into `NSEvent`s and posted with `NSApp.postEvent`, which needs no Accessibility permission. It covered Cmd+1/2/3 and Cmd+5; Down, J and K; N at the cursor and in typing order; Enter rename; Space with the selection moving on; Tab, Shift+Tab, and the refusal notice; D `tomorrow 5pm`, R `30m`, E `every mon`, P `high`, and an invalid P staying open; Escape; Cmd+Up and Cmd+Down; M to another list; Cmd+Backspace; Cmd+I; Cmd+K with a task and a command; Cmd+F and Escape; Cmd+Shift+N; and Cmd+Z and Cmd+Shift+Z after complete, move, delete and list delete. It checked Edit › Undo's title at each step ("Undo Complete", "Undo Move to List", "Undo Delete", "Undo Delete List"). Cmd+Backspace in a title field deleted text, not the task. Screenshots of the popover, palette, notice and add-at-cursor field were checked by eye.
  - **Not exercised:** Option-modified keys, a non-US keyboard layout, and VoiceOver.


---

### 2.5 Quick-add panel and global hotkeys
**Depends on:** 2.1, 1.8 · **Spec:** Mac app › Three surfaces (3), Global hotkeys, Quick-add panel keys; Quick-add syntax › Rules (chips, unknown list); Visual design › Animated moments (panel open) · **Decisions:** D3

**Build**
- KeyboardShortcuts with two re-recordable shortcuts, both shown in Settings: Option+Shift+Space opens the panel and Option+Shift+T shows the main window.
- A floating `NSPanel` hosting SwiftUI. It:
  - doesn't activate the app, but can still become key so it takes typing;
  - joins all Spaces and shows over full-screen apps;
  - opens centred on the screen that holds the pointer.
- A field with live chips built from the parser's tokens:
  - Backspace on a chip adds that range to the literal ranges.
  - Shift+Enter starts a new line, and lines beginning ` - ` become sub-tasks.
- Keys:
  - Enter saves and closes.
  - Cmd+Enter saves and shows the task in the main window.
  - Option+Enter saves and keeps the panel open.
  - Esc closes and keeps the text for 60 s.
- An unknown `@list` gets an inline "Create list" offer.
- The open animation (scale 0.96 → 1 with a fade, 120 ms) and the chip pop-in springs. With Reduce Motion on, both become a plain fade.

**Done when**
- From a full-screen app, the hotkey followed by `Call bank tomorrow 5pm !high @finance` and Enter saves the task in under 2 s.
- The main window doesn't come forward and the Space doesn't change.
- Repeat both checks on a second display, if you have one.

**Notes:**
- **Where things are.**

  | Item | Location |
  | --- | --- |
  | `QuickAddModel`: the text, its parse, chips, literal ranges, the minute Escape keeps the text, saving and "Create list". No AppKit | `macApp/BackLog/QuickAdd/QuickAddModel.swift` |
  | `LiteralRanges`: shifting the Backspace ranges as the text is edited | same file |
  | `QuickAddChip`: what each token shows ("Tomorrow", "Finance", "Remind 30 minutes before") and its tint | `macApp/BackLog/QuickAdd/QuickAddChip.swift` |
  | `QuickAddField` (an `NSTextView` that colours tokens) and `QuickAddKey` (what each key does) | `macApp/BackLog/QuickAdd/QuickAddField.swift` |
  | `QuickAddView`: field, chips, offer and status line, key hints; `FlowLayout` for the chips | `macApp/BackLog/QuickAdd/QuickAddView.swift` |
  | `QuickAddPanel` (the `NSPanel`) and `QuickAddPanelController` (placing, showing, hiding, the open animation, keys) | `macApp/BackLog/QuickAdd/QuickAddPanel.swift` |
  | Hotkey names and defaults | `macApp/BackLog/QuickAdd/Hotkeys.swift` |
  | `AppModel.toggleQuickAdd()`, `showMainWindow()`, `openMainWindow` (set by `RootView` from `openWindow`) | `macApp/BackLog/App/AppModel.swift` |
  | `ReadyModels.open(taskId:listId:parentId:)`: shows a task that may not be in the list's Flow yet | same file |
  | `TasksModel.createFromQuickAdd` (throws, for the panel to show) and `ListsModel.create(_:selecting:)` | `Tasks/`, `Lists/` |

- **KeyboardShortcuts 3.1.0** (`sindresorhus/KeyboardShortcuts`), pinned in `project.yml`, with no dependencies. It uses Carbon hotkeys, which work in the sandbox without Accessibility, and keeps the shortcuts in the standard UserDefaults (`KeyboardShortcuts_quickAdd`, `KeyboardShortcuts_showMainWindow`), not in the `BACKLOG_PROFILE` suite. Settings › General › Keyboard shortcuts has both recorders. The hosted tests don't register the hotkeys.
- **The panel.** It's a borderless `NSPanel` with `.nonactivatingPanel` in its style mask from the start; set later, it doesn't take effect. It overrides `canBecomeKey`, is `.floating`, and joins all Spaces with `.fullScreenAuxiliary`. It opens centred on the screen that holds the pointer, keeps its top edge as the content grows, and closes on Escape, Cmd+W or a click elsewhere (`windowDidResignKey`). The hotkey toggles it.
  - While the panel has the keyboard, `NSApp.isActive` reads true, but the frontmost app (the menu bar's owner) stays the other app and its Space stays put.
  - **The main menu's key equivalents don't run from the panel.** Cmd+K, Cmd+1 and the rest would act on the main window. `QuickAddPanel.performKeyEquivalent` sends cut, copy, paste, select all, undo and redo to the field and lets Cmd+Q through. It runs the field's own bindings for Cmd+arrows and Cmd+Backspace, and beeps for anything else.
- **Keys.** Return saves and closes. Cmd+Return saves, then shows the task selected in its list with the inspector open, and only then closes the panel. Option+Return saves, clears the field and shows "Added “…” to List". Shift+Return inserts a newline. Escape closes, and the text (with its literal ranges) comes back if the panel opens within 60 s. Return on an empty field just closes. A text that's only tokens can't be saved; the status line asks for a title. While an input method is composing, Return, Escape and Backspace are the input method's.
- **Chips and Backspace.** Tokens are coloured in the field with layout-manager temporary attributes (TextKit 1), which leave the text, undo and typing attributes alone. Chips sit under the field. A chip's id is its tint and label, so it pops in only when its value is new, not when typing before it moves its range. Backspace with the caret at a chip's end adds the chip's range to the literal ranges and deletes nothing. It counts only if the parse changes: a reverted ` - ` line is still a line, which the parser reads as notes ending at the same place, and without that check Backspace stuck there for good. Typing inside a literal range widens it; deleting any of it drops it.
- **Smart substitutions are off in the field** (quotes, dashes, text replacement, spelling correction, inline predictions, Writing Tools): smart quotes break `@"Home admin"`, and a correction would change `tmr`.
- **Unknown `@list`.** The status line says the task will go to the default list and offers "Create “Name” ⌘L". It makes the list with the next unused colour, without changing the main window's selection. An all-lower-case name gets a capital first letter (`@finance` makes "Finance"; `@iPad` stays). A save straight after, before the lists' Flow catches up, still goes to the new list. Without the offer, Return files the task in the default list, as the widget does. "Default list" is Settings' default list, which may not be the Inbox.
- **Undo.** A save registers "New Task" with the main window's undo manager, and "Create list" registers "New List", so Cmd+Z in the main window takes them back. That needs the main window, which is always open until 2.6.
- **Pitfall: a SwiftUI animation on a new panel's first show never ran.** Animating an `isPresented` flag left the very first open fully transparent until something else redrew it; later opens were fine. `defer: false`, redrawing, and dropping `fittingSize` didn't help. The open animation is AppKit now: the window's `alphaValue` 0 → 1 and a Core Animation `transform` from 0.96 to 1 on the hosting view's layer, 120 ms ease-out, with the scale left out under Reduce Motion. The chip springs stay SwiftUI.
- **Pitfall: activation needs real input.** On macOS 27, `NSApp.activate()` is refused unless BackLog has just received real user input. Events posted into the app's own queue don't count, and nor did the deprecated `activate(ignoringOtherApps:)`. So no scripted test can show Cmd+Return or Option+Shift+T bringing the main window forward. Cmd+Return asks to activate before it closes the panel, while BackLog still has the keyboard.
- **Evidence, 3 Dec 2026.**
  - `xcodebuild … test`: TEST SUCCEEDED, 106 Swift Testing tests in 15 suites (14 new, `QuickAddTests`). `xcodebuild -scheme BackLog build`: BUILD SUCCEEDED in Debug and Release, with no warnings.
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration`: BUILD SUCCESSFUL. 272 tests on jvm and the Android host, 274 on macosArm64, 0 failures. No shared code changed.
  - In the real app, on the scratch profile: a temporary Debug-only driver, now deleted, called the hotkey's handler (`toggleQuickAdd`) on a distributed notification and posted key events into the app's own queue. A throwaway app went full screen on the second display (a Dell beside the built-in one), and the panel opened over it, centred on that display with the keyboard in its field. With `Call bank tomorrow 5pm !high @finance` and Return, the save finished 16–25 ms after Return, and 63 ms after the handler ran with the typing scripted. Afterwards the full-screen app still owned the menu bar, BackLog wasn't active, the main window was still on the desktop Space, and the screen still showed the full-screen app. The database held "Call bank" in Finance, high priority, due tomorrow at 17:00.
  - Also exercised there: chips and colours, the unknown-list offer and Cmd+L, multi-line input with Shift+Return (two sub-tasks, notes, `@fin` by prefix, repeat and reminder), Escape keeping the text, Backspace on a sub-task chip, Cmd+K swallowed, Option+Return's "Added" line, and Cmd+Return opening the list in the main window. With the pointer on the built-in display, the panel opened centred there over a normal window, and the front app didn't change. Screenshots of each were checked by eye, in dark mode.
  - **Not exercised:** a real press of either global hotkey, so the Carbon registration is unconfirmed; the main window actually coming forward on Cmd+Return or Option+Shift+T (activation needs real input); re-recording in Settings; light mode; Reduce Motion; an input method. Check these the first time you use the app.

---

### 2.6 Menu bar, reminders, export, launch at login
**Depends on:** 2.2, 1.9 · **Spec:** Mac app › Three surfaces (2), Mac plumbing; Features › Reminders (Mac), Data ownership · **Decisions:** D6, D20, D24, D25

**Build**
- A `MenuBarExtra` in window style:
  - The icon shows today's open count.
  - The window lists Today with checkboxes, with a quick-add field at the top that reuses the 2.5 field and chips.
- Notifications:
  - Ask for permission.
  - Schedule from the planner diff on launch, after every change, on wake, on time-zone change and at the daily rollover.
  - Add a category with Complete, Snooze 10 min and Snooze 1 h actions. Clicking a notification opens its task, and the actions work with the main window closed.
- Launch at login through `SMAppService`, with a toggle in Settings. The app keeps running in the menu bar when its last window closes.
- Settings › Data: JSON export and import (D20).

**Done when**
- A reminder set 2 minutes out fires with the window closed, and each action works.
- Changing the system time zone re-plans reminders per D6.
- Launch at login survives a reboot.
- An export imports back cleanly.

**Notes:**
- **Where things are.**

  | Item | Location |
  | --- | --- |
  | `ReminderScheduler`: follows `plans(cap: 60)` and applies each diff, one plan at a time; `NotificationScheduling`, the protocol it schedules through | `macApp/BackLog/Reminders/ReminderScheduler.swift` |
  | `ReminderAction` (open, Complete, Snooze 10 min / 1 hour) and the notification ids | same file |
  | `RemindersModel`: owns the scheduler and runs Complete and Snooze; `task(_:)` reads one task | `macApp/BackLog/Reminders/RemindersModel.swift` |
  | `SystemNotifications` (the real Notification Centre, the category, each request) and `NotificationDelegate` | `macApp/BackLog/Reminders/SystemNotifications.swift` |
  | `AppDelegate`: owns `AppModel`, sets the notification delegate before launch finishes, keeps the app running with no window, reopens the main window from the Dock | `macApp/BackLog/App/AppDelegate.swift` |
  | `AppModel.handleReminder`, `whenReady()`, `usesSystemServices` | `macApp/BackLog/App/AppModel.swift` |
  | `MenuBarLabel`, `MenuBarView` (field, sub-task offer, Today, footer) | `macApp/BackLog/MenuBar/MenuBarView.swift` |
  | `QuickAddEditor` (field, chips and status line, shared by the panel and the menu bar) and `QuickAddField.Metrics` | `macApp/BackLog/QuickAdd/` |
  | `BackupModel` and `LaunchAtLogin`; the Data tab and the login toggle | `macApp/BackLog/Settings/` |

- **Menu bar.** `MenuBarExtra` in window style, 360 pt wide. The icon is `checklist` with the Today view's count beside it (overdue included, `dateViews.todayCount`); with nothing due it's the icon alone. The window has:
  - The quick-add field at the top, with its own `QuickAddModel` (`menuBarQuickAdd`), so its text is separate from the panel's. It shows the same chips and status line at 15 pt (`QuickAddField.Metrics.menuBar`). The keys are the panel's: Return saves and closes, Cmd+Return also shows the task in the main window, Option+Return keeps the window open, Escape closes. The text is kept for 60 s, and the field takes the keyboard each time the window opens. Tasks get no default date, as in the panel.
  - Today's Overdue and Today groups, with checkboxes. A time or an earlier day shows as a chip; an all-day task due today shows none. Clicking a row opens the task in the main window. The list scrolls past 420 pt.
  - Open BackLog, Settings and Quit at the bottom.
- **Sub-task offer.** `TasksModel.SubtaskOffer` now records its `Surface` (`.main` or `.menuBar`). Ticking a parent that still has open sub-tasks in the menu bar asks inside the menu bar window, and the main window's dialog shows only `.main` offers. Closing the menu bar window unanswered leaves the sub-tasks open, as declining does.
- **App lifetime.** `AppDelegate` returns false from `applicationShouldTerminateAfterLastWindowClosed`, so BackLog keeps running in the menu bar. A Dock click with no window open shows the main window. The main window still opens at every launch, including at login: macOS 14 has no `defaultLaunchBehavior(.suppressed)`. `AppModel` now lives in the delegate (`@NSApplicationDelegateAdaptor`), not in `@State`.
- **Reminders.**
  - `ReminderScheduler` collects `ReminderRepository.plans(cap: 60)` (D25). `plans` already re-emits after writes, at the rollover and after `timeChanged()`, which `DateViewsModel` calls on wake, on clock and zone changes, and at a day change. So the scheduler needs no signals of its own.
  - **Launch.** Nothing stores the last plan, so the first plan of a launch removes every waiting `reminder:` request and schedules the whole plan. A notification on screen stays only if its task is still open and the plan still has that reminder; one for a task completed or deleted while BackLog wasn't running is removed. Requests that aren't reminders are left alone.
  - **Triggers** are `UNCalendarNotificationTrigger`s pinned to UTC. A floating trigger would move by itself on a zone change, and a fixed-instant reminder (D6, no `time_zone`) must not. Wall-time reminders move because the planner re-plans them and the diff reschedules them.
  - **Permission** is asked the first time a plan has an upcoming reminder. macOS 27 asks with a notification-style banner, and until it's answered the status reads *denied* and `add` fails. Found in the real app: the first version marked the failed reminders as scheduled and never retried them. Now a reminder that fails to schedule stays out of `applied`, and any older request under its id is removed so it can't ring at the old time. Failed reminders are retried once permission is granted, or whenever BackLog becomes active (it may have been allowed in System Settings meanwhile). The request isn't awaited inside the plan loop.
  - The content is the title, with "Due today 17:00" (from `DueLabel`) when there's a due date, and the default sound. Reminders show as banners while BackLog is in front too (`willPresent`).
- **Actions.** Category `reminder`: Complete, Snooze 10 min and Snooze 1 hour. None of them brings BackLog forward. A click on the notification itself shows the main window with the task selected and the inspector open.
  - `NotificationDelegate` is set in `applicationWillFinishLaunching`, so a button pressed while BackLog wasn't running still arrives. `AppModel.handleReminder` waits for the database (`whenReady()`).
  - Complete leaves sub-tasks open, since a notification can't ask. It registers "Complete" with Undo when the main window is open; otherwise it isn't undoable. Snooze isn't an undo step, because undoing it would only move the reminder back into the past. Stale notifications do nothing, as 1.9's notes say.
  - The **X** on a banner only dismisses it, and the app isn't told. The buttons are under **Options**.
- **Settings.**
  - General: "Open at login" (`SMAppService.mainApp`) reads its state back from macOS whenever the window becomes active, because it can also be changed in System Settings › General › Login Items. When approval is needed, it says so and links there.
  - Data: Export… saves `BackLog <local date>.json` through `fileExporter`. Import… merges a file chosen with `fileImporter` and reports "Imported N changes", "Everything in the file was already here, or older", or the `ImportRefusal` in words. Both panels need the `com.apple.security.files.user-selected.read-write` entitlement, now in `project.yml`.
- **Hosted tests** don't schedule notifications: `ReadyModels(data:settings:notifications:)` takes nil by default, and `AppModel.usesSystemServices` (false under XCTest) gates the delegate, hotkeys and real notifications.
- **Pitfall: posted events can't open a `MenuBarExtra`.** Its `NSStatusBarButton` has no target, action, cell action, gesture or menu. `performClick`, `sendAction`, `mouseDown(with:)` and mouse events posted with `NSApp.postEvent` all left it shut. Calling `mouseDown(with:)` without a mouse-up already queued hangs the app in the tracking loop. To check its content by script, put `MenuBarView(app:)` in an ordinary `NSWindow`; opening the real one needs a real click.
- **Pitfall: `Date.ISO8601FormatStyle` formats in UTC** unless given a zone. The first export, saved at 00:07 on 4 Dec in Kolkata, was named "2026-12-03".
- **Evidence, 4 Dec 2026.**
  - `xcodebuild … test`: TEST SUCCEEDED, 118 Swift Testing tests in 18 suites (12 new: `RemindersTests` 9, `BackupTests` 2, `MenuBarTests` 1). `xcodebuild -scheme BackLog build`: BUILD SUCCEEDED in Debug and Release, with no warnings. No shared code changed, so Gradle wasn't rerun.
  - The tests cover: scheduling and following edits, completions and deletions; the fresh start at launch, keeping and removing notifications on screen; a fired reminder staying on screen until its task is done; snoozing; reminders waiting for permission, then scheduled once it's given or on activation; each button against the database, including stale ones; a button pressed during launch waiting for the database; a click opening the task; each request's trigger instant, UTC pin, category and body; export, then import into an empty database through a file on disk, with every list and task equal, a second import applying nothing, and refusals; and the sub-task offer's surface.
  - **In the real app**, on the scratch profile, with a temporary Debug-only driver (now deleted) that took commands as distributed notifications:
    - **Reminders fire with the window closed.** Two reminders set 2 minutes out arrived on time with the main window closed and BackLog in the menu bar. Both stayed on screen across a relaunch, since their tasks were open.
    - **Each action works**, pressed by you on real notifications: Complete completed the task; Snooze 10 min and Snooze 1 hour each rescheduled the reminder that far ahead and took the notification off the screen; clicking a notification reopened the closed main window on the task's list. A tick in the real menu bar window completed a task and removed its old notification, and Escape closed the window.
    - **Menu bar.** The status item showed the icon with "2", then "3". Quick-add in the real menu bar window created a task due tomorrow. In a hosted copy: the field with chips and the wrapped "Create list" offer at 360 pt, Cmd+L creating Groceries, Return saving and closing, and the new row under Today with its list, time and priority. Its rows moved from Today to Overdue at midnight without a relaunch.
    - **An export imports back cleanly.** Export through the real save panel wrote every list and task (2 and 8). Importing that file back applied nothing and changed nothing (no new `change_log` rows). Export → import into an empty database matching field for field is `anExportImportsBackCleanly`.
    - Settings' General and Data tabs were checked in screenshots. The signed app carries the user-selected files entitlement.
  - **Not done here, moved to 2.6b:** changing the system time zone (it needs an administrator password), and launch at login surviving a reboot.
  - **Not exercised:** light mode for the menu bar window; VoiceOver; Do Not Disturb or a Focus mode; more than 60 reminders in 14 days in the real app (the cap is the shared planner's, tested in 1.9).

---

### 2.6b Check the time-zone re-plan and launch at login
**Depends on:** 2.6 · **Decisions:** D6

**Build** nothing new, unless a check fails. These are the two 2.6 Done-when checks that need you at the Mac: one needs an administrator password, the other a reboot.

**Done when**
- With a reminder set at a wall time (say 09:00 tomorrow) and another set as a fixed instant, changing the zone in System Settings › General › Date & Time (Kolkata → London) reschedules the first one to 09:00 London time and leaves the second at its instant. Check the pending requests before and after, for example with a temporary hook that lists `pendingNotificationRequests()`.
- With Settings › General › Open at login on, BackLog is running in the menu bar after a reboot. Register it from the build you actually use, not a DerivedData Debug build you may delete later.

**Notes:**
- **Launch at login: passes (5 Dec 2026).**
  - The Release build is installed at `/Applications/BackLog.app` (0.1.0, signed with team `8WUD8HUYH5`). It uses the same container as every other build, so the real tasks carried over. Use this copy day to day. `SMAppService.mainApp` registers the copy it's called from, so a login item registered from DerivedData breaks when Xcode cleans or rebuilds it.
  - Open at login was turned on from that copy. BackLog was quit before the restart, and "Reopen windows when logging back in" was unticked, so macOS couldn't bring it back on its own.
  - After the restart, the checklist icon was in the menu bar and the main window was open. `ps` showed `/Applications/BackLog.app/Contents/MacOS/BackLog` started at 12:24:44, about two minutes after boot.
  - To update the installed app: build Release, quit BackLog, then `ditto` the new `BackLog.app` over `/Applications/BackLog.app`. The login item survives, because the path is the same.
- **Time-zone re-plan: passes (5 Dec 2026).** Nothing needed fixing; no app code changed.
  - **Setup.** The Debug build ran in the scratch profile, with the real BackLog quit: every build shares the bundle id, so they share one notification queue, and each launch's fresh start would remove the other's requests. A temporary Debug-only hook (now removed) logged every `pendingNotificationRequests()` after each `schedule` and `remove`, through `os.Logger`, read with `/usr/bin/log show --predicate 'subsystem == "…"'`. (In zsh, a bare `log` is a builtin.)
  - **The two reminders.** `TZ wall tomorrow ^9am` and `TZ fixed tomorrow ^10am`, typed in the menu bar window. Both were stored with `time_zone` Asia/Kolkata, because every reminder set on the Mac gets a zone (D6). A fixed instant, one with no zone, only arrives through import or sync, so with the app quit, `time_zone` was set to NULL on TZ fixed in the scratch database. The relaunch's fresh start scheduled both again.
  - **Results**, as each reminder's trigger instant:

    | Step | TZ wall (Kolkata wall time) | TZ fixed (no zone) |
    | --- | --- | --- |
    | Kolkata, before | 03:30Z (09:00 IST) | 04:30Z (10:00 IST) |
    | Changed to London in System Settings | **09:00Z** (09:00 GMT) | 04:30Z (04:30 GMT) |
    | Changed back to automatic (Kolkata) | 03:30Z (09:00 IST) | 04:30Z (10:00 IST) |

    The app was running throughout and wasn't touched. Each change was picked up within seconds, through `NSSystemTimeZoneDidChange` → `resetSystemTimeZone()` → `timeChanged()`. Only TZ wall was rescheduled, with a new request under the same id. TZ fixed's request was left alone.
  - **Cleanup.** The scratch app was quit, then relaunched once on an empty database, and its fresh start removed both requests (0 pending). The scratch profile's folder and its `com.backlog.app.uitest` defaults were deleted. The real BackLog was reopened from `/Applications`, and its own fresh start rescheduled its reminders.
  - **Pitfall:** changing the zone by hand means first turning off "Set time zone automatically using your current location", which needs an administrator password. Turning it back on returned to Kolkata within seconds.

---

### 2.7 Trial fixes: quick-add underline, inspector animation, add fields, toolbar highlight
**Depends on:** 2.6 · **Spec:** Mac app › Three surfaces, Main window keys · **Source:** [dogfood.md](dogfood.md) items 2, 3, 5, 6 and 7

**Build**
- Quick-add: replace the unknown list's dotted underline with something that draws cleanly, or drop it (item 2).
- Inspector: make opening it as smooth as closing it, without squeezing the sidebar (item 3).
- Add and rename fields: long text stays inside the row and scrolls, or wraps, so the caret stays visible (item 5).
- The inspector's "Add a sub-task" field: the hint and the typed text start at the left, after the plus, like the sub-task lines above it (item 6).
- The toolbar's background behaves the same in every view, in a focused and an unfocused window (item 7). Reproduce it first, with screenshots of each view in both states, then fix the cause.

**Done when**
- In light and dark mode, an unknown `@list` token shows no broken underline.
- A screen recording shows the inspector opening without the sidebar shrinking or snapping, with the sidebar shown and hidden.
- A title longer than the row keeps its end in view while typing, in each of: the end-of-list field, N's field, the sub-task field, rename, and the inspector's sub-task field.
- In the inspector, the add field's hint and typed text sit at the left, and the hint disappears once you type.
- Screenshots of Today, Planned, Calendar and a list, each in a focused and an unfocused window, show the same toolbar treatment.
- The installed copy at `/Applications/BackLog.app` is updated, so the trial continues on the fixed build.

**Notes:**
- **Item 2, the quick-add underline.** TextKit 1 draws a `.patternDot` underline once per glyph run, and each run starts its own dot pattern, so the dots in a token don't line up. The underline is gone. An unknown `@list` keeps its warning colour, its tint and its chip. Nothing draws an underline now in either appearance. The quick-add panel itself wasn't captured in this session.
- **Item 3, the inspector.** Recorded with `screencapture -v` at 30 fps and split into frames.
  - Before:
    - At 1100 pt and at the user's 1496 pt the opening was smooth.
    - At 820 pt the task list narrowed, widened and narrowed again.
    - At 700 pt the inspector covered the list, then the list collapsed to about 30 pt.
  - The cause: `.inspector` sat on the whole `NavigationSplitView`. The user's saved `NSSplitView Subview Frames main, SidebarNavigationSplitView` puts the detail pane at x = 650, which is 230 + 420, so the inspector's width was counted in the sidebar split view's layout.
  - The fix: `.inspector` now sits on the detail column, around a `NavigationStack { MiddleColumn }`.
    - Without the stack, moving it broke the toolbar. The title stayed on "Today / Friday, 11 December" in every view, and each view change added another Search button.
    - With the stack, titles and buttons are right.
  - After:
    - At 820 and 1496 pt, with the sidebar shown and hidden, the list narrows and widens in one steady movement over about eight frames, and the sidebar doesn't move.
    - A window narrower than sidebar + inspector + list (about 700 pt) still squeezes the list. Giving the list a minimum width made the window jump 420 pt wider in one frame, and stay wider after closing, so there's no minimum.
- **Item 5, long titles.** The fields grew with their text and the row clipped them.
  - A width limit wasn't enough. Inside a `List`, SwiftUI sets the field's cell to truncate (`lineBreakMode` 4, `isScrollable` false), which turns off AppKit's sideways scrolling. A probe showed the same field outside a `List`, or in a `Form`, keeps scrolling. `lineLimit(1)` and `truncationMode` don't undo it.
  - So the add fields and rename now wrap: `axis: .vertical`, `lineLimit(1...5)`, full row width (`rowField()`), and the field scrolls past five lines.
  - Rows are `rowHeight()`: at least 44 pt, taller only while a field wraps. Measured, every ordinary row is still 44 pt.
  - Checked with a 150-character title in the end-of-list field, N's field, the sub-task field, rename and the inspector's sub-task field: the end and the caret stay in view, and Return still adds the task with its whole title.
- **Item 6, the inspector's add field.** A titled `TextField` in a `Form` shows its title as a label on the left and right-aligns the text. `AddField` now passes the hint as `prompt:` with `.labelsHidden()`, so the hint and the text start after the plus, and the hint goes when you type.
- **Item 7, the toolbar.** Reproduced as reported. A list scrolled to the top in the key window had no band. The same list in an inactive window had one, and so did Today and Planned (pinned headers), Calendar and any scrolled list, focused or not.
  - `toolbarBackgroundVisibility(.visible)` made no difference on macOS 27.
  - `scrollEdgeEffectStyle(.hard, for: .top)` (macOS 26+) on the middle column draws the band everywhere. Screenshots of Today, Planned, Calendar, a list and a scrolled list, focused and unfocused, now match.
- **Checking the UI without Accessibility.** A temporary hosted test, deleted before the commit, put `MainView` in an `NSWindow` on a test database. It wrote requests to a file in the app's container. A shell loop answered them:
  - `screencapture -l<window>` took window shots;
  - `screencapture -v -V 2 -R…` recorded video;
  - `osascript` with System Events `set frontmost of (first process whose unix id is …)` made the window key or not. That works without Accessibility; overriding `isKeyWindow` didn't change how the window draws.
  - Key events typed through `window.sendEvent` reach a field only while the window is key and the field's row is on screen. Otherwise the list's keys act on tasks.
  - An AVFoundation script split the videos into frames, and PIL tiled and measured them.
- Mac tests: 128 pass. Debug and Release build. The Release build was `ditto`ed over `/Applications/BackLog.app` and reopened.

---

### 2.8 Quick-add parsing in the add fields
**Depends on:** 2.7, 1.11 · **Spec:** Quick-add syntax (D30) · **Source:** [dogfood.md](dogfood.md) item 10 · **Decisions:** D30, D31, D32

**Build**
- The task add fields use the quick-add editor the panel and the menu bar use, with its chips, its warnings and **Create list ⌘L**. That covers the end-of-list field, N's field at the cursor, and Today's and Planned's field.
- Each field supplies defaults that the typed tokens override:
  - a list's field files into that list;
  - Today's and Planned's field sets today's date unless a date is typed. It files into the default list.
  - A `+other` token files the task into that list: at the end of its open tasks, or after the cursor's task when that's the same list.
- The fields stay one line: no sub-task or notes lines, which remain the panel's.
- The sub-task fields (in the list and the inspector) stay plain text, because sub-tasks can't have dates or contexts.

**Done when**
- Each of the three fields saves `Call bank tomorrow 5pm !high` with the date, time and priority.
- `+other` in a list's field files the task into the other list.
- An unknown `+list` offers ⌘L.
- 2.7's long-text check still passes in each field.
- The installed copy is updated.

**Notes:**
- **Where things are.**

  | Item | Location |
  | --- | --- |
  | `TaskAddField`: the end-of-list field, N's field, and Today's and Planned's. Closed, it's the plus and the prompt (`AddButton`); open, it's `QuickAddEditor` on one line | `macApp/BackLog/Tasks/TaskRowView.swift` |
  | `QuickAddModel.Defaults` (`listId`, `dueToday`, `atCursor`), `fallbackList`, `addFromRow()`, `reset()` | `macApp/BackLog/QuickAdd/QuickAddModel.swift` |
  | `QuickAddField.Metrics.row` (`inRow`): one line that wraps, no Shift+Return, the window's own Cmd+W, `onBlur` | `macApp/BackLog/QuickAdd/QuickAddField.swift` |
  | `ReadyModels.addField`: one model for every task add field, cleared by `TasksModel.addingChanged` | `macApp/BackLog/App/AppModel.swift` |
  | `TasksModel.createFromQuickAdd(_:fallbackListId:fallbackDueDate:atCursor:)` | `macApp/BackLog/Tasks/TasksModel.swift` |
  | `TaskRepository.createFromQuickAdd(result, fallbackListId, fallbackDueDate)` | `shared/…/repo/TaskRepository.kt` |

- **Defaults.** A list's field passes its list as the fallback list, so a typed `+other` wins, and an unknown `+name` goes to this list. Today's and Planned's field passes no list (Settings' default list) and today as `fallbackDueDate`. That date applies only when the parse has no `dueDate`. A typed date, a time alone and a repeat alone all set one, so each of them wins. "Today" is the system clock's, as the parser and the chips read it. N's field adds after `cursorAnchor` and moves the anchor, in one "New Task" undo step, only when the task stays in the field's list. A `+other` task goes to the end of the other list, and the anchor stays.
- **Where a `+other` task went.** After a save into another list, a list's field says "Added “…” to Home", because the task doesn't show in this list. Typing clears the message. Today's and Planned's field says nothing, since its rows show their list.
- **The unknown-list offer** names where the task will go: "so this goes to “Work”" in a list's field, and "your default list" in Today's, Planned's, the panel's and the menu bar's.
- **Keys in a row.** Return of any kind adds and keeps the field open, as before. Return on an empty field closes it. Escape closes it and drops the text. ⌘L takes the offer. Shift+Return does nothing. A pasted line break becomes a space, which covers every other way to insert one. Cmd+W isn't the field's: it closes the window, as it does elsewhere there. Clicking away keeps typed text and closes an empty field, as before. The text belongs to the field: opening another add field, or changing views (`endEditing`), clears it.
- **One model for all task add fields.** Only one is open at a time (`TasksModel.adding`). A shared model keeps the text when the `List` recycles the row while scrolling. `TasksModel.adding`'s `didSet` calls `addingChanged`, which `ReadyModels` points at `addField.reset()`.
- **Sub-task fields stay plain.** They're `AddField` with a SwiftUI `TextField`, as before. A test saves `book flights tomorrow !high` as a sub-task, and the title stays as typed, with no date or priority.
- **Limitation.** `^30m` in Today's field, with no date typed, is still a warning, and the text stays in the title. The parser doesn't know the field's default date; type a date or time with it.
- **Removed.** `TasksModel.createAtCursor` and `create(…after:)`. The app adds tasks through quick-add now, and `create(title:listId:dueDate:)` remains for tests.
- **Shared change.** `createFromQuickAdd` takes `fallbackDueDate` (default null). Swift sees no Kotlin defaults, so every Swift call passes it. `QuickAddCreateTest.theFallbackDueDateAppliesOnlyWhenTheTextGivesNone` covers it.
- **Checking it without Accessibility.** A temporary hosted test, deleted before the commit, put `MainView` in an `NSWindow` whose `isKeyWindow` is true. It typed with `window.sendEvent` (CGEvent key events with their Unicode string) and took `cacheDisplay` snapshots.
  - The list's single-key commands check `NSApp.keyWindow?.firstResponder is NSText`, and `NSApp.keyWindow` stays nil for such a window. So once the `List` held SwiftUI focus (after Escape), it took N, D, Space and the rest from the field. The test swapped `NSApplication.keyWindow`'s getter for one returning the hosted window. With that, every key reached the field. In the real app, `NSApp.keyWindow` is the main window.
  - Activating the test host with System Events `set frontmost` didn't work this time; the window never became key.
- **Evidence, 11 Dec 2026.**
  - In the hosted window, in dark mode:
    - **The list's field:** `Call bank tomorrow 5pm !high` coloured, with Tomorrow, 5:00 PM and High priority chips, then saved as a row with "Tomorrow 5:00 PM" and !!!. `Fix the tap +home` went to Home, with "Added … to Home". `Renew passport +travel` showed the warning chip and "No list starts with “travel”, so this goes to “Work”. Create “Travel” ⌘L". ⌘L created Travel, and Return filed the task there.
    - **N's field:** it opened under "Prepare slides" with the same chips. The task saved there, and the field moved below it. `+home` went to the end of Home.
    - **Today's field:** `Water plants` was due today in the Inbox. `Call bank tomorrow 5pm !high` moved to Planned. `+nowhere` offered ⌘L and said "your default list".
    - **2.7's long-text check:** a 170-character title wrapped onto two lines in each of the three fields, with the end and the caret in view. It saved whole.
    - Shift+Return inserted nothing, and pasting `two\nthree` gave `two three`.
  - Snapshots were checked by eye. Not checked: light mode, and a real click on "Add a task" in the installed app.
  - `xcodebuild … test`: 138 Swift Testing tests in 20 suites pass (9 new in `AddFieldTests`). Debug and Release build with no Swift warnings.
  - `./gradlew :shared:allTests :shared:testAndroidHostTest`: 384 tests on jvm and the Android host, 386 on macosArm64, 0 failures.
  - The Release build was `ditto`ed over `/Applications/BackLog.app` and reopened.

---

### 2.9 Contexts and fields on the Mac, and a rotating quick-add hint
**Depends on:** 1.10, 1.11, 2.8 · **Source:** [dogfood.md](dogfood.md) items 8 and 13 · **Decisions:** D30, D31, D32

**Build**
- Quick-add, everywhere it appears:
  - context and field chips;
  - autocomplete of existing contexts after `@` (Tab or Return accepts, and typing on ignores it);
  - a new context's chip says it will be created.
- Task rows: context chips after the title, kept small, so the due chip and the priority mark still fit. A field shows in the row only through the inspector.
- Inspector:
  - add and remove contexts, with autocomplete;
  - list, add, edit and remove fields.
- Sidebar: a Contexts section below Lists, with open counts. Selecting one shows D31's context view, whose add field attaches that context.
- Settings: rename and delete contexts. Deleting one says how many tasks lose it.
- Keys: suggest C for a contexts popover on the selected task, alongside D, R, E, P and M. Record the choice, and add it to the command palette.
- The quick-add hint picks one of 12–15 examples each time the panel or the menu bar field opens. Every example uses the new syntax, and a test parses each one with no warnings.

**Done when**
- A context typed in quick-add shows on the row, in the sidebar and in its view.
- Renaming a context to another's name asks first, then merges them.
- Fields typed in quick-add can be edited in the inspector.
- Every hint example parses cleanly.
- The installed copy is updated.

**Notes:**
- **Where things are.**

  | Item | Location |
  | --- | --- |
  | `ContextsModel`: sidebar summaries, the context view's `contents` (`showContents`, `stopShowing`), `attach(named:to:)`, `detach`, `rename(…, merge:)` with `pendingMerge`, `delete` with `pendingDeletion`, `errorMessage` (main window) and `settingsError` | `macApp/BackLog/Contexts/ContextsModel.swift` |
  | `ContextChip`, `CappedWidth`, `ContextEditor` (chips with ✕ and an add field with suggestions; the inspector's section and C's popover) | `macApp/BackLog/Contexts/ContextEditor.swift` |
  | `ContextSuggestion`: `find(in:caret:names:)` for quick-add, `names(startingWith:…)` for the inspector, `isPlain` | `macApp/BackLog/QuickAdd/ContextSuggestion.swift` |
  | `ContextsSection`, `FieldsSection` (inspector) | `macApp/BackLog/Inspector/TagSections.swift` |
  | `ContextTasksView` (the context view) and the C key | `macApp/BackLog/Tasks/TaskListView.swift` |
  | `RowContexts` (row chips) | `macApp/BackLog/Tasks/TaskRowView.swift` |
  | `ContextsSettings` (Settings › Contexts) | `macApp/BackLog/Settings/ContextsSettings.swift` |
  | `SidebarItem.context(id)`; `FieldKind.contexts` | `App/NavigationModel.swift`; `Keys/FieldFragment.swift` |
  | `QuickAddHints.examples` and `pick(random)` (shared, so Android's add sheet can use them) | `shared/…/parse/QuickAddHints.kt` |

- **Quick-add.** `AppSettings.quickAddContext(lists:contextNames:literalRanges:)` now gets `ContextsModel.names`, so `@name` parses as `Found` (chip: the name as stored) or `New` (chip: "New context “gym”", `at.badge.plus`). `QuickAddModel` takes `contexts:` and a `random:` closure for the hint.
  - **Autocomplete** (decisions.md, D31 refined in 2.9). `QuickAddModel.caret` comes from the text view's selection (`onCaret`; `update(text:edit:)` also sets it, so the suggestion doesn't lag a keystroke). `QuickAddTextView` draws the rest of the name after the caret in tertiary grey (`Ghost`, drawn in `draw(_:)`, not part of the text). Tab or Return calls `insertText(replacement + " ", replacementRange:)`, so it's one undoable edit and the parser sees it like typing. Escape hides it until that `@` goes (`dismissedSuggestionAt`); a second Escape closes the panel as before. While a suggestion shows, the chip of the word being typed reads "⇥ errands", not "New context “err”".
  - **Hint.** The panel and the menu bar show `QuickAddModel.hint`, re-picked in `willShow()` and never the same twice running. The row fields keep their own prompts. 14 examples; `QuickAddHintsTest` (shared) and `ContextsTests.everyHintExampleParsesCleanlyInTheApp` parse each with no warning token, a non-empty title, and no `+ @ : ^ !` left in the title, and pin each title. "tonight" isn't parser vocabulary, so that example uses `today 9pm`.
- **Rows.** Up to two context chips after the title, each capped at 110 pt (`CappedWidth`: a `frame(maxWidth:)` would widen short chips), then "+N" with the rest in its tooltip. They have layout priority over the title, so a long title truncates first and the due chip and priority mark always fit. A chip is a button that opens the context's view. Fields don't show in rows.
- **Sidebar and the context view.** Contexts section under Lists, by name, with open counts; hidden while there are none. The view lists `ContextContents.tasks` with each row's list (like Today), titled "@name", subtitle "Context". Its add field (`Defaults.contextId`) creates the task, then `TasksModel.createFromQuickAdd(…contextId:)` attaches the context and joins both inverses, so one undo removes both. J/K, Space, D/R/E/P/M/C and delete work there; Tab and Cmd+Up/Down say to open the list. A context deleted or merged away moves the selection to the survivor, else to Today.
  - **Pitfall.** `ContextTasksView.onDisappear` calls `stopShowing(id)`, not `showContents(nil)`: the next context's view can start before the last one's disappear arrives, and clearing would blank it. Found in the snapshots; `theLastContextViewToGoDoesNotStopTheNextOne` covers it.
- **Inspector.** "Contexts" (chips with ✕, then "Add a context" with suggestion chips: the first has ⇥, Tab or Return adds it, a click adds any, Escape hides them so Return adds the text as typed, and the line under the field says whether Return adds or creates) and "Fields" (key and value fields, saved on Return or on leaving the line, Escape reverts, an empty value removes, ✕ removes, and "Add a field" adds once both are typed). A new key is `removeField(old)` + `setField(new)` in one "Set Field" step, case-only changes too, since a live field keeps its key's casing. Both sections are hidden for sub-tasks.
- **C.** `FieldKind.contexts` reuses the D/R/E/P/M popover plumbing; `FieldPopover` shows a `ContextEditor` for it, with Return or Escape on an empty field closing it. On a sub-task it says "Only top-level tasks have contexts…". In the Task menu as "Edit Contexts…" and in the palette. The spec's key table has it.
- **Settings › Contexts.** Each context's name is editable (Return or leaving saves, Escape reverts), with its task count and a delete button. A rename onto another name asks "Merge “a” into “b”?" and then `rename(merge: true)`; Cancel puts the old name back. Delete says "N tasks lose it. The tasks stay." from `ContextSummary.taskCount` (shared, added here: live top-level tasks in live lists, completed included). Errors show in the tab's footer. Undo goes to the main window's undo manager.
- **Shared changes.** `ContextSummary.taskCount` (defaults to `openCount`, so Kotlin callers needn't pass it) from a second subquery in `contextsWithOpenCounts`; `ContextRepositoryTest` checks it. `QuickAddHints`. No schema change.
- **Checking the UI.** A temporary hosted test (deleted before the commit) put `MainView`, `QuickAddView`, the C popover and `ContextsSettings` in windows, in dark and light mode, and wrote a request file per shot; a shell loop answered with `screencapture -l<window> -o -x`. `cacheDisplay` isn't enough here: it drew the inspector's grouped form as white boxes with missing text. Checked by eye: row chips with "+1" beside a long title that truncates, with the due chip and !!! in place; the sidebar section and counts; the context view with list names; the add field's ghost ("@fin" + grey "ance-admin"); the panel's chips (found, new, field, and "⇥ errands"); a rotated hint; the popover; Settings with counts. Not checked: real Tab/Return in the running app (a test sends `keyDown` to a `QuickAddTextView` instead), and the inspector's suggestion row with typed text.
- **Evidence, 12 Dec 2026.**
  - `xcodebuild … test`: 153 Swift Testing tests in 21 suites pass (15 new in `ContextsTests`; `QuickAddTests.contextsAndFieldsAreSavedWithTheTask` now expects "Phone" and "New context “garden”"). Debug and Release build with no Swift warnings.
  - The Done-when items map to: `aContextTypedInQuickAddShowsOnTheRowInTheSidebarAndInItsView`; `renamingOntoAnotherNameAsksThenMerges` (asks, writes nothing, merges, the view follows, undo splits them); `fieldsTypedInQuickAddCanBeEditedInTheInspector`; `everyHintExampleParsesCleanlyInTheApp` and shared `QuickAddHintsTest` (5 tests).
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug`: 389 tests on jvm and the Android host, 391 on macosArm64, 0 failures.
  - The Release build was `ditto`ed over `/Applications/BackLog.app` and reopened.

---

### 2.10 Task statuses on the Mac
**Depends on:** 1.12, 2.9 · **Source:** [dogfood.md](dogfood.md) item 9 · **Decisions:** D33

**Build**
- Settings › Statuses:
  - the global list, grouped by category;
  - add (with a category), rename, drag to reorder and delete;
  - TODO and DONE can't be deleted.
- Each list's statuses, in the list editor: a checklist of the global statuses. TODO and DONE are always on.
- Removing or deleting a status asks first, with the number of tasks that fall back (D33).
- A status chip on the task row, in Today, Planned and context views too. Lists that use only TODO and DONE show no status UI anywhere.
- The inspector gets a status picker. Sub-tasks get none.
- Keys:
  - suggest S to step forward through the list's statuses in sort order, and Shift+S to step back, wrapping at either end;
  - record the choice, add it to the command palette, and check it doesn't clash with any key in Main window keys.
- Undo covers every status change.

**Done when**
- In a list using the default set, S steps TODO → ONGOING → DONE → CANCELLED → TODO. Each closed step leaves the open group, and each open step comes back.
- Cancelling a recurring task creates its next instance.
- A TODO + DONE list looks exactly as before.
- Removing a status used by a closed task leaves that task closed.
- The installed copy is updated.

**Notes:**
- **Where things are.**

  | Item | File |
  | --- | --- |
  | `StatusesModel`: `statuses`, `sets` (every live list's set), `groups` (by category), `step(from:in:forward:)`, Settings' writes (`create`, `rename`, `move(in:from:to:)`, `move(_:by:)`, `requestDeletion` with `pendingDeletion`, `delete`), the editor's `chosenIds(forList:)`, `fallbackCount` and `apply` | `macApp/BackLog/Statuses/StatusesModel.swift` |
  | `StatusChip` (rows), `StatusLabel` (picker, Settings, editor), `StatusCategory.title`/`symbol`/`tint`/`explanation`, `TaskStatus.showsOnRow` | `macApp/BackLog/Statuses/StatusChip.swift` |
  | `StatusesSettings` (Settings › Statuses) | `macApp/BackLog/Settings/StatusesSettings.swift` |
  | `TasksModel.setStatus(_:to:on:)`, the sub-task offer's `undoName` and `cancelled` | `macApp/BackLog/Tasks/TasksModel.swift` |
  | `Command.status(forward:)`, `statusStep(from:forward:)`, `stepStatus` | `macApp/BackLog/Keys/Commands.swift` |
  | `StatusPicker` (inspector) | `macApp/BackLog/Inspector/InspectorView.swift` |
  | `ListDraft.statusIds`, `ListsModel.statuses`; the editor's checklist and `PendingRemoval` | `macApp/BackLog/Lists/ListsModel.swift`, `ListEditor.swift` |
  | `StatusRepository.listStatusSets()`, `TaskStatus.NEW_LIST_IDS` (shared, added here) | `shared/…/repo/StatusRepository.kt`, `model/Entities.kt` |

- **Decisions.** D33's "Refined in 2.10 (Mac)" has them; the short version:
  - A row's chip shows only for a status other than TODO and DONE, so a TODO + DONE list is unchanged. A Cancelled task's checkbox has a cross.
  - **S / Shift+S** (recorded in the spec's key table): next or previous status of the task's list, wrapping. In a list the task stays selected and a closed step opens Completed; in Today, Planned and contexts a closed step moves the selection on, like Space. On a sub-task, or in a list with only TODO and DONE, a notice says why. Menu and palette: "Next Status: ONGOING".
  - A new status goes at the end of its category (shared `create` changed; it was the end of the whole order). Settings groups by category and drags only within a group.
- **Rows.** The chip sits before the sub-task count and the due chip, in the category's colour (Open and Cancelled grey, Active blue, Stalled orange, Done green), grey on a closed task, white on a selected row. It's capped at 120 pt with `CappedWidth` and has layout priority over the title: the first version used `frame(maxWidth:)`, which widened every chip to 120 pt and cut titles short; the screenshots showed it. The menu bar's Today rows show the chip too.
- **Inspector.** "Status" sits between List and Priority while the task's `TaskDetail.statuses` has more than two; sub-tasks' is empty, so they have none. Picking goes through `TasksModel.setStatus`.
- **Closing with open sub-tasks.** `setStatus` into a closed category asks the same question as ticking, worded "is cancelled" for a Cancelled status. One "Set Status" undo step covers both writes.
- **Settings › Statuses.** A `List` (for `onMove`) with a section per category, each header with the category's symbol and a tooltip saying what it does. Each row: a drag handle, the editable name (Return or leaving saves, Escape reverts, blank reverts), and Delete, or a lock for TODO and DONE. The rows' menu has Move Up and Move Down. Below the list: a name field, a category picker, Add, and a footer that explains the chosen category, or shows the last error. Deleting asks with `tasksUsing`'s count. Undo goes to the main window's undo manager, as Contexts' does.
- **List editor.** A two-column checklist of every live status; TODO and DONE are ticked and disabled. A new list starts with `NEW_LIST_IDS` (ONGOING and CANCELLED); `ListsModel.create` writes the difference after creating, so one "New List" step undoes all of it. Quick-add's Create list passes no `statusIds` and gets the default. Saving an existing list asks "Take ONGOING off “Work”?" with the count from `tasksUsingInList` when any of the list's tasks have a removed status, then writes everything as one "Edit List" step.
- **Checking the UI.** A temporary hosted test (deleted before the commit) put `MainView`, `StatusesSettings` and `ListEditor` in windows, in dark and light mode, with a shell loop answering `screencapture -l<window> -o -x` requests, as in 2.9. Checked by eye: ONGOING, BLOCKED and CANCELLED chips beside the due chip and !!!; a cancelled task's cross; the inspector's picker on a list with statuses and none on Groceries (TODO + DONE), whose rows look as before; Today with chips on Work's tasks and none on Groceries'; S taking a task from ONGOING to BLOCKED; Settings' groups; the editor's checklist. Not checked: a real drag in Settings (covered by `move(in:from:to:)` tests), and the real S key in the running app (the key handler maps S and Shift+S to the commands the tests run).
- **Evidence, 12 Dec 2026.**
  - `xcodebuild … test`: 166 Swift Testing tests in 22 suites pass (13 new in `StatusesTests`). Debug and Release build with no Swift warnings.
  - The Done-when items map to:
    - S stepping TODO → ONGOING → DONE → CANCELLED → TODO, leaving and rejoining the open group, each step undone: `sStepsThroughTheDefaultSetAndEachStepIsUndone`;
    - cancelling a recurring task: `cancellingARecurringTaskCreatesItsNextInstance` (and undo takes the next instance away);
    - a TODO + DONE list unchanged: `aTodoAndDoneListShowsNoStatusUI` (no chips open or completed, no picker, S not offered in menu or palette and writes nothing, the same rows in Today), plus the screenshots;
    - removing a status used by a closed task: `takingAStatusOffAListAsksWithACountAndClosedTasksStayClosed` and `deletingAStatusInSettingsAsksWithACountAndClosedTasksStayClosed`;
    - undo of every status change: those tests and `closingATaskWithOpenSubtasksAsksAndOneUndoCoversBoth`, `settingsAddsToTheEndOfACategoryRenamesAndReordersWithinIt`, `aNewListsEditorStartsWithTheDefaultSetAndSavesAnotherInOneStep`;
    - the keys: `sAndShiftSClashWithNoOtherKey`, `steppingWrapsAtEitherEnd`.
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :shared:verifySqlDelightMigration :androidApp:assembleDebug`: 428 tests on jvm and the Android host, 430 on macosArm64, 0 failures. New: `aNewStatusGoesAtTheEndOfItsCategoryAndKeepsIt` (replacing `aNewStatusGoesLastAndKeepsItsCategory`), `everyLiveListsSetIsOneFlow`, `todayShowsAStatusSetAfterTheTaskWasShown`. No schema change; `Status.sq` gained the `liveListIds` query.
  - The Release build was `ditto`ed over `/Applications/BackLog.app` and reopened; its binary matches the tested build and `codesign --verify` passes.

---

### 2.11 Recurring marker, title-bar icons, Dock setting
**Depends on:** 2.9 · **Source:** [dogfood.md](dogfood.md) items 11, 12 and 14 · **Decisions:** D35

**Build**
- A recurring task's row shows a small repeat symbol, in the same secondary style as the sub-task count. It appears in lists, Today, Planned, context views and the menu bar, and VoiceOver reads it as "Repeats".
- The window's title shows the view's icon left of the name: each list's symbol in its colour, and the symbols the sidebar uses for Today, Planned, Calendar and contexts. On macOS 14 `navigationTitle` takes only text, so the icon is a toolbar item at the `.navigation` placement. Check that it doesn't get a glass button background.
- Settings › General › Show in Dock (D35).

**Done when**
- A recurring task's row has the marker in every surface listed, in light and dark mode.
- Each view's screenshot shows its icon next to its title.
- With "While a window is open", closing the main window removes the Dock icon, and opening it from the hotkey or the menu bar brings the icon and the menu bar back. The menu commands' keys still work.
- The installed copy is updated.

**Notes:**
- **Where things are.**

  | Item | File |
  | --- | --- |
  | `RepeatMark`, on main-window rows and the menu bar's | `macApp/BackLog/Tasks/TaskRowView.swift` |
  | `TaskItem.repeatRule` (shared, added here): `rrule` parsed, null when the task doesn't repeat. The inspector and E's popover use it too, and 4.2 can | `shared/…/model/Entities.kt` |
  | `ViewIcon` (each view's symbol and colour, shared by the sidebar and the title) and `ReadyModels.viewIcon` | `macApp/BackLog/Sidebar/ViewIcon.swift` |
  | `MiddleColumn.titleIcon`, `TitleIcon` | `macApp/BackLog/App/MainView.swift` |
  | `DockIcon` (the setting), `DockController` | `macApp/BackLog/App/DockController.swift` |
  | `AppSettings.dockIcon`, stored as `dockIcon`; the picker | `macApp/BackLog/Settings/` |

- **Repeat marker.** `repeat` in caption size and secondary colour, between the sub-task count and the due chip. VoiceOver reads "Repeats", and the tooltip adds the rule ("Repeats: Weekly"). A completed task keeps its rule, so its row keeps the marker. A rule outside the supported subset shows none, because it never makes a next instance. Search results don't have the marker.
- **Title icon.** One `.navigation` toolbar item on the middle column, following `viewIcon`. macOS 26+ hides its glass with `sharedBackgroundVisibility(.hidden)`. Search shows a grey magnifying glass. The icon is hidden from VoiceOver, since the title says the same.
- **Dock.** `DockController` goes `.accessory` only when an ordinary window closes (or the setting changes) and none is left open. The menu bar's window closing never hides the icon, because it also closes just as it opens the main window. `AppModel.activate()` goes `.regular` before `NSApp.activate()`; the menu bar, hotkey, quick-add's Cmd+Return, reminders and a Dock or Finder reopen all go through it.
  - **Pitfall.** `NSWindow.canBecomeMain` is false for a minimised window or one not yet on screen. The first version used it to tell ordinary windows apart, so minimising the main window and closing Settings would have hidden the icon. An ordinary window is now a titled one that isn't an `NSPanel`.
- **Checking the UI.** A temporary Debug-only driver (deleted before the commit) ran in the scratch profile and took commands as distributed notifications, sent with `osascript -l JavaScript`. It logged the activation policy and every window, and `screencapture -l<window>` took the shots.
  - Screenshots of Today, Planned, Calendar, two lists, a context and search, in dark and light mode: each icon is beside its title with no glass. The marker is on the repeating rows only, in Today, Planned, a list (selected row too), the context view and the hosted menu bar view. Settings › General was checked in both modes as well.
  - "While a window is open" in the running app: regular with the main window open or minimised, accessory once it closed, still accessory with the quick-add panel open, regular again on reopening, Cmd+2 working after that, and regular with only Settings open. "Always" stayed regular throughout.
  - macOS refuses to activate an app without real input, with either setting. You checked that part by hand in the installed build, from the menu bar and from the hotkey: the window came to the front, the Dock icon and menus came back, and Cmd+2 worked.
  - Not checked: VoiceOver itself, macOS 14 or 15 (only macOS 27 is here), and opening from a reminder with the icon hidden.
- **Evidence, 12 Dec 2026.**
  - `xcodebuild … test`: 174 Swift Testing tests in 24 suites pass (8 new, in `ViewIconTests.swift`). Debug and Release build with no Swift warnings.
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug`: 429 tests on jvm and the Android host, 431 on macosArm64, 0 failures (1 new: `aTaskRepeatsOnlyWithASupportedRule`). No schema change.
  - The Release build was `ditto`ed over `/Applications/BackLog.app` and reopened; its binary matches the build and `codesign --verify` passes.

---

### 2.12 Menu bar: switch views, expand sub-tasks
**Depends on:** 2.9 · **Spec:** Mac app › Three surfaces (2) · **Source:** [dogfood.md](dogfood.md) item 15

**Build**
- The menu bar window shows one view at a time:
  - Previous and next buttons beside its name and icon step through the sidebar's order: Today, Planned, the lists, then the contexts. They wrap at either end.
  - The Calendar is skipped until 5.1 builds it.
  - Add keys for the buttons and record them.
- It opens on Today every time. The icon's count stays Today's.
- A list view shows that list's open tasks, and Planned and context views show theirs. Quick-add in the window files into the shown list, or attaches the shown context. Elsewhere it keeps today's behaviour.
- Tasks with sub-tasks get a disclosure, collapsed by default. Expanded, the sub-tasks show with checkboxes.

**Done when**
- Stepping forward through every view returns to Today, and stepping back does the same.
- A task added while a list is shown lands in that list.
- Expanding shows sub-tasks that can be ticked.
- These are checked by hosting `MenuBarView(app:)` in an ordinary window, as CLAUDE.md describes, and once with a real click on the icon.
- The installed copy is updated.

**Notes:**
- **Where things are.**

  | Item | File |
  | --- | --- |
  | `MenuBarModel` (`ReadyModels.menuBar`): `views` (the order), `shown`, `title`, `sections`, `step(forward:)`, `willShow()`, and the window's own expanded tasks and `checklists` | `macApp/BackLog/MenuBar/MenuBarModel.swift` |
  | The header with ‹ and ›, `MenuBarTaskRow` with its disclosure, `MenuBarSubtaskRow` | `macApp/BackLog/MenuBar/MenuBarView.swift` |
  | `ReadyModels.icon(of:)`, split out of `viewIcon` | `macApp/BackLog/Sidebar/ViewIcon.swift` |
  | The keys and the window's description | spec, Mac app › Three surfaces (2) and Menu bar window keys |

- **Keys: Cmd+] and Cmd+[**, next and previous view. The quick-add field has the keyboard, so plain keys and arrows belong to it, and these two are Back and Forward in Safari and Finder. They're `keyboardShortcut`s on the buttons, so they work only in this window.
- **Views.** The window's view and expanded tasks are apart from the main window's: stepping or expanding in one doesn't change the other. It goes back to Today, with everything collapsed, each time it becomes the key window. If the shown list or context is deleted, or the context is merged away, Today shows instead.
- **5.1:** add `.calendar` to `MenuBarModel.views` and give `sections` its tasks. Its icon and title are already there.
- **Quick-add.** A list view sets `QuickAddModel.defaults.listId` and a context view `contextId`, as their add fields in the main window do, and a typed `+other` still wins. The empty field says "Add a task to Work" or "Add a task with @errands". In Today and Planned it's as before: a rotating hint, the default list and no date. Text kept after Escape reopens on Today, so it then goes to the default list.
- **Rows.** A list's rows leave out the list name. Outside Today, every dated task shows its due chip. Only tasks with sub-tasks have a triangle; the other rows keep its 16 pt so the checkboxes line up. Ticked sub-tasks stay, struck through.
- **Height.** While the next list or context is read, the list keeps the last view's height, so the window doesn't shrink and grow on each step.
- **Checking the UI.** A temporary hosted test (deleted before the commit) put `MenuBarView(app:)` in an ordinary window, as in 2.9.
  - Posted Cmd+] went through every view and back to Today, and Cmd+[ from Today went to the last context. Posted clicks stepped with ‹ and ›, expanded a task and ticked its sub-task. "can", typed with posted keys while Work was shown, landed in Work with Option+Return.
  - Screenshots of all the views in dark and light mode, and of the expanded, ticked and added states in dark mode.
  - **Pitfall.** If you click another app during a run, the hosted window loses the keyboard and posted keys do nothing. Log `isKeyWindow` at each step, or it looks like a broken shortcut.
  - You checked the installed build with real clicks on the icon: the keys and buttons step, a task expands, and it reopens on Today with no flash of the old view.
  - Not checked: VoiceOver, and macOS 14 or 15.
- **Evidence, 12 Dec 2026.**
  - `xcodebuild … test`: 180 Swift Testing tests in 25 suites pass (6 new, in `MenuBarViewsTests.swift`). Debug and Release build with no Swift warnings. No shared code changed, so the Gradle tests weren't rerun.
  - The Done-when items map to: `steppingGoesThroughTheSidebarsViewsAndWrapsEitherWay`; `aTaskGoesToTheShownListOrGetsTheShownContext`; `expandingShowsSubtasksThatCanBeTicked`. `openingTheWindowGoesBackToTodayWithEverythingCollapsed`, `eachViewShowsItsOpenTasks` and `aShownListThatsDeletedGivesWayToToday` cover the rest.
  - The Release build was `ditto`ed over `/Applications/BackLog.app` and reopened; its binary matches the build and `codesign --verify` passes.
