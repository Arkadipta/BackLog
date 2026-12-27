# BackLog v1 build plan

This plan splits the [v1 spec](../../Personal_Todo_App_Spec_v1.md) into 39 tasks. Each task fits one Claude Code session and ends with a check you can run. [decisions.md](decisions.md) records your answers to the spec's open questions and how the plan fills the gaps found while splitting it. Where decisions.md disagrees with the spec, decisions.md wins.

The phases follow the spec's roadmap (phases 1–7), plus a phase 0 for tooling and a risk spike. Two things are left out: the spec's phase 8 (the v2 features) and a Microsoft To Do importer. The plan's own phase 8 is something else: fixes and small requests from daily use.

The Mac trial added tasks on 11 Dec 2026: 1.10–1.12 and 2.8–2.12, with 2.7 widened ([dogfood.md](dogfood.md) items 6–15, decisions D30–D35). They bring contexts, fields and task statuses from v2 into v1. Suggested order: 2.7, 1.10, 1.11, 2.8, 2.9, 1.12, 2.10, 2.11, 2.12.

Your Android redesign added tasks 5.5–5.9 on 13 Dec 2026 ([handoff](../design/android-redesign/HANDOFF.md), D41). Order: 5.5, 5.6, 5.7, 5.8, 5.9, then 5.4, which animates what they build. Your Mac redesign added tasks 5.10–5.14 on 14 Dec 2026 ([handoff](../design/mac-redesign/HANDOFF.md), D43). Order: 5.10, 5.11, 5.12, 5.13, 5.14, then 5.3, which animates what they build, as 5.4 does on Android.

Using both apps added tasks 1.13, 1.14 and 5.15–5.22 on 15 Dec 2026 ([dogfood.md](dogfood.md) items 16–26, decisions D44–D49), and a dark-mode check to 5.4. Order: the fixes 5.15, 5.16 and 5.17; then sorting, 1.13, 5.20 and 5.21; then 5.18 and 5.19; last, 1.14 and 5.22. Someday (item 18) waits.

Your widget redesign added tasks 5.23 and 5.24 on 16 Dec 2026 ([handoff](../design/widget-redesign/HANDOFF.md), D50). Order: 5.23, then 5.24.

Read-only device calendar events added tasks 5.25–5.27 on 17 Dec 2026 (D51). They go in phase 5, not after CalDAV: neither needs the other, and CalDAV waits on 6.3. Order: 5.25, then 5.26 and 5.27 in either order.

The Mac menu bar added task 5.28 on 17 Dec 2026 ([dogfood.md](dogfood.md) items 27–28, D52): rows cut off in Today and Planned, and stepping through Today, Planned and the lists only. Its dependencies are done, so it can run any time.

Your Today handoff added tasks 5.29–5.31 on 17 Dec 2026 ([handoff](../design/android-redesign/HANDOFF-today.md), D53). They redraw Android's events as rows like the tasks', in Today and in the calendar. The Mac keeps its look for now. Order: 5.29, 5.30, 5.31.

Phase 7 (CalDAV) was deferred on 18 Dec 2026: the Worker and Syncthing cover sync, so it's low priority. We'll come back to it. Until then, daily use of both apps comes first. Findings go into [dogfood.md](dogfood.md) from item 29 on, and the ones to work on become phase 8 tasks.

Daily use added tasks 8.1–8.8 on 18 Dec 2026 ([dogfood.md](dogfood.md) items 29–35, D54–D56). Order: the fixes 8.1 and 8.2; the icon, 8.3; then the release work, 8.4, 8.5 and 8.6; last, the low-priority reminder features 8.7 and 8.8. 8.7 was deferred on 26 Dec 2026. 8.9 was added on 27 Dec 2026 (item 36): it replaces 8.8's global setting with one per list and per task, so do it before 8.8 goes into a release.

## Running a session

1. Start a fresh session with: `Read CLAUDE.md and docs/plan/README.md, then do task 1.3.`
2. Before writing any code, the session reads decisions.md, the phase file that contains the task, and the spec sections listed under the task's **Spec**.
3. Work on a branch named `task/<id>-<slug>`. Write conventional commits that end with the task id, as LifeLog does: `feat(sync): merge changes field by field (1.3)`.
4. A task is done when every **Done when** item is met and there's evidence for each one: test output, a build log, or a manual check you confirm.
5. Before ending the session:
   - Set the task's status in the tables below.
   - Under **Notes** in the phase file, write anything later tasks need, such as versions picked, deviations and measurements.
   - Update decisions.md if a decision changed.
   - Merge the branch.
