# Trial log

Findings from using the apps day to day: items 1–15 from the week-long Mac trial (phase 2's gate), items 16–26 from both apps after the redesigns (15 Dec 2026), items 27–28 from the Mac's menu bar (17 Dec 2026), and from item 29 on, daily use of both apps while CalDAV is deferred (from 18 Dec 2026), scheduled as phase 8 tasks. Each item gets a triage: **blocks** (fix before 3.5 as a 2.x task), **fix** (worth doing, doesn't block daily use), **later** (an idea, for phase 5's polish or after v1), **works as built** (already there, and the answer is below), or **feature** (a new request, scheduled as a task, with the priority you gave it).

| # | Reported | Finding | Triage | Goes to |
| --- | --- | --- | --- | --- |
| 1 | 5 Dec 2026 | Quick-add: creating a list for an unknown `@list` | Works as built | No change |
| 2 | 5 Dec 2026 | Quick-add: the unknown list's dotted underline looks broken | Fix | 2.7 |
| 3 | 5 Dec 2026 | The inspector's opening animation is janky | Fix | 2.7 |
| 4 | 5 Dec 2026 | How do you open the inspector from the task list? | Works as built (Cmd+I) | Later: ideas below |
| 5 | 5 Dec 2026 | Add field: long text doesn't scroll, so the end can't be seen | Fix | 2.7 |
| 6 | 11 Dec 2026 | Inspector: in "Add a sub-task", the hint and the typed text sit at the right | Fix | 2.7 |
| 7 | 11 Dec 2026 | The toolbar's highlight differs between views, and between a focused and an unfocused window | Fix | 2.7 |
| 8 | 11 Dec 2026 | Contexts (`@name`), lists move to `+name`, and `key:value` fields | Feature (high) | 1.10, 1.11, 2.9; Android in 4.1–4.3 |
| 9 | 11 Dec 2026 | Task statuses | Feature (high) | 1.12, 2.10; Android in 4.1–4.3 |
| 10 | 11 Dec 2026 | Quick-add syntax in a list's add field | Feature (high) | 2.8 |
| 11 | 11 Dec 2026 | Mark recurring tasks in the task list | Feature (medium) | 2.11 |
| 12 | 11 Dec 2026 | A setting to hide the Dock icon | Feature (medium) | 2.11 |
| 13 | 11 Dec 2026 | Rotate the quick-add hint | Feature (low) | 2.9 |
| 14 | 11 Dec 2026 | The view's icon in the title bar | Feature (low) | 2.11 |
| 15 | 11 Dec 2026 | Menu bar: switch views, expand sub-tasks | Feature (medium) | 2.12 |
| 16 | 15 Dec 2026 | Quick-add: Backspace through a turned-back token takes two presses per character (Mac and Android) | Fix | 5.15 |
| 17 | 15 Dec 2026 | Android: an Undo snackbar after adding a task in a list | Fix | 5.16 |
| 18 | 15 Dec 2026 | A "Someday" due date | Feature (low) | Later: not scheduled |
| 19 | 15 Dec 2026 | Android: expand a task to show its sub-tasks | Feature (high) | 5.18 |
| 20 | 15 Dec 2026 | A hint on rows that have notes or `key:value` fields | Feature (high) | 5.19 |
| 21 | 15 Dec 2026 | Sort a list by created, modified, status changed, title or due date | Feature (high) | 1.13, 5.20, 5.21 |
| 22 | 15 Dec 2026 | Android, dark mode: Planned's icon is white on lavender | Fix | 5.4 (its phone check) |
| 23 | 15 Dec 2026 | Mac menu bar: expanding sub-tasks jitters, the scroller flickering | Fix | 5.17 |
| 24 | 15 Dec 2026 | Mac: a completed task's strike-through is brighter than its greyed text | Fix (low) | 5.17 |
| 25 | 15 Dec 2026 | Android: swipe left on a completed task to delete it | Feature (low) | 5.16 |
| 26 | 15 Dec 2026 | A list setting that deletes completed tasks after a day, week, month or year | Feature (low) | 1.14, 5.22 |
| 27 | 17 Dec 2026 | Mac menu bar: Today's and Planned's rows are cut off at both sides | Fix | 5.28 |
| 28 | 17 Dec 2026 | Mac menu bar: step through Today, Planned and the lists only, with no calendar or contexts | Fix | 5.28 |
| 29 | 18 Dec 2026 | An app icon for both apps, from the menu bar's and the notification's checklist | Feature (medium) | 8.3 |
| 30 | 18 Dec 2026 | Ready the repository for release: README, licences, release builds | Feature (medium) | 8.4, 8.6 |
| 31 | 18 Dec 2026 | Android: baseline and startup profiles, so adding a task and opening Today and Planned are snappy | Feature (medium) | 8.5 |
| 32 | 18 Dec 2026 | Android: in the app's quick add, the keyboard comes up first and then the sheet slides up | Fix | 8.2 |
| 33 | 18 Dec 2026 | Android: a reminder's notification expands to show the task's sub-tasks | Feature (low) | 8.7 |
| 34 | 18 Dec 2026 | Mac: crashed once while expanding and collapsing Completed again and again | Fix | 8.1 |
| 35 | 18 Dec 2026 | Android: full-screen reminders, like Samsung Reminder's (not alarms) | Feature (low) | 8.8 |
| 36 | 27 Dec 2026 | Android: full-screen reminders for chosen lists and tasks, not a global setting | Feature | 8.9 |

None of these blocks daily use. Items 6–15 came in on 11 Dec 2026, 16–26 on 15 Dec 2026 (decisions D44–D49), 27–28 on 17 Dec 2026 (D52), 29–35 on 18 Dec 2026 (D54–D56), and 36 on 27 Dec 2026 (D56). Their source notes are in the wiki (`Projects/BackLog`), and decisions D30–D35 settle the design questions they raised.

## 1. Creating a list from quick-add

**Report.** `@finance` with no Finance list gets a warning underline, and the task goes to the Inbox. It would be better to offer to create the list, but deliberately, for example with a click or Shift+Return, so typos don't make lists.

**Finding.** This was built in 2.5. While the text names an unknown list, the status line under the field says "No list starts with “finance”, so this goes to your default list." and has a **Create “Finance” ⌘L** button. Click it or press Cmd+L to create the list. The token then turns into a normal list chip, and Return saves the task into the new list. Return alone never creates a list, so a typo can't make one. Shift+Return can't be the trigger, because it already inserts a new line (for sub-tasks and notes).

**Decision (5 Dec 2026).** No change. The offer was missed once, but it's clearly visible.

## 2. The unknown list's underline

**Report.** The yellow underline under an unknown `@list` is choppy and looks ugly.

**Finding.** `QuickAddField.Coordinator.paint()` (`macApp/BackLog/QuickAdd/QuickAddField.swift`) draws `.patternDot` as a layout-manager temporary attribute. TextKit 1 draws the dot pattern per glyph run, so the dots don't line up between characters. The token already has the warning colour, a tinted background and a "No list" chip, so the underline adds little.

**Fix.** Drop the underline, or use a plain single line. Check it in light and dark mode.

## 3. The inspector's opening animation

**Report.** Clicking "Show or hide the inspector" grows the inspector in from the right while the left sidebar shrinks, and the sidebar snaps back when it reaches the left edge. It also happens with the sidebar hidden. Closing is smooth, and so is showing or hiding the sidebar.

**Finding.** `MainView` (`macApp/BackLog/App/MainView.swift`) attaches `.inspector` to the whole `NavigationSplitView`. The inspector then resizes the split view as one block, so the sidebar column gets squeezed during the animation. The likely fix is to attach `.inspector` to the detail column's content (`MiddleColumn`), which is where Apple's docs place it inside a split view. The toolbar button would move with it. This is a hypothesis until it's tried. If it doesn't help, the fallback is to animate the inspector's width ourselves.

**Fix.** Try the move, then compare the opening against the closing in a screen recording, with the sidebar shown and hidden, at the default and a narrow window width.

## 4. Opening the inspector from the task list

**Report.** The inspector holds the task's details, so there should be a way to open it from the list, such as a double-click, Return, Tab or Shift+Return.

**Finding.** **Cmd+I** shows or hides the inspector (View › Show Inspector). While it's open, it follows the selection: J/K or the arrow keys change the task it shows. The keys suggested already do other things (spec, Main window keys): Return and a double-click rename the task, and Tab and Shift+Tab indent and outdent. Cmd+Return from the quick-add panel and a click on a reminder also open a task with the inspector shown.

**Decision (5 Dec 2026).** Cmd+I is enough for now. Ideas for later, not scheduled:
- Let Settings › General › Keyboard shortcuts change the key for showing the inspector, as it does for the two global hotkeys.
- A button at the right of each row (on hover or when selected) that opens the task in the inspector.

## 5. Long text in the add field

**Report.** Typing a long title in a list's add field doesn't scroll left when it reaches the row's right edge, so you can't see what you're typing. The task is saved with the full text.

**Finding.** `AddField` (`macApp/BackLog/Tasks/TaskRowView.swift`) puts a plain `TextField` in an `HStack` with no width limit. The likely cause is that the field grows to fit its text and gets clipped by the row, so the field never needs to scroll. Rename in the row (`RenameField`, same file) and the inspector's sub-task field probably behave the same way. This is also a hypothesis until it's tried.

**Fix.** Give the field `.frame(maxWidth: .infinity)` (or `.lineLimit(1)`) so it stays inside the row and scrolls, or let it wrap with `axis: .vertical`. Check the end-of-list field, N's field at the cursor, the sub-task field, rename, and the inspector's sub-task field.

## 6. The inspector's add-a-sub-task field

**Report.** In the inspector, clicking "Add a sub-task" puts the cursor at the right of the row while the hint is still showing, and typed text appears from the right.

**Finding.** `SubtasksSection` (`macApp/BackLog/Inspector/InspectorView.swift`) puts `AddField` inside the inspector's `Form`. A form treats a `TextField`'s title as a label: it draws "Add a sub-task" on the left and right-aligns the field after it. The sub-task lines above use `.labelsHidden()`, and `AddField` doesn't. It's the same field as item 5.

**Fix.** Hide the label and pass the hint as the field's `prompt`. Check the field in the inspector and in the list.

## 7. The toolbar's highlight

**Report.** In a focused window, only Today, Planned and Calendar highlight the toolbar. In an unfocused window, lists do too.

**Finding.** Not reproduced yet. Today and Planned have pinned section headers and a subtitle, and Calendar is a placeholder with no scrolling content under the toolbar. A list has neither. The toolbar's background probably follows what's under it, and differs between key and non-key windows.

**Fix.** Screenshot each view, focused and unfocused, find the cause and make them consistent.

## 8. Contexts, `+list` and `key:value` fields

**Report.** `@name` attaches a context (a new many-to-many entity), and `+name` picks the list. `key:value` tokens become task fields. Contexts get a sidebar section, row chips, inspector editing and Settings. Everything syncs and exports.

**Decision (11 Dec 2026).** Scheduled. D30–D32 and D34 hold the design:
- Contexts and fields are top-level only, like notes.
- The export keeps its per-table format.
- Contexts match exactly, not by prefix, so a new name is never swallowed by a longer existing one.
- `+` followed by a digit isn't a list.

## 9. Task statuses

**Report.** Global statuses in five fixed categories, a per-list subset, a status chip, and a key to cycle them. Closed categories behave like completing.

**Decision (11 Dec 2026).** Scheduled, as D33. A task falling back from a status it can no longer have becomes TODO if it was open and DONE if it was closed, so nothing reopens silently. `completed_at` stays the source of truth for open versus closed. Existing tasks need no migration writes.

## 10. Quick-add syntax in the add fields

**Report.** The add field in a list doesn't read quick-add tokens.

**Decision (11 Dec 2026).** Scheduled as 2.8. The list's fields use the panel's editor. A `+other` token files the task in that list. Sub-task fields stay plain.

## 11–15. Smaller Mac requests

- **11.** A small repeat symbol on recurring rows, styled like the sub-task count (2.11).
- **12.** Show in Dock: Always, or only while a window is open (D35, 2.11). Hiding it always was rejected, because the menus and Cmd+Tab would go with it.
- **13.** 12–15 hint examples in the new syntax, one picked each time the field opens (2.9).
- **14.** Each view's icon left of its title (2.11).
- **15.** The menu bar steps through the sidebar's views, starting on Today each time, and can expand sub-tasks (2.12). The Calendar joins once 5.1 builds it.

## 16. Backspace through a turned-back token

**Report.** In "Something +Personal", the first Backspace turns the list chip into text. The second deletes the `l`, and the chip comes back. The third turns it into text again, the fourth deletes the `a`. Changing the list to `+Work` takes twice the key presses. Seen on the Mac and on Android.

**Finding.** Confirmed in the code, on both platforms. A chip turned back into text becomes a *literal range* that the parser skips. When the text changes, the ranges move with it (`LiteralRanges.shift` in `macApp/BackLog/QuickAdd/QuickAddModel.swift`, `shifted` in `androidApp/…/ui/quickadd/QuickAddText.kt`, the same rules). Their rule is "an edit that removes or replaces any of it drops it, and the parser reads that text afresh". So deleting the `l` drops the range, `+Persona` is read again as a prefix of Personal, and it's a chip again.

**Decision (15 Dec 2026).** Fix, as D45: deleting from a turned-back word keeps the rest plain, so each Backspace deletes one character. Once you've deleted from it, typing in it or at its end lets the parser read it again, so deleting back to `+` and typing `Work` gives a `+Work` chip. The rules move into `shared`, so both apps keep using one set.

**Revised (16 Dec 2026).** No parsing after a deletion, parsing again after typing: typing a character other than whitespace on a turned-back word reads it again even if you haven't deleted from it, so `Buy Groceries +Persomal`, four Backspaces and `n` gives `+Personal`. Whitespace after it keeps it plain. D45 has the rules; fixed in 5.15.

## 17. The Undo snackbar after adding a task

**Report.** Adding a task inside a list shows the Undo snackbar. Undo should be for changes that are hard to put back, such as deleting tasks or lists, and perhaps moving a task.

**Finding.** Quick-add's save passes `done = "Added …"` to `Writes.launch` (`QuickAddModel.save`, `androidApp/…/ui/quickadd/QuickAddModel.kt`), so every add shows one. The spec asks for the snackbar after complete, delete and move only. The others that show one: complete and cancel, reschedule (swipe, picker, calendar drag), move, delete (task, sub-task, list, status, context), merge contexts and remove a field.

**Decision (15 Dec 2026, your call).** Fix, as D44: the add's snackbar goes. Every other one stays, completing and rescheduling included, since completing a recurring task also creates the next instance and a reschedule loses the old date.

## 18. A "Someday" due date

**Report.** A due date of "Someday", for tasks that aren't planned but that you want to do some day, so they surface somewhere. Low priority; it can wait.

**Decision (15 Dec 2026).** Later, not scheduled. Open questions for when it is:
- What it is in the data: a status (statuses are already user-defined, and a "Someday" status in the Open category can be made today in Settings), a flag, or a special value of `due_date`. A `due_date` value would reach the calendar, the planner, recurrence and CalDAV (D29), so a status or a flag is cheaper.
- Where it surfaces: a smart view next to Today and Planned, a group at the end of Planned, or a periodic nudge.
- Its quick-add word (`someday`) and whether it syncs to CalDAV as anything.

## 19. Expanding sub-tasks on Android

**Report.** A way to expand a task in an Android list to show its sub-tasks.

**Finding.** Android rows show the `2/5` progress chip only; sub-tasks are seen in the task's details. The Mac's rows have a chevron (5.11), and so does the Mac's menu bar (2.12). 5.4's Notes record that Android has no such control.

**Decision (15 Dec 2026).** Feature (high), task 5.18, as D47.

## 20. Hints for notes and fields

**Report.** A row doesn't show whether its task has notes or `key:value` fields, so you have to open the task's details or the inspector to find out.

**Finding.** Rows on both platforms show due, reminder, repeat, progress, list and contexts. The row's data already has the notes (`TaskItem.notesMd`) and fields (`TaskSummary.fields`), so this is UI only.

**Decision (15 Dec 2026).** Feature (high), task 5.19, as D47.

## 21. Sorting a list

**Report.** Sort a list by creation date, modified date, status update date, title or due date.

**Finding.** Lists use manual order only (spec); both redesigns left their handoff's Sort button out "to return later as its own task for both platforms" (D41, D43). There's no creation time column: the task's id is a UUIDv7, which holds one, except for a recurring task's next instance (UUIDv5, D21). `updated_at` is local, so it can differ between devices; the per-field HLCs (`field_clock`) are the same everywhere after a sync.

**Decision (15 Dec 2026).** Feature (high), as D46: the rules and timestamps in `shared` (1.13), then the Mac (5.20) and Android (5.21). The sort is kept per list on each device, like the filter (your call).

## 22. Planned's icon in dark mode

**Report.** On Android's Planned page in dark mode, the icon is white on lavender, with very low contrast.

**Finding.** Not reproduced. Planned's badges use the tertiary roles: on the Planned page the icon is `tertiary` on `tertiaryContainer`, on Home's tile `onTertiary` on `tertiary`, and the all clear uses `tertiary` too. In the app's own dark scheme those pairs contrast well. "Use wallpaper colours" is on by default, though, and then the roles come from the phone's dynamic palette, which One UI makes itself; the colours on your phone probably differ from the emulator's. A screenshot from the phone would show which badge it is.

**Decision (15 Dec 2026).** Fix, in 5.4, which is still open for its dark-mode check on your phone. Check Planned's badges with wallpaper colours on and off, and choose a pair that keeps contrast in both.

## 23. The menu bar's sub-task animation

**Report.** In the menu bar, clicking a task's chevron to expand or collapse its sub-tasks animates very jerkily, possibly because the scroller appears and disappears in a loop until the list is fully open.

**Finding.** Likely cause, to confirm with a recording. `MenuBarModel.toggleExpanded` runs inside `withAnimation(Motion.rowChange)` (5.3), and `MenuBarView.list` sets the `ScrollView`'s height from the rows (`listHeight`). The new rows arrive at full height at once, while the frame's height animates, so during the animation the content is taller than the frame and the scroller shows; the `MenuBarExtra` window also resizes with the content on every frame.

**Decision (15 Dec 2026).** Fix, task 5.17.

## 24. The strike-through on the Mac

**Report.** A completed task's strike-through looks slightly jarring, perhaps because the text is low contrast and the line bright white.

**Finding.** Confirmed in the code. 5.3 replaced the system's `strikethrough` with a drawn line so it can sweep (`StruckThrough` and `StrikeLine` in `macApp/BackLog/Components/Motion.swift`). The text is greyed with `.foregroundStyle(Color.primary.opacity(0.5))`, but the line is an overlay added after that, filled with `.foreground`, so it gets the full primary colour: white in dark mode over 50% text. The system's strike-through, still used in the inspector, search and the calendar, takes the text's colour.

**Decision (15 Dec 2026).** Fix (low), in 5.17 with the menu bar's other 5.3 follow-up: draw the line in the text's greyed colour. It's used by the task rows and the menu bar.

## 25. Swiping a completed task on Android

**Report.** A completed task has no right-to-left swipe (left to right reopens it). Swiping right to left could delete it.

**Finding.** `TaskRow` passes `left = null` for a completed task (`androidApp/…/ui/tasks/TaskRow.kt`); an open task's left swipe is Reschedule, which means nothing for a done task.

**Decision (15 Dec 2026).** Feature (low), as D48, in 5.16 with the other snackbar change: the deletion's Undo snackbar is what makes a one-swipe delete safe.

## 26. Deleting completed tasks after a while

**Report.** A list setting that deletes its completed tasks after a period: daily, weekly, monthly or yearly. Daily means a completed task is deleted a day (24 hours) after it was completed. It would stop completed recurring tasks piling up. A long shot; skip it if it's hard.

**Finding.** Not hard. It needs a synced setting on the list (a new column) and a sweep that tombstones the old completed tasks. Every device can run the sweep and still agree, if the deletion time is worked out from the completion rather than the clock, as the context repair does (D31): both devices then write the same `deleted_at`.

**Decision (15 Dec 2026).** Feature (low), as D49: the data and the sweep in `shared` (1.14), the setting in both apps (5.22).

## 27. Rows cut off in the menu bar's Today and Planned

**Report.** In the menu bar window's Today and Planned views, rows are cut off at both sides: the sub-task chevron on the left and the chips on the right (Walking's "!! Medium", Pillow x3's "!!! High", Clean up Masala container's "Today"). Lists such as Personal and Shopping are fine. Screenshots, 17 Dec 2026.

