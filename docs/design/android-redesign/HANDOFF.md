# BackLog Android UI redesign — handoff

Material 3 Expressive, dark theme first. Four screens were chosen from the design canvas. This folder has:

- `screenshots/*.png` — what each screen should look like (390 dp wide, rendered at 2x; the font in them is a fallback, see Typography)
- `designs/*.html` — the mockup source. Read it for exact sizes, colours, radii and spacing. It is HTML, not Compose: treat it as a spec, not code to port line by line.

| Screen | Screenshot | Source |
|---|---|---|
| Home — Lists tab | `home-lists-tab.png` | `designs/home-lists-tab.html` |
| Home — Contexts tab | `home-contexts-tab.png` | `designs/home-contexts-tab.html` |
| Task list | `task-list.png` | `designs/task-list.html` |
| Task list — filter sheet open | `task-list-filter-sheet.png` | `designs/task-list-filter-sheet.html` |
| Task details | `task-details.png` | `designs/task-details.html` |

Mockup px = dp. Sample data in the mockups (Inbox, Help, Do laundry, @home, counts) is placeholder; bind to real data.

## Ground rules

1. Use Compose Material 3 with the Expressive APIs (`MaterialExpressiveTheme`, `@OptIn(ExperimentalMaterial3ExpressiveApi::class)`). Check which component APIs exist in the material3 version in `libs.versions.toml` before using them; bump the version only if needed and say so.
2. Use theme tokens (`MaterialTheme.colorScheme.*`, `MaterialTheme.shapes.*`), never hard-coded hex in composables. The hex values below define a custom dark `ColorScheme`; keep dynamic colour optional.
3. Do not change the data layer, sync, or quick-add parsing as part of this work. UI only, unless a screen needs a value the view model does not expose yet: then add it to the view model and say so.
4. Touch targets ≥ 48 dp. Icon-only buttons get a `contentDescription`.
5. Do one screen per commit, in this order: theme + shared components → Task details → Task list → filter sheet → Home.

## Theme tokens

### Colour (dark scheme)

| Role | Hex |
|---|---|
| background / surface | `#111318` |
| surfaceContainerLow | `#191C20` |
| surfaceContainer | `#1D2024` |
| surfaceContainerHigh | `#282A2F` |
| surfaceContainerHighest | `#33353A` |
| onSurface | `#E2E2E9` |
| onSurfaceVariant | `#C4C6D0` |
| outline | `#8E9099` |
| outlineVariant | `#44474F` |
| primary / onPrimary | `#A8C8FF` / `#07305F` |
| primaryContainer / onPrimaryContainer | `#254777` / `#D6E3FF` |
| secondaryContainer / onSecondaryContainer | `#3E4759` / `#D9E3F8` |
| tertiary / tertiaryContainer / onTertiaryContainer | `#DDBCE0` / `#573E5C` / `#FAD8FD` |
| error | `#FFB4AB` |

List accent colours (icon tint on a dark tonal container): blue `#8CC4FF` on `#1E3A5C`, green `#6FDDA8` on `#19412F`, pink `#FF9EBF` on `#4A2233`, yellow `#F5CD5B` on `#473A12`. Contexts: `#C4B0FF` / `#D4C4FF` on `#362B5C`. Store a list's colour as a key (blue/green/pink/yellow/…) and map it to this pair in the theme.

### Shape

- Tiles and cards: 28 dp corners (smart tiles and property tiles).
- Grouped (segmented) lists: rows separated by a 3 dp gap; first row 24 dp top corners / 6 dp bottom, middle rows 6 dp all round, last row 6 dp top / 24 dp bottom; a single row is 24 dp all round.
- Icon containers: 40 dp, corner 14 dp (lists), full circle (contexts, reminder).
- Chips: 8–10 dp corners for task meta chips; full pill for context chips and the status pill.
- Medium FAB: 80 dp, 28 dp corners. Extended FAB on task details: 64 dp tall, 20 dp corners.

### Typography

Font: Roboto Flex (variable; Google Fonts). Titles use weight ~650–700 with width ~110–118 % (`FontVariation.width`). Screen titles 32 sp, task title 32 sp, list rows 17 sp, meta 13 sp, section labels 14 sp semibold in `primary`.

## Shared components to build first

- `SegmentedGroup` + `SegmentedRow` — the grouped list with 3 dp gaps and position-aware corners (used on Home and Task list).
- `ListIconBadge(colorKey, icon)` — 40 dp tonal container.
- `CountBadge(n)` — 28 dp pill on `surfaceContainerHigh`.
- `StatusCheckbox(category)` — the checkbox reflects the status category: Open = ring, Active = half-filled ring, Closed = filled check. Tapping completes; long-press (or the details screen) changes status.
- `MetaChip(icon?, text, emphasis)` — due date, reminder, sub-task progress `0/1`, `@context` (context chips use the purple pair). Due "Today" uses primaryContainer.