6. If a task turns out too big for one session, stop at a point where the tests pass and the work is committed, then add the remainder to the phase file as task `<id>b`.

Tasks whose dependencies are all done can run at the same time in separate worktrees. The natural side lanes are:
- 1.7 alongside 1.3–1.6.
- 3.1 any time after 1.1, for example during the week you trial the Mac app.
- 7.1 any time after 1.6, 1.10 and 1.12, once phase 7 is picked up again.
- 5.26 alongside 5.27, once 5.25 is done.
- 5.28 (Mac menu bar) alongside 5.29–5.31 (Android events).
- 8.1 (Mac) alongside 8.2 (Android), and 8.3 (the icon) alongside either.

To run tasks one at a time instead, go down the tables in order; that order respects every dependency, except in phase 5, where 5.5–5.9 come before 5.4 and 5.10–5.14 before 5.3, and 1.13 and 1.14 (added later) come after 5.13 and 5.21.

## Environment (checked 20 Nov 2026)

| Tool | State |
| --- | --- |
| Xcode | 27.2, selected with `xcode-select` (installed before 0.1) |
| XcodeGen | Installed from Homebrew (D3) |
| JDK | Android Studio's bundled JBR 21. Set `JAVA_HOME=/Applications/Android Studio.app/Contents/jbr/Contents/Home` |
| Kotlin | Supplied by the Kotlin Gradle plugin at build time. Android Studio's bundled compiler isn't used |
| Gradle | No global install. The repo uses the Gradle wrapper (9.9.2) |
| Android SDK | `~/Library/Android/sdk`, with platforms 33–37.2, the emulator and platform-tools. 0.1 added 37.2 |
| Node | 26, from Homebrew. `wrangler` becomes a devDependency of `worker/` and runs through `npx` |
| Machine | Apple silicon, macOS 27.2 |

## Tasks

Status values: `todo`, `doing`, `done`, `deferred` (paused on purpose; don't pick it up until it's set back to `todo`).

### Phase 0: toolchain and skeleton ([phase-0-setup.md](phase-0-setup.md))

| ID | Task | Depends on | Status |
| --- | --- | --- | --- |
| 0.1 | Toolchain and monorepo skeleton | none | done |
| 0.2 | Kotlin ↔ Swift walking skeleton (risk spike) | 0.1 | done |

Gate: the spike proves that the SQLDelight → `Flow` → SKIE → SwiftUI chain works on macOS. If it doesn't, choose the spec's GRDB fallback before starting phase 1. **Result (0.2): go.** The chain works, so the GRDB fallback isn't needed.

### Phase 1: shared core ([phase-1-shared-core.md](phase-1-shared-core.md))

| ID | Task | Depends on | Status |
| --- | --- | --- | --- |
| 1.1 | Core primitives: UUIDv7/v5, HLC, fractional keys | 0.2 | done |
| 1.2 | Schema, migrations and drivers | 1.1 | done |
| 1.3 | Change engine: local writes and field merge | 1.2 | done |
| 1.4 | Repositories: writes, integrity rules, undo | 1.3 | done |
| 1.5 | View queries and search | 1.4 | done |
| 1.6 | Recurrence engine | 1.4 | done |
| 1.7 | Quick-add parser A: lists, priority, dates, times, notes, sub-tasks | 1.2 | done |
| 1.8 | Quick-add parser B: repeats and reminders | 1.6, 1.7 | done |
| 1.9 | Reminder planner, JSON export/import, phase gate | 1.6 | done |
| 1.9b | Snooze without changing later reminders (D24) | 1.9 | done |
| 1.10 | Contexts and key:value fields: data and sync | 1.9b | done |
| 1.11 | Quick-add parser C: `+list`, `@context`, `key:value` | 1.10 | done |
| 1.12 | Task statuses: data and sync | 1.10 | done |
| 1.13 | Sorting: rules and timestamps | 1.12, 5.13 | done |
| 1.14 | Deleting completed tasks after a while: data and sweep | 1.12 | done |

Gate (spec): `commonTest` is green, including 100+ parser cases, recurrence cases across month ends and DST changes, and merge tests for every rule in the spec's Sync section. **Result (1.9, 1 Dec 2026): met.** 263 tests pass on each of jvm, macosArm64 and the Android host (270 after 1.9b). Counts: 295 parser cases; 35 recurrence tests (`RecurrenceTest` 16, `RepeatRuleTest` 5, `RecurringTaskTest` 14), covering month ends and DST; 41 merge tests (`ChangeEngineTest` 11, `MergeTest` 7, `NotesConflictTest` 9, `RepairsTest` 14). 1.9's Notes map each Sync rule to its test.

