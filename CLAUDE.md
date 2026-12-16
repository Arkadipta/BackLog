# BackLog

A personal todo app: a Kotlin Multiplatform core (`shared/`) with a SwiftUI Mac app (`macApp/`), a Compose Android app (`androidApp/`) and a Cloudflare Worker for sync (`worker/`).

- Spec: [Personal_Todo_App_Spec_v1.md](Personal_Todo_App_Spec_v1.md)
- Build plan and task status: [docs/plan/README.md](docs/plan/README.md)
- Decisions and spec deltas: [docs/plan/decisions.md](docs/plan/decisions.md). Where it disagrees with the spec, decisions.md wins.

## Session protocol

Follow "Running a session" in [docs/plan/README.md](docs/plan/README.md):
- Before writing code, read decisions.md, the task's phase file and the spec sections it lists.
- Work on a branch named `task/<id>-<slug>`.
- Before finishing, set the task's status, write Notes in the phase file, and merge to `main`.

Commits are conventional and end with the task id, e.g. `feat(sync): merge changes field by field (1.3)`.

## Environment

Set these in every shell that runs Gradle (D4):

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"   # JBR 21
export ANDROID_HOME="$HOME/Library/Android/sdk"
```

- Run Gradle only through `./gradlew`; there is no global Gradle.
- Run wrangler only through `npx`, inside `worker/`.
- Xcode 27.2 is installed and selected. XcodeGen is installed from Homebrew.
- `local.properties` (gitignored) holds `sdk.dir`. Recreate it with `printf 'sdk.dir=%s/Library/Android/sdk\n' "$HOME" > local.properties`.
- compileSdk is 37.2, because Compose 1.13 requires 37.1 or later. Install it with `sdkmanager --install "platforms;android-37.2"` if it's missing.
- Java on this machine can't connect to `release-assets.githubusercontent.com`, though curl can. When the wrapper needs a new Gradle distribution, download the zip with curl into `~/.gradle/wrapper/dists/gradle-<v>-bin/<hash>/`. Check it against the published `.sha256`; the wrapper also checks `distributionSha256Sum`. Pass `--no-validate-url` to `./gradlew wrapper`.

## Versions

All versions live in `gradle/libs.versions.toml`. Kotlin is pinned to the newest release that SKIE supports (D2). Upgrade Kotlin, SKIE, SQLDelight, Ktor and the kotlinx libraries together. To see which Kotlin versions a SKIE release supports, look at its `gradle-plugin-<v>.jar` on Maven Central. The `co/touchlab/skie/plugin/shim/impl_X_Y_Z` packages list them. Swift Export stays off.

The shared module uses AGP 9's Android-KMP library plugin (`com.android.kotlin.multiplatform.library`), set up in the `kotlin { android { … } }` block. It doesn't use `androidTarget()` with `com.android.library`, which AGP 9 no longer supports.

## Build and test

| What | Command |
| --- | --- |
| All shared tests (jvm, macosArm64, Android host) | `./gradlew :shared:allTests :shared:testAndroidHostTest` |
| Shared tests on one target | `./gradlew :shared:jvmTest`, `:shared:macosArm64Test` or `:shared:testAndroidHostTest` |
| Android debug APK | `./gradlew :androidApp:assembleDebug` (APK in `androidApp/build/outputs/apk/debug/`) |
| Android unit tests and lint | `./gradlew :androidApp:testDebugUnitTest :androidApp:lintDebug` |
| Android UI tests, **emulator only** | `ANDROID_SERIAL=emulator-5554 ./gradlew :androidApp:connectedDebugAndroidTest`. Without the serial it runs on every attached device, and it uninstalls the app afterwards, with its data. Never let it reach the user's phone |
| Install on a running emulator or device | `./gradlew :androidApp:installDebug` |
| Mac app | `cd macApp && xcodegen generate && xcodebuild -scheme BackLog build` (app in `~/Library/Developer/Xcode/DerivedData/BackLog-*/Build/Products/Debug/`) |
| Mac app tests | `cd macApp && xcodegen generate && xcodebuild -scheme BackLog -destination 'platform=macOS,arch=arm64' test` |
| Worker tests (vitest in the Workers runtime) and type check | `cd worker && npm test && npm run typecheck` |
| Worker, served locally | `cd worker && npx wrangler d1 migrations apply backlog --local && npx wrangler dev` (needs `.dev.vars`, below) |
| Sync scenarios: simulated devices against a throwaway local Worker (3.4) | `synctest/run.sh`, or `synctest/run.sh --only notes-conflicts,forced-429`. Exits 1 if a scenario fails. Needs `JAVA_HOME` and `npm ci` in `worker/` |

Use the `BackLog_API_36` AVD (8 GB data partition), made in 0.2. `Medium_Phone_API_36` is full and can't install the APK. Start it with `~/Library/Android/sdk/emulator/emulator -avd BackLog_API_36 -no-audio`. `-no-audio` stops macOS asking for microphone access, a prompt that can hang the emulator's boot.

`BackLog_API_31` (Android 12, the minSdk, made in 1.2) runs the oldest SQLite the app supports: 3.32.2, with FTS4 and no FTS5 (D9). Check SQL that might be version-sensitive there. Its `/system/bin/sqlite3` is the same build: after `adb root`, run it on a copy of the app's database, and copy and delete the `-wal`/`-shm` files along with the database.

During macOS linking, Kotlin/Native prints many `warning: could not open …/stdlib-per-file-cache/….a(….a.o)` lines. This is linker noise with the Xcode 27 toolchain, and the tests still run. Filter it with `grep -v 'could not open'`.

## Layout

- `shared/`: KMP module with `android`, `jvm` and `macosArm64` targets. Code goes under `com.backlog` in `commonMain`, `commonTest`, `androidMain`, `jvmMain` and `macosMain`. Swift will import it as `BackLogCore` (D1).
  - Schema and queries are in `commonMain/sqldelight/com/backlog/db/sql/`. `1.sqm` is the initial schema, `2.sqm` adds `task.snoozed_until`, `3.sqm` adds contexts and fields (1.10), `4.sqm` adds task statuses (1.12), `5.sqm` adds `list.clear_completed` (1.14), and the next change is `6.sqm`. Never edit a released `.sqm`. A migration that must write synced rows can't stamp HLCs in SQL: it sets a `local_meta` key and `LocalData.open` does the writes (`StatusBackfill`).
  - Deleting completed tasks after a while (1.14, D49): the list's setting is `ListRepository.setClearCompleted` (`ClearCompleted`, `TaskList.clearCompleted`), the confirmation's count `completedToClear`, and the sweep `TaskRepository.sweepCompleted()`, which apps run themselves (5.22): when the date Flow emits (opening and midnight), after each sync cycle, once a choice is saved, and on Android with the daily alarm. The Mac's is `CompletedSweep` (`SyncModel.onCycle`), Android's `LocalData.sweepCompleted()` (`SyncController`'s `afterCycle`). The menus are the Mac sidebar's list menu and Android's list More menu (`ListActionsViewModel.chooseClearCompleted`).
  - Sorting a list (1.13, D46) is `com.backlog.model.TaskSort`, next to `TaskFilter`: `contents.filtered(filter, days).sorted(sort)`. Its times are `ListContents.times`, from synced stamps (`sortStampsOfList`), never `updated_at`.
  - Sync (3.2) is in `com.backlog.sync`. Its tests run the real `CloudflareTransport` against `FakeWorker` (`commonTest`), worker/API.md in memory on Ktor's `MockEngine`. When API.md changes, change `FakeWorker` and `CloudflareTransportTest`'s literal bodies with it.
  - Encryption (3.3): `SyncSecret` holds the master secret and derives the Worker's token and the data key (D18), and `SealedValueCodec` seals values. Apps sync only through `LocalData.cloudflareSync(workerUrl, secret, …)`, which always seals. A test `SyncDevice` given a `secret` syncs the same way; one without a secret sends plain JSON, so tests can read values on `FakeWorker`.
  - SKIE hides everything under `com.backlog.db` from Swift, because the generated `Task` and `List` would shadow Swift's `Task` and SwiftUI's `List`. Apps use the models in `com.backlog.model`. Never name a public Kotlin type `Task` or `List`. The `context` table's hidden row class `Context` still wins Swift's name lookup over an `NSViewRepresentable`'s inherited `Context` typealias, so representables write `NSViewRepresentableContext<Self>`. For the same reason the status model is `TaskStatus`, not `Status`.
- `synctest/`: the two-device sync client (3.4), a JVM app on `:shared`'s jvm target. It uses only public API, plus the jvm target's tooling API in `shared/src/jvmMain/…/LocalData.jvm.kt`: `openLocalData(path, DeviceClock, …)` and `toolingCloudflareSync`, which has a hook for every request. No app uses them.
  - `run.sh` starts `wrangler dev` on a fresh local D1 in a temp folder on port 8790 (`SYNCTEST_PORT`), runs every scenario, then stops it. It leaves `worker/.dev.vars` and `worker/.wrangler` alone. The Worker gets the token of the client's fixed test secret (`TEST_SECRET` in `Main.kt`), so the token in `.dev.vars` doesn't matter here.
  - Each scenario opens new devices, which bootstrap from everything earlier scenarios left on the Worker. A scenario passes when every device ends with the same `dump()` (values and stamps) and the D14 rules hold. A difference is printed field by field.
  - `synctest/build/install/synctest/bin/synctest device --db FILE --url URL [--secret S] sync|add TITLE|tasks|dump|calendar FROM TO|reschedule ID DATE [TIME]` acts as one device that keeps its database between runs (for 3.5). `calendar` prints the days as the calendars show them, so a client's calendar can be compared with it (5.2). Build it with `./gradlew :synctest:installDist`.
- `androidApp/`: Compose app, `applicationId` `com.backlog.app`, minSdk 31. 4.1's Notes explain its structure.
  - `data/` has the hand-made dependency injection (`AppContainer`, `AppGraph`), settings and `Writes`; `ui/` has a package per area. Every write goes through `graph.writes.launch`, which also shows the Undo snackbar (with `undo = false`, the message alone).
  - Icons are Material Symbols drawables in `res/drawable`; 4.1's Notes say where they come from. A list icon needs an entry in both `ListIcon` (ListStyle.kt) and `ListIcons.all` (ListStyle.swift), under the SF Symbol name.
  - Quick-add is `ui/quickadd/` (`QuickAddModel` + `QuickAddEditor`, reusable outside the sheet), and the task screen is `ui/detail/`. `QuickAddButton` takes the `QuickAddScreen` it's on, which says what that screen shows: saving says where a task went only when the screen doesn't show it, with no Undo (D44). A new screen with the button needs a `QuickAddScreen`. A text field that the app clears or fills while it's focused needs a `TextFieldState`, or Gboard can drop letters; 4.3's Notes explain.
  - Reminders are in `remind/` (4.4). Background work gets the database with `context.appContainer.graph()`, and after writing calls `ReminderScheduler.replan()` before it finishes. Never cancel the notification group's summary while a reminder is showing: Android removes the reminders with it. 4.4's Notes explain.
  - Sync is in `sync/` (4.5): `SyncController` (`graph.sync`) has the pairing and the triggers, and `SyncWorker` the background job. Anything that must follow a background sync goes in `AppContainer.syncInBackground()`. Never pair an emulator with the deployed Worker; 4.5's Notes say how to pair one with `wrangler dev`, and how to scan a QR code there.
  - Capture paths are in `capture/` (4.6): `QuickAddActivity` (the see-through quick-add window), the Glance widgets, the tile and the share target. Open the window with `QuickAddActivity.intent(context, listId, voice)`. It logs `ready`, `submit` and `saved` under the tag `QuickAdd`, for timing. To kill the app for a cold start, use `adb shell run-as com.backlog.app kill -9 <pid>`; `am force-stop` also cancels the widgets' taps until they redraw.
  - The list widget is in `widget/` (4.7). `ListWidgets` (`graph.widgets`) redraws the placed widgets when what they show changes. Background work that changes tasks calls `graph.widgets?.refresh()` before it finishes, as `syncInBackground()` and `handle` do. Glance refuses theme colours in a checkbox's colours. 4.7's Notes explain.
  - The widget redesign (5.23–5.24) follows `docs/design/widget-redesign/HANDOFF.md`, with its screenshots and HTML mockup. D50 overrides it where they disagree: among other things, the widgets follow the app's Wallpaper colours setting, rows show future dates, and the quick-add hint has no `due:`.
  - The calendar (5.2) is `ui/calendar/`, opened from Home's top bar. Its long-press drag onto a day is `CalendarDrag`, through `TaskRow`'s `drag` slot. 5.2's Notes explain.
  - Home (5.9) is `ui/home/`: a fixed header, tiles and Lists | Contexts toggle over a `HorizontalPager`. Its New list button is an icon, so tests find Home with `AppHarness.onHome()`; and Home has a search field, so a test that types finds its field by more than `hasSetTextAction()`. The pager keeps the page next to the shown one composed off screen. 5.9's Notes explain.
  - The sort (5.21, D46): `ui/lists/SortMenu.kt` has the top bar's Sort button, its menu and the chip under the title; `ListState.shown` sorts after the filter, rows get no `reorder` under a sort, and sorts are kept per list in `AppSettings.listSorts`. 5.21's Notes explain.
  - The redesign (5.5–5.9) follows `docs/design/android-redesign/HANDOFF.md`, with its screenshots and HTML mockups. D41 overrides it where they disagree.
  - Sub-tasks under a row (5.18, D47): the progress chip expands them, through `TaskActionsViewModel(graph, screen)`, whose `screen` key keeps each screen's expanded tasks in `graph.expanded` for the process. A screen builds its group with `withSubtasks(expansions)` and draws `GroupRow.Subtask` with `SubtaskRow`. A new screen of task rows passes its own key. 5.18's Notes explain.
  - UI tests extend `AppHarness`, which opens an in-memory database on a clock the test can move (`clockOffset`). It blocks the on-screen keyboard, because Compose doesn't wait for its animation and taps then miss. A test that rotates starts with `launchToRecreate()` and rotates with `recreate(container)`; the rule's own `setContent` doesn't restore the open screen.
- `macApp/`: `project.yml` is the source of truth, and the generated `.xcodeproj` is gitignored (D3). Never edit `.pbxproj`. Rerun `xcodegen generate` after adding or removing Swift files.
  - The redesign (5.10–5.14) follows `docs/design/mac-redesign/HANDOFF.md`, with its screenshots and HTML mockups. D43 overrides it where they disagree.
  - The main window (5.11): `SidebarView` (tiles, Lists | Contexts picker, search past 15 rows), the toolbar and `ToolbarSearchField` in `MainView`, rows in `TaskRowView`. The task list's selected style is drawn by `TaskRowView`; `NoTableHighlight` turns the table's own off. 5.11's Notes explain. A row's chips (`RowChips`) give way in `RowChips.Fit`'s steps so the due chip always fits; a new chip goes into those steps (5.19).
  - The inspector (5.12): `InspectorView` (header menus, title, Mark Done, `FillingStack` giving Notes the spare height), `PropertyTiles` (each tile's popover is `FieldWords` over the field's editor), `TagRows` (contexts, `FieldEntry` for `key:value`), `NotesBox`. Its previews are `InspectorPreviewKind`, drawn by `InspectorViewTests`. 5.12's Notes explain. Don't put a `keyboardShortcut` in a view's menu that the menu bar also has: a view's key equivalent comes first, even in a text field.
  - The filter (5.13): the rules are shared (`com.backlog.model.TaskFilter`, `filtered`, `shownCount`, `taskMove`), as Android's sheet uses them. `FilterViews.swift` has the popover, the quick chips and capsules; `TaskListModel.shown` is the list through the filter, and every row, count and key works on it. Filters are kept per list in `AppSettings.listFilters`. 5.13's Notes explain.
  - The sort (5.20, D46): `SortViews.swift` has the toolbar's Sort menu; `TaskListModel.shown` sorts after the filter, `canDrag` turns task rows' drag off under a sort, and sorts are kept per list in `AppSettings.listSorts`. 5.20's Notes explain.
  - The quick-add panel (5.14): `QuickAddView` is a glass card whose window draws the shadow; `QuickAddEditor` (shared with the menu bar and the add rows) shows `QuickAddModel.display`. Quick-add has no `due:` word (`due:fri` is a field), so hints teach a date such as `fri`. `BACKLOG_SHOW=quickadd-<kind>` opens the real panel on a `QuickAddPreviewKind`. 5.14's Notes explain.
  - Motion (5.3) follows D42: timings and Reduce Motion in `Components/Motion.swift`, the 600 ms wait in `Tasks/Closing.swift` (a write from a row passes a `RowOrigin`), the all clear in `Tasks/AllClearView.swift`, the drag card in `Tasks/LiftedDrag.swift`. A list's rows are one `ForEach` (`ListItem`) so a closing row moves into Completed; keep it so. A table slides rows under any animation, so row changes use `Motion.rowChange`, which is none with Reduce Motion. A Debug build takes `BACKLOG_REDUCE_MOTION=1`. The menu bar's window changes height in one step, never animated (`MenuBarListHeight`), because `NSHostingView` animates its window along with any size change made in an animated transaction; 5.17's Notes explain. To record a window that's behind others or on another display, stream it with ScreenCaptureKit (`SCContentFilter(desktopIndependentWindow:)`); 5.3's Notes explain.
  - Screen previews: `MainWindowPreviewKind` (`PreviewModels.show`), drawn by `MainWindowTests`. For scratch screenshots, a Debug build with `BACKLOG_PROFILE` also takes `BACKLOG_SEED=preview` (fills an empty database) and `BACKLOG_SHOW=<kind>`; add `--args -NSRequiresAquaSystemAppearance YES` to `open` for light mode. `BACKLOG_SHOW=inspector-<kind>` opens on an inspector preview's task.
  - The deployment target is macOS 26 (D43), so use the Liquid Glass APIs directly, with no `#available` checks.
  - Shared components are in `BackLog/Components/` (5.10): `StatusGlyph`, `MetaChip`, `ListIcon`, `FlowLayout`, `PropertyTile`. List colours are system colours (`ListColor.color`), contexts are `Color.context` (purple); no hex.
  - Previews use `BackLog/Previews/` (Debug only): `PreviewData` for values, `PreviewAppearances` for light and dark side by side, and `WithPreviewModels { models in … }` for a screen on a seeded database. `ComponentsTests` renders the component previews; `TEST_RUNNER_BACKLOG_PREVIEWS=1` saves them as PNGs in `~/Library/Containers/com.backlog.app/Data/tmp/BackLogPreviews/`. 5.10's Notes explain.
