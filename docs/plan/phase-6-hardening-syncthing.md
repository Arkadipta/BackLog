# Phase 6: hardening and Syncthing

This is the spec roadmap's phase 6. Its end-to-end encryption already happened in 3.3. Purging tombstones has moved in here (D27), because the roadmap never scheduled it.

---

### 6.1 Purging old tombstones
**Depends on:** 3.5, 4.5 · **Spec:** Data model (90-day tombstone rule) · **Decisions:** D16, D27

**Build**
- Implement D27:
  - The Worker exposes the lowest pulled `seq` among active devices.
  - A Worker cron trigger purges old tombstoned rows from `state`.
  - Each device purges those rows from its own tables, along with their `field_clock` and `change_log` rows.
  - A device whose cursor is older than the purge horizon gets the "resync required" refusal, and handles it on the client side.
- A "Forget device" action in Settings on both platforms.
- New scenarios in the 3.4 client:
  - A device that has been offline past the horizon comes back and doesn't resurrect half a row.
  - A forgotten device no longer blocks purging.

**Done when**
- The new scenarios pass.
- On the deployed Worker, a purge removes only test tombstones that are past the horizon. To check, back-date some test data, then confirm each step with you first. *Moved to 6.1b.*

**Notes:**
- **Design.** D27 is refined in decisions.md. In short: there's no cron. Values are sealed, so devices put old tombstones forward in groups (`POST /v1/purge`), and the Worker checks each group's stamp, age and horizon before deleting it, whole. A device behind a purge is refused with `reason: "purged"` and rebases. worker/API.md is the contract.
- **Where things are.**

  | Item | File |
  | --- | --- |
  | `purge`, `listDevices`, `forgetDevice`; the checks as SQL (`CHECK`, `RAISE_PURGE_SEQ`, `DELETE_GROUP`) | `worker/src/purge.ts` |
  | The refusal on pull (`ResyncRequired`, `UNVERIFY_DEVICE`) | `worker/src/sync.ts` |
  | `meta.purge_seq` | `worker/migrations/0002_purge.sql` |
  | `Purger`: candidates, local purge, rebase, rehoming; `DEPENDENTS` | `shared/…/sync/Purge.kt` |
  | The daily check (`purgeIfDue`, `purgeTombstones`), the rebase in `pull`, `devices()`, `forgetDevice()` | `shared/…/sync/SyncEngine.kt` |
  | `SyncedDevice`, `SyncedDevices`, `ForgetDeviceResult`, `SyncReport.purged` | `shared/…/sync/SyncStatus.kt` |
  | Mac: the Devices section (`DevicesSection`, `DeviceRow`), `SyncModel.syncedDevices()` and `forgetDevice(id:)` | `macApp/BackLog/Sync/` |
  | Android: `Devices` in Settings › Sync, `SyncController.devices()` and `forgetDevice()` | `androidApp/…/ui/settings/SyncSettings.kt`, `sync/SyncController.kt` |