### Phase 2: Mac app, local only ([phase-2-mac-local.md](phase-2-mac-local.md))

| ID | Task | Depends on | Status |
| --- | --- | --- | --- |
| 2.1 | Mac app shell and lists | 1.5 | done |
| 2.2 | Task list, sub-tasks, Today and Planned | 2.1 | done |
| 2.3 | Inspector, notes and search | 2.2, 1.6 | done |
| 2.4 | Keyboard map, command palette, undo | 2.3, 1.8 | done |
| 2.5 | Quick-add panel and global hotkeys | 2.1, 1.8 | done |
| 2.6 | Menu bar, reminders, export, launch at login | 2.2, 1.9 | done |
| 2.6b | Check the time-zone re-plan and launch at login | 2.6 | done |
| 2.7 | Trial fixes: quick-add underline, inspector animation, add fields, toolbar highlight | 2.6 | done |
| 2.8 | Quick-add parsing in the add fields | 2.7, 1.11 | done |
| 2.9 | Contexts and fields on the Mac, and a rotating quick-add hint | 1.10, 1.11, 2.8 | done |
| 2.10 | Task statuses on the Mac | 1.12, 2.9 | done |
| 2.11 | Recurring marker, title-bar icons, Dock setting | 2.9 | done |
| 2.12 | Menu bar: switch views, expand sub-tasks | 2.9 | done |

Gate (spec): you use the app for a week in place of MS To Do on the Mac.

### Phase 3: Cloudflare sync, encrypted ([phase-3-cloudflare-sync.md](phase-3-cloudflare-sync.md))

| ID | Task | Depends on | Status |
| --- | --- | --- | --- |
| 3.1 | Worker and D1 | 1.1 | done |
| 3.2 | Sync engine and Cloudflare transport | 1.3, 3.1 | done |
| 3.3 | End-to-end encryption | 3.2 | done |
| 3.4 | Two-device test client and conflict scenarios | 3.3, 1.6 | done |
| 3.5 | Mac sync, pairing and deploy | 3.4, 2.6 | done |

Gate (spec): every scripted scenario converges, and a 7-day soak stays under 5% of the D1 free-tier limits. **Scripted scenarios (3.4, 7 Dec 2026): met.** All 9 converge against a local `wrangler dev` (`synctest/run.sh`). The soak is part of 3.5. **Soak (3.5):** started 10 Dec 2026 against the deployed Worker. Daily figures are in 3.5's Notes. **Result (17 Dec 2026): met.** Across the 8 readings to 17 Dec, the highest were 0.07% of the read limit and 0.68% of the write limit. Phase 3's gate is passed.

### Phase 4: Android app ([phase-4-android.md](phase-4-android.md))

| ID | Task | Depends on | Status |
| --- | --- | --- | --- |
| 4.1 | Android shell, home, lists and settings | 1.5, 1.9, 1.10, 1.12 | done |
| 4.2 | List screen, Today and Planned | 4.1 | done |
| 4.3 | Task detail, add sheet and search | 4.2, 1.8 | done |
| 4.4 | Android reminders | 4.2, 1.9 | done |
| 4.5 | Android sync and pairing | 4.1, 3.5 | done |
| 4.6 | Capture paths: quick-add widget, tile, shortcut, share | 4.3 | done |
| 4.7 | List widget | 4.2, 4.6 | done |

Gate (spec): an edit on either device shows on the other within one sync cycle, and the quick-add widget saves a task in under 3 s from the tap. **Sync (4.5, 13 Dec 2026): met** on your phone and Mac, against the deployed Worker. **Widget (4.6, 13 Dec 2026): met on the API 36 emulator.** From the tap, the field was ready in under 0.95 s cold and 0.09 s warm, and Enter saved in about 20 ms, which leaves 2 s of the 3 for typing. Not yet timed on your phone.

### Phase 5: calendar and polish ([phase-5-calendar-polish.md](phase-5-calendar-polish.md))