- `worker/`: TypeScript Worker on D1, the sync relay. `API.md` is the wire contract that clients implement. Migrations are in `migrations/`; never edit an applied one, add the next number.
  - Run `npm ci` once after cloning. Versions are pinned exactly in `package.json`. npm only runs the install scripts that `allowScripts` approves. After an upgrade, `npm install-scripts ls` lists new ones to approve.
  - The test plugin is `@cloudflare/vitest-plugin`, which replaced the deprecated `@cloudflare/vitest-pool-workers`.
  - Local runs read `worker/.dev.vars` (gitignored). Recreate it with `printf 'AUTH_TOKEN=dev-token\nDEV_MODE=1\n' > worker/.dev.vars`. `DEV_MODE=1` enables `X-BackLog-Dev-Fail`; never set it on the deployed Worker.
  - Rerun `npx wrangler types` after changing `wrangler.jsonc` or the `.dev.vars` keys.
  - Deployed in 3.5: Worker `backlog-sync` with D1 `backlog` (APAC; the id is in `wrangler.jsonc`), its `AUTH_TOKEN` set by the user. Commands that change the Cloudflare account (`deploy`, `d1 … --remote` writes, `secret put`) need the user's go-ahead each time. Read-only checks are fine: `npx wrangler d1 info backlog` (24 h usage, for the soak) and `d1 execute --remote` with a `SELECT`. Run wrangler with `CI=1`, or its prompts take their defaults silently.

