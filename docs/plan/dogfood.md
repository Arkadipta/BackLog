# Phase 2 trial log

Findings from the week-long Mac trial (phase 2's gate). Each item gets a triage: **blocks** (fix before 3.5 as a 2.x task), **fix** (worth doing, doesn't block daily use), **later** (an idea, for phase 5's polish or after v1), **works as built** (already there, and the answer is below), or **feature** (a new request, scheduled as a task, with the priority you gave it).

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

None of these blocks daily use. Items 6–15 came in on 11 Dec 2026. Their source notes are in the wiki (`Projects/BackLog`), and decisions D30–D35 settle the design questions they raised.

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
