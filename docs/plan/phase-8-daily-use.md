# Phase 8: daily use

Fixes and small requests found by using both apps day to day, after phase 7 (CalDAV) was deferred on 18 Dec 2026. This isn't the spec's roadmap phase 8 (the v2 features).

Each finding is logged and triaged in [dogfood.md](dogfood.md), from item 29 on. The ones to work on become tasks here, numbered 8.1, 8.2 and so on, in the same format as earlier phases: **Depends on**, **Build**, **Done when** and **Notes**. A change that settles a design question also gets a decision in decisions.md.

Tasks 8.1–8.8 (added 18 Dec 2026) come from [dogfood.md](dogfood.md) items 29–35 (D54–D56). Suggested order:
1. The fixes, 8.1 (Mac) and 8.2 (Android). Either order, or side by side.
2. 8.3, the icon. It can also run alongside either fix.
3. 8.4, the release builds.
4. 8.5, the profiles. It needs 8.2's sheet and 8.4's R8 build.
5. 8.6, the README, licences and the first release.
6. Last, the low-priority reminder features. 8.7 is deferred (26 Dec 2026), so 8.8 goes first and makes the sub-task lines that 8.7 will reuse.
7. 8.9 (added 27 Dec 2026, item 36), before 8.8 goes into a release: it replaces 8.8's global setting.

---

### 8.1 Mac: the crash while toggling Completed
**Depends on:** 5.3 · **Source:** [dogfood.md](dogfood.md) item 34 · **Decisions:** D42

**Build**
- Read item 34's finding and the crash report it names (`BackLog-2026-12-18-135613.ips`). Also read 5.3's Notes on `Motion.rowChange` and why a list's rows are one `ForEach`.
- **Reproduce.** Use a Debug build with Address Sanitizer, or Zombie Objects with Malloc Scribble, in a scratch profile. Seed a list with about 20 open and 20 completed tasks.
  - Toggle the Completed header in-process, from a temporary hosted test or by posting events (2.4's and 2.2's Notes). Use intervals from 30 ms to 400 ms, so a toggle lands at every point of the last one's animation.
  - Do the same with sub-task chevrons and with a task closing into Completed during a toggle, which run the same kind of row change.
  - As a control, run once with `BACKLOG_REDUCE_MOTION=1` (no animation).
  - Give it a fixed budget, about 30 minutes of toggling across the speeds, and record what happens.
- **Fix.**
  - If it reproduces, fix the cause it shows.
  - Otherwise, make the likely cause impossible: the table never gets a new row change while the last is still running. For example, a toggle during the animation applies without animation, or it waits for the animation to finish. Toggling stays as quick to the eye as now.
  - Apply the same guard to every `withAnimation(Motion.rowChange)` that inserts or removes rows, not just Completed's.
- The 16 Dec Auto Layout recursion (item 34) gets no work unless the reproduction runs into it.

**Done when**
- The Notes say whether it reproduced, how long it ran, at which speeds, and with which tools. If it did, they have the sanitizer's report.
- A test toggles Completed and a sub-task's chevron many times at mixed intervals under Address Sanitizer, with no crash or sanitizer error. Every existing Mac test passes.
- Toggling still animates, and Reduce Motion still turns it off.
- `/Applications/BackLog.app` is updated to the Release build. After about a week of use, you report no new `BackLog-*.ips` in `~/Library/Logs/DiagnosticReports`.

**Notes:**
- **It reproduced, and the likely cause in item 34 was wrong.** No animation outlived its view. The crash was 5.3's `LiftedDrag`, which gave the list's table a subclass of its own at runtime (`object_setClass`) to draw a dragged row's card.
  - AppKit observes the table with KVO while it animates the table's height, which it does when Completed closes. KVO gives the table a subclass too, and keeps a lock in storage that belongs to that subclass.
  - `LiftedDrag` meant to leave an observed table alone, by looking for `NSKVONotifying_` at the start of its class's name. For a Swift class such as SwiftUI's table, the name starts with two dots: `..NSKVONotifying_SwiftUI.SwiftUIOutlineListView`.
  - So when the title's row came back on screen during the animation, `NoTableHighlight` set the table up again and put a second subclass over KVO's, without KVO's storage. The next frame set the table's size, read the lock from memory that wasn't one, and aborted.
- **The recipe:** a list that fits the window with Completed closed and doesn't with it open (30 completed tasks, 700 pt), scrolled to its end, then close Completed. One close at the wrong moment is enough; toggling fast only makes it likelier. With the old code it crashed in 3 runs of 3, by the fourth toggle, with the report's stack frame for frame and the same "os_unfair_lock is corrupt". A list whose open rows alone overflow the window survived 300 toggles, because its title never comes back.
- **A second crash had the same cause.** A window made without the app's toolbar bridging observes the table before it's first set up, so it crashed on opening. The app's own window doesn't do that.
- **Fix** (`Tasks/LiftedDrag.swift`): a table's class is never changed. The drag method goes on the table's class, once, and `install` marks the tables whose drags lift, so the sidebar's, of the same class, doesn't.
- **No guard on row changes.** The plan's fallback (no new change while the last is moving) was for a crash that didn't reproduce. It wouldn't have stopped this one, which needs only a single change, so `Motion.rowChange` and its callers are as they were, and toggling looks the same.
- **Tests** (`RowChangeTests`, 3): the recipe, in a real window, at waits of 30 to 400 ms, with a sub-task's chevron and rows closing into and reopening from Completed, animated and with Reduce Motion; an observed table keeps its class; only a table that was set up lifts its drags. With the old code the first crashes the test host and the other two fail.
- **Address Sanitizer soak (20 Dec 2026):** the toggling test at 3,000 toggles with animation and 3,000 with Reduce Motion, 29.6 minutes, with no crash and no sanitizer report. To run it again: `TEST_RUNNER_BACKLOG_TOGGLES=3000 xcodebuild -scheme BackLog -destination 'platform=macOS,arch=arm64' -derivedDataPath <scratch folder> -enableAddressSanitizer YES test -only-testing:BackLogTests/RowChangeTests`. The old code was reproduced without the sanitizer: the crash is KVO's own check, so it needed none.
- **The drag's card** was checked on the real table with a temporary test that gave it a mouse-down and posted drags: SwiftUI's session started, and the row's card was drawn with its corners, hairline and shadow. In a test window that isn't key, send the mouse-down to the table (`table.mouseDown(with:)`), because the window ignores it.
- **The 16 Dec Auto Layout recursion** didn't show up.
- **The full Mac suite passes:** 286 tests.
- **Crash reports from this task:** the `BackLog-2026-12-20-21*.ips` and `-220020.ips` files are these reproductions, from Debug builds. For the week's check, count only later ones from `/Applications/BackLog.app`.
- **`/Applications/BackLog.app`** was updated to this Release build on 20 Dec 2026.
- **The week of use (27 Dec 2026): passed.** You saw no crash since the fix, and the only BackLog reports in `~/Library/Logs/DiagnosticReports` are the 20 Dec reproductions.

---

### 8.2 Android: the quick-add sheet rises with the keyboard
**Depends on:** 4.3, 5.4 · **Source:** [dogfood.md](dogfood.md) item 32

