# Phase 1: shared core

This phase builds everything that isn't UI, once, in `shared/`. Tests live in `commonTest` and run on jvm and macosArm64. This is the spec roadmap's phase 1, and its gate is checked at the end of 1.9.

Swift sees every public type in this module. Follow 0.2's notes on how Kotlin types look from Swift, and keep the public API small, as the spec's Risks table advises.

---

### 1.1 Core primitives
**Depends on:** 0.2 · **Spec:** Architecture › Rules for the shared core; Sync › Merge rules (HLC); Data model (`sort_key`) · **Decisions:** D5, D8, D11

**Build**
- A `Clock` interface plus a test clock you can control. Shared code reads the time only through `Clock`.
- UUIDv7 generation, and UUIDv5. UUIDv5 needs SHA-1 in common code: use cryptography-kotlin, which 3.3 needs anyway for HKDF and AES-GCM. Define the `NS_BACKLOG` namespace constant here (D5).
- An HLC with local tick, receive of a remote stamp, encode/decode in the D11 string format, and comparison.
- Fractional index keys: one key between two others (either end may be missing) and n keys between two. Port a known algorithm, such as the one behind the `fractional-indexing` npm package.

**Done when** `./gradlew :shared:allTests` is green on jvm and macosArm64, with tests covering:
- UUIDv7 version bits and time order.
- UUIDv5 against the RFC 9562 example.
- The HLC staying monotonic when the wall clock goes backwards, and receiving a remote clock that's ahead.
- HLC string order matching clock order (a property test over random clocks), and counter overflow.
- New fractional keys always falling strictly between their neighbours, and 1,000 random inserts staying sorted.

**Notes:**
- **Where things are.** Everything is `internal`, so none of it reaches Swift. Widen an item only when an app needs it.

  | Item | Location |
  | --- | --- |
  | `Clock`, `SystemClock` and `TestClock` | `com.backlog.time` |
  | `UuidV7Generator`, `uuidV5`, `NS_BACKLOG`, and helpers that parse and format UUIDs and read their version, variant and timestamp | `com.backlog.id` |
  | `Hlc` and `HlcClock` | `com.backlog.sync` |
  | `FractionalIndex.keyBetween` and `keysBetween` | `com.backlog.order` |

  `TestClock` is in `commonMain`, not `commonTest`, so that the two-device client in 3.4 can drive skewed clocks.
- **`Clock` returns epoch ms (`nowMillis(): Long`), not `Instant`.** Every stored instant is UTC ms, and this keeps `kotlin.time`'s experimental `Instant` and `Clock` out of the shared API. Wrap the value with `Instant.fromEpochMilliseconds` where kotlinx-datetime needs one.
- **`NS_BACKLOG` = `457aad8b-b487-40e0-bafc-670f5c162284`.** It's a random v4 UUID. The Inbox id `uuidV5(NS_BACKLOG, "inbox")` is `8494b556-8818-5209-99e5-3f3bce5d2b0f`, and a test pins it against Python's `uuid.uuid5`. Never change either value (D5).
- **cryptography-kotlin 0.6.0** (`cryptography-core` + `cryptography-provider-optimal`) is in the catalog and pulls in kotlinx-io 0.9.0. It was built against Kotlin 2.3.20, which is fine with 2.4.21. The optimal provider uses the JDK on jvm and Android, and CryptoKit plus CommonCrypto on macOS. 3.3 gets HKDF and AES-GCM from it without adding anything.
  - `SHA1` needs `@OptIn(DelicateCryptographyApi::class)`. The opt-in is scoped to the one hasher.
  - `CryptographyProvider.Default` resolves on all three test targets.
  - The Mac app links and builds with the dependency. But no app code calls SHA-1 yet, so dead-code stripping may have left the CryptoKit part out. When 1.2 seeds the Inbox from the app, check the first launch on the Mac.
- **UUIDv7** uses RFC 9562 §6.2 method 1. `rand_a` is a 12-bit counter, seeded below 2048 on each new millisecond. When the counter overflows, the timestamp moves 1 ms ahead. If the wall clock goes backwards, the generator keeps counting from the last id. So one generator's ids are strictly increasing, which a test checks over 5,000 ids with random clock jumps, backward ones included. Randomness comes from `CryptographyRandom`.
- **HLC.**
  - `HlcClock(deviceId, clock, last)`. `last` restores the clock at launch from the highest stored stamp; in 1.3 that's the max of `field_clock`.
  - `tick()` is for local edits, `receive(remote)` for applying remote changes, and `current()` reads the clock without ticking.
  - State is packed into one `AtomicLong`, (wall << 16) | counter, so the clock is lock-free and thread-safe. `kotlin.concurrent.atomics` needs `@OptIn(ExperimentalAtomicApi::class)`.
  - A remote stamp far in the future is adopted as is. D17's `clock_skew` handling on the Worker is the guard against that.
- **HLC encoding (D11).**
  - The counter is written as 4 **lower-case** hex digits. `decode` rejects upper case, so each stamp has exactly one encoding.
  - Device ids are limited to `[0-9A-Za-z_-]`. That's ASCII, so Kotlin's UTF-16 order and SQLite's byte order agree. UUID device ids fit.
  - The wall part is at most `9999999999999` (13 digits).
  - `Hlc.ZERO` = `0000000000000-0000-0` is the seed stamp for D5.
- **Fractional index.** This is a port of `fractional-indexing`, compared line by line with the 3.4.0 source; its tests' vectors pass. Two deviations, documented in the KDoc:
  - `a > b` throws; upstream 3.4 swaps the arguments.
  - Characters outside base-62 are rejected.

  Keys stay short for common moves. 10,000 appends or prepends give keys of 4 characters or fewer. 1,000 inserts in a row at the same spot grow a key by about one character per 6 inserts.
- **Evidence, 21 Nov 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug`: BUILD SUCCESSFUL. 31 tests on each of jvm, macosArm64 and the Android host, with 0 failures. The 31 are `UuidsTest` 9, `HlcTest` 14 and `FractionalIndexTest` 6, plus the 2 earlier tests.
  - `xcodegen generate && xcodebuild -scheme BackLog build`: BUILD SUCCEEDED.

---

### 1.2 Schema, migrations and drivers
**Depends on:** 1.1 · **Spec:** Data model (all tables); Features › Tasks (search) · **Decisions:** D5, D6, D7, D9, D12

**Build**
- `model/`: entities and value types (lists, tasks, `Priority`, `RepeatFrom`, ids). Shape them by 0.2's Swift notes; if value classes look bad from Swift, use plain `String` ids.
- The SQLDelight schema:
  - `list`.
  - `task`, including the new `reminder_offset_min` column (D7).
  - `field_clock`, `change_log` (D12) and `sync_state`.
  - A full-text table over `title` + `notes_md`, kept current by triggers (D9).
  - Indexes for list views, sub-tasks, Today/Planned and tombstones.
- Migrations as `.sqm` files from version 1, with migration verification switched on.
- A driver factory and database file location for each platform.
- Seed the Inbox with its fixed id and HLC-zero clocks (D5).
- Delete the 0.2 spike table.

**Done when**
- The schema compiles and migration verification passes.
- Driver smoke tests pass on jvm and macosArm64.
- FTS5 vs FTS4 has been checked on an API 31 emulator and on macOS, and the result is recorded in D9.

**Notes:**
- **Where things are.**

  | Item | Location |
  | --- | --- |
  | Schema (`1.sqm`) and query files (`*.sq`) | `shared/src/commonMain/sqldelight/com/backlog/db/sql/` |
  | Generated rows and queries | `com.backlog.db.sql` (`Task`, `List`, `InspectQueries`, …). `BackLogDatabase` itself is in `com.backlog.db` |
  | `LocalDatabase.open(driver, clock)`, `Seeds`, `MetaKeys`, `EmptySchema` | `com.backlog.db` (internal) |
  | Row → model mapping (`toModel()`), `probeFullText()`, `sqliteVersion()`, `userVersion()` | `com.backlog.db` (internal) |
  | Driver factories: `createAndroidDriver(context)`, `createMacDriver()`, `createJvmDriver(path)` | `androidMain`, `macosMain` and `jvmMain`, package `com.backlog.db` (internal) |
  | Models: `TaskList`, `TaskItem`, `Reminder`, `Priority`, `RepeatFrom`, `ListColor` | `com.backlog.model` (public) |
  | `DatabaseStatus` and `loadDatabaseStatus()` | `com.backlog.diagnostics` (public; a placeholder that 2.1 and 4.1 delete) |

  The `.sq` files live in a `sql/` sub-package on purpose. Generated row classes are named after their tables, so a file in the same package as the generated `List` resolves `List<T>` to the row class, not `kotlin.collections.List`.
- **Hidden from Swift.** SQLDelight's generated code is public. Its `Task` and `List` would shadow `_Concurrency.Task` and `SwiftUI.List` in the Mac app. `shared/build.gradle.kts` applies `SkieVisibility.Level.Private` to the `com.backlog.db` package prefix. SKIE marks those classes `Availability: nonswift` in the API notes. A type-check against the framework confirmed that `Task { }` and `List(…)` still resolve to the system types, and that `BackLogCore.Task` is "unavailable in Swift". So the model types are named `TaskItem` and `TaskList`; don't name a public type `Task` or `List`.
- **Schema version is 2.** With `deriveSchemaFromMigrations`, `1.sqm` holds the whole initial schema, and `Schema.version` is the highest `N.sqm` + 1, because version 1 means an empty database. The next schema change is `2.sqm`, which makes version 3. Never edit `1.sqm` after this.
- **Migration verification.** `verifyMigrations = true` makes code generation fail on any migration statement that doesn't compile against the schema before it. A test with a deliberately broken `2.sqm` failed the build with `2.sqm:2:16 No column found with name missing_column`. With a derived schema there's no separate `.sq` schema to diff, so no `N.db` snapshots are kept (`generate…Schema` doesn't exist in this mode). `DatabaseSchemaTest` checks at runtime that `Schema.create` and `Schema.migrate(1 → current)` give an identical `sqlite_master`.
- **SQL dialect: `sqlite-3-30-dialect`.** Android 12, the minSdk, ships SQLite 3.32.2. That allows `NULLS FIRST/LAST` and partial indexes, but not `RETURNING` (3.35) or `UPDATE … FROM` (3.33).
- **Schema rules that 1.3 builds on:**
  - No foreign keys and no CHECK constraints, because fields arrive one at a time and in any order.
  - Every NOT NULL column has a default, so `INSERT INTO task(id) VALUES (?)` creates a row that fields can then fill in. `DatabaseSchemaTest` covers this.
  - Unknown values decode leniently in `toModel()`. Priority clamps to 0–3, and an unknown `repeat_from` or colour reads as the default. A bad date or time reads as null.
  - `updated_at` is local bookkeeping, not a synced field. `deleted_at` is synced.
  - `task.local_id INTEGER PRIMARY KEY` is local only and never synced or dumped. It's the rowid that `task_fts` points at. A declared integer key keeps rowids stable across `VACUUM`, which `FullTextTest.survivesVacuum` checks. `task.id` is `TEXT NOT NULL UNIQUE`, which costs the same as a TEXT primary key.
  - `field_clock(tbl, row_id, field, hlc)` is `WITHOUT ROWID`. A missing row reads as `Hlc.ZERO`. It has an index on `hlc` for the launch-time `max(hlc)`.
  - `change_log(seq AUTOINCREMENT, tbl, row_id, field, value, hlc, device_id, base_hlc)`. `value` is NOT NULL and holds the JSON encoding (`null` for a cleared field). 1.3 defines the encoding.
  - `sync_state(transport PK, pushed_seq, pull_cursor, last_synced_at)`. `pull_cursor` is opaque text that the transport owns: the Worker's seq, D28's per-peer file and offset, or a CalDAV token. NULL means bootstrap.
  - `local_meta(key, value)` holds settings that never sync. It currently has only `device_id`, a UUIDv7 made on first open. The device name for 3.x can go here too.
- **Inbox seed (D5).** `LocalDatabase.open` runs `Seeds.apply` and the device-id insert in one transaction, both `INSERT OR IGNORE`, on every open. The seed is the Inbox row (`uuidV5(NS_BACKLOG, "inbox")`, "Inbox", `sky`, sort key `a0`, `is_inbox` 1, `updated_at` 0) plus `field_clock` rows at `Hlc.ZERO` for `Seeds.LIST_FIELDS` (name, color, icon, sort_key, is_inbox, deleted_at). Nothing goes to `change_log`. When 1.3 adds the field registry, derive `LIST_FIELDS` from it.
- **Search (D9: FTS4).** `task_fts` is an external-content FTS4 table. Four triggers keep it current. The deletes run BEFORE an update or delete, because FTS4 reads the old text from `task`. The inserts run AFTER. Only `UPDATE OF title, notes_md` touches the index. Tombstoned rows stay indexed, so queries join `task` and filter `deleted_at IS NULL` (`Inspect.sq:searchLive`). Some FTS4 details that differ from FTS5:
  - Options take no spaces around `=` (`content="task"`), or SQLite reports `unrecognized parameter`.
  - The join key is `docid`.
  - The signature is `snippet(task_fts, '[', ']', '…', -1, 8)`.
  - `snippet()` can't share a SELECT with an aggregate.
  - There's no `bm25()`.
  - `INSERT INTO task_fts(task_fts) VALUES ('integrity-check')` raises "malformed" if the index drifts from `task`. The tests use it.
- **Drivers.**
  - Android: `AndroidSqliteDriver` with WAL turned on in `onConfigure`.
  - Mac: `NativeSqliteDriver`, WAL by default, at `Application Support/BackLog/backlog.db`.
  - jvm: `JdbcSqliteDriver(url, Properties(), Schema)`, which sets `user_version`.
  - Tests use in-memory drivers through `expect fun testDriver()` / `emptyTestDriver()` in `commonTest/…/db/TestDrivers.kt`. The androidHostTest actual uses sqlite-jdbc, because the host test has no Android framework.
  - The spike files, the `spike_note` table and `SpikeRepositoryTest` are gone.
- **Apps.** Both spike screens are replaced by a status screen built on `loadDatabaseStatus()`. It shows the SQLite version, FTS4/FTS5 support, `user_version`, the lists, the device id and the file path. 2.1 and 4.1 replace it. `KotlinSendable.swift` now declares `DatabaseStatus` instead of `SpikeRepository`.
- **Evidence, 21 Nov 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration`: BUILD SUCCESSFUL. 53 tests on each of jvm, macosArm64 and the Android host, with 0 failures. The new ones are `DatabaseSchemaTest` 5, `LocalDatabaseTest` 5, `FullTextTest` 6, `FullTextSupportTest` 2 and `RowsTest` 5.
  - The D9 probe printed by the tests: sqlite-jdbc 3.53.4 has FTS4 and FTS5, and the macOS system SQLite 3.54.0 has FTS4 and FTS5.
  - Android, on a new `BackLog_API_31` AVD (android-31 google_apis arm64, 4 GB data): the first build, with FTS5, showed `SQLite 3.32.2 · FTS4 yes · FTS5 no` and `no such module: fts5`. After switching to FTS4, the app showed schema version 2 and "Inbox (inbox)", with no error. It also recovered from the earlier failed open. On a copy of the app's database, the device's own `sqlite3` 3.32.2 checked:
    - an insert, rename and delete keep the index in step;
    - `cafe` matches "Café";
    - `gro*` matches;
    - the snippet comes back as `ask about [mortgage]`;
    - `integrity-check` passes.
  - Mac: `xcodegen generate && xcodebuild -scheme BackLog build`: BUILD SUCCEEDED. The first launch on a fresh container database showed `SQLite 3.54.0 · FTS4 yes · FTS5 yes`, schema version 2 and "Inbox (inbox)". `sqlite3` on the container file showed `user_version` 2, `journal_mode` wal, the Inbox `8494b556-…` with sort key `a0`, six `field_clock` rows at `0000000000000-0000-0`, an empty `change_log` and the device id. After a relaunch there was still one list with the same device id. Because `uuidV5` (SHA-1 through CryptoKit) ran at launch, 1.1's question about dead-code stripping is answered: it works.