**Finding.** Likely cause, to confirm in the task. Both ends are lost, not just the right one, so the rows aren't merely running past the right edge: something in those views lays out wider than the window's 360 pt (`MenuBarContent.width`), and the over-wide content is centred, losing equal amounts at each side. Even short rows lose their ends (Walking: "Habits", repeat, "!! Medium"), and the long rows' titles and list names aren't truncated, which a row held to 360 pt would do before overflowing. Only Today, Planned and the calendar show the task's list after the title (`MenuBarTaskRow.showsList`). That name is a plain `Text` outside `RowChips.Fit`'s steps (5.19). A list's own view leaves it out, and lists fit. 5.19's check (`aLongRowStillFitsItsDueChip`) measured one row in isolation, with a long title that truncates. It didn't measure the whole window with short titles, list names and a timed due chip. The quick-add hint isn't the cause: it's an overlay, so it doesn't size the window.

**Decision (17 Dec 2026).** Fix, task 5.28.

## 28. The menu bar's views

**Report.** The menu bar window shows the calendar and every context as well as the lists, which is too much. It should step through Today, then Planned, then the lists. At the least, the contexts should go.

**Finding.** 2.12 made ‹ and › step through the sidebar's order (`MenuBarModel.views`): Today, Planned, the Calendar (added in 5.1), every list, then every context. With several contexts, wrapping round from Today to a list means stepping past all of them. The calendar's seven days overlap Planned. It also needs its own rows: ghosts, and a time instead of a due chip.