| ID | Task | Depends on | Status |
| --- | --- | --- | --- |
| 5.1 | Calendar data and Mac calendar | 2.4, 1.6 | done |
| 5.2 | Android calendar | 5.1, 4.3 | done |
| 5.3 | Motion and polish: Mac | 5.1, 5.11, 5.12, 5.13, 5.14 | done |
| 5.4 | Motion and polish: Android | 5.2, 5.6, 5.8, 5.9 | done |
| 5.5 | Android redesign A: theme and shared components | 5.2 | done |
| 5.6 | Android redesign B: task details | 5.5 | done |
| 5.7 | Android redesign C: task list | 5.5 | done |
| 5.8 | Android redesign D: filter sheet | 5.7 | done |
| 5.9 | Android redesign E: Home | 5.5 | done |
| 5.10 | Mac redesign A: platform, colours and shared components | 5.1 | done |
| 5.11 | Mac redesign B: main window | 5.10 | done |
| 5.12 | Mac redesign C: inspector | 5.10 | done |
| 5.13 | Mac redesign D: filter | 5.11 | done |
| 5.14 | Mac redesign E: quick-add panel | 5.10 | done |
| 5.15 | Quick-add: Backspace through a turned-back token | 5.14 | done |
| 5.16 | Android: Undo only where it helps, and swipe to delete a completed task | 4.3 | done |
| 5.17 | Mac motion fixes: menu-bar sub-tasks and the strike-through | 5.3 | done |
| 5.18 | Android: expand sub-tasks in task rows | 5.7, 5.4 | done |
| 5.19 | Notes and fields on task rows | 5.7, 5.11 | done |
| 5.20 | Sorting on the Mac | 1.13, 5.13 | done |
| 5.21 | Sorting on Android | 1.13, 5.8 | done |
| 5.22 | The list setting to delete completed tasks | 1.14 | done |
| 5.23 | Widget redesign A: theme, shapes and the list widget | 4.7, 5.5 | done |
| 5.24 | Widget redesign B: quick add, new task and smart lists | 5.23, 4.6 | done |
| 5.25 | Device events: shared model and day layout | 5.1 | done |
| 5.26 | Device events on the Mac | 5.25, 5.11 | done |
| 5.27 | Device events on Android | 5.25, 5.2, 5.7 | done |
| 5.28 | Mac menu bar: rows that fit, and only Today, Planned and lists | 5.17, 5.19 | done |
| 5.29 | Device events: replies and events in progress | 5.25, 5.26, 5.27 | done |
| 5.30 | Android Today: events as grouped rows | 5.29 | done |
| 5.31 | Android calendar: events as grouped rows | 5.30 | done |

### Phase 6: hardening and Syncthing ([phase-6-hardening-syncthing.md](phase-6-hardening-syncthing.md))

| ID | Task | Depends on | Status |
| --- | --- | --- | --- |
| 6.1 | Purging old tombstones | 3.5, 4.5 | done |
| 6.1b | Purging on the deployed Worker | 6.1 | done |
| 6.2 | Syncthing transport (shared) | 3.3 | done |
| 6.3 | Syncthing on Mac and Android | 6.2, 3.5, 4.5 | done |
| 6.3b | Syncthing between your Mac and phone | 6.3 | done |

End-to-end encryption has moved from this phase to 3.3.

### Phase 7: CalDAV ([phase-7-caldav.md](phase-7-caldav.md))

| ID | Task | Depends on | Status |
| --- | --- | --- | --- |
| 7.1 | VTODO mapping | 1.6, 1.10, 1.12 | deferred |
| 7.2 | CalDAV transport | 7.1, 3.2 | deferred |
| 7.3 | CalDAV setup on both platforms | 7.2, 6.3 | deferred |

Deferred on 18 Dec 2026 as low priority, since the Worker and Syncthing cover sync. When it's picked up again, check decisions.md for anything added to tasks since then: each new property needs a VTODO mapping in 7.1.

### Phase 8: daily use ([phase-8-daily-use.md](phase-8-daily-use.md))

Fixes and small requests found by using both apps day to day, reported in [dogfood.md](dogfood.md) from item 29 on. This isn't the spec's roadmap phase 8 (the v2 features). Tasks are added here as findings are triaged.

| ID | Task | Depends on | Status |
| --- | --- | --- | --- |
| 8.1 | Mac: the crash while toggling Completed | 5.3 | doing |
| 8.2 | Android: the quick-add sheet rises with the keyboard | 4.3, 5.4 | done |
| 8.3 | The app icon | none | doing |
| 8.4 | Release builds | none | done |
| 8.5 | Android: baseline and startup profiles | 8.2, 8.4 | done |
| 8.6 | README, licences and the first release | 8.3, 8.4, 8.5 | doing |
| 8.7 | Android: sub-tasks in a reminder's notification | 4.4 | deferred |
| 8.8 | Android: full-screen reminders | 4.4 | doing |
| 8.9 | Android: full-screen reminders per list and per task | 8.8 | todo |
