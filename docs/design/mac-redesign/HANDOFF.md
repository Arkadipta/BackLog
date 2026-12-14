# BackLog macOS UI redesign: handoff

Native macOS (Liquid Glass), SwiftUI, dark appearance first. **Do not use Material 3 here.** The Mac app should feel like a Mac app that is clearly part of the same family as the Android app. It shares colours, status shapes, chip order and layout ideas, not widgets.

This folder has:

- `screenshots/*.png`: target look (rendered at 2x in a browser, so the glass blur and the system font are only approximated)
- `designs/*.html`: mockup source with exact sizes, spacing and colours. It is a spec, not code to port.

| Screen | Screenshot | Source |
|---|---|---|
| Main window: list + task inspector | `inbox-with-inspector.png` | `designs/inbox-with-inspector.html` |
| Smart list (Planned) + filter popover | `planned-filter-popover.png` | `designs/planned-filter-popover.html` |
| Global hotkey quick add panel | `quick-add-panel.png` | `designs/quick-add-panel.html` |

Sample data (Inbox, Do laundry, @home, counts) is placeholder; bind to real data.

## Ground rules

1. Use system components and materials. Do **not** hand-draw glass with blurs and borders as the mockup does; use the macOS 26 SDK's Liquid Glass APIs (`NavigationSplitView` sidebar, toolbar items, `.glassEffect`, `GlassEffectContainer`, `.buttonStyle(.glass)` / `.glassProminent`). Check names against the SDK installed in Xcode before using them. If the deployment target is below macOS 26, fall back to `.regularMaterial` / `.bar` and say so.
2. Use semantic and system colours (`Color.accentColor`, `.primary`, `.secondary`, `.blue`, `.purple`, …), not hex, except where a list colour key maps to a system colour (see below).
3. UI only. Don't change the shared KMP core, sync or quick-add parsing unless a screen needs a value the view model doesn't expose; then add it and say so.
4. Keyboard first. Every action in these screens has a menu item and a shortcut (listed below); add them to the app's `CommandMenu`s, not only to buttons.
5. One screen per commit: shared components → main window → inspector → filter popover → quick add panel.

## Shared visual language with Android

| Concept | Android (done) | macOS (this handoff) |
|---|---|---|
| List colours | blue / green / pink / yellow tonal pairs | same keys → `.blue` `.green` `.pink` `.yellow`; tinted fills at ~0.2–0.28 opacity |
| Contexts | purple pill `@home` | purple tinted capsule `@home` |
| Status shape | ring / half-filled ring / check | same, 16 pt in rows, 20 pt in inspector |
| Smart lists | Today / Planned tiles | two small tinted tiles at top of sidebar |
| Lists vs contexts | switch + swipeable pages | segmented `Picker` in sidebar (Lists / Contexts) |
| Quick status filter | All / Ongoing / Due soon chips | segmented `Picker` next to the title |
| Task details | 2×2 property tiles + status split button | same 2×2 tiles in the inspector + status pop-up button |
| Filter | bottom sheet | `.popover` from the toolbar Filter button |
| Meta chips order | status → reminder → sub-tasks → contexts → due | same, right-aligned on one line |

Store a list's colour as a key, never as a platform colour, so both apps render the same list in the same hue.

### Status categories (fixed, five)

| Category | Statuses (from settings) | Icon | Colour |
|---|---|---|---|
| Open | Todo, Planning, … | empty ring | `.secondary` |
| Active | Ongoing, Almost, … | half-filled ring | accent / `.blue` |
| Stalled | Waiting, Delegated, Blocked, … | ring with pause bars | `.orange` |
| Closed (good) | Done | check in ring | `.green` |
| Closed (bad) | Cancelled | × in ring | `.red` |

Users define statuses in Settings and each list picks a subset, so **never assume a fixed number of statuses** in any UI. Every status control must work for 2 statuses and for 10+.

## Shared components

- `StatusGlyph(category, size)`: the icons above.
- `MetaChip(icon?, text, tint?)`: 20 pt tall, 6 pt corners, caption2/11 pt. Tints: due Today → accent; context → purple; priority High → orange `!! High`; default → `.quaternary` fill.
- `ListIcon(colorKey, symbol)`: SF Symbol tinted by the list colour key.
- `FlowLayout`: a custom SwiftUI `Layout` that wraps chips onto new lines (needed for the status filter and contexts).
- `PropertyTile(icon, value, label, tint, onClear?)`: 74 pt tall, 14 pt corners; tinted when set, `.quinary` fill when unset.

## Screen specs

### 1. Main window (`inbox-with-inspector`)

`NavigationSplitView` (sidebar | content) with `.inspector(isPresented:)` on the right.

**Sidebar** (let the system draw the floating glass sidebar):