**Decision (17 Dec 2026).** Fix, as D52: Today, Planned, then the lists, with no calendar and no contexts (your call). Task 5.28, with item 27, since both change the same two files.

## 29. An app icon

**Report.** BackLog needs an icon. It could use the glyph in the Mac's menu bar and in Android's notifications. It must follow Material 3 and Apple's design guidance.

**Finding.** Neither app has an icon: the manifest sets no `android:icon`, so Android shows its default, and the Mac app has no asset catalog, so it shows a blank app. The menu bar draws the SF Symbol `checklist` (`MenuBarLabel`), and notifications draw Material Symbols' `checklist` (`ic_checklist`, `AndroidReminderSystem`). The two glyphs look alike. Apple's SF Symbols licence doesn't allow a symbol in an app icon, but Material Symbols are Apache 2.0, so the icon can start from Android's glyph. Each platform has its own format:
- Android: an adaptive icon (a foreground and a background layer, with the mark inside the 66 dp safe zone) and a monochrome layer for themed icons. The splash screen draws it too.
- The Mac, on macOS 26 and later: a layered Icon Composer `.icon`. It's drawn in the default, dark, clear and tinted appearances.

**Decision (18 Dec 2026).** Feature (medium), task 8.3, as D54. You choose between a few options before it's built.

