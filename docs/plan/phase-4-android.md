# Phase 4: Android app

This phase builds the Android app, which syncs from the start. It's the spec roadmap's phase 4. Test on your phone (One UI) as well as on an emulator. Sideloaded debug builds are fine; per the spec, a sideloaded build is what allows `USE_EXACT_ALARM`.

Gate (spec): an edit on either device shows on the other within one sync cycle, and the quick-add widget saves a task in under 3 s from the tap.

---

### 4.1 Android shell, home, lists and settings
**Depends on:** 1.5, 1.9, 1.10, 1.12 · **Spec:** Android app › Screens (Home, Settings, edge-to-edge); Visual design (Material 3, dynamic colour, tokens) · **Decisions:** D1, D5, D20, D31, D33

**Build**
- App structure:
  - `ViewModel`s that wrap the shared repositories.
  - Dependency injection: Hilt, as in LifeLog, or manual if Hilt fights the KMP module. Record the choice.
  - Navigation, edge-to-edge layout and the predictive back gesture.
  - Material 3 dynamic colour, falling back to the list palette, in light and dark.
- Home: Today and Planned cards with counts, then the lists with icon, colour and count, then the contexts with counts (D31).
- List management: create, rename, colour, and a Material icon picker; drag to reorder. Each list's statuses (D33).
- Settings: date order, default list, theme, and JSON export/import through the system file picker (D20). Contexts (rename, delete) and statuses (add, rename, reorder, delete), with the same confirmations as the Mac. The sync and battery entries come in later tasks.

**Done when**
- Lists survive an app restart.
- An export made on the phone imports on the Mac, and the reverse.
- The build runs on your phone.

**Notes:**
- **On your phone, 12 Dec 2026:** you installed the debug APK, created lists, and they were still there after a restart. You didn’t try export or import there; that Done-when item rests on the emulator and Mac checks under Evidence.
- **Dependency injection: by hand, not Hilt.** The whole graph hangs off one `LocalData`, and opening it is a suspend function that can fail and be retried. Hilt would have added KSP and a plugin to pin with Kotlin (D2), only to wrap that one object. Hilt wasn't tried.
  - `AppContainer` (one per process, in `BackLogApplication`; reach it with `context.appContainer`) opens the database on the first `open()` and holds `DataState`: opening, ready or failed, with a retry.
  - `AppGraph` is what screens use once it's open (`LocalGraph.current`). A screen's `ViewModel` comes from `graphViewModel { SomeViewModel(it) }`. 4.4's receivers and 4.6's widgets will need a suspending way to wait for the graph.
- **Writes** go through `graph.writes.launch(done = "Deleted “X”") { … }`. It runs in the app's scope, so leaving a screen never cancels a write, and turns an exception into a snackbar. With `done`, the snackbar offers Undo (D15). 4.2's complete, delete and move use the same call.
- **Navigation:** navigation-compose 2.10.2 with serializable routes (`ui/Routes.kt`). Predictive back previews the screen underneath; leaving the app from Home with it wasn’t checked.
- **Drag to reorder** is our own (`ui/common/Reorder.kt`), with no library. 4.2 can use it for tasks:
  - `rememberReorderState(listState, keys, group, onMove)`, then `Modifier.reorderable(…)` on the row, and `dragAfterLongPress` or `dragHandle`.
  - Only rows whose keys are passed move, and only within their group. It scrolls at the edges. The new order shows until the data catches up.
  - Put `dragAfterLongPress` after `clickable`, or a long press also counts as a tap.
- **Home.** A long press lifts a list; released without moving, it opens the menu (Edit list, Delete list). TalkBack gets Move up, Move down, Edit and Delete as actions. Deleting asks first, as on the Mac, and then also offers Undo.
- **Icons.** `list.icon` keeps the Mac's SF Symbol names on both platforms, and `ListIcon` maps the 48 to Material Symbols. `TextsTest` reads `ListStyle.swift` and fails if the two lists differ. The drawables are Google's Material Symbols Rounded (Apache 2.0) from `google/material-design-icons`, `symbols/android/<name>/materialsymbolsrounded/<name>_24px.xml`, without their `android:tint` line. `material-icons-extended` is no longer developed and would add thousands of unused icons.
- **Theme.** Every phone since Android 12 has dynamic colour, so the spec's fallback to the list palette is a setting, "Wallpaper colours". System, Light and Dark use `UiModeManager.setApplicationNightMode`, so the splash screen follows too.
- **Android's backup is off** (D36).
- **Placeholders.** Today, Planned, a list and a context open a screen with its title and open count (`ui/lists/Placeholders.kt`). 4.2 replaces that file; keep a list's ⋮ menu and closing when the list is deleted.
- **Not done:** there's no launcher icon, so the phone shows Android's default. The spec lists a custom icon as nice to have.
- **Shared:** `openLocalData(context)` and `openInMemoryLocalData(context)` (tests) in `androidMain`. `DatabaseStatus` is gone.
- **Evidence, 12 Dec 2026.**
  - `:shared:allTests :shared:testAndroidHostTest`: 429 on jvm, 431 on macosArm64, 429 on the Android host, 0 failures. Mac: 180 tests pass.
  - `:androidApp:testDebugUnitTest`: 13 pass. `:androidApp:connectedDebugAndroidTest`: 12 pass on each of API 31 and API 36. `AppTest` drives the whole UI over an in-memory database. `lintDebug`: 0 errors, and 1 warning for the missing icon.
  - **Lists survive a restart:** on the emulator, a new list, dragged to a new place, was still there after a force-stop.
  - **Mac export to phone:** a `BackupModel` export (5 lists, one of them deleted, with contexts, a field and sub-tasks) imported through the system file picker. Colours, icons, order and counts matched.
  - **Phone export to Mac:** exported through the file picker, then imported with the Mac's `BackupModel` in a temporary hosted test. All 170 fields matched in value and stamp. The Mac's own Import button wasn't clicked for this.
  - Checked by screenshot: light, dark, both colour sources, landscape, 1.5× text, the editor above the keyboard and the predictive back preview.

