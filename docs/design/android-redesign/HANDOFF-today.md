# BackLog Android: Today screen with calendar events (handoff)

Make the Today screen's calendar events look like part of the app. Today the Schedule block is an outlined card with yellow side bars and a loose calendar-name tag, which doesn't match the filled, grouped task cards below it. In the new design, events use the same grouped rows, tags and spacing as tasks.

This builds on the app redesign handoff (`HANDOFF.md`): reuse `SegmentedGroup`, `SegmentedRow`, `StatusCheckbox`, `MetaChip` and the theme tokens from there. Don't create parallel versions.

This folder has:

- `screenshots/today.png`: target, Schedule expanded
- `screenshots/today-schedule-hidden.png`: Schedule collapsed
- `designs/today.html`: mockup source with exact sizes and colours (a spec, not code to port)

Sample data is placeholder; bind to real tasks and calendar events.

## Ground rules

1. UI only. Keep the existing calendar-reading code and permission flow; if the view model doesn't expose something below (calendar colour, all-day flag), add it and say so.
2. Use theme tokens, never hard-coded hex in composables (the hex below is for reference).
3. One commit for the header and sections, one for event rows, one for the collapse behaviour.

## Layout, top to bottom

### App bar

Back on the left, Filter on the right (same filter sheet as the list screens). No title in the bar; the title sits below.

### Header

Same pattern as a list screen:

- 52 dp sun icon badge (`primaryContainer` / `primary` icon, 18 dp corners).
- "Today" (32 sp bold).
- Subtitle: `EEE d MMM · N tasks · M events`, for example "Thu 17 Dec · 5 tasks · 2 events". Drop the events part when there are none.

### Schedule section

- **Section label row:** "Schedule" (14 sp semibold, `primary`) + event count in `onSurfaceVariant`, and a trailing text button: **Hide ⌃** when expanded, **Show ⌄** when collapsed.
- **Collapse:** persist the collapsed state in DataStore so it survives restarts. Collapsed shows only the label row (see `today-schedule-hidden.png`).
- **Hide the whole section** (label included) when there are no events today or calendar access is off.
- **Rows:** a `SegmentedGroup` of event rows, same 3 dp gaps and corner rules as task rows.
- **Order:** all-day events first, then by start time.

**Event row** (same height, padding and text styles as a task row):

- **Leading slot** (44 dp, where a task has its checkbox): a 30 dp rounded square (10 dp corners) in the event's calendar container colour with a calendar icon in the calendar content colour. Events have no checkbox; they can't be completed here.
- **Title:** event title (17 sp).
- **Tags:**
  1. Time tag: clock icon + `5:30 – 6:00 pm`, or "All day". Bold, filled with the calendar container colour.
  2. Calendar tag: neutral `MetaChip` with an 8 dp dot in the calendar's colour + calendar name ("Test").
  3. If the event's response status is tentative or needs action, a neutral tag "Tentative" / "Not responded". Skip it for accepted events.
- **Past events** (end time before now): draw the row at reduced emphasis (`onSurfaceVariant` text, tags at ~60% alpha).
- **Event in progress:** the time tag reads `Now – 6:00 pm`.
- **Tap:** open the event in the user's calendar app (`ACTION_VIEW` on the event's `CalendarContract.Events` URI).

**Calendar colours:** calendars carry their own colour. Derive the pair from it:

- container = the calendar colour at about 22% alpha over `surfaceContainer`
- content = the calendar colour lightened toward white until it has at least 4.5:1 contrast on that container

Example (green calendar): container `#19412F`, content `#6FDDA8`, time tag text `#9BE8C0`.

### Tasks section

- Label row: "Tasks" + "N open". No Hide button.
- `SegmentedGroup` of task rows. Keep the current sort order.
- Task row (unchanged from the app redesign, listed for completeness):
  - checkbox ring in the task's list colour (`StatusCheckbox`, which reflects status)
  - title
  - priority mark top right: `!!` in `#FFCC4D` (yellow), `!!!` in `#FF8A80` (red)
  - tags in this order, wrapping onto a second line when needed:
    1. Today tag (`primaryContainer`, sun icon; includes the due time when set, e.g. "Today 9:00 am", and a repeat icon for recurring tasks)
    2. reminder tag (bell + time), only when it differs from the due time
    3. sub-task progress `0/3`
    4. list tag (list icon in the list colour + list name)
    5. notes icon tag when the task has notes

### Bottom

Medium FAB (+), new task due today.

## Remove

- The outlined Schedule card.
- The yellow vertical bars beside events.
- The calendar-name tag at the top of the Schedule block (the calendar name now sits on each event).

## Done when

- `today.png` and `today-schedule-hidden.png` are matched within normal platform differences, in dark theme.
- The Schedule section hides entirely with no events or no calendar permission, and its collapsed state persists.
- All-day, past, in-progress and tentative events render as described; tapping an event opens it in the calendar app.
- Events from calendars of different colours each get a readable tag (check a light yellow and a dark blue calendar).
- `@Preview`s exist for: no events, 2 events, 6 events with one all-day and one in progress, and Schedule collapsed.