## 30. Ready the repository for release

**Report.** A proper README, licences and release build artifacts.

**Finding.** The GitHub repository is already public, with no README and no `LICENSE`. Without a licence, nobody else may legally use the code. Nothing is built for release yet:
- Android's `release` build has R8 off and no signing. A `staging` build type with R8 on (and `proguard-rules.pro`) is in the working tree on `main` but isn't committed.
- The Mac's Release build is signed by the Personal Team. That can't make a Developer ID signature or a notarisation, so on another Mac, Gatekeeper blocks the app until it's allowed in System Settings.
- The version is 0.1.0 (1) in two places: `androidApp/build.gradle.kts` and `project.yml`.
- Third-party code ships in both apps: the Kotlin and AndroidX libraries, SQLDelight, Ktor, MarkdownUI, KeyboardShortcuts and Material Symbols. Apache 2.0 code needs its notices kept, and neither app lists them yet.

**Decision (18 Dec 2026).** Feature (medium), as D55, split in two. 8.4 makes the release builds (R8, signing, one version, a script that builds both apps). 8.6 writes the README, the licence and the notices, and makes the first GitHub release. The licence is your call, at the start of 8.6.

## 31. Baseline and startup profiles on Android

**Report.** Baseline and startup profiles, so that adding a task and opening Today and Planned are particularly snappy. (The report said LifeLog; it means BackLog.)