---

### 1.3 Change engine: local writes and field merge
**Depends on:** 1.2 · **Spec:** Sync › Merge rules; Data model › Sync bookkeeping · **Decisions:** D11, D12, D13, D14

**Build**
- A `Change(tbl, rowId, field, value, hlc, deviceId, baseHlc?)` record, with a JSON encoding for each column type.
- A field registry that lists, per table, the synced columns and how to read and write them. The engine stays generic, so a new field costs one registry line.
- The local write path: a single transaction applies a batch of field changes, stamps HLCs, updates `field_clock` and appends to `change_log`.
- Remote apply:
  - Each field is applied when the incoming HLC is higher; ties go by device id, which the D11 encoding handles.
  - A missing row is created.
  - Applying the same change again does nothing, and the local HLC receives the remote stamp.
- The notes-conflict rule (D13) and the post-merge repairs (D14).
- `dump()`: a canonical snapshot of the user tables, used for convergence checks here and in 3.4.

**Done when** merge tests on jvm and macosArm64 cover:
- Renaming on one device while completing on the other keeps both changes.
- A delete is sticky, and a newer restore brings the row back.
- Equal wall times are decided by device id.
- Replaying a batch twice gives the same result as applying it once, and batches arriving in reverse order converge.
- A notes conflict, with the changes arriving in either order and across two rounds of edits, loses no text and writes no duplicate conflict block.
- Every repair in D14 converges when both devices perform it.

**Notes:**
- **Where things are.** Everything is `internal`, in `com.backlog.sync` unless noted.

  | Item | Location |
  | --- | --- |
  | `Change`, `FieldEdit`, `ApplyResult`, `Outgoing` | `Change.kt` |
  | `FieldValue` (`Null`, `Text`, `Integer`) and its JSON encoding | `FieldValue.kt` |
  | `FieldRegistry`, `TableSpec`, `FieldSpec` | `FieldRegistry.kt` |
  | `ChangeEngine`: `write`, `applyRemote`, `repair`, `pending`, `dump` | `ChangeEngine.kt` |
  | D13 text merge (`NotesMerge`) and D14 planner (`Repairs`, pure) | `NotesMerge.kt`, `Repairs.kt` |
  | Bookkeeping queries (`field_clock`, `change_log`, repair inputs) | `db/sql/Sync.sq` |
  | Two-device test kit: `Relay` (a Worker-like winner-per-field store), `Device`, `settle`, `assertConverged`, `assertIntegrity` | `commonTest/…/sync/SyncTestKit.kt`. 3.4 can start from it |