- Top: two tiles side by side. **Today** (blue tint) and **Planned** (purple tint): SF Symbol top left, count top right (title3 bold), name bottom left. The selected one gets a stronger tint + 1.5 pt inner stroke.
- Segmented `Picker`: Lists | Contexts. Switching swaps the section below. This keeps contexts reachable with hundreds of lists. Add a small search field above the rows once a section has more than ~15 rows.
- Rows: list icon in its colour, name, count right-aligned (`.secondary`, monospaced digits). Selection uses the system sidebar selection style.
- Bottom bar: "+ New List" (or "+ New Context") and sync status (green dot + "Synced"; orange for pending, red for failed, with a tooltip of the last sync time).

**Toolbar** (glass, items float over content):

- One grouped glass capsule: Filter, Group/Sort, Calendar.
- Search field (`.searchable`, ⌘F).
- Inspector toggle (⌥⌘I).

**Content**:

- Large title: list icon + list name (largeTitle-ish, 28 pt bold), subtitle "N open · M done".
- Right of the title: segmented `Picker` All / Ongoing / Due soon. Its status options come from the list's statuses in the Active category. If the list has none, show only All / Due soon.
- Task rows, 40 pt: disclosure chevron when the task has sub-tasks; `StatusGlyph`; title; right-aligned meta chips. Selected row: accent-tinted rounded background with a 1 pt accent inner stroke. Double-click or ↩ opens the inspector.
- Inline add row: "+ Add a task" with a muted syntax hint `@context +list due:`, ⌘N to focus.
- "Completed N" disclosure at the bottom.

**Inspector** (340 pt):

- Header: status pop-up button (glass, shows `StatusGlyph` + name, menu lists the list's statuses grouped by category; the existing cycle-status shortcut works here too), list pop-up button, and a "…" menu (Duplicate, Move, Delete ⌘⌫).
- Title: ring checkbox + editable title (20 pt bold).
- 2×2 `PropertyTile`s: Due (blue tint when set), Reminder (purple when set), Priority, Repeat. Click opens the matching popover picker; × clears.
- Contexts and Fields rows with dashed "+ @context" / "+ key:value" tokens; existing ones show as chips first.
- Sub-tasks group with inline add field (one level only).
- Notes group with Edit / Preview segmented control; markdown.
- Bottom: prominent glass button "Mark Done ⌘↩".

### 2. Smart list + filter popover (`planned-filter-popover`)

- Same window. Planned is grouped by date sections (Today, Tomorrow, …) with a count beside each heading. Each row shows its list as a small coloured icon + list name under the title.
- Filter button in the toolbar opens a `.popover` (glass) with:
  - **Status**: chips for every status that appears in the current scope (this list's subset; for smart lists, the union across the lists shown), laid out with `FlowLayout`, **ordered by category** (Open → Active → Stalled → Done → Cancelled), each with its `StatusGlyph`. Multi-select toggles; none selected = "Any" (shown at the right of the label). Do not use a segmented control here: the number of statuses varies.
  - **Priority**: segmented Any / Low / Medium / High (fixed set, so segmented is fine).
  - **Context**: search field over all contexts, matching contexts as purple chips below (multi-select). Never render every context.
  - Footer: Reset (top right), Cancel, prominent "Show N tasks" with a live count.
- While a filter is active: the Filter toolbar button is filled with the accent colour, and each active filter shows as a removable capsule next to the title (e.g. "Priority: High ×").

### 3. Quick add panel (`quick-add-panel`)

- A floating, non-activating `NSPanel` (borderless, rounded 26 pt, glass), centred on the active screen, opened by the user's global hotkey (existing hotkey; if none, use the `KeyboardShortcuts` package or `RegisterEventHotKey`).
- One large text field (22 pt). Syntax tokens are coloured live as they are parsed: `+list` in the list's colour, `due:` in accent, `!`/`!!` in orange, `@context` in purple.
- Under the field, a row of parsed-result chips (list, resolved date with weekday, priority, "Status: Todo"). Quick add cannot set status; it is always the list's first Open status.
- Footer hint row: `@ context`, `+ list`, `due: date`, `! priority` on the left; `↩ Add`, `⇧↩ Add & open`, `esc` on the right.
- ↩ adds and closes; ⇧↩ adds and opens the task in the main window's inspector; esc closes without saving.

## Shortcuts

Suggested defaults. Where the app already has a shortcut for an action, keep the existing one.

| Action | Shortcut |
|---|---|
| New task (inline) | ⌘N |
| Search | ⌘F |
| Toggle inspector | ⌥⌘I |
| Mark done | ⌘↩ |
| Cycle status | keep the existing shortcut |
| Filter | ⇧⌘F |
| Delete task | ⌘⌫ |
| Today / Planned | ⌘1 / ⌘2 |

## Done when

- The three screens match their screenshots within normal platform differences, in dark and light appearance.
- The status filter and status menus work with 2 statuses and with 10+, and with lists that have no statuses (Todo/Done only).
- The sidebar stays usable with 300 lists and 50 contexts (Lists/Contexts switch + search).
- Every action above is reachable from the menu bar with its shortcut and works with full keyboard access (Tab focus) enabled.
- SwiftUI previews exist for the main window, inspector, filter popover and quick add panel with fake data.