**Finding.** The app ships no profile of its own; Compose's and AndroidX's come with their libraries. There's no benchmark module. A profile helps most in an R8 build, which 8.4 makes.
- Generating a profile needs Android 13 or later. The API 36 emulator qualifies without root.
- Installing the benchmark build and clearing its data must never reach your phone (as for `connectedDebugAndroidTest`).
- A release build has no seed hook, so the journeys make their own lists and tasks through the UI.

**Decision (18 Dec 2026).** Feature (medium), task 8.5, after 8.2 (so the profile covers the sheet as rebuilt) and 8.4.

## 32. The keyboard before the quick-add sheet

**Report.** When adding a task on Android, the keyboard opens first and then the quick-add sheet slides up. It's not a dealbreaker, but it looks slightly janky, mostly from inside the app. Quick add from the widgets looks better, or a little faster.

**Finding.** Confirmed in the code. The sheet (`QuickAddSheet`, `ui/quickadd/QuickAddSheet.kt`) requests focus in a `LaunchedEffect(Unit)` on its first composition, while the `ModalBottomSheet` is still hidden and about to start its own slide. Focus raises the keyboard at once. The keyboard's animation and the sheet's spring then run separately, and the sheet arrives after. The widgets open `QuickAddActivity` instead, a window with `stateAlwaysVisible|adjustResize`: the system brings the keyboard up with the window, and the card is laid out above it from the first frame, so it reads as one motion.