---

### 4.2 List screen, Today and Planned
**Depends on:** 4.1 · **Spec:** Android app › Screens (List); Features › Lists and views, Tasks (undo) · **Decisions:** D10, D15

**Build**
- Task rows: a checkbox, title, due chip (in tabular figures) and `2/5` progress, 56 dp high. Also context chips, the recurring marker, and a status chip in lists that use statuses. Tapping the status chip picks from the list's statuses (D33).
- Swiping:
  - Swipe right to complete, with a haptic tick.
  - Swipe left to reschedule: Tomorrow, Next week, or Pick.
- Long-press to drag-reorder, and a collapsible Completed group.
- An "Undo" snackbar after complete, delete and move (D15).
- The Today and Planned screens, using the D10 groups and rolling over at midnight, and a context screen (D31).

**Done when**
- Every gesture works on your phone.
- Undo restores the previous state exactly.
- Rollover works, tested by driving the shared clock.

**Notes:**
- **On your phone, 12 Dec 2026:** you installed the debug APK and imported a Mac export, and every list and task appeared. Both swipes and Undo worked. You didn't mention dragging to reorder or the haptic tick: dragging rests on the emulator checks under Evidence, and the tick is unconfirmed, because an emulator can't show it. The phone can't add tasks until 4.3.
- **Rows** are in `ui/tasks/`: `TaskRow`, `TaskActionsViewModel` (what a row can do) and `TaskPrompts` (its questions and pickers). A new screen with tasks needs the three of them plus `data.rowContext()`, which gives today's date, the lists and their statuses. `ui/lists/TaskScreen.kt` is the frame the list, Today, Planned and context screens share.
- **A tap opens the row's menu for now**, as a long press without moving does: Reschedule, Set status, Move to list, Delete. In 4.3 a tap opens the task; change `TaskRow`'s `clickable` and `combinedClickable`.
- **Swiping** (`ui/common/SwipeActions.kt`) is our own. Material's `SwipeToDismissBox` leaves a dismissed row off-screen, so an undone row would come back still swiped away. Here the row always springs back, and the list animates the removal. The phone ticks once the swipe has gone far enough (88 dp) for letting go to count. A completed row swipes right to reopen, and has nothing on the left.
- **Reschedule** keeps the due time, and an offset reminder follows (D7). **Next week** is the coming Monday, the start of the week that quick-add's `next fri` is in, so on a Sunday it's the same day as Tomorrow. Rescheduling offers Undo too.
- **Undo** is for complete, cancel, reschedule, delete and move. Reopening, an open status and dragging have none. A newer snackbar replaces the one before it, and that Undo is gone.
- **Open sub-tasks** and **status chips**: see D33's refinement.
- **Completed** is folded each time a list is opened. Dragging works within the open tasks or the completed ones, never between.
- **Today's date** for the due chips comes from `dates.currentDate`, the same ticker as Today and Planned, so chips and groups roll over together. Never read the system date in a row.
- **Shared:** `openInMemoryLocalData(context, nowMillis)` takes a clock, for tests.
- **Evidence, 12 Dec 2026.**
  - `:androidApp:connectedDebugAndroidTest`: 24 pass on each of API 31 and API 36. `TaskScreensTest` (12) does every gesture by touch.
  - **Undo is exact:** after Undo on complete (a repeating task with a reminder, a context, a field and a sub-task), complete with sub-tasks, reschedule, delete and move, every field of every earlier row in the database has its old value. The repeating task's next instance stays as a tombstone (D15).
  - **Rollover:** a test sets the shared clock to 23:59:57 and waits; the groups, chips and Home's counts change with no signal from the system. On the API 36 emulator, with the clock set to 23:59:45, Planned rolled over on screen at midnight. A time-zone change moved it too.
  - `:androidApp:testDebugUnitTest`: 18 pass. `:shared:allTests :shared:testAndroidHostTest`: 429, 431 and 429, 0 failures. `lintDebug`: 0 errors, and 1 warning for the missing icon.
  - Checked by screenshot: light, dark, 1.5× text, a swipe and a drag partway.

