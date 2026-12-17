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

**Notes:** _(filled in by the session)_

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

**Notes:** _(filled in by the session)_
