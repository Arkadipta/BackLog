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
- **On your phone, 12 Dec 2026:** you installed the debug APK and imported a Mac export, and every list and task appeared. Both swipes, dragging to reorder, the haptic tick and Undo all worked. The phone can't add tasks until 4.3.
- **Rows** are in `ui/tasks/`: `TaskRow`, `TaskActionsViewModel` (what a row can do) and `TaskPrompts` (its questions and pickers). A new screen with tasks needs the three of them plus `data.rowContext()`, which gives today's date, the lists and their statuses. `ui/lists/TaskScreen.kt` is the frame the list, Today, Planned and context screens share.
- **A long press without moving opens the row's menu:** Reschedule, Set status, Move to list, Delete. A tap opens the task (4.3).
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

**Notes:**
- **Quick-add** is in `ui/quickadd/`. `QuickAddModel` holds the text, its meaning, the chips turned back to text, and saving; `QuickAddEditor` is the field, chips, offers and Add; `QuickAddSheet.kt` has the "New task" button and its sheet. 4.6 needs only the first two: make a `QuickAddModel(graph)`, call `willShow()` on opening and `dismiss()` on closing without saving, and put `QuickAddEditor` in the window. The wording, the colours' meaning and the rules for plain-text ranges are the Mac's.
- **Each screen's button fills in what the text doesn't say:** a list's files there, Today's and Planned's make it due today, a context's adds that context. Home's uses Settings' default list. The sheet always shows where the task will go.
- **Backspace** on a chip is read from the edit, not from a key, because on-screen keyboards send edits: one character gone from behind the caret. Swiping a whole word away deletes it.
- **Text left in the sheet** is kept for a minute, as on the Mac.
- **Replacing text from code while the keyboard is up can lose letters.** With a string-based `BasicTextField`, Gboard sometimes dropped the first letters of the second word typed after the add-a-sub-task line cleared itself (3 of 9 lines typed over adb). `TextFieldState` fixed it (0 of 12). Use it for any field that the app clears or fills while it's focused. Quick-add still takes a string-based value, with autocorrect off, and lost nothing in 8 rounds of accepting a suggestion, reverting a chip and typing on.
- **Task detail** is in `ui/detail/`. Every change saves at once. The title and sub-tasks save on Done and on leaving the field; notes save 0.7 s after typing stops, and on leaving the field, the screen or the app. A sub-task left typed but not entered is added on leaving. Its status, list, completing and delete questions are `TaskActionsViewModel`'s, as on the rows.
- **Undo** is offered for what D15 names, plus adding a task and removing a field or a sub-task. The other edits have none, because the old value is one tap away.
- **The reminder menu** is one list: None, the offsets (only with a due date), and a date and time. A date and time starts at the due time if that's ahead, else the next whole hour.
- **Markdown: `com.mikepenz:multiplatform-markdown-renderer-m3` 0.46.0** (Apache 2.0). It's native Compose, is released often, is built with our Kotlin version, 2.4.21, and draws tables and task lists. compose-richtext has had only alphas of 1.0, and Markwon's last release was in 2021 and is for `TextView`s. It brings `org.jetbrains:markdown`. No image loader is added, so a note never fetches anything. Links open only for `http`, `https` and `mailto` (`NotesLinks`), as on the Mac. Notes open on Preview when there are some, and on Edit when there are none.
- **A tap on a row opens the task**; a long press still opens the menu. Opening a sub-task's parent from its own screen adds a screen, so `BackLogNavHost` doesn't use `launchSingleTop` there.
- **Shared:** `LocalData.quickAddContext(…)` and `nowMillis()` read the data's own clock, so a test that moves the clock moves quick-add too.
- **Evidence, 12 Dec 2026.**
  - `:androidApp:connectedDebugAndroidTest`: 49 pass on each of API 31 and API 36 (24 before).
  - **Every field round-trips:** `TaskDetailTest` (13) changes the title, list, status, priority, due date and time, both kinds of reminder, repeat (a preset and the builder), contexts, fields, sub-tasks (add, tick, drag, rename, delete) and notes on screen, and reads each one back from the database.
  - **The five examples:** `QuickAddTest` (10) types them into the sheet. The expected list, dates, time, priority, reminder, repeat, notes and sub-tasks are those of the shared `QuickAddCreateTest`. The Mac's `QuickAddTests` had only the first example, so `theSpecsOtherExamplesSaveEveryField` adds the other four. The Mac suite passes: 181 tests.
  - `:androidApp:testDebugUnitTest`: 32 pass. `:shared:allTests :shared:testAndroidHostTest`: 429, 431 and 429, 0 failures. `lintDebug`: 0 errors, and 1 warning for the missing icon.
  - On the API 36 emulator with Gboard: chips, its Backspace key, Create list, a context suggestion, and notes typed above the keyboard. Checked by screenshot: light, dark and 1.5× text.
  - Not yet tried on your phone.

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