## Mac app and the shared framework

- **Integration: KMP direct integration with a static framework.** A pre-build script phase in `project.yml` runs `./gradlew :shared:embedAndSignAppleFrameworkForXcode`. That builds `BackLogCore.framework` (static, SKIE applied) into `shared/build/xcode-frameworks/$(CONFIGURATION)/$(SDK_NAME)`, which `FRAMEWORK_SEARCH_PATHS` points at. Because the framework is static, nothing is embedded or re-signed.
- The app links SQLite itself (`OTHER_LDFLAGS: -framework BackLogCore -lsqlite3`). It needs `DEAD_CODE_STRIPPING: YES`, because sqliter references `sqlite3_load_extension`, which the macOS SDK doesn't export. Without stripping, the link fails with undefined symbols.
- `ARCHS` is `arm64` only, because the framework is built for macosArm64 only.
- Signing uses the Personal Team `8WUD8HUYH5` with automatic signing. The Mac Development certificate was created in 0.2. If it's ever missing, build once with `-allowProvisioningUpdates`.
- Swift packages are declared under `packages:` in `project.yml`, each with an `exactVersion`, and their dependencies are pinned the same way, because the generated `Package.resolved` is gitignored. 2.3 added MarkdownUI for the notes preview, and 2.5 added KeyboardShortcuts for the global hotkeys.
- Swift 6 language mode. Kotlin classes are non-`Sendable` in Swift, so every thread-safe shared type that Swift calls `async` methods on needs a line in `macApp/BackLog/Support/KotlinSendable.swift`.
- `BackLogTests` is hosted in the app and must not link its own BackLogCore, or there'd be two Kotlin runtimes. `-disable-autolink-framework BackLogCore` stops that, and in Debug the app `-force_load`s the framework so tests can call shared API the app doesn't use yet.
- The sandboxed app keeps its database at `~/Library/Containers/com.backlog.app/Data/Library/Application Support/BackLog/backlog.db`.
- Run UI checks in a scratch profile, so they never touch real tasks: `open -n --env BACKLOG_PROFILE=uitest <BackLog.app>` (Debug builds only) uses `Application Support/BackLog-uitest` and its own UserDefaults. Delete both afterwards.
- Menus: a SwiftUI `Commands` body doesn't follow `@Observable` models, and SwiftUI refreshes a menu's items only when the menu is opened. `MenuStore` (`App/MenuStore.swift`) handles both. Feed new menu state through it, not by reading models in `Commands`. 2.4's Notes explain.
- The quick-add panel (2.5) is a non-activating `NSPanel`; 2.5's Notes cover its key routing and the pitfalls. Animate a new panel's first open in AppKit, not SwiftUI.
- The task add fields (end of list, N's, Today's and Planned's) are the quick-add editor in row mode (`TaskAddField`, `QuickAddField.Metrics.row`), sharing `ReadyModels.addField`. Sub-task fields stay plain `AddField`. 2.8's Notes explain.
- `AppModel` lives in `AppDelegate` (`@NSApplicationDelegateAdaptor`), which sets the notification delegate before launch finishes, so a reminder's button works even when it launched the app. BackLog keeps running in the menu bar with no window open. 2.6's Notes cover reminders, the menu bar and the scratch-profile pitfalls.
- The copy used day to day is a Release build at `/Applications/BackLog.app`, with Open at login registered from there (2.6b). Update it by quitting BackLog and `ditto`ing a new Release build over it. `ditto` doesn't delete files the new build dropped, so run `codesign --verify --deep` on it afterwards and delete what it reports as added. Never turn on Open at login from a DerivedData build.
- Show in Dock (D35) is `App/DockController.swift`. Anything that opens a window from the menu bar, a hotkey or a notification calls `AppModel.activate()` (or `showMainWindow()`), not `NSApp.activate()`, so the Dock icon and menus come back first. 2.11's Notes explain.
- The calendar (5.1) is `macApp/BackLog/Calendar/`: `CalendarModel` (`ReadyModels.calendar`) works on epoch days, never through the time zone, and reads `DateViewRepository.calendarRange`. Ghosts (D26) can't be dragged or changed. 5.1's Notes explain the keys and drops.
- Sync (3.5) is in `macApp/BackLog/Sync/`. The pairing is the Worker's address in UserDefaults plus the secret in the **login** keychain (service `com.backlog.app.sync`, `.<profile>` for a scratch profile). The data-protection keychain needs a provisioning profile, so it fails with -34018. Never pair a scratch profile with the deployed Worker, because it would mix test tasks into the real ones; use `wrangler dev` instead.
- To act as a second device against the deployed Worker, use `synctest device` with the secret from the user's pairing link (Settings › Sync › Copy Pairing Link). Read the secret into a variable; never print it. Never run `synctest scenarios` against the deployed Worker.
- Every build shares one notification queue, because they share the bundle id. Quit the real BackLog before a scratch-profile run that involves reminders, because each launch's fresh start removes the other's requests. Reopen it afterwards, and it reschedules its own.
- Reminders share the bundle id across profiles: notifications scheduled from `BACKLOG_PROFILE=uitest` stay in Notification Centre after its database is deleted. Before deleting a scratch profile, relaunch it once on an empty database; its first plan clears them.
- A `MenuBarExtra` can't be opened by posted events, only by a real click; not even from inside the app, by clicking its status item's button (5.17). To check its content or its motion by script, host `MenuBarView(app:)` as the content view of an `NSPanel`, which resizes to it the same way.
- Events posted into the app's own queue can't make macOS activate BackLog (`NSApp.activate()` is refused without real input), so a scripted check can't show a window coming forward from another app.
- UI checks need the screen unlocked. With the login window in front, no app is active and SwiftUI stops updating.
- A scripted keyboard walkthrough can run in-process without Accessibility: make a `CGEvent` from the key code, wrap it in an `NSEvent` and `NSApp.postEvent` it. Hand-built `NSEvent.keyEvent`s with made-up characters don't match menus the way real keys do. 2.4's Notes describe the one used there.
- For UI checks from the terminal, drive the app with `osascript` and System Events. Rex Server needs Automation and Accessibility access; on 1 Dec 2026 Accessibility was off (`osascript -e 'tell application "System Events" to get UI elements enabled'` printed `false`). Window screenshots with `screencapture -l<window id>` work without it. Focus a SwiftUI text field with `set focused of … to true`, because `click` doesn't focus it. Without Accessibility, a temporary hosted test can send events to the views in-process; 2.2's Notes say how. In a hosted window, `NSApp.keyWindow` stays nil, so the list's single-key commands take keys meant for a field; 2.8's Notes give the workaround. 2.7's Notes add screenshots and screen recordings of a hosted window, and making it key or inactive with `osascript`.