- **Local state.** `local_meta` gains `sync_rebase_pending` (a rebase under way: the pull cursor isn't saved per page, and nothing is pushed until it ends) and `sync_purge_checked_at` (the daily check). `resetCloudflareSync()` clears both. Otherwise pairing again with an empty Worker would rebase and drop every synced row.
- **Seeds.** `Purger.candidates` skips the Inbox, the nine statuses and the Inbox's `list_status` rows, and any row whose stamp is zero. `purge` skips them as well, whatever it's given.
- **The refusal needed a second rule.** A rebase pages from 0, so its later pages have `0 < since < purge_seq`, and the first version refused them. The Worker now refuses only a device it can't vouch for: unknown, never pulled, or a cursor below its recorded one. The refusal sets `last_pull_seq` to `null`, so the device stays refused until it pulls from 0. Worker tests cover paging a bootstrap past a purge, a cursor that went back, and a device that pushed before pulling.
- **Horizon lag.** `last_pull_seq` is the `since` of a pull, so a change is past the horizon only after every device has pulled twice since it: once to get it, and once more to report that. The 3.4 scenarios sync each device again before they purge. A real cycle pulls before it purges, so a device that syncs daily moves the horizon each day.
- **Tests.**
  - Worker: 96 tests, 20 of them in `test/purge.test.ts`. They cover dependents, a young tombstone, a restored stamp, orphans, the horizon and forgetting, atomicity, request limits, the refusal rules, and EXPLAIN plans with no table scan.
  - Shared: `PurgeSyncTest` (7 tests, on `FakeWorker`, which implements the new endpoints and both 409 reasons) and `CloudflareTransportTest`'s literal bodies for purge, devices and forget.
  - Mac: the whole suite passes (275).
  - Android: `SyncTest.settingsListsTheDevicesAndForgetsOne`, on the emulator, with `TestWorker` answering `/v1/devices` and `/v1/devices/forget`.
- **3.4 scenarios.** `purge-offline-past-horizon` and `purge-forgotten-device` run before `clock-10-min-fast`. After that scenario, stamps on the Worker are up to 5 minutes ahead, so a tombstone's age would be wrong. `run.sh` starts the Worker with `PURGE_AFTER_MS=3000` (dev only, with `DEV_MODE=1`), and `SCENARIO_PURGE_AFTER_MS` in `Main.kt` must match it. Each scenario waits on the deletion's own stamp (`waitToPurge`). `synctest/run.sh` converged on all 11 scenarios. In the offline scenario the tablet rebased: it pulled 177 changes, dropped 9 purged rows and pushed 9 of its own.
- **`synctest device`** gains `purge` (puts this device's tombstones older than 90 days forward) and `devices` (the Worker's list, with each device's last pull). They're for 6.1b's check.
- **Settings.** Both apps list the devices, most recently seen first: this device with no button, the others with Forget and a confirmation. "Last seen" is to the hour, because the Worker keeps it to the hour. Checked on screen: on the Mac in a hosted window against `wrangler dev`, light and dark; on the emulator against `wrangler dev` through `adb reverse`, including forgetting a device, which the Worker's list then lacked. A forgotten device is recorded again when it next syncs, including when it opens Settings.
- **Until 6.1b deploys the Worker,** the deployed one has no `/v1/devices`, so the Devices section shows "Couldn't load the devices". Nothing else changes, because the daily check sends nothing while no tombstone is 90 days old (the oldest real data dates from Nov 2026).
- **Old builds.** A build from before 6.1 reads any 409 as a replaced database and pushes everything back, which could bring purged rows back whole. Update every device before tombstones turn 90 days old, which is around Feb 2027 for this data.

---

### 6.1b Purging on the deployed Worker
**Depends on:** 6.1 · **Decisions:** D27

**Build**
- Deploy the Worker and apply migration `0002_purge.sql` to the remote D1, each with your go-ahead.
- Update the Mac's `/Applications` build and the phone, so every device runs 6.1.

**Done when**
- On the deployed Worker, a purge removes only test tombstones that are past the horizon. To check, back-date some test data, then confirm each step with you first. One way:
  - Add and delete a test task with `synctest device` and the secret from the pairing link.
  - Back-date its `deleted_at` stamp in remote D1, which needs your go-ahead.
  - Sync every device twice, then run `synctest device … purge`.
  - Check with `SELECT`s that only the test task's rows went, and that `purge_seq` rose.
- Settings › Sync lists the real devices on both platforms.

**Notes:**
- **Deployed, 18 Dec 2026.** `0002_purge.sql` was applied to the remote D1 (the only pending migration), then the Worker was deployed (version `b19a7d68-6bc5-4f71-a276-e4f4334e715e`), each with your go-ahead. Before that, Worker tests (96) and the type check passed. The Mac's `/Applications` copy was updated from a Release build (`codesign --verify --deep --strict` passed); you updated the phone from the debug APK.
- **No write to remote D1 to back-date.** `synctest device` gained `--clock-offset-days N` and `delete ID`. A new database opened with `--clock-offset-days -91` adds and deletes a task before its first sync, so every stamp of it is 91 days old. A slow clock is never re-stamped (D17 re-stamps only stamps past the server's limit); the first sync learns the offset, which the database keeps, so pass the same N on every run with it. The device's own id is a UUIDv7 from the slow clock too.
- **Rehearsed first** against a throwaway local Worker with the real 90-day age: a purge before the other device had pulled twice kept the task; after it, the purge removed exactly its 5 rows, `purge_seq` rose from 0 to 5, and the other device's own `purge` then dropped its copy.
- **On the deployed Worker.**

  | | Before | After |
  | --- | --- | --- |
  | Devices | your phone and Mac at 1140, `Synctest` (the 3.5 client) at 330, last seen 9 Dec | your phone and Mac at 1145 |
  | Rows in `state` | 1086, then 1091 with the test task (`seq` 1141–1145, stamped 17 Sep 2026) | 1086, and none of the test task's |
  | `purge_seq` / `seq` | 0 / 1145 | 1145 / 1145 |

  - `Synctest` held every purge back at 330. You forgot it in the Mac's Settings, and the phone's list lacked it too.
  - The test device (`purge-check`) synced twice and its `purge` removed one group: the task's 5 rows, and nothing else (1091 → 1086). The phone synced six seconds before the purge, so the deployed Worker was never seen keeping the task because of the horizon; the rehearsal and `test/purge.test.ts` cover that.
  - The test device dropped its own copy and synced again unrefused. You ran Sync Now twice on both devices with no errors (each at `purge_seq`, so vouched for), then forgot `purge-check`. The secret file and the test databases were deleted.
- **Settings › Sync** lists the real devices on both platforms: Testbook and Arkadipta's S24, where "Couldn't load the devices" showed before the deploy.
- **Still on your devices:** the test task's tombstone, never shown. Each drops it at its next daily purge check: its stamp is 91 days old, so the device puts it forward, and the Worker reports it purged because the row is gone.
- **A first sync pushes everything** (3.2, `SyncEngine.outbox`, `FULL_PUSH`): the test device offered all 1091 rows and only its own 5 were accepted, so nothing else changed. That's by design, not a side effect of the slow clock: a normal new device does the same.

---

### 6.2 Syncthing transport (shared)
**Depends on:** 3.3 · **Spec:** Sync › Phase 2 · **Decisions:** D12, D18, D28

**Build**
- A `FileStore` interface with list, read from offset, append, write and delete. The platforms implement it in 6.3; tests use a temp-directory version.
- A `SyncthingTransport`:
  - Writes an append-only ndjson folder per device. Lines are encrypted with the D18 envelope.
  - Keeps a read cursor for every other device, and reads only complete lines.
  - Writes a snapshot once a week and then deletes its own older files.
- Transport selection stored in `sync_state`.

**Done when** JVM tests pass with two simulated devices sharing a temp directory. The tests cover:
- Delayed files and files that are only half written.
- Snapshot compaction keeping the two devices converged.
- Replaying every file being harmless.

**Notes:**
- **Where things are.**

  | Item | File |
  | --- | --- |
  | `FileStore` (list, read from offset, append, write, delete) and `FileEntry` | `shared/…/sync/FileStore.kt` |
  | `SyncthingTransport`, file names (`LogName`), the line format (`WireChange`) and the cursor (`PullCursor`, `PeerCursor`) | `shared/…/sync/SyncthingTransport.kt` |
  | The snapshot step (`snapshotIfDue`) and the transport hooks (`snapshotDue`, `writeSnapshot`) | `SyncEngine.kt`, `SyncTransport.kt` |
  | `LocalData.syncthingSync(folder, secret, maxBackoffMillis)`, `selectedSyncTransport()`, `selectSyncTransport(kind)`; `SyncTransportKind` | `LocalData.kt`, `SyncStatus.kt` |
  | `sync_state.selected` and the index allowing one selected row | `6.sqm`, `Sync.sq` |
  | Tests: `DirectoryFileStore` (the temp-directory `FileStore`), `FolderDevice`, `FakeSyncthing` | `shared/src/jvmTest/…/sync/FolderSync.kt` |

- **Files** (D28, refined there). `backlog-sync/<device id>/<date>-<n>.ndjson`: the device's UTC date when the file began, and a number counting the files begun that day. Files sort by (date, n), and a date never goes back past the last file's, so a clock set back doesn't reorder them. A line is one change, with the Worker's names (`tbl`, `row_id`, `field`, `value`, `hlc`, `base_hlc`), and `value` sealed by the engine (D18). The transport receives values already sealed, as `CloudflareTransport` does. A device begins a new file on a new date, past 1 MiB, and when its last file doesn't end in `\n`, which happens when an append was cut short. So no line is ever garbled, and readers fail closed on any line that isn't a change (`PROTOCOL`), as the codec does on any value it can't open (`CODEC`).
- **Snapshots.** After a successful push, the engine asks `snapshotDue()`: the device's oldest file is 7 days old and there's a change file after its last snapshot. It then hands over `engine.snapshot()` sealed, which the transport writes as `<date>-<n>.snapshot.ndjson`, ending in `{"snapshot_end":<count>}`, before it deletes every older file of its own. A snapshot is the device's whole state, the fields it pulled included, so a new device can start from any device's snapshot.
- **Reading.** The cursor is JSON: for each other device, `base` (the newest of its snapshots read to the end), an offset for each of its change files after the base, and the snapshot being read when a page filled partway through it. Because every file keeps its own offset, a file that arrives late, or grows after a later one arrived, is still read in full; there's no "move on to the next file" step to get wrong. A newer snapshot is read only once its last line is there, then becomes the base. Until then the device's files are read as before, including when the compaction's deletions arrive before the snapshot. A device whose files restart below the base (its folder was lost) is read again from the start.
- **What a reader skips.** It reads only folders whose names are valid device ids, and only names that parse as `LogName`. That leaves out `.stfolder`, Syncthing's temporary files (`.syncthing.*.tmp`, `~syncthing~*.tmp`) and conflict copies (`*.sync-conflict-*`).
- **Selection.** `sync_state.selected` marks the chosen transport, and a partial unique index allows only one. `6.sqm` selects `cloudflare` where its row exists. `syncStateInit` selects a transport's new row when nothing is selected, so the apps, which don't choose yet, keep Cloudflare selected. `selectSyncTransport(kind)` does nothing when `kind` is already selected. Otherwise it deletes every row, clears `sync_rebase_pending` and `sync_purge_checked_at`, and inserts `kind` with a full push and no cursor. A transport switched away from therefore doesn't hold back pruning (D12), and switching back starts it as new. That's 6.3's "switching does a full push".
- **Not done here, for 6.3 or later.**
  - Purging (D27) does nothing with Syncthing: `purge` returns null, so tombstones stay in the snapshots.
  - There's no server clock, so pushes are never refused for skew (D17). The clock offset learned from the Worker stays in `local_meta` after a switch.
  - A folder that's emptied while the device keeps its cursor isn't detected: the device pushes only new changes. 6.3 should reset the transport when the user picks another folder.
  - A device folder whose device has gone away stays in the shared folder.
- **Notes conflicts and snapshots.** `engine.snapshot()` keeps a notes field's `base_hlc` only while the change log still has it, which after pruning is usually not the case. A device that missed a notes edit's own line, because its peer compacted the edit into a snapshot before the device synced, can write a conflict block (D13) of lines the other device deleted. Nothing is lost. It needs a gap of days between syncs and a notes edit on both sides.
- **Sizes (estimated, not measured).** A line should be about 200–300 bytes, so a week of a few hundred edits a day is well under 1 MiB per device, and a snapshot of today's ~1,100 rows (about 5,000 fields) is about 1.5 MB.
- **Tests.**
  - `SyncthingSyncTest` (jvmTest, 14 tests) on folders in a temp directory. Some put both devices on one folder. Others give each device its own copy, and `FakeSyncthing.deliver` copies one device's files to another, holding some back or cutting one short. They cover:
    - delayed files: a later file read first, then an earlier one;
    - a file cut mid-line, read up to its last whole line, then the rest;
    - an append cut short, after which the next push goes into a new file;
    - a full file;
    - weekly compaction, with both devices and a third bootstrapping from snapshots five changes a page;
    - a snapshot read only once whole, with its deletions and a later file arriving first;
    - a device whose files restart;
    - replaying every file and snapshot from a null cursor and from an earlier one, which applies nothing and logs nothing;
    - another key (`CODEC`) and a stray line (`PROTOCOL`), which fail closed;
    - a folder error, which is retried like a network error.
  - `SyncSelectionTest` (4), `LogNameTest` (3) and `DatabaseSchemaTest`'s two `6.sqm` tests run on every target.
  - Shared totals: jvm 552, macosArm64 540, Android host 538, with no failures. The Mac app and the Android app build, and synctest compiles.

---

### 6.3 Syncthing on Mac and Android
**Depends on:** 6.2, 3.5, 4.5 · **Spec:** Sync › Phase 2 (folder access, Android caveat); Mac app › Mac plumbing · **Decisions:** D28

**Build**
- Mac:
  - A folder picker that saves a security-scoped bookmark, so access survives the sandbox.
  - Watch the folder for changes (FSEvents or `NSFilePresenter`) and sync when it changes.
- Android:
  - A Storage Access Framework folder picker with a persisted permission, and a `FileStore` built on `DocumentFile`.
  - Sync when the folder changes while the app is in the foreground, and through WorkManager otherwise.
  - Settings says the phone needs one of the community Syncthing forks, since the official app was discontinued.
- A transport switch in Settings on both platforms (Cloudflare or Syncthing). Switching does a full push to the new transport.

**Done when** with Cloudflare switched off, the Mac and the phone converge through a folder shared by Syncthing.

**Notes:**
- **Where things are.**

  | Item | File |
  | --- | --- |
  | `LocalData.restartSyncTransport(kind)`: starts a transport afresh even when it's chosen; `LocalData.deviceId` | `shared/…/LocalData.kt` |
  | The rebase while a full push is owed (below) | `shared/…/sync/Purge.kt` (`rebase`, `tombstonesNotIn`) |
  | The Mac's `FileStore`: `FolderFileStore(rootPath)`, POSIX | `shared/src/macosMain/…/sync/FolderFileStore.kt` |
  | `DirectoryFileStore`, moved from jvmTest for synctest | `shared/src/jvmMain/…/sync/DirectoryFileStore.kt` |
  | Mac: the bookmark (`SyncFolder`), FSEvents (`FolderWatcher`) | `macApp/BackLog/Sync/SyncFolder.swift` |
  | Mac: `SyncModel` (`transport`, `folder`, `useSyncthing(folder:secret:)`, `useCloudflare()`), `SyncTriggers.folderChanged()` | `macApp/BackLog/Sync/` |
  | Mac: Settings (`UnpairedForm`'s Choose Folder…, `TransportSection`, `SyncFolderPanel`) | `macApp/BackLog/Sync/SyncSettingsView.swift` |
  | Android: `DocumentFileStore` (the store and `watch`) | `androidApp/…/sync/DocumentFileStore.kt` |
  | Android: `SyncController` (`setup`, `transport`, `useSyncthing(uri)`, `useCloudflare()`, `PairingState.ChoosingFolder`), `SyncSystem`'s folder calls, `SyncRecord.transport`/`folderUri` | `androidApp/…/sync/` |
  | Android: Settings (`TransportRow`, the picker launch, `FORK_NOTE`) | `androidApp/…/ui/settings/SyncSettings.kt` |
  | `synctest device --folder DIR` | `synctest/…/Device.kt`, `Main.kt` |

- **One secret, two places, one at a time.** Both apps keep the Worker's address and the folder (a bookmark on the Mac, a tree URI with a persisted grant on Android) whichever is in use, so switching back needs no setup. The transport in use is in the app's settings (`AppSettings.syncTransport`, `SyncRecord.transport`); a device from before 6.3 has only a Worker, which means Cloudflare. The database's `sync_state.selected` (6.2) is made to agree before the first cycle (`selectSyncTransport`, which does nothing when it already agrees).
  - Choosing a folder always calls `restartSyncTransport(SYNCTHING)`, even the same folder again: a cursor into another folder's files would read the new one wrongly (6.2's "a folder that's emptied isn't detected"). Switching to the Worker calls `selectSyncTransport(CLOUDFLARE)`, which starts it afresh because the choice changed. Setting up a Worker, or pairing with one, calls `restartSyncTransport(CLOUDFLARE)`, which replaces `resetCloudflareSync` in the apps.
  - Unpairing forgets the secret and both places, gives back the Android grant, and selects nothing.
- **Pairing links without a Worker** (D19's "with or without a URL"). A device set up only with Syncthing shows `backlog://pair?k=<secret>`. On the Mac, Use Link with one opens the folder panel; on Android, the folder picker opens by itself (`PairingState.ChoosingFolder`), and closing it pairs nothing. A link's `u`, when present, must still be a usable address. Android pairs from the Mac's code only, as before: it doesn't show a code itself.
- **Switching back after a purge.** The Worker always allows a pull from 0, so a switch back to Cloudflare normally bootstraps without a rebase. But a bootstrap cut short leaves a cursor above 0 while the full push is still owed, and if the device is then forgotten and a purge passes it, the next pull is refused and it rebases. The 6.1 rebase drops every synced row the Worker lacks, and "synced" (a stamp that isn't an unpushed edit) is wrong after a switch: the log was pruned against Syncthing, so rows made there counted as synced and were dropped. `PurgeSyncTest.aSwitchBackFromSyncthingRebasedForAPurgeKeepsWhatItMadeThere` lost the task without the fix. Now a rebase with `pushed_seq = FULL_PUSH` drops only tombstones the Worker lacks, with their dependents; the full push after it sends every live row whole, so nothing comes back as half a row. D27 is refined.
- **Mac.**
  - The folder is chosen in an `NSOpenPanel` and kept as a security-scoped bookmark (`com.apple.security.files.bookmarks.app-scope` added). Connecting resolves it and starts access; a stale bookmark is replaced. `FolderFileStore` checks on every call that the folder is still there and fails if it isn't, so a folder that went is reported (`Can’t use the sync folder. … isn’t there. Choose the folder again…`) rather than made again.
  - `FolderWatcher` is an FSEvents stream (file events, 0.5 s latency). Syncthing writes files directly without file coordination, so `NSFilePresenter` wouldn't hear it. Only paths under `backlog-sync/` and outside this Mac's own folder count, and Syncthing's temporary files don't (`SyncModel.isPeerFile`). A change syncs after `Timing.folderSettle` (1 s) of quiet. The other triggers stay as they were.
  - Settings: unpaired, "Sync through a Syncthing folder" › Choose Folder… makes a new secret. Set up, "Sync through" is a picker (Cloudflare Worker, Syncthing folder) with the Worker's address or the folder and Change…. Choosing the Worker with none set up begins D19's setup with this Mac's secret, showing its token, and the folder stays in use until it's done. The Devices section shows only with the Worker. Failures are worded for the folder (`SyncModel.describeFolder`).
  - The Mac's open panel can't be scripted (Accessibility is off), so the Mac's side was checked in hosted tests, on folders in the test host's container.
- **Android.**
  - `DocumentFileStore` uses `DocumentsContract` directly, not `DocumentFile`, which it wraps: listing a folder is then one query for every child's name, size and type, where `DocumentFile.listFiles` costs a query per child for those. Ids are cached by path as hints; a stale one (the provider answers a missing folder's query with a null cursor) clears the cache and is looked up again. Files are made with `application/octet-stream`, which keeps the name as given; appends use mode `"wa"`, with a `"rw"` write at the end for a provider without append. Nothing is made above the picked folder, and a picked folder that can't be read fails every call.
  - While the app is on screen, `watch` keeps the listings of `backlog-sync` and each other device's folder open, with a content observer on each: Android's storage provider tells of changes only to a folder whose listing is open. It's best effort, since another provider may not tell; the 30-second poll (D38) is still there. The listings are opened again after each change, which may have added a device.
  - In the background the periodic job runs as before, every 15 minutes, but with no network constraint for a folder (Syncthing sends the files when it can); `periodically` now uses `ExistingPeriodicWorkPolicy.UPDATE`, so a switch changes the constraint and keeps the rhythm. A one-off job after a background change is the same. A content-URI trigger can't replace the periodic job: the provider tells of changes only while a listing is open.
  - Settings: unpaired, a note says that a Mac on Syncthing leads to the folder, and that the phone needs a community version of Syncthing, since the official app was discontinued. Set up, "Sync through" is two radio rows; the Worker's row is disabled when the phone has none ("Unpair, then scan the Mac's code once the Mac syncs with a Worker"). With the folder, Change folder and the same note. The picker is `SyncSystem.folderPicker`, an `ActivityResultContract` (`OpenDocumentTree` in the app), so tests answer it at once with `getSynchronousResult`.
- **Rehearsal on the emulator** (`BackLog_API_36`), with the real SAF store and picker: `synctest device --folder` played the Mac on a scratch folder, and `adb push`/`pull` played Syncthing. A link without `u` opened the picker by itself; after Use this folder and Allow, Settings said Up to date, Syncthing folder, `Sync`. The phone's folder got `backlog-sync/<id>/2026-12-17-1.ndjson` (the name kept, 883 bytes: the Mac's 4 fields), the Mac's task showed in the Inbox, and a task added on the phone appended to the same file (1769 bytes) and reached the Mac's side. No title was in the folder in plain text. With the app open, a new file from the Mac showed on screen 2.3, 2.2 and 2.5 s after the push, against up to 30 s from the poll. `dumpsys jobscheduler` showed the job with only its timing constraints, no connectivity.
- **Tests.**
  - Shared: `PurgeSyncTest` +1, `SyncSelectionTest` +1, and `FolderFileStoreTest` (macosTest, 5: the `FileStore` contract, a large read, a folder that went, paths that climb out, and two devices converging through a folder). Totals: jvm 554, macosArm64 547, Android host 540, no failures.
  - Mac: `SyncTests` +9 (a link without a Worker; a folder converging with another device; a relaunch from the bookmark; switching to a Worker with none and back; a Mac from before 6.3; which paths wake a sync; the watcher hearing a file; the folder trigger's settle). The whole suite passes (283).
  - Android: `SyncTest` +5 on the emulator, with the folder as a plain directory (`DirectoryStore`): a link without a Worker, closing the picker, switching to a folder and back, unpairing from a folder, and a new process picking up the folder; and the background-work test checks a folder's job has no network constraint. `PairingLinkTest` +1. The whole instrumented suite passes on `BackLog_API_36` (185). Unit tests and lint pass (lint's one warning is the old `MissingApplicationIcon`).
  - `synctest/run.sh`: all 11 scenarios converged.
- **Not done here.**
  - Purging (D27) doesn't happen on Syncthing (6.2), and a device switched to Syncthing stays in the Worker's `devices`, where it holds purging back until it syncs there again or is forgotten. Nothing is purged while every device is on Syncthing anyway.
  - Every device that Syncthing shares the folder with gets the `backlog-sync` files, sealed. On this Mac, `~/Sync` is shared with GalaxyS24 and DN2101.
  - A device's folder whose device has gone away stays (6.2).
  - The done-when on the real devices needs the phone and the user, so it's 6.3b. Here it was met with the emulator's real SAF store and picker standing in for the phone, and the Mac's side through hosted tests and synctest.

### 6.3b Syncthing between your Mac and phone
**Depends on:** 6.3 · **Decisions:** D28

**Build**
- Update the Mac's `/Applications` build and install the new APK on the phone, each with your go-ahead.
- On the Mac, Settings › Sync › Sync through › Syncthing folder, and choose `~/Sync`, which Syncthing already shares with the phone; BackLog's files go in `~/Sync/backlog-sync`. On the phone, with a community Syncthing app sharing that folder, choose its copy of it under Sync through.

**Done when**
- With Cloudflare switched off on both, a task added on each device shows on the other, and an edit and a delete each cross.
- Switching both back to the Worker afterwards loses nothing, if you want to keep the Worker.

**Notes:**
- **Result, 18 Dec 2026: met,** between your Mac and your Galaxy S24, through `~/Sync`. No code changed. The Mac's `/Applications` copy was updated from a Release build of `main` at `7fa770a`, with your go-ahead (`codesign --verify --deep --strict` passes, and the binary matches the build). You installed the debug APK on the phone yourself and did every step on the phone and in the Mac's Settings.
- **How it was checked.** There was no USB debugging, so the phone's database wasn't read. The Mac's database was copied (`sqlite3 -readonly … ".backup"`) before and after each step and compared row by row, and the two devices' files were read in `~/Sync/backlog-sync`. What the phone showed is your report.
- **Switching to the folder** (the phone first, then the Mac). Each device wrote one file of 1,091 changes, 241,766 bytes (about 220 a line), with the same fields and stamps in both, and every value sealed. The Mac's rows and stamps were the same as before. The 49 fields that aren't in the files are the seeds', stamped zero.
- **The test.** A task added on each device, renamed on the device that made it, then deleted on the other. You saw each change arrive, and the files and the Mac's database have all six. No conflict copies, and nothing else changed.
- **Speed.** From the phone to the Mac, a change was in the phone's file about 2 s after it was made (the app's debounce) and on the Mac 11–12 s after that, in three out of three. Most of that is probably Syncthing's wait before it sends a changed file (`fsWatcherDelayS`, 10 s by default and on this Mac; the phone's setting wasn't seen). The other direction wasn't measured. The Worker felt slightly faster to you.
- **Switching back to the Worker** (both devices). Every stamp from before the switch was still on the Mac, the Mac's cursor reached `seq` 1164, and a task added on the phone afterwards arrived through the Worker. Both devices are on the Worker now.
- **A switch puts purged tombstones back on the Worker for a while.** `seq` rose by 19 from 6.1b's 1145: 10 for the two test tasks, 4 for the new one and, by that count, 5 for 6.1b's purged test task (remote D1 wasn't queried). Neither device had dropped its own copy yet, and a switch pushes everything (D28). It's harmless: the full push sends the group whole, still deleted. The purge check that ran straight after the switch kept it, and the daily check (D27) removes it once both devices have pulled past it.
- **Left in place:** `~/Sync/backlog-sync`, sealed, which Syncthing also shares with DN2101. Choosing the folder again starts afresh with a full push, so it can be deleted while both devices are on the Worker.