- **`Change(tbl, rowId, field, value, hlc, baseHlc?)`.** `value` is the JSON text and `hlc`/`baseHlc` are decoded `Hlc`s. `deviceId` is derived from `hlc.deviceId` (D11 puts it there), so the two can't disagree. Transports decode wire HLCs with `Hlc.decodeOrNull` and drop malformed ones.
- **JSON encoding.** TEXT is a JSON string, INTEGER a JSON integer, and a cleared field `null`. Booleans such as `is_inbox` are 0/1. Decoding accepts only that canonical form: no `1e3`, `01`, `1.0` or `true`. Remote values decode leniently through `FieldSpec.coerce`. Anything the column can't hold, including `null` in a NOT NULL column, becomes the registry default, and the field's clock still advances, so every device ends with the same value. `kotlinx-serialization-json` is now a `commonMain` dependency, without the compiler plugin; 1.9's export may add the plugin.
- **Field registry.** It lists 6 list fields and 16 task fields, in schema order. `FieldRegistryTest` checks names, types, nullability and defaults against `pragma_table_info` and a bare `INSERT … (id)`. So a new synced column means: add `N.sqm`, add one registry line, and the test tells you if they disagree. Only `notes_md` has `mergesText`, which marks D13 and makes its changes carry `base_hlc`. `Seeds.LIST_FIELDS` now comes from the registry.
- **Unknown tables and fields are skipped** and counted in `ApplyResult.unknown`, with no clock written. When a later version adds a synced field, its migration should reset each transport's `pull_cursor` to NULL. The next pull then bootstraps and fetches values that older builds skipped. Re-applying is idempotent.
- **Write path.** `write(edits)` validates every edit first and throws `IllegalArgumentException` before writing anything. It then runs one transaction: each edit gets its own `tick()`, then `INSERT OR IGNORE` creates the row, `UPDATE` sets the column and `updated_at = now`, `field_clock` is upserted, and `change_log` is appended. Creating a row is just writing its fields. **1.4: every task create must write `list_id` and `parent_id`** (D14's "arrived" test), and should write all the fields it sets. The engine doesn't skip a write whose value is unchanged; repositories can if they want.
- **Remote apply.**
  - The clock receives every stamp in the batch before anything is written, so merges and repairs stamp above the whole batch.
  - A change is applied when its HLC is strictly above the field's clock (missing = `Hlc.ZERO`). A device's own changes echoed back by a pull are equal, so they're ignored.
  - Remote changes never go to `change_log`.
  - Notes conflicts are collected during the batch and merged after it, against the batch's final winning text. That way, two notes changes from the same peer in one batch can't produce two blocks.
- **Notifications.** Writes use the raw driver, so the engine calls `driver.notifyListeners(<tables touched>)` in `afterCommit`. SQLDelight `Flow`s over `task`/`list` re-run after each commit, and a test checks that listeners see the committed row.
- **Engine lifetime.** Use one `ChangeEngine` per database. It owns the `HlcClock`, which restarts from `max(field_clock.hlc)`. 1.4's repositories and 3.2's sync engine should share one instance.
- **`pending(afterSeq)` (D12 refined).** It returns the latest change per field after the cursor, ordered by that change's seq, with the run's base as described in decisions.md D12, plus `throughSeq`. It has no limit. **3.2: batching into 500s needs care.** If a cursor lands inside a field's run, the next batch computes that run's base only from the rows after the cursor. Either cut batches at whole runs, or collapse once and send the collapsed list in chunks before advancing `pushed_seq`.
- **D13 refined**, see decisions.md. The merge keeps the winning text and adds a block with only the lines it lacks. The losing device writes the merge as a local edit, with `base_hlc` = the winner's HLC. Measured on the two-round test: after both rounds the note has exactly 2 conflict lines, and every line from every edit appears once.
- **D14 refined**, see decisions.md. The rules, in order, are: cycles, promotion, deleted parent, three levels, deleted list, and parent's list. They run on an in-memory copy until nothing changes, and only the net diff is written. A partly delivered task (missing a `list_id` or `parent_id` clock) is ignored. Before that guard existed, a shuffled replay of a batch in chunks made a spurious repair, which the test caught. `applyRemote(changes, repair = false)` plus `repair()` let 3.2 repair once per pull cycle.
- **`dump(withClocks = false)`** gives one line per row (tombstones included), ordered by table then id, with `field=<json>`, optionally followed by `@<hlc>`. Leave clocks off for 1.4's "write + inverse leaves dump() unchanged" check, and turn them on for convergence.
- **Evidence, 21 Nov 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration`: BUILD SUCCESSFUL. 100 tests on each of jvm, macosArm64 and the Android host, with 0 failures. The 47 new ones are `ChangeEngineTest` 11, `MergeTest` 7, `NotesConflictTest` 9, `RepairsTest` 14 and `FieldRegistryTest` 6.
  - The Done-when items map to these tests:
    - rename vs. complete: `MergeTest.renameOnOneDeviceAndCompleteOnTheOtherKeepsBoth`;
    - sticky delete and newer restore: `aDeleteIsStickyAndOnlyANewerRestoreBringsTheRowBack`;
    - device-id tie-break: `equalWallTimesAreDecidedByDeviceId`;
    - replay and reverse or shuffled order: `replayingABatchTwiceEqualsApplyingItOnce`, `batchesInReverseOrShuffledOrderConverge`, plus a 3-device random soak;
    - notes conflicts in either order and both sync orders: `NotesConflictTest.aConflictKeepsBothTextsWhicheverDeviceWins`;
    - two rounds: `twoRoundsOfConflictsLoseNoTextAndRepeatNoBlock`;
    - replay: `replayingTheConflictingBatchWritesNoSecondBlock`;
    - each D14 repair, with both devices repairing (asserted) and then converging with identical clocks and integrity: the six `RepairsTest` two-device tests, plus cycles.
  - `xcodegen generate && xcodebuild -scheme BackLog build`: BUILD SUCCEEDED with the serialization dependency in the framework.

---

### 1.4 Repositories: writes, integrity rules, undo
**Depends on:** 1.3 · **Spec:** Architecture › Repository layout (`repo/`), Rules for the shared core; Data model › Integrity rules · **Decisions:** D5, D7, D14, D15

**Build**
- `ListRepository` writes: create (sorted to the end), rename, set colour, set icon, reorder, and delete. Delete tombstones the list's tasks and their sub-tasks, and refuses the Inbox.
- `TaskRepository` writes:
  - create, at top level or as a sub-task;
  - edit fields: title, priority, due date, time and zone, reminder (absolute or offset, D7), repeat rule and repeat-from, notes;
  - complete and uncomplete (recurring tasks are wired up in 1.6);
  - delete and restore, both cascading to sub-tasks;
  - move to another list, taking the sub-tasks along in one batch;
  - reorder, indent under the task above, and outdent.
- These rules are enforced here:
  - Tasks nest at most two levels deep, and a sub-task takes its parent's list.
  - Sub-tasks can't have notes, repeat rules or sub-tasks. Indent refuses with a typed reason the UI can show, such as `HasNotes`, `HasRepeat` or `HasSubtasks`.
  - Completing a parent leaves its sub-tasks alone, but reports any that are still open so the UI can offer to complete them.
- Every write returns its inverse change set (D15).
- The API is plain suspend functions only, with no ViewModels (spec rule).

**Done when** tests on jvm and macosArm64 cover:
- Each integrity rule and each indent refusal.
- Cascading delete followed by undo restoring exactly the rows that the delete touched.
- For every write, applying it and then its inverse leaves `dump()` unchanged.

**Notes:**
- **Where things are.** Package `com.backlog.repo`.

  | Item | Visibility | File |
  | --- | --- | --- |
  | `TaskRepository`, `ListRepository`, `UndoRepository` | public, `internal constructor(Store)` | `TaskRepository.kt`, `ListRepository.kt`, `UndoSet.kt` |
  | `UndoSet` (opaque; `isEmpty`, `then(earlier)`, `EMPTY`) | public | `UndoSet.kt` |
  | `Created`, `Completion`, `TaskDraft`, `ReminderSpec`, `IndentResult`, `IndentRefusal` | public | `Results.kt` |
  | `Store` (db + engine + clock + zone + write lock) and `WriteScope.commit` | internal | `Store.kt` |
  | `Ordering` (placing a row among siblings) | internal | `Ordering.kt` |
  | Reads done inside writes | generated `RepoQueries` | `db/sql/Repo.sq` |
  | Test fixture: `RepoFixture` with `assertUndoable` | test | `commonTest/…/repo/RepoFixture.kt` |

  The apps can't construct the repositories yet. 2.1 and 4.1 add the public factory that opens the platform driver and builds one `Store`, so one `ChangeEngine`, shared by all three repositories and by 3.2's sync engine.
- **API.** Every write is `@Throws(Exception::class) suspend`, so Swift sees `async throws` (checked in the SKIE output). Default arguments don't reach Swift, so it passes `includeSubtasks`, `repeatFrom`, `color` and `icon` explicitly. Misuse throws:
  - `IllegalArgumentException`: an unknown or tombstoned id, a blank title or name, deleting the Inbox, moving a sub-task, a sub-task under a sub-task, a due time without a date, `BeforeDue` without a due date or with a negative offset, or `reorder` after a row that isn't a sibling.
  - `IllegalStateException`: notes or a repeat on a sub-task, or restoring a sub-task whose parent is deleted.

  Only indent returns a typed refusal (`IndentResult.Refused(IndentRefusal)`): `IS_SUBTASK`, `NOTHING_ABOVE`, `HAS_SUBTASKS`, `HAS_NOTES` and `HAS_REPEAT`, checked in that order. Whitespace-only notes don't count, which matches D14's test. Deleted sub-tasks don't count either.
- **Writes.** `Store.write` runs the block on `Dispatchers.IO`, under a `Mutex`, in one transaction. The engine's own transaction nests inside it. `WriteScope.commit(edits)`:
  - collapses several edits to one field to the last one;
  - on an existing row, drops edits that wouldn't change the value, so they don't sync and don't appear in the inverse;
  - writes every edit of a new row.

  The inverse is the previous value of each written field. **3.2: take `Store.writeLock` around `applyRemote`**, so a remote batch can't land between a write's checks and its commit.
- **Undo (D15 refined, see decisions.md).**
  - A synced row is never removed, so the inverse of a create is `deleted_at = <create time>`. Creates are therefore checked as "the new rows are tombstones and every other row is unchanged", not with an equal `dump()`.
  - `undo(set)` returns the redo set, which is the inverse of the undo.
  - It skips rows that no longer exist, and then runs `engine.repair()`. A remote edit since the original write can make an old value break a rule. The test case is an outdent, then notes arriving from the phone, then undoing the outdent: the task is promoted again.
  - `later.then(earlier)` combines sets for one UI action, such as complete followed by "complete the sub-tasks too".
  - Undoing a create a second time is a no-op.
- **Integrity rules as built.**
  - A sub-task is created at the end of its parent's checklist, with the parent's `list_id`. Its parent must be top level.
  - `move` works on top-level tasks only. It writes the task's `list_id` and an end-of-list `sort_key`, plus each live sub-task's `list_id`, in one batch. Tombstoned sub-tasks are left; `restore` fixes their list when they come back.
  - `delete` (task or list) stamps every row it tombstones with the same `deleted_at`. It skips rows that are already tombstones, so an undo restores exactly the rows the delete touched.
  - `restore` brings back the sub-tasks whose `deleted_at` equals the task's. A task whose list is gone comes back in the Inbox, as D14's rule would move it.
  - `complete` keeps the first completion time when called again. With `includeSubtasks` it also stamps the open sub-tasks; without it, it returns their ids in order. `uncomplete` leaves sub-tasks alone. 1.6 adds recurrence to `complete`.
  - `indent` puts the task last under the previous live top-level task of the same group, open or completed, as 1.5's list view groups them. `outdent` puts it just below its old parent.
  - `setRepeat` sets `series_id = id` the first time a rule is set (D21), and keeps it when the rule is cleared. 1.6 validates the RRULE text; until then, any non-blank string is stored.
- **Ordering.** New lists and tasks go at the end of their siblings. Siblings include completed tasks, so open tasks keep their order whatever is completed between them. `reorder(id, afterId)` places a row after `afterId`, or first when it's null.
  - Ties (D8): when the row before the gap shares its key with the rows after it, those tied rows get new keys after the moved row.
  - A malformed sibling key (`''` from a partly delivered row) makes every sibling get a new key.
  - A row that's already in place writes nothing.
- **Due dates, reminders and zones (D6/D7 refined, see decisions.md).**
  - An offset reminder is recomputed on every `setDue`, at `(due time or 09:00) − offset`. A time in a DST gap resolves forward: London 29 Mar 01:30 gives 02:30 BST.
  - Clearing the due date clears an offset reminder. An absolute reminder stays put.
  - `time_zone` is set while there's a due time or a reminder, and cleared when there's neither. Once set, it changes only when the reminder itself is set again. Changing it under an absolute reminder would move that reminder's D6 wall time.
  - Offset recomputation uses the stored zone, or the device's zone if the stored one doesn't parse.
- **Change engine.** `rowExists(table, id)` and `readField(spec, id)` are now `internal`, for the inverse computation.
- **Swift.** `KotlinSendable.swift` declares the three repositories, `UndoSet`, `Created`, `Completion` and `TaskDraft` as `@unchecked Sendable`.
- **Evidence, 21 Nov 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration`: BUILD SUCCESSFUL. 139 tests on each of jvm, macosArm64 and the Android host, with 0 failures. The 39 new ones are `TaskRepositoryTest` 21, `UndoTest` 7, `ListRepositoryTest` 6 and `OrderingTest` 5.
  - The Done-when items map to these tests:
    - Integrity rules:
      - `aSubTaskTakesItsParentsListAndGoesLast` and `tasksNestTwoLevelsDeepAtMost`;
      - `subTasksCantHaveNotesOrRepeatRules`;
      - `completingAParentLeavesItsSubTasksAndReportsTheOpenOnes`;
      - `movingATaskTakesItsSubTasksInOneBatch`;
      - `theInboxCantBeDeleted`.
    - Every indent refusal: `indentRefusesWithATypedReasonAndWritesNothing`, with `dump()` and `change_log` unchanged.
    - Cascading delete and undo: `deleteCascadesAndUndoRestoresExactlyTheRowsItTouched` and `deletingAListTombstonesItsTasksAndSubTasksAndUndoRestoresExactlyThose`. Both include a sub-task or task that was deleted earlier and stays deleted.
    - Write plus inverse: `UndoTest.everyWriteIsUndoneByItsInverseAndRedoneByTheUndosInverse`. It runs 29 writes, covering every list and task write and their variants, each on a fresh seeded database. It checks `dump()` after the undo and again after the redo. Creates are covered by `undoingACreateTombstonesTheNewRowsAndChangesNothingElse`.
  - `xcodegen generate && xcodebuild -scheme BackLog build`: BUILD SUCCEEDED. The SKIE output shows the writes as `async throws`, for example `func indent(taskId:) async throws -> IndentResult`.

---

### 1.5 View queries and search
**Depends on:** 1.4 · **Spec:** Features › Lists and views, Tasks (progress, search) · **Decisions:** D8, D9, D10

**Build**
- These `Flow`s:
  - Lists with open counts.
  - A list's open tasks followed by its Completed group.
  - Sub-tasks with `done/total`.
  - Today, and Planned with the D10 groups.
  - Task detail.
  - Today's open count, for the menu bar and widgets.
- Search: full-text over titles and notes, with prefix matching, open tasks ranked first, and a snippet for highlighting.
- A `currentDate: Flow<LocalDate>` that ticks at local midnight and when the platform reports a time-zone change. Date-based views are built on it so they roll over without a relaunch.
- Every ordering uses (`sort_key`, `id`) (D8).

**Done when** tests on jvm and macosArm64 cover:
- Group boundaries at midnight, at the end of the week and for overdue tasks.
- A Flow emitting again after a write.
- Search hits in titles and in notes, ranked as described.
- Tombstoned rows never appearing.

**Notes:**
- **Where things are.**

  | Item | Visibility | File |
  | --- | --- | --- |
  | `ListRepository.lists()` | public | `repo/ListRepository.kt` |
  | `TaskRepository.listContents`, `checklist`, `detail`, `search` | public | `repo/TaskRepository.kt` |
  | `DateViewRepository`: `currentDate`, `timeChanged()`, `today()`, `planned()`, `todayCount()` | public, `internal constructor(Store)` | `repo/DateViewRepository.kt` |
  | `ListSummary`, `ListContents`, `TaskSummary`, `SubtaskProgress`, `Checklist`, `TaskDetail`, `DueGroup`, `DueSection`, `SearchHit`, `Snippet`, `TextSpan` | public | `model/Views.kt` |
  | `Store.observe(tables) { read }`, grouping (`dueGroupOf`, `endOfWeek`, `sections`) | internal | `repo/Views.kt` |
  | Search query building, ranking and highlights | internal | `repo/Search.kt` |
  | `DayTicker` and `systemFirstDayOfWeek()` (expect/actual) | internal | `time/DayTicker.kt`, `time/FirstDayOfWeek*.kt` |
  | Queries | generated `ViewQueries` | `db/sql/View.sq` |
  | Test helper: `record(flow)` and `Recording` | test | `commonTest/…/repo/FlowRecording.kt` |

  2.1 and 4.1's factory should build one `DateViewRepository` per `Store`, next to the other three. `Store` owns the one `DayTicker`.
- **How the Flows work.**
  - `Store.observe` registers a `Query.Listener` on the driver for the tables a view reads, then runs its read block on `Store.context` after every commit that notifies one of them. The change engine already notifies `task` and `list` in `afterCommit` (1.3).
  - Notifications that arrive during a read collapse into one re-read. `distinctUntilChanged` drops a re-read that returns the same snapshot, so a write to another list doesn't re-emit a list's contents. The snapshots are data classes.
  - A view that runs two queries (rows, then sub-task progress) isn't read as one snapshot. A commit between the two also notifies, so the next emission is consistent again. Reads don't take a transaction, so they never wait on the native driver's writer connection.
  - Progress uses a subquery, not `IN ?`. Binding one variable per task could pass the 999-variable limit Android's SQLite may have.
  - In Swift, SKIE types every Flow, e.g. `planned()` is `SkieKotlinFlow<[DueSection]>` and `currentDate` is `SkieKotlinFlow<Kotlinx_datetimeLocalDate>`. `todayCount()` emits `KotlinInt`.
- **Views as built.**
  - `lists()`: live lists in (`sort_key`, `id`) order, the Inbox included wherever its key puts it. `openCount` counts open top-level tasks.
  - `listContents(listId)`: `open` and `completed`, both in list order rather than completion order, each with `progress` (null when there are no live sub-tasks). It emits null while the list is missing or deleted, so a screen can close when another device deletes its list.
  - `detail(taskId)`: the task, its list, its parent if it's a sub-task, and its checklist. It emits null once the task is tombstoned. It re-emits on list writes too.
  - `today()` / `planned()`: non-empty `DueSection`s in `DueGroup` order. The group and order rules are in D10's 1.5 refinement. `todayCount()` is `today()`'s total, so the badge always matches the view.
- **Dates (D10).** `DayTicker` emits `Day(date, firstDayOfWeek)`.
  - It waits until the first instant of tomorrow (`atStartOfDayIn`, so a DST change at midnight works), at most 5 minutes, or until `nudge()`.
  - `DateViewRepository.timeChanged()` calls `nudge()`. The KDoc lists the notifications each platform should forward. On the Mac, call `NSTimeZone.resetSystemTimeZone()` first, or the zone may stay cached.
  - The first weekday is ICU's `Calendar.getInstance().firstDayOfWeek` on Android, which follows the Android 14+ regional preference. It's `NSCalendar.autoupdatingCurrentCalendar.firstWeekday` on the Mac, and `WeekFields.of(Locale)` on the JVM.
  - **2.2/4.2 rollover check:** set the shared `TestClock` past midnight and call `timeChanged()`, as `DateViewsTest.midnightMovesTasksBetweenGroupsWithoutAReload` does. `DayTickerTest` drives the timer itself with virtual time.
- **Search (D9).** `search(text)` turns each whitespace-separated word into a quoted prefix phrase, `"word*"`.
  - It drops `"` and `*`, and trims punctuation from both ends of each word. Without the trim, `re:` gave `"re:*"`, which matched only the whole word "re".
  - FTS operators and punctuation are therefore literal text. `e-mail` is tokenized as the index tokenized it. Blank or punctuation-only text emits an empty list without querying.
  - Sub-tasks are searchable; `task.parentId` tells the UI to open the parent.
  - `titleHighlights` are UTF-16 spans of the full title, converted from `offsets()`' UTF-8 byte offsets. A test covers a title with accents and an emoji.
  - `notesSnippet` is `snippet()` of the notes, 12 tokens long, and present only when the notes matched.
- **Swift.** `KotlinSendable.swift` declares `DateViewRepository`, `TaskList`, `TaskItem` and the 1.5 snapshot types as `@unchecked Sendable`.
- **Evidence, 24 Nov 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration`: BUILD SUCCESSFUL. 169 tests on each of jvm, macosArm64 and the Android host, with 0 failures. The 30 new ones are `ViewQueriesTest` 8, `DateViewsTest` 9, `SearchTest` 8 and `DayTickerTest` 5.
  - The Done-when items map to these tests:
    - Group boundaries:
      - at midnight: `midnightMovesTasksBetweenGroupsWithoutAReload` and `DayTickerTest.ticksAtLocalMidnightOnItsOwn`, `aShortDayAndAMidnightDstGapStillTickAtTheDaysFirstInstant` (London's 23-hour day, and Santiago's midnight gap);
      - at the end of the week: `theWeekEndsOnTheDayBeforeTheLocalesFirstWeekday` (Monday-, Sunday- and Saturday-first) and `weekBoundariesFromEveryWeekday`, which includes the last and second-to-last days of a week and a year end;
      - for overdue tasks: `plannedGroupsByDueDate` and `overdueMeansBeforeTodayNotPastTheTime`;
      - for a zone change: `aTimeZoneChangeMovesTheDate` and `aMissedSignalIsCaughtWithinFiveMinutes`.
    - A Flow emitting again after a write: `viewsReEmitAfterWrites` and `listsCountOpenTopLevelTasksInSidebarOrder`, plus `detailCarriesListParentAndChecklistAndFollowsWrites`, `checklistCountsDoneAndTotal` and `SearchTest.reEmitsAfterWritesAndHidesTombstones`. `aWriteThatChangesNothingShownDoesntReEmit` checks that an unchanged snapshot isn't emitted again.
    - Search hits and ranking: `findsTitlesAndNotesByPrefix`, `ranksOpenFirstThenTitleMatchesThenMoreMatchesThenNewest`, `titleHighlightsAreUtf16SpansOfTheFullTitle`, `aSnippetMarksMatchesInLongNotesAndKeepsMarkdownBrackets` and `typedTextIsNeverQuerySyntax`.
    - Tombstones never appearing: `ViewQueriesTest.tombstonesNeverAppear`, which covers every view and search, plus `onlyOpenDatedLiveTopLevelTasksAppear` for Today and Planned.
    - (`sort_key`, `id`) ties: `equalSortKeysOrderById`.
  - **Android 12's SQLite.** Every `View.sq` query and three searches ran on `BackLog_API_31` with its `/system/bin/sqlite3` (3.32.2), over the 1.sqm schema and sample rows. The output was identical to the local `sqlite3` (3.51.2), including `offsets()` and `snippet()` output.
  - `xcodegen generate && xcodebuild -scheme BackLog build`: BUILD SUCCEEDED. SKIE's apinotes show the typed Flows above.

---

### 1.6 Recurrence engine
**Depends on:** 1.4 · **Spec:** Features › Recurring tasks; Sync › Merge rules (recurring ids) · **Decisions:** D7, D21, D22, D23, D26

**Build**
- `recur/`: a model for the RRULE subset, with parse and serialize. The subset is `FREQ`, `INTERVAL`, `BYDAY` including ordinals, `BYMONTHDAY` including `-1`, `COUNT` and `UNTIL`; anything else is rejected with a clear error.
- `next(rule, from, mode)` for both repeat modes (from due date, from completion), and `occurrences(rule, start, range)` for the calendar's ghosts in 5.1.
- Presets mapped to and from rules: Daily, Weekdays, Weekly on (days), Monthly on (day / nth weekday / last day), Yearly. Also a readable description, such as "Every 2 weeks on Mon, Wed", for the UIs.
- Completing a recurring task in `TaskRepository`:
  - stamps the instance done;
  - creates the next instance with D21 ids, the same list, priority and notes, and unchecked copies of the sub-tasks;
  - moves the reminder per D7 and applies `COUNT`/`UNTIL` per D22.
  
  Undoing the completion removes the next instance.

**Done when** tests on jvm and macosArm64 cover:
- The 31st and 30th through short months, 29 Feb yearly, `-1FR`, gaps in `5MO`, and weekly multi-day rules with `INTERVAL=2`.
- `COUNT` running out, and the `UNTIL` boundary being inclusive.
- Intervals in "from completion" mode.
- The reminder moving across DST changes in Europe/London and America/New_York, with Asia/Kolkata as a no-DST control.
- Two databases completing the same instance offline, then merging through 1.3, ending up with one next instance and one checklist, in both repeat modes.

**Notes:**
- **Where things are.** Package `com.backlog.recur` unless noted.

  | Item | Visibility | File |
  | --- | --- | --- |
  | `RepeatRule` (`parse`, `parseOrNull`, `every`, `toRRule`, `describe`), `Frequency`, `WeekdayRule`, `RepeatRuleException` | public | `RepeatRule.kt` |
  | `RepeatPreset` (`toRule`, `of(rule)`, `suggestions(date)`) and the English `Descriptions` | public / internal | `Presets.kt` |
  | `Recurrence.next(rule, from, mode)` and `occurrences(rule, start, first, last, mode)` | internal | `Recurrence.kt` |
  | `SeriesIds` (D21 ids), `WriteScope.nextInstance(task)` | internal | `repo/Recurring.kt` |
  | `Schedule.moveTo` (the D7 shift); `Schedule` is now `internal` | internal | `repo/TaskRepository.kt` |
  | `Completion.nextInstanceId` | public | `repo/Results.kt` |
  | `subtasksToCopy` | generated `RepoQueries` | `db/sql/Repo.sq` |

  5.1 will need a public way to read ghosts; wrap `occurrences` in a `DateViewRepository` Flow then, rather than making `Recurrence` public.
- **The rule model.** `RepeatRule` is a plain class, not a data class: it sorts and de-duplicates `byDay` (Monday first, then bare, 1..5, -5..-1) and `byMonthDay` (1..31, then -31..-1) in its constructor, and `equals` compares `toRRule()`. So equal rules always store the same `task.rrule` text. Its constructor runs the same checks as `parse`, so a custom builder in 2.3/4.3 can't make an invalid rule. Default arguments don't reach Swift, so Swift passes all six (`RepeatRule.every(frequency:interval:)` covers the simple case). In Swift, `parse(text:)` is `throws`.
- **The subset as built** (D22/D23 refined, see decisions.md). `parse` accepts the `RRULE:` prefix, any case and part order, `+2MO`, spaces after commas and empty `;;` parts. It rejects, with a message naming the part: unknown parts (`BYMONTH`, `BYSETPOS`, `WKST`, …), `FREQ` other than the four, a repeated part, `INTERVAL`/`COUNT` below 1, `COUNT` with `UNTIL`, BYDAY ordinals outside 1..5/-5..-1 or with a frequency other than `MONTHLY`, BYMONTHDAY outside ±1..31 or with `WEEKLY`/`YEARLY`, `BYDAY` with `YEARLY`, and an `UNTIL` that isn't a real `YYYYMMDD[THHMMSS[Z]]`.
- **How dates are computed.** The current instance's date stands in for `DTSTART`. Periods (day, Monday-start week, month, year) count from the one holding that date, every `INTERVAL`, and each period expands to the dates the rule picks; dates that don't exist are skipped. Each step needs only the instance before it, which is what makes D22's lowered `COUNT` work. `next` gives up after 5,000 periods (a rule that can never match, such as the 30th every 12 months from February) or past year 9999, and returns null. A property test checks `next` against a day-by-day reference matcher on 400 random rules, 6 steps each.
- **Repeat modes.**
  - From due date: the first date after the due date. A task that's far overdue gets a next instance that may still be overdue; nothing skips ahead to today (MS To Do behaves the same). A recurring task with no due date counts from today.
  - From completion: from the completion day in the device's zone. A plain rule adds `INTERVAL` units, and a month or year without the day gives its last day (31 Jan + 1 month = 28 Feb), unlike from-due's RFC skip. A rule with `BYDAY`/`BYMONTHDAY` gives its first date after the completion day, with periods counted from that day's ("every weekday after done" from a Tuesday is the Wednesday).
- **Completing a recurring task.** `complete` adds the next instance's edits to the same `commit`, so one `UndoSet` holds both, and undoing tombstones the instance and its sub-task copies (the D15 create rule). Only the open → done transition creates one; completing a done task does nothing.
  - The instance goes just after the completed one in the list (`Ordering.after`), so the open tasks keep their places. Sub-task copies keep their source's `sort_key`, title and priority, and are unchecked. Tombstoned sub-tasks aren't copied.
  - A new row writes only fields that differ from the registry default, plus `list_id` and `parent_id` (D14). A device that completes offline therefore can't clear a delete or edit that the other device made to the shared next instance in the meantime.
  - If the next instance already exists and is live (completed, reopened, completed again), it's left alone and its id is returned. If it's a tombstone (the completion was undone), all its fields are written again, with `completed_at` and `deleted_at` cleared, and the copies come back the same way.
  - A rule this version can't parse (synced from a newer one, or CalDAV later) completes the task with no successor. A sub-task never gets one.
- **Reminders (D7).** An offset reminder is recomputed from the new due time in the task's stored zone. An absolute one is shifted by (new due date − old due date) days, keeping its wall time in the task's `time_zone`, not the device's. A wall time in a DST gap resolves forward and stays there for later instances: an absolute 01:30 London reminder becomes 02:30 on 29 March and stays 02:30. That's rare enough to accept.
- **Presets and descriptions.** `RepeatPreset.of(rule)` matches only `INTERVAL=1` rules with no end, in the exact form `toRule()` makes. Anything else, including a plain `FREQ=WEEKLY` or `FREQ=MONTHLY`, is custom, so **1.8 should make `weekly`/`monthly` produce `BYDAY`/`BYMONTHDAY` from the due date** if it wants a preset highlighted. `suggestions(date)` is the menu for a due date: Daily, Weekdays, Weekly on its weekday, Monthly on its day, its nth weekday (1st–4th), the last such weekday (in the month's last 7 days), the last day (on the month's last day), Yearly. `describe()` gives "Every 2 weeks on Mon, Wed", "Monthly on the last Fri", "Daily, 5 times", "Weekly on Tue, until 31 Dec 2026" and so on, in English only.
- **Test kit.** `RepoFixture.sync(relay)` runs one D17 cycle against 1.3's `Relay`, so repository-level two-device tests don't need `Device`.
- **Swift.** `KotlinSendable.swift` declares `RepeatRule` and `WeekdayRule` as `@unchecked Sendable`.
- **Evidence, 25 Nov 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration`: BUILD SUCCESSFUL. 204 tests on each of jvm, macosArm64 and the Android host, with 0 failures. The 35 new ones are `RecurrenceTest` 16, `RepeatRuleTest` 5 and `RecurringTaskTest` 14.
  - The Done-when items map to these tests:
    - month ends: `theThirtyFirstSkipsMonthsWithoutOne`, `theThirtiethSkipsOnlyFebruary`, `the29thOfFebruaryYearlySkipsCommonYears` (including 2100), `theLastDayOfTheMonthIsMinusOne`, `theLastFridayOfEachMonth`, `aFifthMondaySkipsMonthsWithFour`, `weeklyOnSeveralDaysEveryOtherWeek`; the expected dates were checked with Python's `calendar`;
    - `COUNT` and `UNTIL`: `countRunsOutAfterItsInstances`, `untilIsInclusive`, and in the repository `countRunsOutAndUntilIsInclusive`;
    - from completion: `fromCompletionAddsTheIntervalToTheCompletionDate`, `fromCompletionWithDaysTakesTheNextMatchingDate`, `fromCompletionCountsFromTheDayItWasDone` (which also checks the device's zone decides the day);
    - DST: `remindersKeepTheirWallTimeAcrossDstChanges` (both changes in London and New York, with absolute and offset reminders, asserting 23 h and 25 h gaps, and 24 h in Kolkata), `aReminderMovesInTheTasksZoneNotTheDevicesAndByTheDueDatesShift`, `aReminderThatLandsInADstGapMovesForward`;
    - two devices: `twoDevicesCompletingTheSameInstanceOfflineMakeOneNextInstance`, both modes, on different days, converging with identical clocks, one next instance and one 2-item checklist; from completion, the later device's due date wins along with its matching reminder;
    - undo: `undoingTheCompletionRemovesTheNextInstanceAndRedoBringsItBack`.
  - `xcodegen generate && xcodebuild -scheme BackLog build`: BUILD SUCCEEDED. The header shows `parse(text:)` throwing and `Completion.init(undo:openSubtaskIds:nextInstanceId:)`.

---

### 1.7 Quick-add parser A: lists, priority, dates, times, notes, sub-tasks
**Depends on:** 1.2 · can run in parallel with 1.3–1.6 · **Spec:** Quick-add syntax (whole section) · **Decisions:** D6

**Build**
- `parse/`: `QuickAddParser.parse(text, ctx)` returns a `ParseResult` with the title, list match, priority, due date and time, notes, sub-tasks and `tokens`.
  - `ctx` carries the clock, time zone, date-order setting, known list names and `literalRanges`.
  - Each token has a kind, a text range and a value, so UIs can draw chips.
  - Any range passed back in `literalRanges` is read as plain title text. This is how Backspace on a chip works without rewriting the text.
- Tokens covered in this part:
  - `@list`: prefix match, case-insensitive, quotable; an unknown name returns `ListMatch.Unknown(name)`.
  - `!`, `!!`, `!!!` and `!low`/`!med`/`!high`.
  - Date words and time words.
  - `//` notes.
  - Sub-task lines starting with ` - `.
  - Escapes: `\@home`, and quoted text.
- The spec's rules: day/month order by default, flipped by the setting; a bare weekday; today's weekday combined with a later time today; month names only count next to a number; a time with no date means today if it's still ahead, otherwise tomorrow.
- A data-driven test table in `commonTest`, with columns for input, ctx overrides and the expected result. Aim for at least 70 cases in this part, including traps: `Lunch with May`, `Buy 5 apples`, a bare `@`, `!!!!`, emoji, trailing spaces, and `5/12` under both date orders.

**Done when**
- The table is green on jvm and macosArm64.
- The parser never throws on 10,000 random strings.
- The title is never empty when the input contains text that isn't a token.

**Notes:**
- **Where things are.** Package `com.backlog.parse`.

  | Item | Visibility | File |
  | --- | --- | --- |
  | `QuickAddParser.parse`, `QuickAddContext`, `DateOrder`, `ParseResult`, `ListMatch`, `QuickAddToken` (`ListName`, `PriorityLevel`, `DueDate`, `DueTime`, `Notes`, `Subtask`), `TokenKind` | public | `QuickAdd.kt` |
  | `Parse`, the pipeline: lines, notes, phrase matching, resolution | internal | `Parse.kt` |
  | `Env`, the `Piece` types and `matchers`, one function per token kind | internal | `Phrases.kt` |
  | `linesOf`, `unitsOf`, `TextUnit` | internal | `Units.kt` |

  In Swift: `QuickAddParser.shared.parse(text:ctx:)` and `QuickAddContext(timeZone:dateOrder:listNames:literalRanges:)`. The context's `Clock` sits on an internal constructor, so Swift never sees it and the apps get `SystemClock`. Tests use `context(…)` in `QuickAddParserTest.kt`, which drives a `TestClock`. Ranges are `TextSpan` (UTF-16, as in search).
- **How a parse runs.**
  1. The first non-blank line is the title line.
  2. On it, the first unquoted, unescaped unit starting with `//` starts the notes. A `//` with nothing after it is still a `NOTES` token, but `notes` stays null. A `//` inside a word, like `https://` or `a//b`, is title text.
  3. Before the notes, phrases are matched over units (whitespace-separated words; a quoted run is one unit), taking the longest phrase at each position. A token never starts or ends inside a word, so `bob@example.com`, `Wow!` and `tomorrow's` stay text. Punctuation stuck to a word stops it matching (`fri,`), which is deliberate.
  4. **When a kind appears twice, the last one wins** and the earlier ones go back into the title (`fri tomorrow` → tomorrow, title keeps `fri`). That applies to lists, priority, date and time alike.
  5. Later lines starting with `-`, `*` or `•` plus a space are sub-tasks. A leading `[ ]`/`[x]` is dropped, and nothing in a sub-task line is parsed. Every other later line (including a lone `-`) is notes, joined after any `//` notes with `\n`. Blank lines inside the notes are kept and blank lines at either end are dropped. Each non-blank notes line is its own `NOTES` token.
  6. `ParseResult.title` is the remaining title-line units joined by single spaces. `tokens` lists only the tokens that took effect, sorted by start.
- **Choices the spec left open** (all in the table):
  - `next <weekday>` is that day in the next Monday-to-Sunday week. On Wed 25 Nov, `next mon` is 30 Nov (the same as `mon`) and `next fri` is 4 Dec. Weeks start Monday, as in D23; the locale's first day isn't used.
  - `on` may come before a weekday or a calendar date (`on fri`, `on dec 5`), and `at` before any time. After `at`, a bare hour or `18.45` is a 24-hour time: `at 9` is 09:00 and `at 5` is 05:00. A bare number is never a time.
  - A date with no year (`dec 5`, `5/12`) is its next occurrence, counting today. `29 feb` finds the next leap year, and an impossible date (`31/4`, `feb 30`) stays text. Four-digit years count only in 2000–2199, so `May 5 1000 times` keeps `1000`. A two-digit year means 20xx.
  - `in N day(s)|week(s)|month(s)|year(s)` takes N from 1 to 999, or `a`/`an`. Months clamp (31 Jan + 1 month = 28 Feb).
  - Extra words beyond the spec: `tmrw`, `tues`, `weds`, `thur(s)`, `!medium`, `midday`, `5.30pm`, `5 p.m.`.
  - Quotes stay in the title: `Watch "Friday Night Lights"` keeps its quotes, because they usually mean something. Smart quotes `“”` work too, so the Mac's text substitution doesn't break escaping. A backslash escape is dropped from the title (`\@home` → `@home`). A backslash in the middle of a word stays (`C:\tmp`).
  - A list prefix matching several lists takes an exact match first, then the first in `listNames` order (`@h` → Home admin before Health). `@"…"` names are prefix-matched too. A bare `@`, `@""` or an unclosed `@"Home` is text.
  - A time alone is today if it's strictly after now (to the second) in `ctx.timeZone`, else tomorrow, so `10:30` at 10:30:00 is tomorrow. An explicit `today 8am` keeps today even after 08:00.
  - `sat`, `sun`, `wed`, `may` (next to a number), `morning` and `evening` match even where they're ordinary words (`sun cream`). Undoing that is what the chip's Backspace is for.
  - A literal range turns every unit it overlaps into text, and a sub-task line it overlaps into a notes line. A notes chip's range covers the `//` and all its text, so after Backspace every word in it is text and nothing inside is parsed.
- **For 1.8.** Add `REPEAT` and `REMINDER` to `TokenKind`, `Piece` types for them, and matcher functions to `matchers`. Longest-match means `every mon wed` (3 units) beats `mon` (1), as long as the repeat matcher is in the list. Today `every fri` gives title `every` and a Friday date, and `^9am` and `on 5` are title text. `every month on 5` doesn't clash with dates, because `on 5` isn't one: a bare number never is. Today `Pay credit card every month on 5 ^9am` parses to the whole text as its title. The resolution step in `Parse.run` is where "a repeat with no date gets its first occurrence" goes.
- **Evidence, 25 Nov 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest`: BUILD SUCCESSFUL. 210 tests on each of jvm, macosArm64 and the Android host, with 0 failures. The 6 new ones are `QuickAddParserTest` 5 and `QuickAddFuzzTest` 1.
  - The table (`PART_A_CASES`, checked by `theTableIsGreen`) has **166 cases**. Each checks every field, so a stray token fails its row. They include the traps the task lists: `Lunch with May`, `Buy 5 apples`, a bare `@`, `!!!!`, emoji (with UTF-16 ranges checked), trailing and inner spaces, tabs, a non-breaking space, and `5/12` under both orders. The other parser tests check token ranges and values, the Backspace round trip and the zone-dependent "time alone" rule.
  - Fuzz: `neverThrowsAndKeepsTheTitleWhenThereIsTitleText` runs 10,000 random strings built from token fragments and random characters (lone surrogates included), with random literal ranges, zones, date orders and clocks. It asserts no throw, in-bounds, sorted, non-overlapping token ranges, a trimmed title, and `title.isNotEmpty()` exactly when some non-space character sits outside every token. It runs in about 0.35 s.
  - `xcodegen generate && xcodebuild -scheme BackLog build`: BUILD SUCCEEDED. No `KotlinSendable.swift` lines are needed, because `parse` isn't `async`.

---

### 1.8 Quick-add parser B: repeats and reminders
**Depends on:** 1.6, 1.7 · **Spec:** Quick-add syntax (repeat, `after done`, reminder rows, Rules, Examples) · **Decisions:** D7, D23

**Build**
- Repeat phrases that produce rules from 1.6: `daily`, `weekly`, `monthly`, `yearly`, `every weekday`, `every mon wed`, `every 3 days`, `every 2 weeks`, `every month on 15`, `every month on last day`, and `every last fri`. `after done` sets repeat-from-completion. A repeat with no date gets its first occurrence as the due date.
- Reminders:
  - `^30m` and `^1h` are offsets (D7).
  - `^9am` is an absolute time on the due date.
  - An offset with no due time is relative to 09:00 (spec rule).
- Decide, add test cases for, and record under Notes what `^9am` and `^30m` do on a task that has no due date. Suggestion: `^time` acts like a time with no date and sets the reminder only; `^offset` stays as title text and gets a warning chip.
- A `createFromQuickAdd(result)` repository call that resolves the list, creates the task and its sub-tasks, and returns the inverse change set.
- The spec's five examples, verbatim, as tests.

**Done when**
- The combined 1.7 + 1.8 table has at least 100 cases, all green (the phase 1 parser gate).
- The fuzz and title properties from 1.7 still hold.

**Notes:**
- **Where things are.** Package `com.backlog.parse` unless noted.

  | Item | Visibility | File |
  | --- | --- | --- |
  | `QuickAddReminder` (`BeforeDue`, `At`), `QuickAddWarning`, tokens `Repeat`, `Reminder`, `Warning`; `TokenKind` gains `REPEAT`, `REMINDER`, `WARNING`; `ParseResult` gains `repeat`, `repeatFrom`, `reminder` | public | `QuickAdd.kt` |
  | `RepeatPiece`, `ReminderPiece`, `repeatAt`, `reminderAt`; `timeCore` now works on keys, and `clockAt` is the bare-hour form shared by `at` and `^` | internal | `Phrases.kt` |
  | `firstOccurrence`, `finalRule`, and the reminder and warning resolution | internal | `Parse.kt` |
  | `TaskRepository.createFromQuickAdd(result, fallbackListId)` | public | `repo/TaskRepository.kt` |
  | `liveListNames` | generated `RepoQueries` | `db/sql/Repo.sq` |

  In Swift: `createFromQuickAdd(result:fallbackListId:)` is `async throws`. Default arguments don't reach Swift, so pass `fallbackListId: nil` for the Inbox. `KotlinSendable.swift` declares `ParseResult` as `@unchecked Sendable`.
- **Repeat phrases as built.** Each is one `REPEAT` token. A trailing `after done` is part of it, so Backspace on the chip turns the whole phrase back into text.
  - `daily`, `everyday`, `weekly`, `monthly`, `yearly`, `annually`; `every day|week|month|year`; `every N days|weeks|months|years` with N from 1 to 999; `every other …` (interval 2).
  - `every weekday` (MO–FR) and `every weekend` (SA, SU).
  - Weekday lists: `every mon wed`, `every mon, wed and fri`, `every tue & thu`, and plurals (`mondays`). A comma may end any weekday but the last. `every mon, wed,` matches nothing, because the 1.7 rule holds that punctuation stuck to a word stops it matching.
  - `every last fri`, `every 2nd tue`, `every second tuesday`, `every 5th mon`: monthly with an ordinal.
  - After a weekly frequency, `on <weekdays>` (`every 2 weeks on mon thu`, `weekly on tuesdays`). After a monthly one, `on [the] <day>` (`15`, `15th`), `on [the] last day`, or `on [the] <ordinal> <weekday>`. One day of the month only. If the `on …` doesn't parse, the frequency still matches and `on …` stays in the title (`Pay every month on time`).
  - **Not supported:** `COUNT`/`UNTIL` phrases (`5 times`, `until dec 31`), `every morning`, and `every N <weekday>`. The UI's builder covers the first.
- **Rules for repeats.**
  - **The implicit day.** When the phrase names no days (`weekly`, `monthly`, `every 2 weeks`, `every 6 months`) and repeats from the due date, the rule takes the due date's weekday (`BYDAY`) or day of the month (`BYMONTHDAY`), as 1.6 asked. So `weekly`/`monthly` show as presets. `daily` and `yearly` stay plain. With `after done` they stay plain too: the interval then counts from the completion day, and a `BYDAY` would change that meaning (1.6, from completion).
  - **First occurrence.** A repeat with no date gets one, counting today. It counts from tomorrow instead when the text gives a time that has already passed today. A phrase with no days starts on that day. One with days starts on the first date from there that the rule picks: `every wed` on a Wednesday is today, unlike a bare `wed` (a week out), and `every month on 25 9am` at 10:30 on the 25th is next month's 25th.
  - **An explicit date wins and is kept as typed,** even when the rule wouldn't pick it (`every mon dec 5`). RFC 5545 counts a non-matching `DTSTART` as the first instance, and 1.6's `next` already handles it.
  - The last repeat wins, as for every other kind (`every day every week` → weekly, title keeps `every day`). Escaped or quoted `every` is text.
- **Reminders as built.** `^` must be attached to the value.
  - **Offsets:** `^30m`, `^1h`, `^1h30m`, `^90min`, `^2d`, `^30 min`, `^1 day`, and `^0m` (at the due time). Units run from days down to minutes, each used at most once, with up to 3 digits each. Spellings: `m`/`min`/`mins`/`minute(s)`, `h`/`hr`/`hrs`/`hour(s)`, `d`/`day`/`days`.
  - **Times:** anything `at` accepts (`^9am`, `^9 pm`, `^17:30`, `^18.45`, `^noon`), plus a bare 24-hour hour (`^9` is 09:00).
  - The last reminder wins. `^`, `^30`, `^abc`, `^25:00`, `^1m1h` and `^1000m` are text, and so is `x^2`, which doesn't start with `^`.
- **The decision the task asked for: reminders on a task with no due date.**
  - `^9am` acts like a time with no date and sets only the reminder: `QuickAddReminder.At(today if 09:00 is still ahead, else tomorrow, 09:00)`. `dueDate` stays null. The repository stores it as an absolute `reminder_at` with `time_zone`, which D7 already allows without a due date.
  - `^30m` can't be anchored, so its text **stays in the title** and a `QuickAddToken.Warning(range, REMINDER_NEEDS_DUE_DATE)` covers it. That's the warning chip. Backspace on it, which marks the range literal, keeps the text and drops the warning. A due date from any source anchors the offset: a date word, a time alone, or a repeat's first occurrence (`Call bank daily ^15m`).
  - A warning is the only token whose text is also title text. The fuzz property now counts only non-warning tokens. It also checks that a repeat and an offset never appear without a date, and that `repeat` matches the presence of a `REPEAT` token.
- **`createFromQuickAdd`.** One `commit`, so one `UndoSet` covers the task and its sub-tasks. Undo tombstones them all (D15 create rule) and redo brings them back.
  - **List:** the first live list, in sidebar order, whose name is exactly the `Found` name, else the same name ignoring case. Otherwise `fallbackListId` (which must be live, or it throws), else the Inbox. So an `Unknown` list goes to the Inbox, and so does a list deleted since the parse. The widget flags an unknown list from `result.list` itself; the Mac panel's "Create list" creates the list, then calls with the new list as `fallbackListId`, or parses again.
  - **Fields:** these go through the same `newTask` edits as `create`, which now shares them: only fields that differ from their defaults, plus `list_id` and `parent_id`. `At` is read in the write's zone (the device's, D6), so a time in a DST gap resolves forward. `BeforeDue` becomes `ReminderSpec.BeforeDue`, so an all-day `^1h` rings at 08:00 and follows the task when it's rescheduled.
  - **Sub-tasks:** created in order with `keysBetween(null, null, n)` keys.
  - **Empty title:** a title of only tokens (`tomorrow 5pm`, `// notes`) throws `IllegalArgumentException` and writes nothing. The UIs should disable Save while `result.title` is empty.
- **Evidence, 25 Nov 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration`: BUILD SUCCESSFUL. 221 tests on each of jvm, macosArm64 and the Android host, with 0 failures. The 11 new ones are `QuickAddRepeatTest` 5 and `QuickAddCreateTest` 6.
  - The combined table has **295 cases**: 166 in `PART_A_CASES` and 129 in `PART_B_CASES`. Every row now also checks `repeat`, `repeatFrom` and `reminder`, so the 1.7 rows prove that no stray repeat or reminder appears. `theCombinedTableIsGreen` asserts at least 100 cases. `theSpecsExamples` runs the spec's five examples verbatim through the parser, and `QuickAddCreateTest.theSpecsExamplesBecomeTasks` runs them through the repository.
  - Fuzz: `neverThrowsAndKeepsTheTitleWhenThereIsTitleText` still runs 10,000 strings, now with repeat and reminder fragments, and the properties above hold. It runs in about 0.6 s.
  - `xcodegen generate && xcodebuild -scheme BackLog build`: BUILD SUCCEEDED. The header shows `createFromQuickAdd(result:fallbackListId:completionHandler:)` and `ParseResult.init(…repeat:repeatFrom:reminder:tokens:)`.

---

### 1.9 Reminder planner, JSON export/import, phase gate
**Depends on:** 1.6 · **Spec:** Features › Reminders, Data ownership; Roadmap (phase 1 gate) · **Decisions:** D6, D7, D20, D24, D25

**Build**
- `remind/`:
  - `plan(now, zone, horizon = 14 days, cap)` returns the reminders for open, non-deleted tasks. Times are converted per D6 and offsets per D7, and each reminder has a stable notification id.
  - `diff(previous, next)` returns schedule and cancel lists, so the platforms do as little work as possible.
- Snooze (D24), plus "complete from a notification".
- JSON export/import (D20), with a format version.
- The phase gate: run the full `allTests` and record the number of parser cases, recurrence cases and merge tests in the README's phase 1 gate line.

**Done when**
- Planner tests cover:
  - Spring-forward and fall-back days, including a reminder time inside the gap.
  - A time-zone change (Kolkata → London keeps the 09:00 wall time).
  - Cap ordering, and diffs after an edit, a completion and a deletion.
- Export → wipe → import gives an equal `dump()`, and importing twice is the same as importing once.
- Every item in the phase 1 gate is met.

**Notes:**
- **Where things are.**

  | Item | Visibility | File |
  | --- | --- | --- |
  | `ReminderRepository`: `plan(cap)`, `plans(cap)`, `snooze`, `complete` | public, `internal constructor(Store)` | `remind/ReminderRepository.kt` |
  | `PlannedReminder`, `ReminderPlan` (`upcoming`, `elapsed`, `diffFrom(previous)`, `EMPTY`), `ReminderDiff` | public | `remind/ReminderPlan.kt` |
  | `ReminderPlanner` (pure `plan` and `fireAt`), `ReminderRow` | internal | `remind/ReminderPlanner.kt` |
  | `BackupRepository`: `exportJson`, `importJson`; `ImportResult`, `ImportRefusal` | public, `internal constructor(Store)` | `backup/BackupRepository.kt` |
  | `BackupFormat`: the file format, documented in its KDoc | internal | `backup/BackupFormat.kt` |
  | `ChangeEngine.snapshot()`, and `applyRemote(…, relay)` | internal | `sync/ChangeEngine.kt` |
  | `completeTask` (shared by both Complete paths), `timeZoneOrNull` | internal | `repo/TaskRepository.kt`, `time/Zones.kt` |
  | `openReminders` | generated `ViewQueries` | `db/sql/View.sq` |

  2.1 and 4.1's factory should also build one `ReminderRepository` and one `BackupRepository` per `Store`.
- **How a platform uses the planner (2.6, 4.4).** Collect `plans(cap)`, take `next.diffFrom(previous)`, apply it, and keep `next` as the new `previous`.
  - Pass 60 as the cap on the Mac (D25). Android's `AlarmManager` limits an app to 500 alarms, so pass something below that.
  - For each `schedule` entry, remove a shown notification with that id, then schedule. Scheduling an id again replaces it. For each `cancel` id, remove both the pending and the shown notification.
  - `notificationId` is `reminder:<task id>`. On Android, use it as the notification tag and in the PendingIntent's data URI. There's no Int id, because a hash could collide.
  - The plan isn't stored. Android needs to save the last one it applied, since alarms can't be listed. After a reboot, use `ReminderPlan.EMPTY`. On the Mac, rebuild it from the pending and delivered requests, or clear the pending ones and start from `EMPTY`.
  - `elapsed` holds the past reminders of tasks that are still open. It's what lets a diff leave a fired notification on screen, yet remove it once the task is done on either device. 4.4 can also use it after a reboot to show reminders missed while the phone was off.
  - `plans` emits after writes and syncs, at the daily rollover, and after `DateViewRepository.timeChanged()`. Call `timeChanged()` on wake, and on zone and clock changes. A zone change that keeps the date still re-plans. A reminder firing doesn't emit by itself.
  - Reminders on sub-tasks ring too. A fired reminder rings again if a zone change puts its wall time back in the future, which is D6 read literally.
- **Actions.** `snooze` and `complete` do nothing (an empty `UndoSet`, null) if the task has since been completed, deleted or purged, because a notification can be stale. Both are otherwise ordinary writes with an undo.
- **Snoozing a recurring task** was an open question here, because D24 and D7 together moved every later reminder. You decided it on 1 Dec 2026; see D24 and 1.9b.
- **Backup (D20 refined, D12 refined, see decisions.md).** 2.6 and 4.1 write and read the text as UTF-8; a byte order mark is accepted. `importJson` returns `Refused(NOT_A_BACKUP | NEWER_VERSION | DAMAGED)` for the UI to show, and nothing is written. `Imported(applied, skipped)` counts fields, not tasks. A frozen version 1 file in `BackupTest` guards the format: never edit it, add a version 2 sample instead.
- **3.2:** because an import is logged, `change_log` can hold rows whose `device_id` isn't this device's. Push them as they are. `clock_skew` re-stamping (D17) must not re-stamp those under their original device id.
- **A bug fixed on the way.** `Schedule.offsetReminder` multiplied the offset by 60,000 in a `Long`, so a nonsense synced offset could wrap round to a plausible time. It now uses a `Duration`, which saturates.
- **Swift.** `KotlinSendable.swift` declares the two repositories, `ReminderPlan`, `PlannedReminder` and `ReminderDiff`. `ImportResult` is a sealed interface, so it reaches Swift as a protocol and has no line there, like `IndentResult`. No app code calls it yet.
- **Evidence, 1 Dec 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration --rerun-tasks`: BUILD SUCCESSFUL. 263 tests on each of jvm, macosArm64 and the Android host, with 0 failures and 0 skipped. The 42 new ones are `ReminderPlannerTest` 12, `ReminderRepositoryTest` 17 and `BackupTest` 13.
  - The Done-when items map to these tests:
    - DST: `onASpringForwardDayWallTimesHold`, `aTimeInsideTheGapResolvesForward`, `onAFallBackDayWallTimesHold`, `aTimeThatHappensTwiceKeepsItsOwnInstantInItsZone`, in London and New York;
    - zone change: `aTimeZoneChangeKeepsTheWallTime` and `aTimeZoneChangeReplansEveryReminderAtItsWallTime` (Kolkata → London);
    - cap: `theCapKeepsTheEarliestAndTiesGoByTaskId`, `anEarlierReminderPushesOneOutOfTheCapAndBackIn`;
    - diffs: `anEditReschedulesOnlyThatReminder`, `aCompletionAndADeletionCancelAndUndoReschedules`, and `followingTheDiffsAlwaysMatchesThePlan`, where a fake platform applies only the diffs through 3 × 300 random steps;
    - backup: `exportWipeImportGivesTheSameDump` and `wipingTheSameDatabaseAndImportingRestoresIt` (values and clocks), `importingTwiceIsTheSameAsOnce`.
  - Phase gate, each rule in the spec's Sync section: highest HLC wins and device id breaks ties, `equalWallTimesAreDecidedByDeviceId` and `HlcTest`; per-field merge, `renameOnOneDeviceAndCompleteOnTheOtherKeepsBoth`; sticky delete, `aDeleteIsStickyAndOnlyANewerRestoreBringsTheRowBack`; notes, `NotesConflictTest`; recurring ids, `twoDevicesCompletingTheSameInstanceOfflineMakeOneNextInstance`; idempotent replay, `replayingABatchTwiceEqualsApplyingItOnce`.
  - Mutation check: nine deliberate breakages (the base restart, relay logging, the exported base, the repeated hour, zone conversion, both `elapsed` rules, the zone nudge and the cap) each failed at least one new test.
  - `xcodegen generate && xcodebuild -scheme BackLog build`: BUILD SUCCEEDED. The header shows `plan(cap:)`, `plans(cap:)`, `snooze(taskId:minutes:)`, `diffFrom(previous:)`, `exportJson` and `importJson(text:)`.

---

### 1.9b Snooze without changing later reminders
**Depends on:** 1.9 · **Decisions:** D24 (changed), D7

**Build** `task.snoozed_until`, so that snoozing one reminder never changes a later one.

**Done when** snoozing a recurring task, by minutes, repeatedly or past midnight, leaves every later instance's reminder at its own time, in both repeat modes and for offset and absolute reminders.

**Notes:**
- **Schema version 3.** `2.sqm` adds `task.snoozed_until` and sets every `sync_state.pull_cursor` to NULL, as 1.3's notes ask for a new synced field. The registry now lists 17 task fields. The next schema change is `3.sqm`. The export format stays at version 1.
- **Where it applies.** `ReminderRepository.snooze` writes only that field, and does nothing on a task with no reminder. `ReminderPlanner.firesAt` takes the later of the reminder and the snooze. `Schedule` clears it when the reminder is set, moved or cleared, and for a next instance. This includes one that comes back after an undone completion.
- `TaskItem` doesn't carry the snooze, so the inspector (2.3) and detail screen (4.3) show the reminder as it was set. Add it there if you want "Snoozed until 09:10".
- **Evidence, 1 Dec 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :androidApp:assembleDebug :shared:verifySqlDelightMigration --rerun-tasks`: BUILD SUCCESSFUL. 270 tests on each of jvm, macosArm64 and the Android host, with 0 failures. `ReminderRepositoryTest` is now 22, `ReminderPlannerTest` 13 and `DatabaseSchemaTest` 6.
  - Done when: `snoozingARecurringTaskNeverChangesLaterReminders` (both modes, offset and absolute, three snooze patterns, three later instances each) and `aSnoozePastMidnightDoesntShiftTheNextReminderByADay`. Five deliberate breakages of the snooze rules each failed a test.
  - Migration: `DatabaseSchemaTest.version2MigratesWithItsData`. `2.sqm` also ran cleanly on a copy of the Mac app's version 2 database (`integrity_check` ok). It has not been run on the Android 12 emulator; the statements are a plain `ADD COLUMN` and an `UPDATE`.
  - `xcodegen generate && xcodebuild -scheme BackLog build`: BUILD SUCCEEDED.

---

### 1.10 Contexts and key:value fields: data and sync
**Depends on:** 1.9b · **Source:** [dogfood.md](dogfood.md) item 8 · **Decisions:** D31, D32, D34, D14, D15, D21

**Build**
- `3.sqm`: the `context`, `task_context` and `task_field` tables, with indexes for a task's links and fields and for a context's tasks. It also resets every `sync_state.pull_cursor` to NULL, as 1.3's notes ask for new synced fields.
- `FieldRegistry` entries for the three tables. Public models in `com.backlog.model` (`Context`, and fields as a key → value map on the task detail).
- Repository writes, each returning its inverse (D15):
  - create, rename and delete a context;
  - attach a context to a task and detach it, creating a missing context by name;
  - set and remove a field.
- The integrity rules:
  - names unique ignoring case, and never empty;
  - contexts and fields on top-level tasks only, with new `IndentRefusal` reasons.
- D14 repairs:
  - merge contexts with the same name;
  - tombstone links to deleted contexts;
  - promote a sub-task that has a live link or field.
- A next instance copies the completed task's contexts and fields (D21 ids).
- Queries:
  - a task's contexts and fields, for rows and detail;
  - contexts for the sidebar, with open counts;
  - a context's open tasks (D31's order);
  - context names for quick-add autocomplete.
- Export and import carry the new tables (D34).

**Done when** `./gradlew :shared:allTests :shared:testAndroidHostTest` is green, with tests for:
- every write and its undo;
- the same context created on two devices merging into one (a `SyncDevice` pair through `FakeWorker`), and a rename onto an existing name;
- the promotion and the indent refusal;
- a next instance's copied contexts and fields;
- export → import round-trip.

`3.sqm` also migrates a copy of the Mac app's database (`integrity_check` ok), and the migration is checked on the `BackLog_API_31` emulator's SQLite.

**Notes:**
- **Where things are.**

  | Item | Visibility | File |
  | --- | --- | --- |
  | `ContextRepository`: `contexts()`, `names()`, `contents(contextId)`, `create`, `rename(…, merge)`, `delete`, `attach`, `attachNamed`, `detach`; `LocalData.contexts` | public | `repo/ContextRepository.kt` |
  | `TaskRepository.setField`, `removeField` | public | `repo/TaskRepository.kt` |
  | `ContextItem`, `TaskField` | public | `model/Entities.kt` |
  | `ContextSummary`, `ContextContents`; `TaskSummary` and `TaskDetail` gained `contexts` and `fields` | public | `model/Views.kt` |
  | `Attached`, `ContextRenameResult` (`Renamed`, `NameTaken`), `IndentRefusal.HAS_CONTEXTS` / `HAS_FIELDS` | public | `repo/Results.kt` |
  | `TagIds` (the D31/D32 ids and name/key comparison), `TagRepairs` (pure) | internal | `sync/TagRepairs.kt` |
  | Next-instance copies (`copyTags`) | internal | `repo/Recurring.kt` |
  | Tag, sidebar and context-view queries | generated `ViewQueries` | `db/sql/View.sq` |
  | Reads inside writes; repair inputs | generated `RepoQueries`, `SyncQueries` | `db/sql/Repo.sq`, `db/sql/Sync.sq` |

- **Schema version 4.** `3.sqm` adds the three tables, partial indexes on `task_context(task_id)`, `task_context(context_id)` and `task_field(task_id)` (live rows), tombstone indexes for 6.1, and resets every `pull_cursor`. The next schema change is `4.sqm` (1.12). The registry lists the three tables after `list` and `task`, so `dump()`, export (D34) and sync pick them up with no other change. The Worker needed none: `tbl` is opaque to it.
- **Names and deviations from the Build list.**
  - The model is `ContextItem`, not `Context`, which would clash with `android.content.Context` in the Android app. Fields are a `List<TaskField>` sorted by key, not a map: a Swift dictionary loses the order, and keys compare ignoring case.
  - SQLDelight's generated row class for the `context` table is named `Context`. SKIE makes it unavailable in Swift, but Swift still finds it before an `NSViewRepresentable`'s inherited `Context` typealias, so the Mac app's three representables now write `NSViewRepresentableContext<Self>` (CLAUDE.md says so).
- **Rules as built.**
  - Names are trimmed, never empty, and unique by `trim().lowercase()` (`TagIds.contextName`; field keys use the same, `TagIds.fieldKey`). `create` throws on a taken name; the UI checks `contexts()` first. `rename` returns `NameTaken` unless `merge` is set; a merge keeps the lower id with the typed name, moves the other's links and tombstones it, as the repair would. `attachNamed` is quick-add's `@name`: the existing context or a new one, in one write.
  - Attaching, and setting a field that's new or was removed, write every field of the row, `deleted_at = null` included. Otherwise a device that never saw an earlier removal would add a row whose `deleted_at` loses to that removal (`anAddOnADeviceThatNeverSawAnEarlierRemovalWins`). A live field keeps its key's casing and changes only its value. A blank value removes the field.
  - Contexts and fields on a sub-task throw `IllegalStateException`. Indent checks, in order, `IS_SUBTASK`, `NOTHING_ABOVE`, `HAS_SUBTASKS`, `HAS_NOTES`, `HAS_REPEAT`, `HAS_CONTEXTS`, `HAS_FIELDS`. A link to a deleted context doesn't count.
  - Deleting a task or list leaves its links and fields, so a restore brings them back. Views only show live tasks.
- **D14 repairs (D31 refined, see decisions.md).** `TagRepairs` runs before the task repairs, once per repair:
  1. live, arrived contexts with the same name merge into the lowest id; the others get `deleted_at` = their own UUIDv7 time (0 for any other id), because a repair can't read the clock and still converge;
  2. a live link to a deleted context moves to the live context of the same name if there is one, else it's tombstoned with the context's `deleted_at`. This also rescues a link an offline device made to a context that was merged away meanwhile (`aLinkMadeOfflineToAContextMergedAwayMovesToTheSurvivor`).
  Then D14's promotion lifts a sub-task with a live link to a live context or a live field (`RepairTask.hasTags`). "Arrived" means `context.name` has a clock, a link's `task_id` and `context_id` do, and a field's `task_id` and `key` do.
- **Next instances (D21).** `copyTags` writes links and fields with ids from the instance's id. A new row writes only `task_id`, `context_id` / `key`, `value`, not `deleted_at`, so a second device's offline copy can't bring back a context or field removed from the shared instance; a tombstone from an undone completion is written in full. Contexts that are deleted and fields that are removed aren't copied.
- **Views.** `TaskSummary.contexts` / `fields` are filled by `listContents`, `today`, `planned` and `contents(contextId)`, and `TaskDetail` has them too (empty for a sub-task). Contexts sort by name ignoring case, then id; fields by key ignoring case. Every one of these views now listens to the three new tables (`Tables.ROWS`). The sidebar count and the context view take open, live, top-level tasks in live lists. `names()` is the autocomplete source.
- **For 1.11 / 2.8.** `createFromQuickAdd` doesn't attach contexts or set fields yet; when `ParseResult` carries them (1.11), add them to the same write: `attachNamed`'s logic for each `@name` and `setField`'s for each `key:value`, so one undo removes everything.
- **Swift.** `KotlinSendable.swift` declares `ContextRepository`, `ContextItem`, `TaskField`, `ContextSummary`, `ContextContents` and `Attached`. `IndentRefusal.message` covers the two new reasons. `TaskSummary`'s initializer now takes `contexts:` and `fields:` (Swift gets no default arguments).
- **Evidence, 11 Dec 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :shared:verifySqlDelightMigration :androidApp:assembleDebug`: BUILD SUCCESSFUL. 377 tests on jvm and the Android host and 379 on macosArm64 (two macOS-only), with 0 failures. The 33 new ones are `ContextRepositoryTest` 16, `ContextSyncTest` 8, `TagRepairsTest` 7 and `DatabaseSchemaTest` +2. `BackupTest` and `assertIntegrity` (used by every sync test) cover the new tables too.
  - The Done-when items map to these tests:
    - every write and its undo: `everyWriteIsUndoneByItsInverseAndRedoneByTheUndosInverse` (13 writes; rows that existed come back exactly, new link and field rows are tombstoned, and redo restores), `undoingACreateTombstonesTheNewRows`, `writesThatChangeNothingReturnAnEmptySetAndLogNothing`;
    - the same context on two devices: `theSameContextCreatedOnTwoDevicesMergesIntoOne` (paired with a secret, so sealed), and a rename onto an existing name: `aRenameOntoAnExistingNameMergesOnEveryDevice`, `aRenameMergeKeepsTheLowerIdWithTheNewName`;
    - promotion and indent refusal: `aSubTaskThatGainsAContextOrAFieldElsewhereIsPromoted`, `indentRefusesATaskWithAContextOrAFieldAndWritesNothing`;
    - next instances: `aNextInstanceGetsTheSameContextsAndFields`, `twoDevicesCompletingTheSameInstanceOfflineMakeOneSetOfChipsAndKeepARemoval`;
    - export and import: `BackupTest.exportWipeImportGivesTheSameDump` and the other round-trip tests, with contexts (live, renamed, deleted) and fields (live, removed) in `fill()`.
  - Mutation check: 12 deliberate breakages (promotion, both repair rules, the merge time, the copies' `deleted_at` rule, the copies themselves, both "write `deleted_at`" rules, the `HAS_FIELDS` refusal, the merge survivor, the registry entry, keeping a key's casing) each failed at least one test.
  - Migration: `DatabaseSchemaTest.version3MigratesWithItsData`. A copy of the Mac app's version 3 database (62 tasks, taken with `.backup`) migrated with `integrity_check` ok and the FTS check passing, `pushed_seq` kept and `pull_cursor` reset. On `BackLog_API_31` (SQLite 3.32.2), `3.sqm` ran on a version 3 database and the 12 new queries gave output identical to the host's sqlite3 3.51.2.
  - `xcodegen generate && xcodebuild -scheme BackLog test`: 128 tests passed.
  - `synctest/run.sh`: all 9 scenarios converged against a local `wrangler dev`.

---

### 1.11 Quick-add parser C: `+list`, `@context`, `key:value`
**Depends on:** 1.10 · **Spec:** Quick-add syntax (as changed by D30) · **Source:** [dogfood.md](dogfood.md) item 8 · **Decisions:** D30, D31, D32

**Build**
- The list sigil moves from `@` to `+` (D30): `+name`, `+"Name with spaces"` and `\+`. `+` followed by a digit isn't a token.
- `@name` and `@"Name with spaces"` give a context token: matched exactly against the known names, ignoring case, else marked as new. A result can carry several contexts.
- `key:value` units become fields (D32). Their tokens are removed from the title, and the last one wins.
- New `TokenKind`s for contexts and fields, so each UI can draw them as chips.
- Move the existing 295 cases from `@list` to `+list`, and update the spec's syntax table and examples in [Personal_Todo_App_Spec_v1.md](../../Personal_Todo_App_Spec_v1.md).

**Done when** the parser tests are green on all targets, with new cases for:
- a phone number and `C++` staying in the title, and `a@b.com` too;
- escaped and quoted sigils;
- an exact context versus a new one;
- several contexts in one input;
- a URL and a time not becoming fields;
- a repeated key;
- a mix of every token in one line.

**Notes:**
- **Where things are.** Package `com.backlog.parse` unless noted.

  | Item | Visibility | File |
  | --- | --- | --- |
  | `ContextMatch` (`Found`, `New`), tokens `ContextName` and `Field`, `TokenKind.CONTEXT` / `FIELD`; `QuickAddContext.contextNames`; `ParseResult.contexts` and `fields` | public | `QuickAdd.kt` |
  | `listAt` (now `+`), `contextAt`, `fieldAt`, `sigilName`, `matchContext`; `ContextPiece`, `FieldPiece` | internal | `Phrases.kt` |
  | `UnitShape.QUOTED_SIGIL` (was `QUOTED_LIST`) and `isSigil`: `+"…"` and `@"…"` are one unit | internal | `Units.kt` |
  | `slot`: which matches compete for "last one wins" | internal | `Parse.kt` |
  | `createFromQuickAdd` attaches contexts and sets fields; `fieldEdits` shared with `setField` | public / private | `repo/TaskRepository.kt` |
  | `named`, `attachNamedEdits`, `linkEdits`, moved out of `ContextRepository` so both repositories use them | internal | `repo/ContextRepository.kt` |

  A field is the existing model `TaskField(key, value)`, so Swift already knows the type.
- **Rules as built** (decisions.md has them as refinements of D30–D32):
  - `+name`: an unquoted name starts with a letter. Otherwise every `@list` rule carries over.
  - `@name`: unquoted, it's letters, digits, `_` and `-`, starting with a letter or a digit; quote anything else. It's matched exactly, ignoring case, against `contextNames`. Several per input. One typed twice is one context, and both tokens leave the title.
  - `key:value`: the D32 rule, plus no field for a one-letter key before `\` or `/` (drive paths). The value runs from the first colon to the next space. A repeated key keeps the last one and returns the earlier ones to the title, like any repeated kind.
  - **Last one wins, per slot.** `Parse.slot` gives every context its own slot, every field key one slot, and every other kind one slot. Matches in a slot compete and the last one wins, so the 1.7 rule is unchanged for the old kinds.
  - Nothing reserves a field key yet. A later token of the form `key:value` must come before `fieldAt` in `matchers`, or it must take more units, because the longest match wins.
- **`createFromQuickAdd`**, in the same write as the task, so one undo takes back everything, including a context it created:
  - Each context name is trimmed and de-duplicated ignoring case before any lookup. A context the write creates isn't in the database yet, so a second spelling would otherwise create a second one. The lookup runs at save time, so `New("errands")` attaches an "Errands" that arrived after the parse.
  - Fields with a blank key or value are skipped. A key given twice writes the same row twice, and the commit keeps the last edit.
- **Swift.**
  - `QuickAddContext(timeZone:dateOrder:listNames:contextNames:literalRanges:)`. Swift gets no default arguments.
  - `ParseResult`'s initializer takes `contexts:fields:` after `list:`.
  - `onEnum(of: token)` gains `.contextName` and `.field`, and `TokenKind` gains `.context` and `.field`.
  - No new `KotlinSendable.swift` lines were needed.
- **Mac changes, the minimum for 1.11.**
  - The Move to List popover (M) types `+`, and reads a leading `@` as `+`.
  - `QuickAddChip` has plain `.context` (indigo, `at`) and `.field` (brown, `tag`) chips.
  - The panel's placeholder and doc comments say `+finance`.
  - `AppSettings.quickAddContext` passes `contextNames: []`, so every context parses as `New`. Saving still attaches an existing one. **For 2.9:** feed `data.contexts.names()` in here, then the chip can say "new" only when it is.
  - The quick-add panel attaches contexts and fields from now on, but nothing on the Mac shows them until 2.9.
- **Not updated:** the installed copy in `/Applications`. 2.8 updates it.
- **Evidence, 11 Dec 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest`: BUILD SUCCESSFUL. 383 tests on jvm and the Android host and 385 on macosArm64, with 0 failures. The 6 new ones are `QuickAddTagsTest` 4 and `QuickAddCreateTest` 2.
  - The table now has **380 cases**: `PART_A_CASES` 166, `PART_B_CASES` 129 (both moved to `+list`) and `PART_C_CASES` 85. Every row now also checks `contexts` and `fields`, so no old row grows a stray context or field.
  - The Done-when items map to these `PART_C_CASES` groups and tests:
    - a phone number, `C++` and `a@b.com`: "`+` that isn't a list" and "`@` that isn't a context";
    - escaped and quoted sigils: "Escaped and quoted sigils";
    - an exact context versus a new one: "Exact contexts versus new ones";
    - several contexts: "Several contexts";
    - a URL and a time: "Not fields";
    - a repeated key: "A repeated key";
    - every token in one line: two rows, each checking all ten token kinds in order.
  - Also tested:
    - the spec's new example (`theSpecsExample`);
    - token ranges for contexts, fields and `+"…"`;
    - Backspace on a context chip and on a field chip;
    - the repository's single undo and redo (`contextsAndFieldsGoInTheSameWriteAndOneUndoRemovesThem`);
    - matching at save time (`contextNamesAreMatchedWhenTheTaskIsCreated`).
  - Fuzz: the 10,000 strings now include sigil, context and field fragments, with contexts on or off. New properties:
    - `contexts` equals the context tokens, de-duplicated;
    - `fields` equals the field tokens, with no key repeated;
    - no context is blank, and no field value is empty or starts with `//`.

    It runs in about 0.65 s on the JVM.
  - Mutation check: 14 deliberate breakages. 12 failed tests at once. The other two:
    - removing the context's first-character rule survived, until the `@-5` and `@_tmp` rows were added;
    - removing the repository's last-wins step for fields survived because the step was redundant (the commit already keeps the last edit), so it was deleted.
  - `xcodegen generate && xcodebuild -scheme BackLog test`: 129 tests passed, with `+` in the quick-add and popover tests, a new `contextsAndFieldsAreSavedWithTheTask`, and `@work` refused by the priority popover. `:androidApp:assembleDebug` and `:synctest:installDist` build; neither uses the parser.

---

### 1.12 Task statuses: data and sync
**Depends on:** 1.10 · **Source:** [dogfood.md](dogfood.md) item 9 · **Decisions:** D33, D34, D5, D14, D15

**Build**
- `4.sqm`:
  - the `status` and `list_status` tables, and the `task.status_id` column;
  - the nine seeds at HLC zero;
  - ONGOING and CANCELLED rows for every existing list, logged;
  - every `pull_cursor` reset to NULL.
- `FieldRegistry` entries, and public models: `Status`, its `StatusCategory`, and each list's status set.
- Repository writes, each with its inverse:
  - add, rename, reorder and delete a status;
  - change a list's set;
  - set a task's status.
  - Every write that touches `status_id` or `completed_at` writes both (D33).
- Completion goes through the same path: entering or leaving a closed category behaves exactly like `complete` and `uncomplete`, next instance included.
- The fallback (open → TODO, closed → DONE) on deletion, on removal from a list and on moving a task. A count query for the confirmation.
- The three D33 repairs. Indent clears the status.
- Export and import carry the new tables (D34).

**Done when** shared tests are green on all targets, with tests for:
- the NULL status reading as TODO or DONE;
- each transition between categories, including cancelling a recurring task;
- the fallback, closed tasks staying closed;
- concurrent status changes on two devices converging, with `status_id` and `completed_at` agreeing;
- each repair;
- seeds merging silently across devices;
- the migration on a copy of the Mac app's database and on API 31.

**Notes:**
- **Where things are.**

  | Item | Visibility | File |
  | --- | --- | --- |
  | `StatusRepository`: `statuses()`, `listStatuses(listId)`, `create`, `rename`, `reorder`, `delete`, `addToList`, `removeFromList`, `tasksUsing`, `tasksUsingInList`; `LocalData.statuses` | public | `repo/StatusRepository.kt` |
  | `TaskRepository.setStatus(taskId, statusId): Completion` | public | `repo/TaskRepository.kt` |
  | `TaskStatus` (`TODO_ID`, `DONE_ID`, `isBuiltIn`), `StatusCategory` (`isClosed`) | public | `model/Entities.kt`, `model/Values.kt` |
  | `TaskSummary.status`, `TaskDetail.status` and `.statuses`, `ListContents.statuses` | public | `model/Views.kt` |
  | `StatusIds`, `StatusSeeds`, `StatusRules` (shared by views and repairs), `StatusRepairs` (pure) | internal | `sync/StatusRules.kt` |
  | `StatusBook` (a view's statuses), `StatusBackfill`, `fallBack`, `fallBackOnMove` | internal | `repo/StatusRepository.kt` |
  | The pairing of `status_id` and `completed_at` | internal | `WriteScope.commit` in `repo/Store.kt` |
  | Status queries | generated `StatusQueries` | `db/sql/Status.sq` |

- **Schema version 5.** `4.sqm` adds `status`, `list_status` and `task.status_id`, indexes for a list's set (`list_status_by_list`) and a status's tasks (`task_by_status`), tombstone indexes, resets every `pull_cursor`, and sets `local_meta.status_backfill`. The next schema change is `5.sqm`.
- **Seeds and the backfill.** The nine statuses and the Inbox's ONGOING and CANCELLED rows are seeds at HLC zero (`Seeds.apply`), so a new install has them and a full push never sends them. SQL can't stamp HLCs, so the migration's writes for other lists happen in `LocalData.open` (`StatusBackfill`), once, through the change engine: `list_id` and `status_id` only, never `deleted_at`. A new database is created, not migrated, so it never sees the marker. The fixed ids are pinned in `theNineBuiltInsAreSeededInOrderAndEveryListStartsWithFour`, for example TODO = `2ca0f954-5d97-51e5-bb1c-98d5e2df3c43`.
- **Rules as built.** decisions.md has them under D33's 1.12 refinement. The short version:
  - TODO and DONE are stored as NULL.
  - On an existing task, `commit` writes `status_id` and `completed_at` together; creates and repairs don't.
  - `setStatus` into a closed category runs `completeTask` with the status, next instance included. Out of one, it reopens. Between two open or two closed ones, only the status changes, and the completion time stays.
  - The fallback is `status_id = NULL`. It happens on deleting a status, taking one off a list, `move`, `restore` and `indent`.
  - `uncomplete` on an open task now does nothing, whatever its status.
- **Views.** Every row view now listens to `status` and `list_status` too (`Tables.ROWS`). `StatusBook` judges each task with `StatusRules`, the same rules the repairs use. So a status that doesn't stand (deleted, off the list, wrong category, on a sub-task) shows as TODO or DONE until the repair writes it. `ListContents.statuses` has TODO and DONE plus the list's set, in the global order. Only those two means the list hides status UI. `TaskDetail.statuses` is empty for a sub-task.
- **Repairs.** `ChangeEngine.statusRepairs` runs after D14's task repairs, on the list, parent and tombstone each task ends up with. It waits while a status hasn't arrived (no `category` clock) or the task's list has no row. `FieldRegistry` now lists `status` and `list_status` before `task`, so a full push or an export sends a list's set before its tasks; `aFullPushPulledPartWayNeverFallsATaskBack` cuts a full push at every point. `assertIntegrity`, which every sync test uses, now checks D33 too (`assertStatusIntegrity`).
- **For 2.10 and 4.x.**
  - Offer `TaskDetail.statuses`, or `ListContents.statuses` for a key that cycles statuses.
  - Show a row's chip from `TaskSummary.status`.
  - Hide status UI when a list's set has only two statuses.
  - Ask `tasksUsing` or `tasksUsingInList` before a delete or a removal.
  - `setStatus` returns a `Completion`: closing a task can report open sub-tasks and a next instance, as completing does. Swift reaches the ids as `TaskStatus.companion.TODO_ID` (or `isBuiltIn`).
- **Swift.** `KotlinSendable.swift` declares `StatusRepository` and `TaskStatus`. `ListContents` and `TaskSummary` gained a parameter each, so `TaskListModel`'s reorder and `RowMoveTests` pass statuses.
- **Evidence, 12 Dec 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :shared:verifySqlDelightMigration :androidApp:assembleDebug`: BUILD SUCCESSFUL. 426 tests on jvm and the Android host and 428 on macosArm64, with 0 failures. The 37 new ones are `StatusRepositoryTest` 21, `StatusSyncTest` 13 and `DatabaseSchemaTest` +3. `BackupTest`'s `fill()` now has statuses (a renamed seed, a new one on a list, a removal, a deletion, and tasks in them), so every round-trip test covers D34's new tables.
  - The Done-when items map to these tests:
    - the NULL status: `aNullStatusReadsAsTodoWhileOpenAndDoneOnceClosed`;
    - each transition: `betweenOpenCategoriesOnlyTheStatusChangesButBothFieldsAreWritten`, `enteringAClosedCategoryCompletesTheTask`, `betweenClosedCategoriesTheCompletionTimeStays`, `leavingAClosedCategoryReopensTheTask`, `theCheckboxSetsDoneAndUncheckingSetsTodo`, `cancellingARecurringTaskCreatesItsNextInstanceAsTodo`;
    - the fallback, closed tasks staying closed: `deletingAStatusFallsItsTasksBackAndClosedOnesStayClosed`, `takingAStatusOffAListFallsBackOnlyThatListsTasks`, `movingATaskFallsItBackOnlyWhenTheNewListLacksItsStatus`, `restoringATaskWhoseStatusWentAwayFallsItBack`, `indentClearsTheStatusAndUndoPutsItBack`;
    - concurrent changes converging, the fields agreeing: `concurrentStatusChangesConvergeWithStatusAndCompletionAgreeing` (each order), `cancellingAndCompletingTheSameRecurringTaskOfflineMakeOneNextInstance`;
    - each repair: `anOlderBuildThatWritesOnlyCompletedAtIsRepaired`, `aStatusDeletedOnOneDeviceWhileTheOtherSetsItFallsBack`, `aStatusDeletedWhileTheOtherAddsItToAListAndUsesItFallsBack`, `aStatusTakenOffAListWhileTheOtherSetsItFallsBack`, `aTaskMovedToAListWithoutItsStatusWhileTheOtherSetsItFallsBack`, `aTaskIndentedOnOneDeviceWhileTheOtherSetsAStatusIsReset`, `repairsWaitForAStatusThatHasNotArrived`;
    - seeds merging silently: `seedsMergeSilentlyAndAreNeverPushed` (paired with a secret, so sealed);
    - every write and its undo: `everyStatusWriteIsUndoneByItsInverseAndRedoneByTheUndosInverse`.
  - Mutation check: 14 deliberate breaks, each failing at least one test. They were: no pairing; complete, uncomplete, indent and move each keeping the status; tasks before statuses in the registry; each of the four repair rules dropped; a recreated next instance keeping its status; deleting a status leaving its tasks; the backfill writing `deleted_at`; no Inbox seeds. The deleted-status rule survived at first, because deleting a status also takes it off every list. `aStatusDeletedWhileTheOtherAddsItToAListAndUsesItFallsBack` now covers it alone.
  - Migration: `version4MigratesWithItsDataAndAsksForTheBackfill` and `theMigrationWritesEachListsTwoStatusesAsLoggedChangesOnce`.
    - Mac app's database: a copy at version 4 (6 lists, 67 tasks, taken with `.backup`) was opened through `synctest device --db COPY dump`, the real open path. Afterwards it was at version 5, with `integrity_check` ok and the FTS check passing. `pushed_seq` stayed 439 and `pull_cursor` was reset. All 67 tasks were NULL, and the 5 non-Inbox lists got 10 logged `list_status` rows (20 changes). Reopening logged nothing more.
    - `BackLog_API_31` (SQLite 3.32.2): `4.sqm` ran on a version 4 database built from the migrations. It and the new queries gave output identical to the host's sqlite3 3.51.2, with `integrity_check` ok and the FTS check passing.
  - `xcodegen generate && xcodebuild -scheme BackLog test`: 153 tests passed.
  - `synctest/run.sh`: all 9 scenarios converged against a local `wrangler dev`.

---

### 1.13 Sorting: rules and timestamps
**Depends on:** 1.12, 5.13 · **Source:** [dogfood.md](dogfood.md) item 21 · **Decisions:** D46, D8, D10, D11, D21

**Build**
- `TaskSort` in `com.backlog.model`, next to `TaskFilter`: Manual, Created, Modified, Status changed, Title and Due date, each with its direction and default (D46), and a function that orders a `ListContents`' open and completed rows after the filter.
- The three times for each row, from synced data only (D46): Created from the UUIDv7 id or, for a next instance, its `series_id` field's HLC; Modified and Status changed from `field_clock`. Read them with the list's rows in one query, not one per task.
- Check that `series_id` is written once per next instance (undo, import, repairs, `RecurringTaskTest`'s paths). If anything rewrites it, add a synced `created_at` in `5.sqm` with a backfill through `local_meta` and `LocalData.open` (as `StatusBackfill`), and record the change in D46.
- Title order ignoring case and accents, in Kotlin, so the Mac and Android agree.

**Done when** shared tests are green on all targets, with tests for:
- each sort in both directions, ties by (`sort_key`, `id`), undated tasks last for Due date, and the Completed group;
- a next instance's Created, and a task whose status never changed;
- two `SyncDevice`s that edit a list and sync showing the same order under every sort, though their `updated_at`s differ.

**Notes:**
- **Where things are.**

  | Item | Visibility | File |
  | --- | --- | --- |
  | `SortBy` (label, default direction), `TaskSort` (`of`, `reversed`, `directionLabel`, `allowsDrag`, `encode`/`decode`), `TaskTimes`, `ListContents.sorted(sort)`, `ListContents.timesOf(id)` | public | `model/TaskSort.kt` |
  | `ListContents.times` (by task id, every live top-level task) | public | `model/Views.kt` |
  | `foldForSort` and its generated table | internal | `model/TaskSort.kt` |
  | `SortTimes` (stamps to times) | internal | `repo/SortTimes.kt` |
  | `sortStampsOfList` (one query per list, beside `tagsOfList`) | generated `ViewQueries` | `db/sql/View.sq` |
  | `uuidV7TimestampOrNull` | internal | `id/Uuids.kt` |

- **No schema change.** The check found nothing that rewrites `series_id` (D46's 1.13 refinement says why), so there's no `created_at` and the next schema change is still `5.sqm`, for 1.14.
- **The query.** `sortStampsOfList` returns (task, kind, stamp) rows: the newest and oldest of the task's own stamps (`sort_key` aside), `series_id`'s, the newer of `status_id` and `completed_at`, and the newest of its tag rows' stamps, tombstones included. The task parts use `field_clock`'s primary key. The tag part reads every `task_field` and `task_context` row once, because the indexes on `task_id` are partial (live rows only) and a removed tag counts. That's fine at a personal list's size; if it ever shows, a full index on `task_id` is the fix. Nothing in it is version-sensitive (`UNION ALL`, `GROUP BY`, a subquery in `FROM`), so it wasn't run on API 31.
- **For 5.20 and 5.21.**
  - Show `shown = contents.filtered(filter, days).sorted(sort)`. The filter's `shownCount` doesn't change with the sort.
  - Turn dragging off unless `sort.allowsDrag`. A new task gets its manual place at the end (the repositories already do that) and shows where the sort puts it.
  - Store `sort.encode()` next to the filter per list, and read it with `TaskSort.decode`, which takes anything unknown as Manual.
  - Use `SortBy.label` and `TaskSort.directionLabel` ("Newest first", "A–Z", "Soonest first"…) so both apps say the same thing. Picking a sort is `TaskSort.of(by)`, its default direction; picking it again can be `reversed()`.
  - Swift sees `ListContents.times` as a dictionary and `TaskTimes`' fields as `Int64`. No Swift code constructs `ListContents`; Android's previews and tests still compile through the parameter's default.
- **Evidence, 16 Dec 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :shared:verifySqlDelightMigration :androidApp:assembleDebug`: BUILD SUCCESSFUL. 478 tests on jvm and the Android host and 480 on macosArm64, 0 failures. The 16 new ones are `TaskSortTest` 10, `SortTimesTest` 5 and `SortSyncTest` 1.
  - The Done-when items map to these tests:
    - each sort in both directions: `eachDateSortGoesBothWaysAndDefaultsToNewestFirst`, `titleIgnoresCaseAndAccentsAndTiesGoByTheListsOrder`, `dueDateGoesByDayThenAllDayThenTimeWithUndatedTasksLastEitherWay`, `manualKeepsTheListsOrderAndIsTheDefault`; ties: `tiesGoByTheListsOrderInEitherDirection`; the Completed group: `theCompletedGroupIsSortedTooAndTheGroupsStayApart`; after the filter: `theSortOrdersWhatTheFilterKept`;
    - a next instance's Created: `aNextInstanceWasCreatedWhenItWasMadeAndItsSeriesIdIsStampedOnce`, which also completes, undoes, redoes, undoes, completes again and imports, and checks that `series_id` keeps one stamp and one logged change; a status that never changed: `aNewTaskWasCreatedModifiedAndStatusChangedWhenItWasMade`, `statusChangedFollowsTheStatusAndCompletionOnly`; what Modified counts: `modifiedCountsTheTasksFieldsContextsAndKeyValueFieldsButNotItsOrderOrSubtasks`;
    - two devices: `twoDevicesThatEditAListShowTheSameOrderUnderEverySort`. One device's clock runs 20 s fast, so every `updated_at` differs; both make the same next instance offline; they end with equal times and the same open and Completed order under all 12 sorts, and each sort gives a different order there.
  - Mutation check: counting `sort_key` in Modified, leaving out removed tags and letting the direction reverse ties each failed at least one test.
  - `xcodegen generate && xcodebuild -scheme BackLog -destination 'platform=macOS,arch=arm64' test`: 249 tests passed. No Swift change was needed.

---

### 1.14 Deleting completed tasks after a while: data and sweep
**Depends on:** 1.12 · **Source:** [dogfood.md](dogfood.md) item 26 · **Decisions:** D49, D14, D34

**Build**
- The next `.sqm` adds `list.clear_completed`; a `FieldRegistry` entry, the list model's field, and a repository write with its inverse.
- `sweepCompleted(now)`: tombstones each completed top-level task (and its sub-tasks) whose list's period has passed since `completed_at`, with `deleted_at = completed_at + period` (D49). A count query for the apps' confirmation.
- Export and import carry the field (D34).
- Decide whether a reopened-and-swept task needs a D14 repair, and record it in D49.

**Done when** shared tests are green on all targets, with tests for:
- each period's boundary (just before and just after), closed statuses, completed sub-tasks of an open task left alone, and a recurring task's next instance left alone;
- two `SyncDevice`s that both sweep the same task converging on the same `deleted_at`;
- the setting syncing, and an export round trip.

**Notes:**
- **Where things are.**

  | Item | Visibility | File |
  | --- | --- | --- |
  | `ClearCompleted` (`DAY`, `WEEK`, `MONTH`, `YEAR`; `token`, `periodMillis`, `fromTokenOrNull`) | public | `model/Values.kt` |
  | `TaskList.clearCompleted` (null = never) | public | `model/Entities.kt` |
  | `ListRepository.setClearCompleted(listId, period)`: `UndoSet`; `completedToClear(listId, period)`: `Int` | public | `repo/ListRepository.kt` |
  | `TaskRepository.sweepCompleted()`: `Int` | public | `repo/TaskRepository.kt` |
  | `liveListsClearingCompleted`, `completedTopLevelBefore` | generated `RepoQueries` | `db/sql/Repo.sq` |
  | `list.clear_completed` | migration | `db/sql/5.sqm` |

- **Schema version 6.** `5.sqm` adds `list.clear_completed` (TEXT, NULL) and resets every `pull_cursor`, as a new synced field does. No index: the sweep reads the few lists with a setting, then each one's top-level tasks through `task_by_list`. The next schema change is `6.sqm`.
- **Rules as built.** decisions.md has them under D49's 1.14 refinement. In short: a task goes at `completed_at` + period ≤ now, with `deleted_at` = `completed_at` + period; its live sub-tasks go with it, open ones too; completed sub-tasks of an open task stay; unknown tokens read as never; no repair for a task reopened on one device while another sweeps it.
- **Export and import** needed no code: `BackupFormat` walks `FieldRegistry`, so the field travels with the rest of `list` (D34).
- **Swift.** `TaskList` gained a parameter, and SKIE doesn't give Swift Kotlin's default arguments, so `PreviewData` and `FieldFragmentTests` pass `clearCompleted: nil`. Kotlin callers (Android's previews and tests) compile through the default.
- **Older tests that changed.** `LocalDatabaseTest` counts one more seeded `field_clock` row (the Inbox's new field), `ChangeEngineTest`'s dump line has `clear_completed=null`, and `theMigrationWritesEachListsTwoStatusesAsLoggedChangesOnce` now migrates its version 4 database to the current version, as the driver does, rather than to 5.
- **For 5.22.**
  - The menu's checkmark is `TaskList.clearCompleted` (from `lists()` or `ListContents.list`). Picking one is `setClearCompleted`, which returns an `UndoSet` like any list write.
  - Before turning it on or shortening it, ask `completedToClear(listId, newPeriod)`; confirm only when it's above 0. It counts top-level tasks, the way the Completed group does.
  - Call `sweepCompleted()` at launch, after each sync, at midnight (the date ticker) and in `AppContainer.syncInBackground()`, then re-plan reminders and refresh widgets there. It's cheap when no list has a setting: one query over `list`.
  - Swift reads `ClearCompleted` as an enum and `clearCompleted` as an optional; `sweepCompleted` returns `Int32`.
- **Evidence, 16 Dec 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :shared:verifySqlDelightMigration :androidApp:assembleDebug`: BUILD SUCCESSFUL. 493 tests on jvm and the Android host and 495 on macosArm64, 0 failures. The new ones are `ClearCompletedTest` 10, `ClearCompletedSyncTest` 3 and `DatabaseSchemaTest` +1 (`version5MigratesWithItsData`); `BackupTest`'s `fill()` now sets the field on one list and sets and clears it on another, so every round-trip test covers it.
  - The Done-when items map to these tests:
    - each period's boundary: `eachPeriodSweepsJustAfterItsTimeAndNotJustBefore` (each of the four, 1 ms before and at the period, the count with it), and `deletedAtIsTheCompletionPlusThePeriodHoweverLateTheSweepRuns`;
    - closed statuses: `closedStatusesCountAndOpenOnesDont` (CANCELLED goes, ONGOING stays);
    - completed sub-tasks of an open task: `completedSubtasksOfAnOpenTaskStay`; a swept task's sub-tasks: `aSweptTaskTakesAllItsSubtasksWithItAndRestoreBringsThemBack`;
    - a recurring task's next instance: `aRecurringTasksNextInstanceStays`;
    - two devices sweeping the same task: `twoDevicesThatBothSweepTheSameTaskWriteTheSameDeletedAt` (B's clock 20 s fast, sweeping a day after A; both end with `completed_at` + a day on the task and its sub-task, and equal dumps);
    - the setting syncing: `theSettingSyncsAndTurnsOffAgain` (paired with a secret, so sealed); an export round trip: `BackupTest` (`exportWipeImportGivesTheSameDump` also checks the field in the file and the copy);
    - also `theSettingIsReadWrittenAndUndone`, `onlyLiveListsWithASettingAreSwept`, `aSecondSweepChangesNothingAndLogsNothing`, `aSettingThisVersionDoesntKnowReadsAsNever`, and the repair decision, `aTaskReopenedOnOneDeviceWhileTheOtherSweepsItStaysDeleted`.
  - Mutation check: writing `deleted_at = now`, a strict `<` at the boundary, sweeping sub-tasks on their own, leaving a swept task's sub-tasks behind and dropping the `FieldRegistry` entry each failed at least one test.
  - Migration on a copy of the Mac app's database (version 5, 8 lists, 107 tasks, taken with `.backup`), opened through `synctest device --db COPY dump`, the real open path: afterwards it was at version 6, with `integrity_check` ok and the FTS check passing. Every list read NULL, `pushed_seq` stayed 621, `pull_cursor` was reset, and nothing was logged. `5.sqm` is one `ALTER TABLE … ADD COLUMN` and the new queries use nothing version-sensitive, so it wasn't run on API 31. The copy was deleted afterwards.
  - `xcodegen generate && xcodebuild -scheme BackLog -destination 'platform=macOS,arch=arm64' test`: 254 tests passed.
  - `synctest/run.sh`: all 9 scenarios converged against a local `wrangler dev`.