**Build**
- Read item 32's finding, 4.3's Notes (the `TextFieldState` rule) and 4.6's Notes (`QuickAddActivity`, its timing logs).
- **Measure first.** On the BackLog_API_36 emulator, `adb shell screenrecord` these and step through the frames:
  - the FAB on Home, a list, Today and Planned;
  - the widget's quick add, for comparison.

  Note at which frame the keyboard starts and settles, and when the sheet does. Record the time from the tap until both are still.
- **Fix:** the card and the keyboard move as one, the way the widget's window does. The card is laid out above the keyboard's inset as it animates, from the first frame, with no slide of its own behind the keyboard.
  - Try first: keep `ModalBottomSheet`, but don't let it run its own slide, so its offset follows the IME inset's animation.
  - If the sheet fights it, replace it in `QuickAddSheet` with a light in-window overlay: a scrim, and the card with `imePadding()`. It keeps Back (with predictive back), a tap on the scrim and Enter closing it.
  - `QuickAddEditor` and `QuickAddModel` don't change.
- **Keep:**
  - the 120 ms scale and fade entrance (spec, Animated moments), and Reduce Motion;
  - unsaved text waiting a minute (`model.dismiss`);
  - D44's rules on where a task went and Undo;
  - the field focused with the keyboard up from the start.
- A hardware keyboard, or the keyboard turned off, still shows the card at the bottom.

**Done when**
- Before-and-after frame strips are in the Notes. After the fix, no frame shows the keyboard up with no card above it, and the card never slides in after the keyboard has settled. The time from tap until both are still is no worse than before.
- Every existing quick-add UI test passes, on the emulator only (`ANDROID_SERIAL`). A test opens the sheet from the FAB, types and saves, then opens it again and closes it with Back and with a tap on the scrim.
- Checked by you on the phone: in-app quick add feels the same as the widget's.

**Notes:**
- **The fix keeps `ModalBottomSheet`**, the plan's first option, so there's no overlay of our own. The sheet's state starts at `Expanded` instead of `Hidden`. With no slide to run, the sheet sits at its place from the first frame, and its height takes in the keyboard's inset, so each frame of the keyboard's animation lifts it by as much. `QuickAddEditor` and `QuickAddModel` are unchanged.
- **Why it was covered:** the sheet's slide and the keyboard's animation ran side by side. The sheet stayed behind the keyboard until the keyboard had settled, then slid out from behind it.
- **The entrance** now fades the whole card and the scrim, since without the slide they'd pop in within one frame. The editor still scales from 0.96. The fade needs `CompositingStrategy.ModulateAlpha`: the sheet draws at an offset outside its layer's bounds, and the default strategy clips to them while alpha is under 1, which hid the card for five frames.
- **Back** still closes the sheet and the keyboard together. From Android 13 the newest back handler gets Back. The old sheet's came after the keyboard's only because its slide ended later. `BackAboveKeyboard` now turns the sheet's handler off and on for a frame once the keyboard is up. The widget's window is unchanged: there the first Back hides the keyboard and the second closes it. On Android 12 the keyboard always gets the first Back.
- **Frames, before and after,** from the FAB on Home (API 36 emulator, 0 ms is the first frame the tap changes):

  ![The sheet opening, before and after](images/8.2-quick-add-sheet.png)