**Notes:**
- **Where things are:** `remind/`.
  - `ReminderScheduler` follows `plans(cap = 200)` and applies each diff. `replan()` plans at once and returns when the alarms match.
  - `ReminderSystem` is what it needs from Android. `AndroidReminderSystem` is the real one, and also has the channels and the notification; the tests use a fake.
  - `PendingReminders` (SharedPreferences) lists the alarms that are set and haven't rung. Whoever removes an entry shows that reminder, so it shows once.
  - `ReminderReceiver` takes alarms, buttons and system broadcasts, and hands them to `AppContainer.handle(event)`.
- **`AppContainer.graph()`** is the suspending way to wait for the database that 4.1 asked for. Call it on the main thread. 4.6's widgets can use it.
- **The first plan of each process sets every alarm again.** That covers a reboot, an update and a force stop. A reminder whose time passed meanwhile is shown then (D37).
- **A daily inexact alarm** plans again even if you never open the app, so a reminder more than 14 days away gets its alarm in time.
- **Alarms** are `setExactAndAllowWhileIdle`, not `setAlarmClock`, which would show an alarm clock in the status bar all day. If exact alarms are off (possible only on Android 12), they're inexact, and Settings says so.
- **The permission** is asked for once, when the first reminder is waiting to ring. With notifications off, Settings and the task's Reminder row say so.
- **Several reminders at once need our own group summary.** Without one, Android 16 makes its own group, and a tap on that opens the app and clears every reminder in it. Cancelling a summary also removes the reminders under it, so it's cancelled only after the last one. 4.5's sync notification needs its own group, or none.
- **Buttons** work without opening the app. Complete leaves sub-tasks open and has no Undo. A tap on the notification opens the task on top of whatever was open.
- **Settings › Reminders and background** opens the notification settings and the battery screen. On Samsung that's the Never sleeping apps list, through the intent Samsung documents (developer.samsung.com/mobile/app-management.html); elsewhere it's battery optimisation.
- **For 4.5:** a sync needs no code to re-plan, because `plans` emits after one. But a WorkManager job should call `graph.reminders?.replan(graph.data.reminders)` before it returns, or the process may stop first. The Sync problems channel exists (`Channels.SYNC_PROBLEMS`).
- **Tests** that pass no `ReminderSystem` schedule nothing and never see the permission prompt.
- **Known gap, on the Mac too:** flying east can put a reminder that hasn't rung into the past (10:00, when it's already 12:30 there). The shared diff cancels it, so it never rings.
- **Evidence, 12 Dec 2026.**
  - `:androidApp:connectedDebugAndroidTest`: 64 pass on each of API 31 and API 36 (49 before); `RemindersTest` is the new 15. `:androidApp:testDebugUnitTest`: 33 pass. `lintDebug`: 0 errors, and 1 warning for the missing icon. No shared code changed.
  - **Swiped away, screen off:** on both emulators, with the process dead and deep Doze forced, the notification was up when checked 4 s after the minute. On API 36 the app was swiped out of Recents first.
  - **Reboot (API 36):** without opening the app, both waiting alarms were set again, and a reminder that passed while it was off was shown.
  - **Time zone (API 36):** with the process dead, Kolkata → London moved an 08:30 reminder to 08:30 London time, and back.
  - Also on API 36: an update and a force stop, Complete and Snooze 10 min from a dead process, the snoozed reminder ringing again, and three reminders at once. On API 31: exact alarms turned off, then on again.
  - **Not yet tried on your phone:** One UI's battery limits, and whether the Never sleeping apps row opens the right screen.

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