**Decision (18 Dec 2026).** Fix, task 8.2: the sheet and the keyboard rise together, as the widget's window does.

**Fixed (21 Dec 2026, 8.2).** The sheet starts expanded, with no slide of its own, and the keyboard lifts it. 8.2's Notes have the frames and timings.

## 33. Sub-tasks in a reminder's notification

**Report.** Low priority: expand a reminder's notification on Android to show its sub-tasks.

**Finding.** A reminder's notification (`AndroidReminderSystem.show`) has the title, the due text and three actions: Complete, Snooze 10 min and Snooze 1 h. It doesn't mention sub-tasks. A notification can show them as lines in its expanded view. Ticking them off one by one would need a custom layout, which loses the system's look and has little room, and Android allows only three actions.

**Decision (18 Dec 2026).** Feature (low), task 8.7, as D56: the expanded notification lists the sub-tasks, read-only.

## 34. A crash while expanding and collapsing Completed

**Report.** The Mac app crashed once while Completed in a list was being expanded and collapsed again and again. It didn't happen again. Maybe nothing.

**Finding.** It's real: `~/Library/Logs/DiagnosticReports/BackLog-2026-12-18-135613.ips`, from `/Applications/BackLog.app` (Release 0.1.0) on macOS 27.2.1, about 2 h 40 min after launch.
- The main thread was in AppKit's display-link animation (`NSAnimationManager performAnimations`). It was applying a `CABasicAnimation`'s size to an `NSView` through key-value coding (`-[NSView setValue:forKeyPath:]` → `_NSSetSizeValueAndNotify`), and macOS aborted with "BUG IN CLIENT OF LIBPLATFORM: os_unfair_lock is corrupt".
- No other thread was in AppKit; the Kotlin threads were idle.
- A corrupt lock means freed or overwritten memory, typically an animation that outlived its view.
- The Completed header toggles `showsCompleted` inside `withAnimation(Motion.rowChange)` (`TaskListView.swift`, `CompletedHeader`). The list is SwiftUI's `List`, an `NSTableView` that animates rows in and out. Toggling again before the last change finishes asks the table to remove rows whose views are still animating.