## Screen specs

### 1. Home (`home-lists-tab`, `home-contexts-tab`)

- Header: "BackLog" (32 sp) with a sync line under it (8 dp dot + "Synced"; green when synced, use error/outline for failed/offline). Right: Calendar, Search, Settings icon buttons.
- Smart tiles: two tiles in a row, 128 dp tall. Today = primary container with a circular icon badge; Planned = tertiary container with a rounded-square icon badge. Big count (40 sp, top right), label bottom left.
- **Lists | Contexts switcher**: a full-width two-segment toggle (pill selected segment on a `surfaceContainer` track), each segment with a count badge. Under it, a `HorizontalPager` with two pages; swiping the pager and tapping a segment stay in sync. Only the pager content scrolls under the tiles, so 300 lists never push contexts out of reach.
- Each page: a search field (48 dp pill) + a 48 dp square "New list" / "New context" button, then a `SegmentedGroup` of rows (icon badge, name, count). The Contexts page shows "Across all lists" under each context name and a hint "Type @ in quick add to tag a task with a context." when there are few contexts.
- Medium FAB (+) bottom right: new task.

### 2. Task list (`task-list`)

- Top app bar: back; right: **Filter**, Sort, More (rename, edit statuses, delete list). No context chips anywhere on this screen.
- Title block: list icon in a 52 dp tonal badge + list name (32 sp) + "N open · M done".
- Quick status chips row under the title: All / Ongoing / Due soon (only statuses this list uses, plus All). Single-select.
- Tasks in a `SegmentedGroup`. Row: `StatusCheckbox`, title (17 sp), then a row of `MetaChip`s (due, reminder time, sub-task progress, contexts). Tasks in an Active status show a status pill (`primary` on `onPrimary`, 12 sp caps) at the right.
- "Completed N" as a collapsible pill button under the group.
- Medium FAB (+): new task in this list.

### 3. Filter sheet (`task-list-filter-sheet`)

- Opened by the app-bar Filter button. `ModalBottomSheet`, 28 dp top corners, drag handle.
- Header "Filter <list>" + "Reset" text button.
- Status: connected button group, multi-select, statuses of this list; selected = primary with a check icon.
- Due: Overdue / Today / This week / No date (single-select filter chips).
- Context: a search field over all contexts, results as purple chips under it (multi-select). Never render every context at once.
- Primary button "Show N tasks" with a live count; applies and closes.
- While any filter is active, the Filter icon button uses the secondaryContainer fill (as in the screenshot), and the quick status chips reflect the status part of the filter.

### 4. Task details (`task-details`)

- Top app bar: back; right: **status split button** (leading part shows the status icon + name and cycles status on tap; trailing chevron opens a menu of this list's statuses) + More (duplicate, move, delete). Delete lives in More, not as a top-level icon.
- Title row: 44 dp ring checkbox + task title (32 sp, editable). Under it, a list chip ("Inbox") that opens the list picker.
- Property tiles: 2×2 grid, 120 dp tall, 8 dp gaps, 28 dp corners. Due (primaryContainer when set), Reminder (tertiaryContainer when set), Priority and Repeat (`surfaceContainer` when unset). Each tile: icon badge top left, clear (×) top right when set, value (20 sp) + label/sub-label at the bottom. Tap opens the matching picker.
- Contexts / Fields card: two rows with dashed "add" chips (`+ @context`, `+ key:value`). Show existing contexts/fields as chips before the add chip.
- Sub-tasks card: title + count ("none yet" / "1 of 3"), rows, and an inline "Add a sub-task" field. Sub-tasks are one level deep only.
- Notes card: header with an Edit / Preview connected toggle; markdown body.
- Extended FAB "Mark done" bottom right.

## Expressive component mapping (verify names against the installed version)

| Design element | Compose candidate |
|---|---|
| Theme | `MaterialExpressiveTheme` |
| Status split button | `SplitButtonLayout` with leading + trailing buttons |
| Lists/Contexts toggle, priority/status groups, Edit/Preview | `ButtonGroup` with `ToggleButton`s and connected shapes |
| Medium FAB | `MediumFloatingActionButton` |
| Mark done | `ExtendedFloatingActionButton` |
| Filter sheet | `ModalBottomSheet` |
| Swipe between Lists/Contexts | `HorizontalPager` + `rememberPagerState` |

If an Expressive API is missing or still unstable in the installed version, build the shape by hand with `RoundedCornerShape` and note it in the commit message.

## Done when

- All four screens match their screenshots within normal platform differences, in dark theme, at 390 dp and at a large font scale (1.3x) without clipping.
- Previews (`@Preview`) exist for each screen with fake data, including an empty list, a list with 300 items, and a task with every property set.
- No hard-coded colours outside the theme file.