**Notes:**
- **On your phone, 13 Dec 2026:** you installed the APK and paired it with the deployed Worker, and edits went both ways between the phone and the Mac. The Mac's copy in `/Applications` was updated the same night.
- **Where things are:** `sync/`.
  - `SyncController` has the pairing, the engine and the triggers. It's `graph.sync`, or null in tests that pass no `SyncSystem`.
  - `SyncSystem` is what it needs from Android; `AndroidSyncSystem` is the real one, and the tests use a fake. `SyncWorker` is the WorkManager job, both the periodic one and the one-off.
  - `KeystoreSecretStore` keeps the secret in SharedPreferences, sealed with a key that stays in the Keystore. It works while the phone is locked, because the background job needs it then.
  - `SyncRecord` keeps the Worker's address and how long sync has been failing, since each background sync may have a process to itself.
- **When it syncs, and when it tells you of a failure:** D38.
- **Pairing** tests the connection first and saves nothing unless the Worker accepts the code, so there's no separate Test button. Once paired, Sync now does the same job. "Paste a pairing link" is for a phone whose scanner doesn't open.
- **The scanner** is Google's (`play-services-code-scanner`), in its own window, with no camera permission. Play services downloads it on first use if it isn't there. The library also brings ML Kit, which reports usage figures to Google, though not what was scanned.
- **The dot** on Home opens Settings › Sync, which has the reason for a failure.
- **On the Mac too:** `SyncTriggers` now pulls every 30 s while BackLog is in front (D38).
- **For 4.6 and 4.7:**
  - Refresh widgets in `AppContainer.syncInBackground()`, next to the reminders' re-plan, before it returns. While the process lives, the repositories' Flows emit after a sync, as after any edit.
  - A write from a widget or `QuickAddActivity` needs nothing more to sync. `QuickAddActivity` counts as the app being on screen, so opening it starts a sync, and an edit left unsent on closing gets the one-off job.
- **Trying it locally:** run `wrangler dev` with the token of `synctest`'s test secret, as `synctest/run.sh` does, then `adb reverse tcp:<port> tcp:<port>` and pair with `http://127.0.0.1:<port>`. Only debug builds allow plain HTTP, and only to the phone itself. `adb reverse` still works in airplane mode, so remove it as well to test offline. WorkManager won't run a periodic job early, even forced through `cmd jobscheduler`.
- **Scanning on the emulator:** start it with `-camera-back virtualscene -virtualscene-poster wall=<qr.png>`, open the scanner, then `adb emu automation play ~/Library/Android/sdk/emulator/resources/macros/Walk_to_image_room`.
- **Evidence, 12 Dec 2026.** None of these checks touched the deployed Worker.
  - `:androidApp:connectedDebugAndroidTest`: 79 pass on each of API 31 and API 36 (64 before). `SyncTest` is the new 15, against `TestWorker`, an in-memory Worker on the device, through the app's real HTTP client and encryption. That's the seal and open on API 31 that 3.3 asked for. `:androidApp:testDebugUnitTest`: 36 pass. `lintDebug`: 0 errors, and 1 warning for the missing icon. Mac: 182 tests pass.
  - To check that the tests can fail, I broke the code eight ways. Seven failed a test; the eighth led to a new test, which catches it.
  - **On the API 36 emulator**, with `wrangler dev`, and `synctest device` as the Mac:
    - the scanner read a QR code through the virtual camera, and the phone paired and synced;
    - with the phone open, a Mac edit showed after 24 s, and a phone edit was on the Mac after 4 s;
    - an edit made just before leaving the app was on the Mac after 3 s;
    - an edit made offline, with the process then killed, was on the Mac 4 s after the phone came back online;
    - the 15-minute job ran by itself with the process dead.
  - Checked by screenshot: unpaired, paired, failed, light, and dark at 1.5× text.
  - **Not yet checked on your phone:** the 15-minute job under One UI's battery limits.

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