That's the likely cause, but it isn't confirmed. Two older crash reports, from Debug builds in DerivedData, aren't this one:
- 15 Dec: an index out of range in `MotionDriver`, a temporary test driver from 5.3 that's no longer in the repository.
- 16 Dec: Auto Layout recursing until the stack overflowed, inside SwiftUI's rendering. Its cause isn't known; it's noted in case it comes back.

**Decision (18 Dec 2026).** Fix, task 8.1.

**Cause (20 Dec 2026, 8.1).** Not the row animations: the drag card's code (5.3) changed the table's class while AppKit was observing it. 8.1's Notes explain.

## 35. Full-screen reminders on Android

**Report.** Low priority, not sure it's possible: full-screen alerts for reminders on Android, like Samsung Reminder's. Not alarms, just notifications.

**Finding.** It's possible, with a notification's full-screen intent. Android shows it full screen only when the phone is locked or its screen is off. While the phone is in use, it shows as a heads-up notification instead. That matches Samsung Reminder.
- It needs the `USE_FULL_SCREEN_INTENT` permission and an activity that shows over the lock screen and turns the screen on.
- From Android 14, the user can turn the permission off. The app checks it with `NotificationManager.canUseFullScreenIntent()`, and links to its page in Settings.
- Google Play revokes it from apps that aren't calling or alarm apps. BackLog is sideloaded, so it should keep it; that still needs checking on One UI.
- The reminders channel is already `IMPORTANCE_HIGH`, which a full-screen intent needs. The sound stays the notification's: no alarm loop.

**Decision (18 Dec 2026).** Feature (low), task 8.8, as D56: a setting, off by default.

## 36. Full-screen reminders for chosen lists and tasks

**Report.** After 8.8: only certain lists or tasks should ring full screen, not every reminder. Android only, and only if it doesn't add much complexity. Also, the phone needed the full-screen permission granted by hand, so check it when the setting is turned on.

**Finding.** It's a small change if the choice stays on the phone.
- The setting is read in one place, the condition in `AndroidReminderSystem.show`. The screen, its queue and its buttons don't change.
- `PlannedReminder` doesn't say which list or repeat series a task belongs to, and `show` needs both.
- A repeating task's next instance is a new task with a new id, so a choice kept by task id would be lost. `series_id` is the first instance's id, so `series_id`, or the task's id without one, stays the same.
- Syncing the choice would need a migration, new synced fields, copying to each next instance, and updates to both apps. That's too much for an Android-only feature.

**Decision (27 Dec 2026).** Feature, task 8.9, as D56 (changed): per list and per task, kept on the phone, replacing the global setting.