---

### 4.3 Task detail, add sheet and search
**Depends on:** 4.2, 1.8 · **Spec:** Android app › Screens (Add, Task detail); Features › Tasks, Reminders, Recurring tasks; Quick-add syntax › Rules · **Decisions:** D7, D23

**Build**
- Quick-add as a reusable composable, because 4.6 needs it too:
  - The FAB opens a bottom sheet with the quick-add field.
  - Chips appear under the field as tokens are recognised, and Backspace on a chip turns it back into text.
  - An unknown `+list` gets a "Create list" offer, as on the Mac (D30). Contexts autocomplete after `@`, and `key:value` fields get chips (D31, D32).
- Task detail:
  - every field;
  - a sub-task checklist (add, tick, drag);
  - notes with an Edit / Preview toggle, using a Compose markdown renderer (record the choice);
  - repeat presets plus the custom builder;
  - a reminder, either absolute or an offset;
  - contexts, fields, and a status picker in lists that use statuses;
  - delete.
- A search screen over the full-text index.

**Done when**
- Every field round-trips through the database.
- The spec's five quick-add examples create the same tasks as they do on the Mac.

**Notes:** _(filled in by the session)_

---

### 4.4 Android reminders
**Depends on:** 4.2, 1.9 · **Spec:** Features › Reminders (Android); Android app › Notifications and background work · **Decisions:** D6, D24

**Build**
- Exact alarms through `AlarmManager`, scheduled from the planner diff.
- Permissions:
  - `USE_EXACT_ALARM`, for API 33 and later.
  - `SCHEDULE_EXACT_ALARM` with `maxSdkVersion="32"`, for API 31–32.
  - The `POST_NOTIFICATIONS` runtime prompt.
- Notification channels: Reminders (high importance) and Sync problems (low).
- The Complete, Snooze 10 min and Snooze 1 h actions, handled in a receiver that writes through the shared repository without opening the app.
- Re-plan on boot, on a time or time-zone change, after an app update, after every local change and after every sync.
- A Settings entry that opens the system battery screen, so you can put the app in One UI's "Never sleeping apps".

**Done when**
- A reminder fires with the app swiped away and the screen off.
- Reminders survive a reboot.
- A time-zone change keeps the 09:00 wall time (D6).

**Notes:** _(filled in by the session)_

---

### 4.5 Android sync and pairing
**Depends on:** 4.1, 3.5 · **Spec:** Sync › Phase 1 (pairing, when to sync); Android app › Screens (Settings), Notifications and background work · **Decisions:** D18, D19

**Build**
- Settings › Sync:
  - Scan the Mac's QR code with Google's code scanner, which needs no camera permission.
  - Store the master secret encrypted with an Android Keystore key; this is the Android `SecretStore`.
  - Test connection, and unpair.
- Sync triggers:
  - on local change while the app is in the foreground (debounced);
  - on app open;
  - a WorkManager job every 15 minutes with a network constraint.
- A sync dot in the Home top bar. Errors that persist post a notification to the Sync problems channel.
- After a sync that changed tasks, re-plan reminders and refresh widgets. Widgets connect to this hook in 4.6 and 4.7.

**Done when** phase 4's first gate check passes: an edit on either device shows on the other within one sync cycle. The worst case is 5 minutes on the Mac and 15 on the phone; with both apps open it should take seconds.

**Notes:** _(filled in by the session)_

---

### 4.6 Capture paths: quick-add widget, tile, shortcut, share
**Depends on:** 4.3 · **Spec:** Android app › Widgets (Quick add), Other fast paths; Quick-add syntax › Rules (unknown list in the widget)

**Build**
- A light, see-through `QuickAddActivity`:
  - It opens with the field focused and the keyboard already up, and shows chips as you type.
  - Enter saves and closes the activity.
  - A mic button uses the system's speech input.
  - An unknown `+list` files the task in the Inbox and flags it.
- Glance quick-add widgets, as a 1x1 icon and a 4x1 bar. Both open the activity.
- A "New task" app shortcut on long-press of the app icon, a Quick Settings tile, and a share target: sharing text or a link creates a task with the link in its notes.
- Keep the activity's cold start lean: no heavy dependency graph at launch, and open the database lazily.

**Done when**
- Phase 4's second gate check passes: from tapping the widget, a typed task is saved in under 3 s. Measure cold and warm starts and record both under Notes.
- Sharing a page from Chrome creates a task with the link in its notes.

**Notes:** _(filled in by the session)_

---

### 4.7 List widget
**Depends on:** 4.2, 4.6 · **Spec:** Android app › Widgets (List)

**Build**
- A resizable Glance widget, from 2x2 to 4x5, with a configuration screen to choose a list or Today.
- Checkboxes can be ticked in place, writing through the repository.
- A `+` button opens quick-add with that list preset.
- The widget refreshes whenever the database changes, including changes that arrive by sync.

**Done when**
- Ticking in the widget updates the app, and the Mac after the next sync.
- Changes made in the app, or arriving by sync, show in the widget within seconds.

**Notes:** _(filled in by the session)_
