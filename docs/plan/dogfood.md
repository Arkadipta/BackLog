# Phase 2 trial log

Findings from the week-long Mac trial (phase 2's gate). Each item gets a triage: **blocks** (fix before 3.5 as a 2.x task), **fix** (worth doing, doesn't block daily use), **later** (an idea, for phase 5's polish or after v1), or **works as built** (already there, and the answer is below).

| # | Reported | Finding | Triage | Goes to |
| --- | --- | --- | --- | --- |
| 1 | 5 Dec 2026 | Quick-add: creating a list for an unknown `@list` | Works as built | No change |
| 2 | 5 Dec 2026 | Quick-add: the unknown list's dotted underline looks broken | Fix | 2.7 |
| 3 | 5 Dec 2026 | The inspector's opening animation is janky | Fix | 2.7 |
| 4 | 5 Dec 2026 | How do you open the inspector from the task list? | Works as built (Cmd+I) | Later: ideas below |
| 5 | 5 Dec 2026 | Add field: long text doesn't scroll, so the end can't be seen | Fix | 2.7 |

None of these blocks daily use.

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
