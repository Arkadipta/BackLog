# BackLog Android home screen widgets: handoff

Restyle the existing widgets (list, quick add, the + button) to match the app's Material 3 Expressive design, and add one new widget (smart lists). Built with **Jetpack Glance**. Read this together with the app handoff (`HANDOFF.md` from the app redesign) for the shared colours and components.

This folder has:

- `screenshots/all-widgets.png`: the whole set on one sheet
- `screenshots/<widget>.png`: each widget on its own (3x)
- `designs/widgets.html`: mockup source with exact sizes and colours (a spec, not code to port)

Sample data (Inbox, task names, counts) is placeholder; bind to real data.

## The set

| # | Widget | Sizes | Screenshot |
|---|---|---|---|
| 1 | List widget (one list, user picks which) | 2×2, 4×2, 4×3 and larger, resizable | `list-widget-4x3.png`, `list-widget-4x2.png`, `list-widget-2x2.png` |
| 2 | Quick add | 4×1 | `quick-add-4x1.png` |
| 3 | Smart lists + new task (new) | 4×1 | `smart-lists-4x1.png` |
| 4 | New task button | 1×1 | `new-task-1x1.png` |

## Ground rules

1. Use `GlanceTheme` with the app's own colour scheme (the same dark scheme and list colour keys as the app), so the widgets and the app always match. Keep dynamic colour optional, as in the app.
2. Widgets read from the same repository as the app and never write to the database directly. Completing a task or opening quick add goes through an `ActionCallback` or an activity that calls the existing use cases.
3. Refresh with `updateAll()` whenever tasks change (local edit or sync), and once just after midnight so "Today" and "overdue" roll over.
4. One widget per commit: list widget → quick add → new task 1×1 → smart lists.

## Glance constraints and workarounds

Glance can't do everything the mockups show. Use these workarounds; don't simplify the design away.

| Mockup | Glance limitation | Do this |
|---|---|---|
| Grouped rows: first row 20 dp top corners / 6 dp bottom, last row the reverse, middle rows 6 dp | `cornerRadius` is uniform and needs Android 12+ | Three XML shape drawables (top, middle, bottom, plus single) used as `background(ImageProvider(...))` |
| Joined Today / Planned / + buttons with asymmetric corners | same | Shape drawables per segment (left, middle, right) |
| Scalloped "cookie" new-task button | no custom shapes | Vector drawable of a 9-lobed cookie shape (same as Material's `Cookie9Sided`), tinted with `primary`, with the + icon on top |
| Half-filled ring for ongoing tasks | no custom drawing | Vector drawables: `status_open` (ring), `status_active` (half-filled ring), `status_stalled`, `status_done`, `status_cancelled`, matching the app's `StatusCheckbox` |
| Wide-width bold titles (Roboto Flex) | only normal / medium / bold weights, system font | Plain bold; that is fine |
| Widget outer corners | system clips widgets to its own radius on Android 12+ | Use `system_app_widget_background_radius` for the outer container; inner radii from the system's inner radius |

On Android 11 and below, fall back to the uniform-radius drawables everywhere.

## 1. List widget (`list-widget-*`)

One widget, three layouts, using `SizeMode.Responsive` with these breakpoints:

- **Large (4×3 and up):** header + a scrolling `LazyColumn` of grouped rows.
  - **Header:** 40 dp list icon badge in the list's colour, list name (20 sp bold), subtitle "N open · M overdue" (the overdue part in `error`, hidden when 0), and a 52 dp rounded-square (18 dp corners) `primary` + button that opens quick add with this list preselected.
  - **Row (54 dp min):** status icon (44 dp tap target; tapping it completes the task), title (15 sp), and one trailing tag:
    - overdue date: `error` on a dark red container, e.g. "14 Dec" or "14 Dec · 1:00 pm"
    - due today: `primary` tag "Today"
    - sub-task progress: "0/1" with the checklist icon
    - if a task has several, show the first in that order
  - Tapping a row opens the task details screen.
- **Medium (4×2):** the same header and the first two rows (second row gets the bottom-rounded shape). No scrolling.
- **Small (2×2):** compact layout.
  - **Header:** 28 dp list badge, list name (15 sp bold), count, and a 32 dp + button (11 dp corners).
  - **Rows:** the first three tasks as plain rows with a 16 dp status icon and 13 sp text.
  - **Footer:** "+N more" when there are more.

Configuration: a configure activity to pick the list (including Today / Planned as options). Long-press → Reconfigure on Android 12+.

Empty state: the header plus a single row reading "All clear", with no tag.

## 2. Quick add (`quick-add-4x1`)

- Pill container (36 dp corners) on `surfaceContainerLowest`.
- Left: 52 dp `primaryContainer` circle with +. Middle: "New task" (17 sp) with the muted syntax hint `@context +list due:` (monospace, 12 sp). Right: 52 dp rounded-square (16 dp corners) mic button.
- Tapping anywhere except the mic opens the quick add activity (dialog-style, keyboard up). The mic starts speech input; the recognised text goes into the same quick add flow and parser.

## 3. Smart lists + new task (`smart-lists-4x1`), new

- Pill container (40 dp corners) holding three joined buttons, 64 dp tall, 6 dp apart:
  - **Today:** `primaryContainer`, sun icon in a `primary` circle, count (22 sp bold) over "Today". Opens Today.
  - **Planned:** `tertiaryContainer`, calendar icon in a `tertiary` rounded square, count over "Planned". Opens Planned.
  - **+:** 64 dp `primary` square. Opens quick add.
- Corners: outer ends 32 dp, inner joins 12 dp (connected button group look).
- Counts use the same queries as the app's Today and Planned tiles.

## 4. New task 1×1 (`new-task-1x1`)

- Scalloped cookie shape in `primary`, + icon in `onPrimary`, about 88 dp. No label.
- Opens quick add. Long-press shows the standard widget options.

## Colours used (dark scheme, from the app theme)

| Use | Token | Hex |
|---|---|---|
| Widget background | surfaceContainerLowest | `#16181C` |
| Row background | (between Lowest and Container) | `#1F2227` |
| Neutral tag | surfaceContainerHigh | `#2A2D33` |
| Overdue tag | errorContainer-dark / error | `#4A1F1C` / `#FFB4AB` |
| + buttons | primary / onPrimary | `#A8C8FF` / `#07305F` |
| Today | primaryContainer | `#254777` |
| Planned | tertiaryContainer | `#573E5C` |
| Inbox badge (list colour "blue") | | `#1E3A5C` / `#8CC4FF` |

## Done when

- Each widget matches its screenshot within normal launcher differences, in dark mode, on Android 12+ (rounded corners) and degrades cleanly on Android 8–11.
- The list widget switches layout correctly when resized between 2×2, 4×2 and 4×3+, and shows "All clear" for an empty list.
- Completing a task from the list widget updates the widget and the app, and sync changes refresh the widgets.
- "Overdue" and "Today" are correct after midnight without opening the app.
- Glance previews (or `providePreview` on Android 15+) exist for every widget and size.