**Notes:**
- **Where things are:** `capture/`.
  - `QuickAddActivity` is the window: its own task (`taskAffinity=""`), out of Recents, see-through, with no splash (Android gives translucent windows none). `QuickAddWindow` draws it: a dim that closes it on a tap, and a card at the bottom over the keyboard with `QuickAddEditor` in it, plus a mic in the editor's new `actions` slot.
  - `QuickAddWidgets.kt` has the two Glance widgets and their receivers, `NewTaskTileService` the tile, and `SharedText` the rule for what the share sheet hands over. The shortcut is `res/xml/shortcuts.xml`, on `MainActivity`.
  - **Glance 1.2.0**, the newest stable release. The widgets show nothing from the database, so nothing refreshes them; 4.7's list widget is the first that needs to. Their colours are the wallpaper's (Glance's dynamic theme), whatever the app's Wallpaper colours setting says.
- **Opening it:** `QuickAddActivity.intent(context, listId, voice)`. `listId` files the task in that list unless the text names another, as a list screen's sheet does; 4.7's `+` passes it. `voice` starts speech input as the window opens; the bar widget's mic uses it. The shortcut and the tile send `ACTION_NEW_TASK`, and the share sheet `ACTION_SEND` with `text/plain`.
- **Lean start:** `BackLogApplication` makes only the container, as before. The activity calls `container.open()` first thing, so the database opens while the window draws; the card shows at once and the field joins it when the database is open. Opening it also starts what the app's opening does (sync, the reminders' first plan), because the window counts as the app being on screen (D38).
- **Closing:** Enter saves and closes. Enter in an empty field, Back, a tap on the dim, Home and anything else that stops the activity close it without saving, except speech input on top. Unsaved text waits a minute, as the sheet's does; `WindowModels` keeps one model per `QuickAddDefaults` for the process, because each window is a new activity.
- **Saying where it went:** the window has no snackbar and closes as it saves, so a toast says "Added “X” to Inbox", with no Undo. `Writes` now takes where its messages go, and `QuickAddModel` takes a `Writes`. An unknown `+list` gets the sheet's warning chip and Create list offer; Enter without it files the task in the default list, and the toast adds "No list starts with “x”" (D39).
- **Shared text** (D39): a link goes in the notes, and the title is the subject (Chrome sends the page's title), else the text around the link, else the link's host. The title is plain text, so a headline's "today" or "@home" stays in it; what's typed after it is quick-add. The link shows under the field with a cross to leave it out. `QuickAddModel.prefill` and `attachedNotes` do this, and saving puts the link after any notes typed after `//`.
- **Speech:** `RecognizerIntent` through the activity-result API, so it needs `<queries>` for the intent, and the mic shows only when something handles it. What it hears goes in at the caret (`QuickAddModel.insert`) and is read as quick-add. On the emulator, Google's speech dialog opened over the window and Back returned to it; with `-no-audio` it heard nothing, so dictation itself wasn't tried.
- **Tile:** Android 14 and later need `startActivityAndCollapse(PendingIntent)`; 12 and 13 only have the `Intent` form. On the lock screen it unlocks first.
- **Dependencies:** `play-services-base` (4.5's scanner) brings Fragment 1.0.0, which lint rejects for the activity-result API, so a constraint lifts it to 1.9.1. Nothing uses fragments.
- **Force stop cancels the widgets' taps.** After `am force-stop`, the first tap on a widget did nothing: Android cancels a force-stopped app's PendingIntents. The broadcast it caused restarted the process, Glance redrew the widget, and the next tap worked. An app the system kills, or one swiped from Recents, keeps them. To kill the process for a cold start, use `adb shell run-as com.backlog.app kill -9 <pid>`; `am kill` left it running.
- **Measuring:** the window logs `ready N ms after onCreate` when the field shows, `submit` on Enter and `saved N ms after onCreate` (tag `QuickAdd`). Times below run from the system's `START` of the activity, which comes a moment after the tap.
- **Evidence, 13 Dec 2026.**
  - **The gate, on the API 36 emulator,** tapping the 1x1 widget on the home screen. Typing was `adb shell input text`, about 0.6 s.

    | Start | Tap to first frame | Tap to field ready | Enter to saved | Tap to saved, with typing |
    | --- | --- | --- | --- | --- |
    | Cold (no process), 3 runs | 679, 709, 722 ms | 846, 893, 941 ms | 20, 22, 20 ms | 1.48, 1.55, 1.55 s |
    | Warm (process alive), 3 runs | 88, 86, 85 ms | 88, 83, 82 ms | 15, 14, 50 ms | 0.41, 0.42, 0.61 s |

    A cold start leaves about 2 s of the 3 for typing. Every task was in the database with its parsed date and priority.
  - **Sharing from Chrome:** Wikipedia's "Mercury (planet)" page, shared to BackLog from Chrome's menu, opened the window over Chrome with the title "Mercury (planet) - Wikipedia" and the link in the notes row, its `(planet)` kept. Typing ` fri` and Enter saved it with that title, due Friday, and the notes `https://en.wikipedia.org/wiki/Mercury_(planet)`, and Chrome was back in front with the toast.
  - **Also on the API 36 emulator:** both widgets placed from the picker (their previews and the widgets themselves, light and dark), the bar's main tap and its mic, the shortcut from a long press in the app drawer, the tile from the Quick Settings panel, an unknown list in dark mode and its toast, and Home closing the window.
  - `:androidApp:connectedDebugAndroidTest`: 89 pass on each of API 31 and API 36 (79 before); `QuickAddWindowTest` is the new 10. `:androidApp:testDebugUnitTest`: 48 pass (36 before); `SharedTextTest` is the new 12. `lintDebug`: 0 errors, and 1 warning for the missing icon. No shared code changed.
  - To check that the tests can fail, I broke the code two ways. Making a shared title quick-add again passed at first, because a typed date beat the title's; the test now prefills a date, a priority and a context, and catches it. Forgetting the text between windows fails `aTapOutsideTheCardClosesAndTheTextWaitsAMinute`.
  - **Not yet tried on your phone:** the timings, the widgets in One UI's launcher, the tile, the shortcut, sharing, and dictation.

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

**Notes:**
- **Where things are:** `widget/`.
  - `ListWidget.kt` has the Glance widget, its receiver, `TickAction` (the checkbox) and `AndroidWidgetSystem`.
  - `ListWidgets` (`graph.widgets`) keeps the placed widgets current and holds the ticks not yet written. `WidgetSystem` is what it needs from Android; the tests use `FakeWidgetSystem`.
  - `WidgetContent.kt` has `WidgetTarget` (a list or Today), `widgetData()` (what a widget shows, as a Flow) and `WidgetView` (its text, unit-tested in `WidgetViewTest`).
  - `WidgetIntents` are the taps into the app, and `ListWidgetConfigureActivity` picks what a widget shows.
- **What it shows:** the list's open top-level tasks in the list's order, or Today's overdue tasks then today's (D10), each with its list's name. Under each title: the due date (Today gives only a time, and a date only when it's past), `2/5` progress and, on Today, the list. Overdue dates are in the error colour. At most 50 rows, then "N more". The header has the icon, the name, the open count and `+`.
- **Taps:** the title opens the list (or Today) in the app, a task opens its screen, and `+` opens the quick-add window filing into the list. Today's `+` passes the new `QuickAddActivity.EXTRA_DUE_TODAY`. `AppContainer.taskToOpen` became `toOpen`, a `Route`, so a widget can open any screen.
- **Ticks** (D40) show at once and are written 3 s later. The wait runs in the app's scope, not in the callback: Android hands a receiver one broadcast at a time, so a callback that waited held the second tap back until after the write (seen in the hosted test: the untick arrived 3.2 s late). Glance's session job keeps the process alive meanwhile. If the process died anyway, nothing was written and the task shows open again.
- **Keeping current**, three ways:
  1. While Glance's session runs, the widget's composition follows the database's Flows itself. The session is a WorkManager job that ends soon after the last draw (12 s on the home screen, 45 s in the test host).
  2. For as long as the process lives, `ListWidgets` follows what every placed widget shows and calls `updateAll` when any of it changes, 100 ms after the database settles. Changes that don't touch a placed widget draw nothing.
  3. Work that may be the process's last calls `refresh()`: `syncInBackground()`, a reminder button (`AppContainer.handle`) and a tick's write. Glance draws in a WorkManager job, which runs even if the process stops first.
  
  At midnight, an RTC alarm (it doesn't wake the phone) reaches `ListWidgetReceiver`, so dates and Today roll over even when BackLog isn't running. A time-zone change comes through `handle(TimeChanged)`.
- **Setting it up:** the provider names the configuration screen and is `reconfigurable`, so the launcher opens it on placing the widget, and again from the widget's pencil. The choice is kept in Glance state (`ListWidget.TARGET`). The screen is exported, as the launcher needs, and acts only on a widget id of ours. A widget not set up says "Tap to choose a list", and one whose list was deleted says so and opens the screen.
- **Sizes:** 2x2 at the smallest (110 dp), 3x3 when placed, and no maximum. Cells differ between launchers, so a dp cap meant as 4x5 on one launcher stops short of it on another; a phone's grid caps the width at 4 anyway.
- **Glance pitfalls:**
  - A checkbox's colours can't come from the wallpaper theme: Glance throws, and the widget shows "Can't show content". A tick has the list's colour, and an empty box has fixed greys.
  - A preview layout can't contain a plain `View`; the picker shows "Can't load widget".
  - Colours otherwise come from the wallpaper (Glance's dynamic theme), as the quick-add widgets' do, whatever the app's Wallpaper colours setting says.
- **Testing:** `ListWidgetHostTest` binds a real widget in an `AppWidgetHost` in the test process (after `appwidget grantbind`) and reads the views Glance draws. It uses the process's own container, and so the app's database on the emulator, with a list of its own that it deletes. `ListWidgetTest` checks `ListWidgets` against `FakeWidgetSystem`.
- **Pairing the emulator's installed app** for a manual check makes `SyncTest.theBackgroundWorkWaitsForTheNetworkAndEndsWithThePairing` fail until the app is uninstalled, because it expects an unpaired install. A full test run uninstalls the app afterwards.
- **Evidence, 13 Dec 2026.**
  - `:androidApp:connectedDebugAndroidTest`: 102 pass on each of API 31 and API 36 (89 before). New: `ListWidgetTest` (8), `ListWidgetHostTest` (4) and `SyncTest.aBackgroundSyncRedrawsTheListWidgetsBeforeItReturns`. `:androidApp:testDebugUnitTest`: 54 pass (48 before); `WidgetViewTest` is the new 6. `lintDebug`: 0 errors, and 1 warning for the missing icon. No shared code changed.
  - To check that the tests can fail, I broke the code four ways. Without the refreshes in `syncInBackground()` and `handle`, the two tests for them failed. Writing a tick at once failed four tests. Without the follower, six of `ListWidgetTest` failed but the hosted tests passed, because the session followed the database itself. `aChangeLongAfterTheLastDrawStillShows` now waits for the session to end, and fails then.
  - **On the API 36 emulator,** with the Pixel launcher, a local `wrangler dev`, and `synctest device` as the Mac:
    - placed from the picker (its preview shows), the configuration screen opened, and Inbox showed the three tasks the Mac had synced;
    - **a tick** showed within 0.7 s and was written 3 s later. The background sync it caused ran 0.3 s after that, sent the completion and brought a task the Mac had added, which the widget showed. The Mac had the task done after its next sync;
    - **a task the Mac added** reached the widget within 0.5 s of the background sync that brought it (screenshots every 0.6 s);
    - **the app:** a task completed there was gone from the widget by the time Home showed. `+` opened the window with "Goes to Inbox", and the saved task was in the widget 2 s after Enter;
    - the title opened the Inbox in the app, and a task opened its screen;
    - the pencil reopened the screen with Inbox marked "Shown now", and switched the widget to Today. Today's `+` made tasks due today, and a timed one read "5:00 PM · Inbox";
    - unticking a second after a tick left the task open;
    - dark mode, and sizes 2x2, 3x3 and 4x3. Not 4x4 or 4x5: the launcher's first page keeps a date row and had app icons, and there was no empty page.
  - **Not yet tried on your phone:** One UI's launcher and its sizes, and the round trip with the Mac through the deployed Worker.