- **Measured** from 60 fps `screenrecord` frames, 3 runs each, in ms from the first frame the tap changes. "Alone" counts frames with the keyboard up and no card above it.

  | Opened from | Both still, before | Alone, before | Both still, after | Alone, after |
  | --- | --- | --- | --- | --- |
  | Home | 815, 816, 850 | 22, 22, 22 | 400, 431, 485 | 0 |
  | Today | 763, 763, 780 | 22, 22, 22 | 427, 428, 436 | 0 |
  | Planned | 782, 812, 816 | 22, 22, 22 | 366, 396, 399 | 0 |
  | A list | 749, 783, 802 | 22, 22, 21 | 349, 363, 399 | 0 |
  | `QuickAddActivity`, opened with `am start` (the widget's window, unchanged) | 335, 369, 378 | 0 | | |

  After the fix, the card and the keyboard stop in the same frame in all 12 runs.
- **To measure again:** record with `adb shell screenrecord`, tap with `adb shell input tap`, and read the frames with their times through `AVAssetReader` (there's no ffmpeg here). At one column near the left edge, find the top of the card and the top of the keyboard in each frame.
- **Also checked on the API 36 emulator:** Back, a tap on the scrim, a swipe down, and Enter saving; no input method at all (the card sits at the bottom) and Google's voice keyboard; rotation with the sheet open; and, in dark, Remove animations (the card crossfades in). On API 31 the keyboard has no animation, and the card lands in the same frame as the keyboard.
- **Not changed, the same in the old build:** on closing, the card goes first and the keyboard stays about 270 ms (14 frames) alone. After a rotation the sheet stays open but the keyboard doesn't come back by itself.
- **Tests:** `QuickAddTest` has 2 more. `theSheetSavesThenClosesWithBackAndWithATapOnTheScrim` is the flow above. `theSheetIsInPlaceFromTheFirstFrame` steps the test clock and fails with the old sheet (the field is 475 px low at frame 0); the other 14 tests pass on both. The harness blocks the on-screen keyboard, so the order of the back handlers was only checked by hand.
- **Evidence, 21 Dec 2026:** `:androidApp:connectedDebugAndroidTest` on API 36: 187 tests, 0 failures, 1 skipped. On API 31, `QuickAddTest`, `QuickAddWindowTest`, `MotionTest` and `CalendarTest`: 37 pass. `testDebugUnitTest` and `lintDebug` pass, with the known `MissingApplicationIcon` warning.
- **Checked by you (22 Dec 2026)** on the phone, in a staging build of `main` at 8.4: the app's quick add feels right.

---

### 8.3 The app icon
**Depends on:** none · **Source:** [dogfood.md](dogfood.md) item 29 · **Decisions:** D54

**Build**
- Read D54. Follow Material 3's adaptive and themed icon guidance, and Apple's Human Interface Guidelines for macOS app icons (Liquid Glass, layered, four appearances).
- **Options first.** Make two or three options from Material Symbols' `checklist`.
  - Vary the treatment: the glyph as is or simplified, and the colour (for example the theme's primary on a light container, or a gradient).
  - Render each in Android's launcher masks (circle, squircle, rounded square), as a themed icon on light and dark wallpapers, and on the Mac in the default, dark, clear and tinted appearances, at Dock and Finder sizes down to 16 px.
  - Show them to you as a page, and stop until you pick one.
- **Android:**
  - `mipmap-anydpi` `adaptive-icon` XML with vector foreground, background and monochrome layers.
  - `android:icon` in the manifest.
  - The splash screen shows it, on Android 12 and later and on the Android 12 AVD.
- **The Mac:**
  - An Icon Composer `.icon` in `macApp/`, wired up in `project.yml` (and any `ASSETCATALOG_COMPILER_APPICON_NAME`), so `xcodegen generate` keeps it.
  - If XcodeGen can't carry a `.icon`, say so in the Notes and find the nearest working setup.
  - The source layers (SVG) are committed next to it.
- **The small glyphs** follow D54. Change the notification icon and the menu bar's only if the chosen mark needs it; the menu bar's is then a template image that follows light, dark and the menu bar's tint.

**Done when**
- You picked an option, and the Notes say which, and why if you gave a reason.
- Android: screenshots of the launcher (normal and themed icons), the splash screen and the widget picker on the emulator.
- The Mac: screenshots of the Dock, Finder, Settings › Notifications and the About window, in light and dark. Clear and tinted come from the `.icon`'s preview.
- Clean builds pass: `assembleDebug`, `lintDebug` (no icon warnings), and the Mac Debug and Release builds.
- Checked by you on the phone and on the Mac: the launcher, the Dock, and a notification. `/Applications/BackLog.app` is updated.

**Notes:**
- **The pick: "One to go"** (21 Dec 2026, no reason given), from three options shown on a page. The others were Classic (the glyph, heavier, in the theme's blue) and Paper (the glyph in two blues on a light ground). In One to go the second check is an open circle: one task done, one left. The background is a sky gradient, `#39A0F0` to `#00508A`.
- **Android:** `mipmap-anydpi/ic_launcher.xml` over `ic_launcher_background`, `_foreground` and `_monochrome`. The mark's furthest point is 26.4 dp from the centre, inside the safe zone's 33. The monochrome layer keeps the second row at 62% alpha, which the launcher respects. The splash screen needed nothing more than `android:icon`.
- **The notification's glyph is new:** `ic_backlog`, Material's `checklist` at its own weight with the open circle. `ic_checklist` stays for sub-tasks, where it means a checklist rather than the app.
- **The menu bar's glyph is new too:** `MenuBarGlyph` in `Assets.xcassets`, a template image of the mark with 1.5 pt strokes. At first the SF Symbol stayed, because it also shows a tick over an open circle, but you saw it as the old icon beside the new one (21 Dec 2026). The image is blank for its last 2.5 pt, because the menu bar sets the count close to it.
- **The Mac:** `macApp/BackLog/AppIcon.icon` (`icon.json` and two SVG layers, `done` and `open`). XcodeGen 2.49.1 carries it as it is; `project.yml` only names it in `ASSETCATALOG_COMPILER_APPICON_NAME`. `Assets.xcassets` holds only the menu bar's glyph. Each layer has a `tinted` fill as well as a dark one, which the clear and tinted looks use: without one, a dark layer fades into the background there.
- **To change it,** edit the SVGs and `icon.json`, and the Android vectors with them: both use the same 1024 canvas. To see the result without building: `"$(xcode-select -p)/../Applications/Icon Composer.app/Contents/Executables/ictool" AppIcon.icon --export-image --output-file out.png --platform macOS --rendition Default --width 256 --height 256 --scale 1`. The renditions are `Default`, `Dark`, `ClearLight`, `ClearDark`, `TintedLight` and `TintedDark`.
- **Android 16 emulator:** the launcher, themed icons (light and dark), the splash screen (light and dark) and a reminder. The widget picker was checked too. On Android 12, the launcher and the splash screen.

  ![Android](images/8.3-android.png)

- **The Mac's appearances,** from `ictool`: default, dark, clear (light, dark) and tinted (light, dark).

  ![The Mac](images/8.3-mac.png)

- **Evidence, 21 Dec 2026:** `assembleDebug`, `testDebugUnitTest` and `lintDebug` pass, and lint's `MissingApplicationIcon` warning is gone. The reminder, widget and quick-add window UI tests pass on API 36 (54). The Mac suite passes (288 tests); after a last change to the menu bar glyph's spacing, `AppIconTests` and the menu bar's tests were run again (12 pass). The Release build passes, and `codesign --verify --deep` accepts it.
- **`/Applications/BackLog.app`** was updated to this Release build on 21 Dec 2026. The Dock, Finder and Settings › Notifications show the icon (Mac in dark mode, with the default icon style):

  ![The Dock, Finder and Notifications](images/8.3-mac-installed.png)

- **The Dock kept the blank icon** after the first reopen, though Finder had the new one. Quitting, `touch`ing the app, `lsregister -f /Applications/BackLog.app` and reopening fixed it.
- **Checked by you (27 Dec 2026):** the icons look fine. There are no screenshots of the About window, which a script can't open without Accessibility, or of the Mac's surfaces in light mode.

---

### 8.4 Release builds
**Depends on:** none · **Source:** [dogfood.md](dogfood.md) item 30 · **Decisions:** D55

**Build**
- **Pick up the uncommitted work.** `main`'s working tree has a `staging` build type in `androidApp/build.gradle.kts` (R8 and resource shrinking, signed with the debug key) and `proguard-rules.pro` (a keep rule for ML Kit's registrars). It also has `gradle/gradle-daemon-jvm.properties`. Ask whether they're yours, and in progress, before taking them in.
- **Android release:**
  - R8 and resource shrinking on, with `proguard-rules.pro`. Check the keep rules every reflective user needs: kotlinx.serialization (navigation routes, sync), Ktor, SQLDelight, Glance and its receivers, WorkManager, ML Kit, and the Kotlin `shared` module.
  - Signing comes from properties that aren't in the repository: `backlog.release.storeFile`, `…storePassword`, `…keyAlias` and `…keyPassword`, from `~/.gradle/gradle.properties` or the environment.
  - Without them, `assembleRelease` fails with a clear message. It doesn't fall back to an unsigned or debug-signed APK.
  - You make the keystore with `keytool`. The Notes say how, and where to back it up: losing it means no updates for anyone who installed the APK.
- **Keep `staging`** (R8, debug key, installs over a debug build) for 8.5 and for checking R8 on the phone, unless the Notes give a reason not to.
- **One version.** Keep it in one file (for example `version.properties` at the root). Gradle reads it, and `project.yml` gets it through an xcconfig or a pre-generate step. The Notes say how to bump it.
- **Mac Release:** `xcodebuild -scheme BackLog -configuration Release`, then `ditto -c -k --keepParent` into a zip. Run `codesign --verify --deep` on the app.
- **`scripts/release.sh`** builds the signed APK and the Mac zip into `dist/` (gitignored), named `BackLog-<version>.apk` and `BackLog-<version>-mac.zip`, and writes `SHA256SUMS`. It stops if the working tree isn't clean or the version is already tagged.
- **Moving your phone to the release build (D55).** Write the steps:
  1. Export JSON.
  2. Sync.
  3. Note the pairing.
  4. Uninstall.
  5. Install the release APK.
  6. Pair again and sync.
  7. Check the task count against the Mac.
  8. Add the widgets and the tile again.

  You do it when you choose; this task doesn't.

**Done when**
- `scripts/release.sh` runs clean and produces both artifacts and their sums.
- The release APK installs on the emulator. The app starts, adds a task, syncs with a local `wrangler dev`, scans a QR code (ML Kit, as in 4.5's Notes), shows a reminder and draws every widget. No R8-related crash shows in logcat.
- The Mac zip, unzipped to a temporary folder, launches, and `codesign --verify --deep` passes.
- No keystore, password or signing property is in git (`git grep` and `git status` are clean of them).
- Every existing test passes: shared, Android unit and lint, Mac and Worker.

**Notes:**
- **What was taken in (22 Dec 2026).** The `staging` build type and `proguard-rules.pro` were yours, the build you use every day. `gradle/gradle-daemon-jvm.properties` was written by Android Studio when it first opened the project (16 Dec, a minute before `.idea/`). It asks for a JDK 21 daemon, which JBR 21 already is, so it's committed and changes nothing on the command line.
- **Android release build** (`androidApp/build.gradle.kts`):
  - `release` has R8 and resource shrinking on, with `proguard-rules.pro`. `staging` is `initWith(release)` plus the debug key, so the two shrink the same way.
  - The key comes from `backlog.release.storeFile`, `…storePassword`, `…keyAlias` and `…keyPassword` (Gradle properties), or else `BACKLOG_RELEASE_STORE_FILE`, `…_STORE_PASSWORD`, `…_KEY_ALIAS` and `…_KEY_PASSWORD`. Without all four, `checkReleaseSigning` (before `preReleaseBuild`) stops the build and names what's missing. `assembleDebug`, `assembleStaging`, tests and `lintDebug` don't need them; `./gradlew build` does, as it builds release.
- **Keep rules checked** in `build/outputs/mapping/release/configuration.txt`. The libraries bring rules for kotlinx.serialization (navigation routes, sync), coroutines, Ktor, OkHttp, kotlinx-datetime, Glance, WorkManager (it keeps `SyncWorker`'s constructor) and ML Kit's common part. Ktor's engine is named (`HttpClient(OkHttp)`), so no service lookup. SQLDelight and the shared module use no reflection. Manifest components are kept by AAPT's rules. Two needed rules of ours:
  - ML Kit's component registrars (yours, from staging).
  - **Glance's `ActionCallback`.** Glance's own rule keeps the class only, and R8's full mode then removed `TickAction`'s constructor (checked with `dexdump`), so ticking a task on the list widget did nothing. This was also true of staging, so it's fixed on the phone with the next staging build.
- **The release key.** Make it once, with the JDK's `keytool`:
  ```sh
  mkdir -p ~/.android-keys && chmod 700 ~/.android-keys
  "/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool" -genkeypair -v \
    -keystore ~/.android-keys/backlog-release.jks -storetype PKCS12 \
    -alias backlog -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=BackLog"
  ```
  PKCS12 has one password for the store and the key: use it for both properties. Then add the four lines to `~/.gradle/gradle.properties` (and `chmod 600` it):
  ```properties
  backlog.release.storeFile=/Users/<you>/.android-keys/backlog-release.jks
  backlog.release.storePassword=<password>
  backlog.release.keyAlias=backlog
  backlog.release.keyPassword=<password>
  ```
  Back up the `.jks` and its password together, somewhere off this Mac: a password manager that takes attachments, or an encrypted disk image on another drive. Without both, no APK you build later can update one that people installed; they'd have to uninstall, as the phone does below.
- **One version** is `version.xcconfig` at the root. The Mac target uses it as its xcconfig (`configFiles` in `project.yml`), and Gradle reads its two lines as properties. To bump it, edit both lines: `MARKETING_VERSION` (0.1.0 → 0.2.0) and `CURRENT_PROJECT_VERSION`, which goes up by 1 with every release, because it's Android's `versionCode` and an update must raise it. Commit the change before running `scripts/release.sh`.
- **`scripts/release.sh`** stops on a dirty tree or an existing `v<version>` tag. It builds the release APK, checks it's signed and not with the debug key, builds the Mac Release into `build/release-mac/` (its own DerivedData), checks `codesign --verify --deep --strict` and the app's version, zips it with `ditto`, and writes `dist/SHA256SUMS`. It takes about a minute once Gradle is warm. It tags nothing; 8.6 does that.
- **Xcode 27.3** was installed between 20 and 22 Dec, so this task found two things on it:
  - SKIE's Swift module from Xcode 27.2's compiler was reused (Gradle didn't know the compiler changed), and the Mac build failed with "Unable to resolve Swift module dependency to a compatible module: 'BackLogCore'". The swiftc version is now an input of the shared module's link tasks, so a new Xcode relinks.
  - The first Debug build on a new SDK fails with "Build input file cannot be found: …/Debug/macosx27.3/BackLogCore.framework/BackLogCore": the `-force_load` path is checked before the Gradle phase makes it. Building again works. Release has no `-force_load`, so `release.sh` isn't affected.
  - Swift 6.4.4 adds six warnings: main-actor isolation of `hourHeight` in `CalendarView.swift`, and a deprecated `init(_:)`. Left as they are.
  - xcodebuild logs that CoreSimulator and CoreDevice are out of date. Opening Xcode once, or `xcodebuild -runFirstLaunch`, installs its system parts. Nothing here needed them.
- **Checks on 22 Dec 2026:**
  - `scripts/release.sh` with a throwaway key in the environment: exit 0, `BackLog-0.1.0.apk` (7.5 MB, v2 signature from the given key, 0.1.0 (1)), `BackLog-0.1.0-mac.zip` (8.2 MB) and `SHA256SUMS`, which `shasum -c` accepts. Without the properties, the build stops at `checkReleaseSigning` with the message above.
  - The Mac zip, unzipped to a temporary folder: `codesign --verify --deep --strict` passes, Team 8WUD8HUYH5, hardened runtime, 0.1.0 (1). `spctl` rejects it, as D55 expects without notarisation. Launched later with your key's build (below).
  - The release APK on `BackLog_API_36`, built with debug's localhost-only network config copied into a temporary `src/release/` (deleted afterwards, never committed), because release builds refuse plain HTTP and `wrangler dev` serves it. Code and R8 are the same. It started, added a task with `^12:23am`, scanned the pairing QR through the virtual camera (ML Kit), paired with a local `wrangler dev` and synced both ways with `synctest device`. The reminder rang on time with its three actions. It drew all four widgets (quick add, quick-add bar, Today and Planned, and the list widget after its configure screen), ticking a task on the list widget completed it, and the quick-add window opened from its widget. Logcat's crash buffer stayed empty.
  - Logcat shows `no such table: local_meta` once on a fresh install. A fresh debug build logs the same, so it isn't R8's doing.
  - Tests: shared jvm (554), Android host (540) and macosArm64, the app's unit tests (100) and `lintDebug`, Worker (96) and its type check, Mac (288 in 38 suites).
- **Moving your phone to the release build (D55).** Done on 26 Dec 2026; later releases with the same key install over it. The phone ran staging, signed with the debug key, which a release-signed APK can't update. The steps:
  1. **Export JSON:** Settings › Data › Export all tasks. Save it somewhere off the phone, such as Drive or the Mac.
  2. **Sync:** Settings › Sync › Sync now, and wait for "Up to date". Check the Mac has your latest edits.
  3. **Note the pairing:** the Worker's address and whether you sync through the Worker or Syncthing. The secret is on the Mac (Settings › Sync › Show Code), so nothing needs copying from the phone.
  4. **Uninstall** BackLog from the phone. This deletes its database, widgets and tile.
  5. **Install** `dist/BackLog-<version>.apk` (`adb install`, or open it from Files).
  6. **Pair again:** Settings › Sync › Scan the Mac's code, then let it sync. For Syncthing, choose the shared folder again.
  7. **Check the task count** against the Mac: Today, Planned and each list's open count.
  8. **Add the widgets and the tile again**, set a list widget's list, and turn notifications back on (Settings › Reminders and background).

  If anything is missing after step 7, Settings › Data › Import an export merges in the file from step 1.
- **With your key (22 Dec 2026).** You made the key as above. `scripts/release.sh` then ran clean in about a minute: the APK is signed by `CN=BackLog`, certificate SHA-256 `67b89aa63dd059b64e28673ccbb08ed7a1db521fee9f1ad21621ab06144a62cb`. `apksigner verify --print-certs` on any later APK should print the same digest. These artifacts weren't kept; 8.6 builds the release it publishes.
- **The Mac zip, launched.** With your BackLog quit, the zip unzipped to a temporary folder passed `codesign --verify --deep --strict` and launched. It opened on Today with your lists, tasks and calendar events, and sync showed "Up to date". It was quit and your copy in `/Applications` reopened. No new crash report: the only BackLog report is 8.1's `-220020.ips` reproduction.

---

### 8.5 Android: baseline and startup profiles
**Depends on:** 8.2, 8.4 · **Source:** [dogfood.md](dogfood.md) item 31

**Build**
- **A `:baselineprofile` module** (`com.android.test`, with the `androidx.baselineprofile` plugin), and `androidx.profileinstaller` in the app.
  - Check that the plugin and Macrobenchmark versions support AGP 9.5. Add the versions to `libs.versions.toml`.
  - The profiles are generated into the app's sources and committed.
- **Journeys** (UiAutomator, against the R8 build):
  1. Cold start to Home, with the startup profile (`includeInStartupProfile = true`), so R8 lays out the startup code first.
  2. Open Today, scroll it, and go back.
  3. Open Planned, scroll it, and go back.
  4. Open a list.
  5. The FAB, then type a task with quick-add syntax and save. Do this on Home, in a list and in Today.
  6. `QuickAddActivity` from its intent (the widget's path): type and save.

  The release build has no seed. The first journey makes a few lists and about 30 tasks (some due today, some later, some with sub-tasks) through quick add. Later runs reuse them.
- **Macrobenchmarks** for the same journeys:
  - `StartupTimingMetric`, cold and warm, to first frame and to fully drawn;
  - `FrameTimingMetric` for opening Today, Planned and the quick-add sheet;
  - each with `CompilationMode.None()` and `CompilationMode.Partial(BaselineProfileMode.Require)`.
  - Add `reportFullyDrawn()` once Home's lists have loaded, if it isn't there, so full display time means something.
- **Read the startup trace.** Look for work that doesn't need to be on startup's path: the container, the database open, sync and the widgets' refresh. Move what can wait. Record any change, with its measurement.
- Run everything on the BackLog_API_36 emulator, with `ANDROID_SERIAL` set. Benchmarks install and clear their app; they must never reach your phone. Emulator numbers are noisy, so compare runs against each other rather than reading them as absolute.

**Done when**
- The baseline and startup profiles are committed, and the release APK has `assets/dexopt/baseline.prof` and `baseline.profm`.
- The Notes have a table for each journey without the profile and with it, at the median and P90:
  - startup to first frame and to fully drawn;
  - for opening Today, Planned and the sheet, frame durations and janky frames.

  Startup is faster with the profile, and no journey is slower.
- The Notes say how to regenerate the profiles (one Gradle command), and that it's done before each release.
- Checked by you on the phone with the release build (after 8.4's move): opening Today and Planned, and adding a task, feel snappy.

**Notes:**
- **To regenerate the profiles: `ANDROID_SERIAL=emulator-5554 ./gradlew :androidApp:generateBaselineProfile`** (`BackLog_API_36`, 15 min), then commit what changed in `androidApp/src/main/generated/baselineProfiles`. **Do it before each release.** Rules for code that has gone are dropped when the APK is built, so an old profile does no harm; it only misses new code.
- **The `:baselineprofile` module:** `Journeys.kt` (what's done in the app, and the seeding), `ProfileGenerator.kt` (six journeys; `startup` also makes the startup profile), `Benchmarks.kt` and `FrameWorkMetric.kt`. Versions: Benchmark and its plugin 1.5.0, which takes AGP below 10; UiAutomator 2.4.1; ProfileInstaller 1.4.1.
- **It can't reach the phone:** every `connected…` task in the module stops unless `ANDROID_SERIAL` starts with `emulator-`. It uninstalls BackLog when it's done, as `connectedDebugAndroidTest` does.
- **The build:** the profiles are merged into `main`, so release and staging both carry them. `nonMinifiedRelease` and `benchmarkRelease` are declared by hand so that they're signed with the debug key; the plugin would have used the release key.
- **In the APK** (release and staging): `baseline.prof` is 14,956 bytes, against 11,901 with only the libraries' profiles, and `baseline.profm` is there. After R8 the profile has about 1,800 rules for `com.backlog` code. R8 puts the startup classes in a `classes.dex` of their own (2.3 MB, with 3.7 MB in `classes2.dex`).
- **`reportFullyDrawn`:** Home reports once its lists have loaded, and the quick-add window once its field is there.

**Without the profile and with it** (25 Dec 2026, the API 36 emulator, the build that was merged, order mirrored: profile, none, none, profile). "Without" is `CompilationMode.None`, nothing compiled ahead. 40 starts each:

| Start | Without, median | P90 | With, median | P90 |
| --- | --- | --- | --- | --- |
| Cold, first frame | 196 ms | 268 ms | 192 ms | 233 ms |
| Cold, fully drawn | 369 ms | 418 ms | 288 ms | 336 ms |
| Warm, first frame | 45 ms | 53 ms | 38 ms | 42 ms |
| Warm, fully drawn | 84 ms | 115 ms | 67 ms | 74 ms |
| Quick-add window, cold, first frame | 217 ms | 256 ms | 201 ms | 237 ms |
| Quick-add window, cold, fully drawn | 253 ms | 294 ms | 239 ms | 266 ms |

The first time a new process opens each (15 openings; 30 for the sheet; Today and Planned ran once each way, not mirrored). Work is the time the main and render threads run for the journey's frames. Missed frames were dropped, or finished late by the app:

| Opening | Measure | Without, median | P90 | With, median | P90 |
| --- | --- | --- | --- | --- | --- |
| Today | Work in all | 155 ms | 163 ms | 89 ms | 95 ms |
| | Heaviest frame | 45 ms | 50 ms | 18 ms | 20 ms |
| | Missed frames | 3 | 3.6 | 1 | 1 |
| | `frameDurationCpuMs` | 3.4 ms | 14.5 ms | 18.4 ms | 19.1 ms |
| | Janky frames | 19% | | 93% | |
| Planned | Work in all | 155 ms | 160 ms | 87 ms | 91 ms |
| | Heaviest frame | 44 ms | 46 ms | 18 ms | 19 ms |
| | Missed frames | 3 | 4 | 1 | 1 |
| | `frameDurationCpuMs` | 6.0 ms | 19.1 ms | 18.3 ms | 19.2 ms |
| | Janky frames | 41% | | 86% | |
| The quick-add sheet | Work in all | 218 ms | 229 ms | 153 ms | 157 ms |
| | Heaviest frame | 38 ms | 40 ms | 23 ms | 23 ms |
| | Missed frames | 7 | 11 | 3 | 5 |
| | `frameDurationCpuMs` | 7.5 ms | 19.0 ms | 3.9 ms | 17.6 ms |
| | Janky frames | 41% | | 19% | |

- **Don't read the last two measures for Today and Planned.** They're `FrameTimingMetric`'s, and they count waiting for a free buffer. On the emulator the queue can fill at a journey's first frames and stay full: every later frame then waits in `dequeueBuffer` (13 of 16 ms), and Android labels it "Buffer Stuffing", though as many frames are shown. The profile makes that likelier, and the level moves between runs of one APK (18, 22 and 27 ms). `FrameWorkMetric` leaves the waiting out. Whether a phone does the same wasn't checked.
- **Against the app as it was,** with only the libraries' profiles: cold start to fully drawn is 22 ms faster (310 against 332 ms, 40 starts each, four builds interleaved). Most of the gain in the tables is what the libraries' profiles already gave. Opening Today and Planned was close: 84 to 89 ms of work against 90, and a heaviest frame of 18 to 20 ms against 21 to 22.
- **The startup trace: nothing was moved.**
  - Opening the database in `onCreate`, and holding the sweep, the reminders' plan and the widgets until the screen was drawn, was tried on 23 Dec 2026 (`d9bd759`) and looked worth 24 ms. Built on its own and interleaved, it made no difference: 335 against 332 ms with the libraries' profiles, and 308 against 310 with these. It was taken out again.
  - The time from the first frame to fully drawn is either about 55 ms or 100 to 200. That depends on whether the database is ready for the first frame: if it is, that frame has Home's content and comes later; if not, an empty one comes first. Both are fully drawn at about the same time.
  - Left alone: WorkManager's initializer (about 4 ms before the first frame), and `SyncController.start`, which must finish before anything can write. The benchmark isn't paired, so what pairing adds to a start isn't measured.
- **To benchmark again:** install the `benchmarkRelease` APKs of `:androidApp` and `:baselineprofile`, and run `com.backlog.baselineprofile.Benchmarks` with `am instrument` and `-e androidx.benchmark.suppressErrors EMULATOR`. `-e class '…Benchmarks#coldStart[profile]'` runs one test (about 1.5 min). Use one emulator with the Mac otherwise idle, and interleave what's compared: the same APK's cold start moved by 80 ms between runs an hour apart. On this Mac the scripts and results are in `build/bench-8.5/` (gitignored).
- **Tests:** the UI tests (187, API 36), `testDebugUnitTest` and `lintDebug` pass.
- UiAutomator sees a Compose button's description on a child node that isn't clickable. A tap on "Create list" misses while the sheet is still rising, so seeding waits there.
- `./gradlew :androidApp:tasks` fails on a Compose Preview task (`generateDebugComposePreviewRunfiles`). Whether it did before this task wasn't checked. Builds and tests aren't affected.
- **Checked by you (26 Dec 2026)** on the phone, with the release build: it feels snappy.

---

### 8.6 README, licences and the first release
**Depends on:** 8.3, 8.4 (and 8.5 for the first release's APK) · **Source:** [dogfood.md](dogfood.md) item 30 · **Decisions:** D55

**Build**
- **Ask first:** which licence (D55): MIT, Apache 2.0, GPL-3.0, or another.
- **`LICENSE`** with your name and year. Add a short header to source files only if the licence asks for one (Apache 2.0 suggests it; MIT doesn't).
- **Third-party notices:**
  - List every dependency each app ships, with its licence. Android: the release runtime classpath, `shared` included. The Mac: the Swift packages and their dependencies, and Kotlin's runtime in `BackLogCore`. Plus Material Symbols.
  - Generate Android's list at build time (for example AboutLibraries) if it works with AGP 9.5; otherwise check it in, with a note on how to refresh it.
  - Write `THIRD_PARTY_NOTICES.md`.
  - Add "Open-source licences" to Settings on both apps, listing each library with its licence text.
- **`README.md`:**
  - what BackLog is, with screenshots of both apps, light and dark, from preview data (never your real tasks);
  - its features;
  - installing it: the APK, the Mac zip and Gatekeeper (D55);
  - sync: deploying your own Worker step by step from `worker/` (a D1 database, its id in `wrangler.jsonc`, the `AUTH_TOKEN` secret), or Syncthing, and how pairing works. Explain the encryption plainly;
  - building from source (pointing at CLAUDE.md's commands), the layout, and the licence.
  - `worker/README.md` if the Worker's steps are long.
- **Repository hygiene:**
  - Scan the whole history for secrets (for example `gitleaks detect`, or a scripted `git log -p` search for tokens, keys and `.dev.vars` contents). Report what's found rather than rewriting history: the repository is already public.
  - Check `.gitignore` covers `dist/`, keystores, `.dev.vars` and `local.properties`.
  - Say in the Notes that `wrangler.jsonc`'s D1 id is your account's. It isn't a secret, but whoever deploys their own replaces it.
- **The release:**
  - Write `CHANGELOG.md` with 0.1.0's features.
  - Regenerate Android's profiles (8.5's Notes) and commit them, then run `scripts/release.sh`.
  - Draft the GitHub release `v0.1.0` (`gh release create --draft`) with the APK, the Mac zip and `SHA256SUMS`.
  - Publishing the draft and pushing the tag need your go-ahead.

**Done when**
- `LICENSE`, `README.md`, `THIRD_PARTY_NOTICES.md` and `CHANGELOG.md` are in the repository, and the README's steps were followed once from a clean clone. That covers building both apps, and deploying a Worker locally with `wrangler dev`, not to your account.
- Both apps' Settings show the open-source licences, with a screenshot of each.
- The secrets scan's result is in the Notes.
- The draft release has the three files, and you published it, or chose to wait.

**Notes:**
- **Licence (26 Dec 2026):** MIT, your pick (D55). `LICENSE` has your name and 2026; source files have no headers.
- **Where the licence lists come from:**
  - **Android, at build time.** AboutLibraries 15.3.0 works with AGP 9.5. It reads each library's POM into `res/raw/aboutlibraries.json`, offline (`offlineMode`), so builds don't depend on the network. `androidApp/licences/` holds what a POM lacks: the texts of Apache 2.0, MPL 2.0, SLF4J's MIT and protobuf's BSD, Kotlin's NOTICE, Material Symbols, and the Public Suffix List inside OkHttp.
  - **Google's own libraries** (Play services, ML Kit) carry the notices of the code inside them. `GoogleNotices` in `androidApp/build.gradle.kts` gathers them into `res/raw/google_notices.json`: 62 names, about 100 KB compressed. ML Kit's and the Android SDK's own terms are links, because Google publishes no text to include.
  - **The Mac, by script.** AboutLibraries finds nothing for `macosArm64`, so `scripts/licences.py` lists the framework's libraries from Gradle and the Swift packages from `project.yml`, and writes `macApp/BackLog/Resources/Licences.json`. The Kotlin runtime in the Mac binary has no mimalloc or libbacktrace (checked with `nm`), so Kotlin's own licence and NOTICE cover it.
  - The same script writes `THIRD_PARTY_NOTICES.md`: 43 libraries on the Mac and 171 on Android.
- **To refresh them:** run `scripts/licences.py` after changing any dependency, and commit the result (about 5 s). It stops at a library whose licence has no text. `scripts/release.sh` runs it with `--check` and stops if the lists are out of date.
- **In the apps:** Android's Settings › About › Open-source licences, and the Mac's Settings › General › Open-source licences › Show…. ![Both apps' licence screens](images/8.6-licences.png)
- **Secrets scan (26 Dec 2026):** gitleaks 8.30.1 over every branch, 250 commits. It flagged 4 strings, all test values: the fixed test secret (bytes 0 to 31) in `synctest`, and values derived from it in `SyncSecretTest`. A separate search of the history found no keystore, `.dev.vars`, `local.properties` or database file, no signing password, no real Worker address and no personal email address. `.gitignore` now also covers `*.jks`, `*.keystore` and `*.p12`.
- **`wrangler.jsonc`'s D1 id is your account's.** It isn't a secret: it's no use without your Cloudflare login. Whoever deploys their own Worker replaces it, as `worker/README.md` says.
- **The README's images** are preview data, never real tasks. Android's are `PreviewsTest`'s PNGs. The Mac's are `InspectorPreviewKind.everything` in a hosted window, photographed with `screencapture -l<window id>`: the PNGs that the tests save don't draw translucent areas, so the sidebar comes out black.
- **A lost device** needs an empty Worker database as well as a new secret, because the old values are sealed with the old one. `worker/README.md` says how. This follows from D18 and wasn't rehearsed.
- **From a clean clone (26 Dec 2026),** following the README: the Android debug APK built, the Mac Release app built with an ad-hoc signature (no Apple account) and passed `codesign --verify --deep --strict`, and `npm ci`, the local migrations and `wrangler dev` answered `/v1/ping` with 200, or 401 without the token. Not tried: the remote deployment steps, which need a Cloudflare account other than yours.
- **Tests:** shared (jvm 554, Android host 540, macosArm64 547), Android unit (101), lint with no issues, Android UI (189, API 36), Mac (290 in 39 suites), Worker (96) and its type check.
- **The profiles** were regenerated on 26 Dec 2026 (15 min) and committed before the build.
- **0.1.0's artifacts** were built by `scripts/release.sh` from `a7225dd` in 4 minutes, for a draft release that was never published, and was deleted when 0.2.0 came out:
  - `BackLog-0.1.0.apk` (8.0 MB): signed by `CN=BackLog` with the certificate in 8.4's Notes, with `baseline.prof` and `baseline.profm`. On the API 36 emulator it installed, started and showed the licence screens, and logcat's crash buffer stayed empty.
  - `BackLog-0.1.0-mac.zip` (8.3 MB): `codesign --verify --deep --strict` passes, and it holds the licence list. It wasn't launched, because your own BackLog was running on the same database.
- **0.2.0 (27 Dec 2026):** you asked for a new release from `main`, because it had moved on to 8.8 and 8.9. `main` is pushed. The version went up as 8.4's Notes say (0.2.0, build 2), and the profiles were regenerated (15 min).
- **0.2.0's artifacts** were built by `scripts/release.sh` from `8ea2fac` in 4 minutes, and are in `dist/` and on the release `v0.2.0`, which tags that commit:
  - `BackLog-0.2.0.apk` (8.0 MB): the same certificate as 0.1.0, with `baseline.prof` and `baseline.profm`. On the API 36 emulator it installed over 0.1.0 and kept a task added there, and the crash buffer stayed empty.
  - `BackLog-0.2.0-mac.zip` (8.3 MB): `codesign --verify --deep --strict` passes, and it says 0.2.0 (2). It wasn't launched, because it would open your own database.
  - No test suite was rerun: apart from the version and the profiles, the code is what 8.9's runs covered.
- **Published (27 Dec 2026), on your go-ahead:** [v0.2.0](https://github.com/Arkadipta/BackLog/releases/tag/v0.2.0), the first public release. Both files, downloaded without signing in, match `SHA256SUMS`. For the next release, give the draft the build's commit as its target (`gh release create --draft --target <sha>`), so later pushes to `main` don't change what it tags.

---

### 8.7 Android: sub-tasks in a reminder's notification
**Deferred on 26 Dec 2026.** Don't pick it up until its status is back to `todo`.

**Depends on:** 4.4 · **Source:** [dogfood.md](dogfood.md) item 33 · **Decisions:** D56

**Build**
- Read 4.4's Notes, especially the rule about never cancelling the group's summary while a reminder shows.
- `AndroidReminderSystem.show` reads the task's sub-tasks.
  - With any, the collapsed text adds the progress, and the expanded view lists them (D56: open first, ☐/☑, at most 6, then "+N more").
  - Use `InboxStyle` or `BigTextStyle`, whichever keeps the title and the due text as now.
- When a task's sub-tasks change while its reminder shows, update the notification with `setOnlyAlertOnce(true)` and the same tag. That covers app writes, widget writes, the notification's own Complete, and sync (`syncInBackground()`). It never posts a reminder that isn't showing, and the summary rule holds.
- TalkBack reads the sub-tasks in the expanded view.

**Done when**
- Unit tests cover the text: no sub-tasks; some open, some done; more than 6; every one done.
- On the emulator, a reminder for a task with sub-tasks shows them expanded. Completing one in the app updates the notification without a new sound or heads-up. Screenshots, collapsed and expanded, light and dark.
- Existing reminder tests pass.
- Checked by you on the phone.

**Notes:**

---

### 8.8 Android: full-screen reminders
**Depends on:** 4.4 · **Source:** [dogfood.md](dogfood.md) item 35 · **Decisions:** D56

**Build**
- **The setting:** "Full-screen reminders" in Settings › Reminders, off by default, kept in `AppSettings` (per device, not synced). The text under it says it shows only when the phone is locked or asleep.
- **The permission:**
  - `USE_FULL_SCREEN_INTENT` in the manifest.
  - On Android 14 and later, turning the setting on checks `NotificationManager.canUseFullScreenIntent()`. If it's off, a row links to `Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT`, and the setting shows that it's waiting for the permission.
  - Check what One UI grants a sideloaded app by default, and record it.
- **The screen:** a `ReminderActivity` with `showWhenLocked` and `turnScreenOn`, excluded from Recents, in its own task.
  - It shows the title, the due text and the sub-tasks (D56's rules: open first, ☐/☑, at most 6, then "+N more"), with Complete, Snooze 10 min, Snooze 1 h and Dismiss.
  - The buttons use the same intents as the notification's actions, so the notification goes with them.
  - It follows the app's theme, light and dark, and Reduce Motion.
  - Two reminders at once show one after the other, or as a short list. Choose one and say which in the Notes.
- `show` adds `setFullScreenIntent` only when the setting and the permission are both on. Everything else about the notification is unchanged.

**Done when**
- On the emulator, with the screen off and then locked, a reminder turns the screen on and shows full screen. Complete and both snoozes work from it, and each one clears the notification. With the phone in use, it's a heads-up as before. Screenshots of each.
- With the setting off, or the permission off, reminders are as they were before this task.
- A UI test covers the screen's buttons, started from its intent. Existing reminder tests pass.
- Checked by you on the phone, locked, with the result in the Notes.

**Notes:**
- **Order changed (26 Dec 2026):** you deferred 8.7 and asked for 8.8 with the sub-tasks. `ReminderSubtasks` holds D56's rules (open first, at most 6, then "+N more"), so 8.7 can reuse it.
- **Where things are:** `remind/`. `ReminderActivity` has the window and the queue (`ReminderQueue`), `ReminderScreen` draws it. `AndroidReminderSystem.show` adds the full-screen intent.
- **The buttons** send the notification's own intents to `ReminderReceiver`. Dismiss is new (`ReminderEvent.Dismiss`): it only clears the notification.
- **Two at once:** one after the other, the first to ring first. The screen follows `ReminderScheduler.rang` and `dismissed`, so a new one joins and one completed elsewhere leaves, even while the screen is off. A press within 400 ms of a reminder appearing is ignored, so a double tap can't complete the next one too.
- **The full-screen intent is added only when it's wanted at that moment** (the phone is locked or asleep, and the screen isn't already up). With it always there, Android 16 kept the heads-up pinned while the phone was in use, and opened it full screen when the phone was locked later.
- **The task shows without unlocking,** whatever the phone's own setting for sensitive notifications says. The setting's text says so.
- **The permission:** a sideloaded install has it from the start on the API 36 emulator (app op `default`, and `canUseFullScreenIntent()` is true). On One UI it had to be granted by hand (below).
- **Screenshots** (API 36): locked, light and dark; in use; the setting, with and without the permission.

  ![Full-screen reminders](images/8.8-full-screen.png)

- **Real alarms, 26 Dec 2026,** with a PIN set, on API 36 and API 31:
  - Screen off: the reminder turned the screen on and showed full screen; on API 36 the app's process had been killed first. Complete cleared the notification and went back to the lock screen.
  - Lock screen on, two reminders 2 to 3 s apart: both came, one after the other. Snooze 10 min, Snooze 1 h and Dismiss each cleared their own, and the two snoozed alarms were set for the right times.
  - In use: a heads-up, with no full-screen intent, and nothing opened when the phone was then locked.
  - API 36 only: with the setting off, or the permission off, the screen stayed off and the notification had no full-screen intent. After the screen went off and on, the reminder was still there. Back kept the notifications. The R8 (staging) build rang and completed the same way.
- **To repeat it:** set a PIN with `adb shell locksettings set-pin 1234` and clear it with `locksettings clear --old 1234`. Clearing leaves the swipe lock screen up, which counts as locked, so swipe it away before testing "in use".
- **`PreviewsTest` fails on API 31,** at the `list-light` preview. It fails the same way on `main` without this task, so it's left alone here.
- **Tests:** Android UI, 198 on API 36 and 196 on API 31 (all but `PreviewsTest`). The full runs had 1 and 2 failures, all in `AppTest`: the new setting pushes Contexts and Statuses down the Settings screen, and two tests tapped them without scrolling. They now scroll, and `AppTest` passes on both; the rest wasn't run again after that test-only fix. `FullScreenReminderTest` (5) starts the screen from its own intent, with the real receiver, notifications and database. Unit tests (103) pass, and lint has no issues.
- **Before a UI test run, keep the emulator's screen on** (`adb shell svc power stayon true`). If it sleeps partway, tests fail with "No compose hierarchies found".
- **One UI, 27 Dec 2026:** on your phone the permission had to be granted by hand, unlike on the emulator. 8.9 checks it when full screen is turned on.
- **Checked by you (27 Dec 2026)** on the phone, in a release-signed build of 8.9: it works as expected. That build has 8.9's choices in place of this task's global setting.

---

### 8.9 Android: full-screen reminders per list and per task
**Depends on:** 8.8 · **Source:** [dogfood.md](dogfood.md) item 36 · **Decisions:** D56 (changed 27 Dec 2026)

**Build**
- **The rule:** a reminder may open full screen if its list or its task is turned on. Everything is off by default, and any other reminder is an ordinary notification. 8.8's other conditions stay: the phone is locked or asleep, and the permission is on.
- **Shared:** `openReminders`, `ReminderRow` and `PlannedReminder` also carry the task's list id and its series key (`series_id`, or the task's id without one). No migration, no synced field, and no change to the Mac app beyond any test that builds a `PlannedReminder`.
- **The alarm:** `ReminderIntents` puts both in its extras, so a ring still doesn't need the database. An intent without them is an ordinary notification.
- **Storage:** `AppSettings` keeps the lists and the series keys that are on, on this phone only: not synced, not exported. `AndroidReminderSystem`'s `fullScreen` takes the reminder and looks there as it rings.
- **Per list:** "Full-screen reminders" in the list's More menu, with a checkmark when it's on.
- **Per task:** a switch in the task's reminder dialog. When the task's list is on, it says so, since the task can't be left out.
- **The permission:** turning on either one checks `canShowFullScreen()` at that moment.
  - If it's off, a dialog says that reminders stay ordinary notifications until it's allowed, with a button to `Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT` and "Not now". Reuse `RemindersSettings`' way there.
  - The choice is saved either way.
- **Settings › Reminders:** the global switch and its preference go. In their place, a row says how many lists and tasks are on and where to turn it on. The permission row shows while anything is on and the permission is off.
- Update CHANGELOG.md (8.8's line, still unreleased), README.md and CLAUDE.md's full-screen entry.

**Done when**
- Tests cover the rule (list only, task only, both, neither), a repeating task's next instance keeping its choice, a task moved to another list following the new list, and an intent without the extras.
- UI tests cover the list's menu item, the task's switch, and the permission dialog for each: shown when the permission is off, not shown when it's on.
- On the emulator, locked: a reminder from a list that's on opens full screen, one from a list that's off is an ordinary notification, and a task that's on in a list that's off opens full screen. With the permission off, all are ordinary notifications.
- Existing reminder tests pass, shared, Android and Mac.
- Checked by you on the phone, including the permission dialog with the permission off.

**Notes:**
- **Where things are:** `FullScreenChoices` (`remind/`) is the rule, kept in `AppSettings.fullScreen` as two string sets. The list's item is in `ListMenu`, the task's switch is `FullScreenSwitch` (`DetailPrompts.kt`), under the choices through `ChoiceDialog`'s new `extra` slot. The dialog, `FullScreenPermissionDialog`, and the ways into the phone's settings are in `ui/common/PhoneSettings.kt`.
- **The series key** is `TaskItem.seriesKey` (shared): `series_id`, or the task's own id. Making a task repeat writes its own id as `series_id`, so its key doesn't change.
- **One small shared query beyond the plan:** `ReminderRepository.openSeries(keys)` says which keys still have an open task. Without it, Settings would go on counting tasks that are done.
- **A move sets the alarm again,** because `PlannedReminder` now holds the list, so what rings always knows its current list. On the Mac, a move reschedules that notification too, with the same content.
- **A fix to 8.8's screen:** while it was up, it queued every reminder that rang, so an unchosen task would have shown over the lock screen. `AppContainer.rangReminders` now leaves those out.
- **8.8's global switch isn't carried over.** After this update nothing is on until you choose it.
- **Screenshots** (API 36): the list's menu; the dialog with the permission off; a task's switch; the same under a list that's on; Settings with the permission off; a chosen reminder with an unchosen one arriving over it.

  ![Full-screen choices](images/8.9-full-screen-choices.png)

- **Real alarms, 27 Dec 2026,** on API 36 with a PIN set and the screen off:
  - One from a list that's on and one from a list that's off, in the same minute: the first opened full screen, alone, and the second was an ordinary notification.
  - One from a list that's off, by itself: an ordinary notification, and the screen stayed off.
  - A task that's on in a list that's off: full screen.
  - Permission off, with one from a list that's on and a task that's on: both ordinary notifications, and the screen stayed off.
  - "Open settings" in the dialog opened Android's page for the permission.
- **Tests:** shared (jvm 557, Android host 543, macosArm64 550), Android unit (106), lint with no issues, Mac (290 in 39 suites). Android UI: all 204 on API 36, and 203 of 204 on API 31, where `PreviewsTest` fails at `list-light` as it did before (8.8's Notes).
- **Checked by you (27 Dec 2026)** on the phone, in a release-signed build of `bd0472b` installed over 0.1.0: it works as expected. The steps you were given: turn the permission off, turn a list on and follow the dialog, then lock the phone for a reminder from that list, one from a list that's off, and a task that's on in the list that's off.
- **For a check on your phone, build a release APK** (`./gradlew :androidApp:assembleRelease`, with the key from 8.4). Since 8.4's move the phone has the release build, so Android refuses a staging APK there: "App not installed".
