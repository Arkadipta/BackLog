# Decisions and spec deltas

The [spec](../../Personal_Todo_App_Spec_v1.md) is still the main reference. This file records your answers to its open questions, plus the gaps that turned up while splitting it into tasks, each with the resolution the plan builds on. Where an entry here disagrees with the spec, the entry wins. Tasks cite entries by number. If an entry needs to change, change it before the session that depends on it, not during that session.

## Answers to the spec's open questions (20 Nov 2026)

| Question | Answer |
| --- | --- |
| Reminders on both devices, or per device? | Both, as the Features section already says. No per-device setting in v1 |
| Import from Microsoft To Do? | No; start fresh |
| macOS 14+ and Android 12+? | Assumed yes |
| End-to-end encryption in phase 3 or phase 6? | Phase 3, with sync and before Android (task 3.3). Cloudflare never stores a plaintext value |
| Kanban status values | v2; not in this plan. *Changed 11 Dec 2026:* statuses come into v1 as D33 (global, with a per-list subset). Kanban boards are still v2 |
| App name and bundle id | See D1 |

## Identity and tooling

**D1. App identity.** The name is BackLog. The Mac bundle id and the Android `applicationId` are both `com.backlog.app`, matching LifeLog's `com.lifelog.app`. Kotlin packages live under `com.backlog`, and Swift imports the shared framework as `BackLogCore`.

**D2. Pin Kotlin to what SKIE supports.** SKIE usually adds support for a new Kotlin release some time after that release ships. In 0.1, take the newest Kotlin version that SKIE's docs list as supported. Pin Kotlin, SKIE, SQLDelight, Ktor and the kotlinx libraries together in `gradle/libs.versions.toml` and upgrade them as a set. Swift Export stays off, as the spec says.

**D3. Generate the Xcode project.** `macApp/project.yml` (XcodeGen) is the source of truth and the generated `.xcodeproj` is gitignored. Sessions edit YAML and never `.pbxproj`. Build and test from the terminal with `xcodebuild`, so every Mac task can check its own work. Signing uses your Personal Team, with no notarisation (spec).

**D4. Toolchain paths.** `JAVA_HOME` points at Android Studio's JBR (path in the README) and `ANDROID_HOME` at `~/Library/Android/sdk`. Gradle runs only through `./gradlew`, and wrangler only through `npx` inside `worker/`. Task 0.1 writes these into CLAUDE.md.

## Data model and queries

**D5. One Inbox across devices.** If each device created its own Inbox with a UUIDv7 on first launch, the first sync would leave two Inboxes. Instead the Inbox gets a fixed id, `UUIDv5(NS_BACKLOG, "inbox")`. Each device seeds it with every field clock at HLC zero, so any real edit beats a seed and two seeds merge silently. Seeds aren't written to the change log. `NS_BACKLOG` is a namespace UUID created once in 1.1 and never changed.

**D6. Due times float.** `due_date` + `due_time` are wall-clock values: 09:00 means 09:00 wherever the device is (spec: "so 9:00 stays 9:00 if you travel"). `reminder_at` stays in UTC ms as the spec says. `time_zone` is set whenever `reminder_at` is set, not only when there's a `due_time`. The planner converts (`reminder_at`, `time_zone`) to a wall time, then to an instant in the device's current zone, so both platforms re-plan reminders on a time-zone change. Times that fall in a DST gap resolve forward, which is kotlinx-datetime's default, and they resolve the same way on every code path.

*Refined in 1.9:*
- When the device's zone reads the same wall time at `reminder_at`, the stored instant stands. Otherwise, in the hour that repeats when the clocks go back, a 10-minute snooze could resolve to an hour earlier.
- An offset reminder is planned from the due date and time, not from `reminder_at`, so a merge that took the two from different devices still rings at the right time. If the due date is missing, `reminder_at` is used as an absolute time.
- A missing or unknown `time_zone` makes `reminder_at` a fixed instant.

**D7. Reminder offsets get their own field (schema delta).** The spec allows a reminder "as an offset before the due time", but it stores only an absolute `reminder_at`, so an offset can't follow a rescheduled task. Add a new nullable column, `task.reminder_offset_min`:
- When it's set (`^30m`, or "30 min before" in the UI), the reminder follows the due time, or 09:00 on the due date for all-day tasks (the quick-add rule). The repository recomputes `reminder_at` whenever the due date or time changes.
- When it's null, `reminder_at` is absolute and stays put when the task is rescheduled.
- Either way, when a recurring task's next instance is created, its reminder moves by the same number of days as the due date and keeps its wall time.

*Refined in 1.4:*
- Clearing the due date clears an offset reminder, since there's nothing left for it to follow. An absolute reminder stays.
- `time_zone` is set while there's a due time or a reminder, and cleared when there's neither. Once set, it changes only when the reminder itself is set again, which takes the device's current zone. Otherwise, rescheduling on a trip would change the zone under an absolute reminder and move its D6 wall time.

**D8. Sort-key ties.** Two devices inserting at the same spot can generate equal fractional keys. Order by (`sort_key`, `id`) everywhere so every device still shows the same order.

**D9. Search index.** Android's built-in SQLite isn't guaranteed to include FTS5. In 1.2, check for FTS5 on an API 31 emulator and on macOS. If either lacks it, use FTS4, which both have. Record the outcome here.

**Outcome (1.2, 21 Nov 2026): FTS4.** Android 12 (API 31) ships SQLite 3.32.2 without FTS5: creating the FTS5 schema failed with `no such module: fts5`. macOS 27.2's system SQLite (3.54.0) and sqlite-jdbc (3.53.4) have both modules. `task_fts` is therefore an external-content FTS4 table over `task.title` + `task.notes_md`, using the `unicode61` tokenizer with `remove_diacritics=2` and prefix indexes for 2 and 3 characters. FTS4 has no `bm25()`, so 1.5 has to rank results itself, for example with `matchinfo()` or open-first ordering. If minSdk ever rises to a release whose SQLite has FTS5, a migration can switch.

*Ranking, as built in 1.5:* every typed word must match a word in the title or the notes as a prefix. Results are ordered:
1. open before completed;
2. title matches before notes-only matches;
3. more matched tokens first, counted from `offsets()`;
4. newest first, by id (UUIDv7), so every device shows the same order.

At most 100 hits are returned. Title highlights come from `offsets()`. The notes excerpt comes from `snippet()`, with U+0002/U+0003 as its markers, so markdown brackets in the notes stay unambiguous.

**D10. Today and Planned.** "Today" is the device's current local date. It's re-evaluated at midnight and on a time-zone change. Planned has five groups:
- Overdue: before today.
- Today.
- Tomorrow.
- This week: after tomorrow through the end of the current week, taking the first weekday from the system locale.
- Later.

Tasks without a date never appear in either view.

*Refined in 1.5:*
- Both views show open, live, top-level tasks only. Sub-tasks are a checklist and never appear, even if one has a due date. The repository still accepts a due date on a sub-task, so the inspector (2.3) and the detail screen (4.3) shouldn't offer one.
- Overdue goes by date only. A task due today at 08:00 is still in Today at 18:00.
- Within a group, the order is:
  1. due date;
  2. all-day tasks before timed ones, then by time;
  3. the sidebar's list order;
  4. the list's own (`sort_key`, `id`) order.
- A `due_date` that doesn't parse as a date counts as no date, so the task appears in neither view.
- "Today" means the date in the device's current zone, read by one shared ticker. It emits at local midnight and when the platform calls `timeChanged()`. It also re-checks every 5 minutes, which catches a missed signal or a laptop that slept through midnight.

## Sync and merge

**D11. HLC encoding.** An HLC is stored as one fixed-width string that sorts in clock order: `<wall ms, 13 digits, zero-padded>-<counter, 4 hex digits>-<device id>`. Comparing two strings compares wall time, then counter, then device id, which is the spec's tie-break, so the Worker can compare HLCs with a plain SQL `>`. If the counter overflows, the wall time goes up by 1 ms.

**D12. The change log is the outbox.** One append-only `change_log` table with a local autoincrement `seq` does the job of the spec's `outbox`. `sync_state` keeps two things per transport: the last local `seq` pushed and that transport's pull cursor. Syncthing and CalDAV can then join later without a second outbox. A push sends only the latest change per (table, row, field) since the cursor, and it keeps the earliest `base_hlc` of that run of edits (see D13). A row is pruned once every configured transport has pushed past it.

*Refined in 1.3:* the base restarts at any edit in the run whose `base_hlc` isn't the HLC of the edit just before it. That happens when a remote value landed between two local edits, for example a D13 merge, whose base is the winner it merged. With the earliest base, the other device would see a conflict with text it already has and copy it into the note a second time.

*Refined in 1.9:* the fields an import adds (D20) are also logged, with their own stamps and device ids. So a run is one device's edits, and the base also restarts at a change whose device differs from the one before it.

*Refined in 3.2:*
- A push collapses the outbox once and sends it in batches. `pushed_seq` moves only after the last batch, so no cursor lands inside a run.
- A transport seen for the first time, or told `resync_required`, pushes every field the device has, the pulled ones included (`pushed_seq = -1`). A pruned log therefore never costs a new transport anything.
- After a successful cycle, the log is pruned to the lowest `pushed_seq` in `sync_state`. With no transport configured, nothing is pruned.

**D13. Detecting notes conflicts.** The spec's rule ("if two devices edited `notes_md` since their last sync") needs a precise test, because the server keeps only the winning value.
- Every `notes_md` change carries `base_hlc`: the field's HLC just before the edit.
- A device may apply an incoming `notes_md` change that wins (it has the higher HLC) while its current value is its own edit and the incoming `base_hlc` differs from its current HLC. In that case the other device edited without seeing this device's text.
- Only that losing device acts. It writes the winning text, then the line `--- conflicting edit from <its device name>, <its edit time> ---`, then its own text. It saves this as a new local edit, with a new HLC and `base_hlc` set to the winner's HLC. The losing device is the only one sure to hold both texts.
- *Refined in 1.3:* after the line comes only the part of its own text that the winning text lacks: the lines not matched in a line-level longest common subsequence, with `…` between separate runs. Both texts usually share a base, and a second round of conflicts would otherwise copy that base, and the first conflict block inside it, into the note again. No line is lost: each one is in the winning text or in the new block. If nothing is missing (the loser only deleted lines, or cleared the notes), no block is written. The edit time is `YYYY-MM-DD HH:mm` in the device's zone. The device name comes from `local_meta.device_name`, and "another device" stands in until 3.5/4.5 set one.
- The winning device does nothing special; its edit stands.

**D14. Repair after merge.** Each device enforces the integrity rules locally, but concurrent edits can still break them once merged. After applying a remote batch, the change engine runs the repairs below and writes them as ordinary local changes. The repairs are deterministic, so two devices that make the same repair converge.
- A task whose parent has a parent (three levels) moves under its grandparent.
- A sub-task that has notes or a repeat rule is promoted to the top level, so nothing gets hidden.
- A sub-task whose `list_id` differs from its parent's takes the parent's.
- A live task in a deleted list moves to the Inbox, so deleting a list on one device while adding a task to it on the other doesn't lose the task.
- A live sub-task under a deleted parent is deleted with it.

*Refined in 1.3:*
- A parent cycle made by concurrent indents (A under B on one device, B under A on the other) is broken first: its member with the lowest id moves to the top level.
- The promotion runs before the deletion rule, so a sub-task with notes survives its parent's deletion. A cascaded delete uses the parent's `deleted_at`. A sub-task of a live parent follows the parent's list rather than going to the Inbox.
- The rules repeat until nothing changes, and only fields whose value differs are written. A rule never fires on a parent or list that hasn't arrived. A task counts as arrived once its `list_id` and `parent_id` clocks exist, so every create must write both.
- A transport that pulls several pages in one cycle (D17) applies them with `repair = false` and runs the repairs once at the end.

**D15. Undo writes inverse changes.** Every repository write returns the inverse change set, meaning the previous value of every field it touched. Undo applies that set as new local changes with new HLCs. History is never rewritten, so an undo syncs like any other edit. The Mac feeds these sets into `UndoManager`, and the Android snackbar uses the same call. Undoing the completion of a recurring task also deletes the next instance it created.

*Refined in 1.4:*
- A synced row is never removed, so the inverse of a create tombstones the new rows.
- Applying an undo returns the redo set.
- Applying an undo skips rows that no longer exist, then runs the D14 repairs. A remote edit made since the original write can make an old value break a rule, for example undoing an outdent after the task gained notes on the other device.
- Writes that change nothing return an empty set and log nothing.

**D16. Worker additions.** On top of the spec's `state` table, the Worker gets:
- A nullable `state.base_hlc` column, so pulls carry D13's base.
- A `meta` counter row to stamp `seq`. SQLite has no sequences, and only accepted changes get a new number.
- A table `devices(device_id, name, last_pull_seq, last_seen_at)`, updated on every request that carries an `X-BackLog-Device` header. Task 6.1 needs it.
- `GET /v1/ping` (authenticated), for the setup screen's "Test connection".
- A push response with a result for each change (`accepted`, `stale` or `clock_skew`) plus the highest `seq`.

*Refined in 3.1* (worker/API.md is the contract):
- `devices` is written only when the name or `last_pull_seq` changes, or `last_seen_at` is over an hour old, so `last_seen_at` is accurate to an hour. The name comes from an optional `X-BackLog-Device-Name` header, percent-encoded. `last_pull_seq` is the `since` of the device's latest pull: what it has applied.
- A pull whose `since` is above the highest `seq` ever handed out gets `409 resync_required`. That means the database was recreated; the client bootstraps from 0 and pushes everything again. 6.1 adds a second reason, `purged`, for a cursor behind a purge (D27).
- D1's "overloaded" errors map to `503` with `Retry-After: 10`, which clients treat like a network error (D17).
- With `DEV_MODE=1`, never set when deployed, `X-BackLog-Dev-Fail` forces D1's daily-limit error, for 3.4's forced 429.

**D17. Sync cycle.** Each cycle pulls every page and applies it, then pushes the change log in batches of 500, then advances the cursors. Only one cycle runs at a time on a device. Errors are handled like this:
- `clock_skew` result: the client takes the clock offset from the response's `Date` header, re-stamps the rejected changes and their `field_clock` rows with corrected HLCs, and retries once.
- HTTP 429: pushes and pulls stop until 00:00 UTC, and the sync dot turns amber.
- Network errors: retry with exponential backoff and jitter, never waiting longer than the platform's sync interval.

*Refined in 3.2:*
- The offset comes from `server_time` in every 200 response, compared with the device clock halfway through the request. A difference of 60 s or less counts as network delay and sets the offset to 0. The offset is kept across launches, and only HLC stamps use it.
- A re-stamp covers every field stamped past the server's limit (`server_time` + 5 min), under this device's id, imported changes included. The new stamps sit at that limit rather than at the corrected time, so they still beat a peer's stamp the server accepted from a clock up to 5 min fast.
- Each pulled page is applied and its cursor saved in one transaction. The D14 repairs run once after the last page, and a flag in `local_meta` carries an owed repair over a cycle that was cut short.
- A failed pull doesn't stop the push, unless it was a 401, `not_configured` or a 429.
- Backoff starts at 5 s, doubles per failed cycle up to the sync interval, and is half random. A refused token waits for a forced sync. Contract and decoding errors wait the full interval. A 429 waits for `retry_at`, even when forced.

**D18. Encryption keys (security fix).** The spec derives the AES key from the pairing secret. But that secret is also the bearer token stored as a Worker secret, so anyone with access to the Worker could derive the key. The plan does this instead:
- Pairing shares a random 256-bit master secret.
- HKDF-SHA256 derives two keys from it: the auth token (info `backlog/auth/v1`) and the data key (info `backlog/data/v1`).
- Only the auth token goes into `wrangler secret put AUTH_TOKEN`. The master secret never leaves your devices.
- Values are sealed with AES-GCM, using a random 96-bit nonce. The associated data is the rest of the change, `tbl/row_id/field/hlc/base_hlc`. So a ciphertext can't be moved into another field, and an old one can't be sent again under a newer stamp to undo a later edit. *(Changed 6 Dec 2026: it was `tbl/row_id/field`, which left that replay open to the server.)* The envelope is `e1.` + base64url(nonce ‖ ciphertext ‖ tag).
- `tbl`, `row_id`, `field`, `hlc`, `device_id` and `base_hlc` stay in plaintext, because the Worker needs the HLC to merge. They're authenticated, though: change any of them and the value won't open.

*Refined in 3.3:*
- HKDF has no salt (RFC 5869's HashLen zeros) and gives 32 bytes per key. The master secret is random, so a salt adds nothing.
- The master secret (the QR code's `k`, and what the `SecretStore` keeps under `sync.secret.v1`), the auth token and the envelope are all base64url without padding. The secret and the token are 43 characters.
- The associated data is `tbl/row_id/field/hlc/base_hlc` in UTF-8, with HLCs in D11's form and an empty last part when there's no base. The tag is 128 bits. `/` separates the parts unambiguously: `tbl` and `field` come from a fixed set, and the HLC alphabet has no `/`, so only `row_id` could hold one, and it's in the middle.
- Because the stamps are sealed in, a D17 re-stamp seals the value again under its new stamp. That happens anyway, because values are sealed at push time. A Syncthing reader (6.2) must open each line with the `hlc` and `base_hlc` written on that line.
- What a hostile server can still do: withhold or drop changes, or send an old value with its own old stamp, which then loses the merge. It can't read a value, forge one, or undo an edit.
- Opening fails closed, as a `CODEC` sync error, for anything but an intact `e1.` envelope sealed with this key for this field and these stamps. That covers a plaintext value, a newer envelope version, a damaged envelope, a value moved from another field, a changed `hlc` or `base_hlc`, another key and text that isn't UTF-8. Nothing on that page is applied and its cursor stays put. A device paired with another secret gets a 401 before it can push.
- Providers (cryptography-kotlin 0.6.0, `provider-optimal`): CryptoKit does AES-GCM and HKDF on macOS. The JDK provider does them on the JVM and Android, with GCM through JCA's `AES/GCM/NoPadding` and HKDF over JCA's HMAC, so Android doesn't need JDK 24's KDF API.

**D19. Pairing flow.** Mac Settings › Sync › Set up works like this:
1. The Mac generates the master secret.
2. It shows the derived auth token with a copy button, next to the exact `npx wrangler secret put AUTH_TOKEN` command to run.
3. You paste the Worker URL, and "Test" calls `/v1/ping`.
4. The secret is saved to the Keychain.
5. "Pair a phone" shows a QR code holding `backlog://pair?u=<worker url>&k=<master, base64url>`.

Later, the same QR code shares the key for Syncthing, with or without a URL.

*Refined in 3.5:*
- The secret is kept in the login keychain, not the data-protection keychain, which needs a provisioning profile the Personal Team build doesn't have.
- Setup can also start from a pairing link (`backlog://pair?u=…&k=…`), for re-pairing a Mac with a Worker that already has the secret's token. Then there's no token step.
- "Start Syncing" is enabled only after a successful Test of the address as typed.

**D20. Export and import.** An export is one versioned JSON file containing all lists and tasks, each with its field values and per-field HLCs. Import applies the file as remote changes through the change engine, so importing twice is harmless and an import never overwrites a newer edit. A "replace everything" restore isn't part of v1.

*Refined in 1.9:*
- Remote changes normally never reach `change_log` (D12), so data imported into a fresh install would never have been pushed. The other device would then have received only later edits to rows it had never seen. An import therefore logs what it applies.
- Deleted rows are exported too, and fields that were never written are left out.
- A notes field carries its `base_hlc` when the exporting device still has it, so D13 doesn't see a false conflict. Without it, the conflict rule keeps both texts, as it does for any unknown base.
- A file is refused whole if any part is malformed or its format is newer. Unknown tables and fields in a readable file are skipped.

## Recurrence and reminders

**D21. Ids of next instances (spec delta).** The spec's id, `UUIDv5(series_id + occurrence date)`, breaks for "repeat from completion". Two devices that complete the same instance offline on different days compute different dates, so the next instance is created twice. Use `UUIDv5(NS_BACKLOG, "next:" + id of the completed instance)` for both repeat modes. Copied sub-tasks need fixed ids too, `UUIDv5(NS_BACKLOG, "sub:" + next instance id + ":" + source sub-task id)`, or the checklist is duplicated. `series_id` is the id of the first instance.

*Refined in 1.6:*
- A new next instance writes only the fields that differ from their defaults, plus `list_id` and `parent_id`. So a second device that completes the same instance offline can't clear a delete or an edit made to the shared row in the meantime. From completion, the two devices' due dates differ, and the later edit wins field by field.
- If the next instance already exists and is live, completing again leaves it alone. If it's a tombstone (the completion was undone), it's written again in full and comes back open.
- From completion counts from the completion day in the device's zone. A plain rule adds the interval, and a month or year without the day gives its last day: 31 Jan + 1 month is 28 Feb. A rule with `BYDAY` or `BYMONTHDAY` takes its first date after the completion day. From due date counts from the due date, or from today if there's none, and never skips ahead past today.

**D22. COUNT.** Each new instance stores its rule with `COUNT` lowered by one, and an instance with `COUNT=1` has no successor. This needs no extra column. Ghost occurrences are computed from the current instance's rule.

*Refined in 1.6:* `COUNT` and `UNTIL` together are rejected, as RFC 5545 requires. `UNTIL` is kept as a date and is inclusive. A `DATE-TIME` value parses to its date and serializes back as a `DATE`, so 7.1 must write the value type that matches `DUE` (a floating date-time for timed tasks).

**D23. Month ends.** Follow RFC 5545:
- `BYMONTHDAY=31` skips months without a 31st.
- `BYDAY=5MO` skips months without a fifth Monday.
- A yearly rule on 29 Feb skips non-leap years.

Add `BYMONTHDAY=-1` (the last day of the month) to the supported subset, with a "Monthly on the last day" preset and the quick-add phrase `every month on last day`. Following the RFC keeps CalDAV exports exact in phase 7.

*Refined in 1.6:*
- A plain `FREQ=MONTHLY` or `FREQ=YEARLY` repeats on the due date's day and skips the same way: monthly from 31 Jan is 31 Mar. Only from-completion clamps to the month's end (D21).
- Weeks start on Monday, RFC 5545's default `WKST`. `WKST` itself isn't supported.
- Ordinals work only with `MONTHLY`. `BYMONTHDAY` works with `DAILY` and `MONTHLY`, and `YEARLY` takes neither part, because there's no `BYMONTH`. `BYDAY` with `BYMONTHDAY` picks the dates both match (Friday the 13th).

**D24. Snooze (schema delta; changed 1 Dec 2026).** A snooze never affects later reminders: a daily 09:00 reminder rings at 09:00 every day, however often one of them is snoozed. (The first version made a snooze an absolute `reminder_at`, which D7 then carried to every later instance.)
- Snooze sets a new nullable synced column, `task.snoozed_until`, to now plus the snooze time (UTC ms, a fixed instant). `reminder_at`, `reminder_offset_min` and `time_zone` stay as they were. It syncs like any edit, so both devices ring again at the new time.
- The reminder fires at its own time or at `snoozed_until`, whichever is later. A snooze only delays, so a reminder moved past it on a device that hadn't seen the snooze still rings at its new time.
- The next instance of a recurring task is never snoozed.
- Setting, clearing or moving the reminder ends the snooze. So does a new due date or time that moves an offset reminder. Completing leaves it, so undoing the completion restores it.

**D25. Notification cap on the Mac.** Apple limits how many local notifications an app can have pending (64 on iOS). Assume macOS has the same limit: schedule no more than the earliest 60 reminders in the 14-day window, and re-plan on every change, launch, wake and time-zone change.

**D26. Ghost occurrences.** Ghosts are display-only. In v1 they can't be dragged or completed, and they never ring. Only the real instance carries a reminder, as in MS To Do.

*Refined in 1.6:* ghosts are the instances that completing each one on its due date would create, so a from-completion series shows the dates it would have if kept up on time.

*Refined in 5.1 (calendar):*
- Ghosts are future occurrences, so none is drawn before today. An overdue daily task shows on its own date, and its ghosts start at today.
- An overdue task that repeats from completion can't be completed on its due date any more. Completing it today makes the next one, so its ghosts count from today.
- Ghosts come only from each series' current instance: its latest open one, by due date and then id. A series whose completion was undone has two open instances, but it isn't drawn twice.
- A day lists open tasks, then ghosts, then completed tasks (when shown), each in D10's order. Timed tasks are also sorted by time.
- Dragging (or Option+Left/Right) keeps the task's time. Only a drop on the week's timeline sets a time, and only a drop on the all-day band clears it.

*Refined in 5.2 (Android calendar):*
- A ghost still can't be moved or completed. A tap on one opens the task it repeats, and a long press says why it can't be moved.
- A drop on a day of the month grid keeps the time, as on the Mac's month. The phone has no week view, so it never sets or clears a time.

## Post-trial features (11 Dec 2026)

The Mac trial brought feature requests that move part of the spec's v2 (tags and a status field) into v1. [dogfood.md](dogfood.md) items 8–15 list them. Kanban boards, smart lists and My Day stay in v2.

**D30. Quick-add sigils.** `+name` picks the list, and `@name` attaches a context (D31). This replaces the spec's `@name` for lists.
- `+name` keeps every rule `@name` had: prefix match ignoring case, an exact match first, quoting for spaces (`+"Home admin"`), and the Mac's **Create list ⌘L** offer.
- `+` followed by a digit isn't a token, so a phone number such as `+919876543210` stays in the title.
- A token matches only at the start of a unit, after whitespace or at the start of the input, as before. So `a@b.com` and `C++` stay title text.
- A backslash escapes either sigil: `\+`, `\@`.
- Typing `@finance` out of habit now attaches a context called finance. The chip says "context", so it's visible before saving.

*Refined in 1.11:*
- An unquoted `+name` must start with a letter, not just a non-digit, so `++`, `+-5` and `+5` stay text too. After that letter, anything up to the next space is the name, as for `@list` before: `+work,` is the unknown list "work,".
- The Mac's Move to List popover (M) also reads a leading `@` as `+`, because it only picks lists.

**D31. Contexts (schema delta).**
- New synced tables:
  - `context(id, name, deleted_at)`, with UUIDv7 ids.
  - `task_context(id, task_id, context_id, deleted_at)`, one row per link, with the id `UUIDv5(NS_BACKLOG, "tc:" + task_id + ":" + context_id)`. Removing a link tombstones it, and adding it again clears `deleted_at`. So the same link made on two devices is one row.
- Names are unique ignoring case, keep the casing first typed, and can't be empty.
  - Two devices can create the same name offline. A D14 repair merges live contexts whose names match ignoring case: the lowest id survives, the others' links move to it and the others are tombstoned.
  - Renaming a context to another context's name asks first, then merges the same way.
  - Deleting a context tombstones it and its links. The repair tombstones a live link to a deleted context.
- Contexts belong to top-level tasks only, like notes:
  - Indent (Tab) is refused for a task with a live context or field (new refusal reasons).
  - The D14 promotion rule also lifts a sub-task with a live link or field to the top level.
- Quick-add: `@name` attaches the context whose name matches exactly, ignoring case, and creates it otherwise. Contexts don't prefix-match, unlike lists, so `@work` never attaches "workout" by accident. Autocomplete is a suggestion the user accepts, not a match.
- A context view shows that context's open, live, top-level tasks across all lists. Lists go in sidebar order, then each list's (`sort_key`, `id`) order, as in D10.
- The sidebar's Contexts section is sorted by name, ignoring case. It has no manual order.
- A recurring task's next instance gets the same contexts. The links' ids follow from the instance's fixed id, so D21 still holds.

*Refined in 1.10:*
- A live link to a deleted context moves to the live context with the same name, if there is one, instead of being tombstoned. That's how a merge moves links, and it also keeps a link that an offline device made to a context merged away meanwhile. With no such context, the link is tombstoned with the context's `deleted_at`.
- A context merged by the repair gets `deleted_at` = its id's UUIDv7 time, so both devices write the same value.
- Attaching a context, or setting a field that's new or removed, also writes `deleted_at = null`, so it beats an earlier removal on a device that never saw the row. A next instance's copies don't, as D21's refinement requires.
- The model type is `ContextItem`, because `Context` clashes with `android.content.Context`.

*Refined in 2.9 (Mac):*
- **C** opens a contexts popover on the selected task, beside D, R, E, P and M, and the palette has it as "Edit Contexts…". C was free, and it's the first letter.
- Autocomplete is a suggestion for the `@word` at the caret: the first existing context, in sidebar order, whose name starts with the typed text (ignoring case), unless a context has the typed name exactly. Tab or Return takes it, Escape hides it for that word, and typing on (a space included) keeps the text as typed. A name that needs quotes is written quoted. The inspector and the popover suggest the same way.
- A context view's add field gives the new task that context, in the same undo step as the task.
- Deleting a context in Settings counts the live top-level tasks in live lists that have it, completed ones included (`ContextSummary.taskCount`).

*Refined in 1.11 (quick-add):*
- An unquoted `@name` holds only letters, digits, `_` and `-`, and starts with a letter or a digit. So punctuation stuck to it (`@home,`), `@!`, `@-5` and `@phone:22` stay text. Quote anything else: `@"Deep work"`, `@"🏠"`. A quoted name is trimmed, and an empty one is text.
- The parser matches against `QuickAddContext.contextNames`, giving `ContextMatch.Found` (spelled as the context is) or `ContextMatch.New` (spelled as typed). The repository matches again when it saves, so a `New` name that exists by then attaches the existing context.
- A context typed twice, ignoring case, is attached once, spelled as first typed. Both tokens leave the title, unlike a repeated list or date, because both say the same thing.

**D32. key:value fields (schema delta).**
- New synced table `task_field(id, task_id, key, value, deleted_at)`, with the id `UUIDv5(NS_BACKLOG, "field:" + task_id + ":" + lowercase key)`. Removing a field tombstones it.
- Keys ignore case and keep the casing first typed. Values are non-empty strings, and clearing a value removes the field.
- Quick-add turns a unit of the form `key:value` into a field and removes it from the title:
  - the key is a letter, then letters, digits, `_` or `-`;
  - the value is one or more non-space characters;
  - there's no space on either side of the colon;
  - a value that starts with `//` (a URL) isn't a field. A time such as `10:30` isn't either, because a key can't start with a digit.
  - If a key repeats in one input, the last one wins.
- No existing quick-add token has the form `key:value`, so no key is reserved today. A later token of that form takes precedence over fields.
- `mailto:x` and similar become fields. Escape them with `\`, or quote them.
- Top-level tasks only (D31). A next instance copies them, as for contexts.

*Refined in 1.11:*
- The value is everything after the first colon, so `time:10:30` is the key `time` with the value `10:30`. Quotes in a value are kept (`key:"x"`); a value can't hold a space.
- A one-letter key before `\` or `/` is a drive letter, not a field: `C:\tmp` and `D:/backup` stay text. A key of two or more letters takes such a value (`path:/usr`).
- A repeated key works like every other repeated kind: the last one wins and the earlier ones go back into the title (`size:M size:L` gives the title `size:M` and the field size = L). Backspace on the winner makes the earlier one win.

**D33. Task statuses (schema delta).**
- Categories are fixed in code: Open, Active, Stalled, Closed-Done and Closed-Cancelled. Logic checks the category, never the name.
- New synced table `status(id, name, category, sort_key, deleted_at)`.
  - The nine seeds use fixed ids, `UUIDv5(NS_BACKLOG, "status:" + seed key)`, and are seeded at HLC zero, as the Inbox is (D5): TODO, PLANNING (Open); ONGOING, ALMOST (Active); WAITING, DELEGATED, BLOCKED (Stalled); DONE (Closed-Done); CANCELLED (Closed-Cancelled).
  - Every status can be renamed and reordered. Every status except TODO and DONE can be deleted.
  - A status's category is chosen when it's created and can't change afterwards, so an edit can't reopen or close many tasks at once.
- New synced table `list_status(id, list_id, status_id, deleted_at)`, with the id `UUIDv5(NS_BACKLOG, "ls:" + list_id + ":" + status_id)`. It holds the statuses a list uses besides TODO and DONE, which are implied.
  - A new list gets ONGOING and CANCELLED. The migration writes those rows for existing lists as ordinary logged changes, so a device that bootstraps later receives them.
  - A list whose set is only TODO and DONE hides all status UI.
- New synced column `task.status_id`.
  - NULL means TODO while `completed_at` is NULL, and DONE once it's set. Existing tasks therefore need no migration writes.
  - `completed_at` stays the source of truth for open versus closed, so every view, index and the reminder planner work unchanged.
  - Any write that changes either field writes both, in one write with one HLC sequence. Two devices that change a status concurrently then win or lose both fields together.
- Behaviour:
  - Entering a closed category does what completing does today: it sets `completed_at`, cancels reminders and creates a recurring task's next instance (cancelling included). Leaving a closed category does what uncompleting does.
  - The checkbox sets DONE, and unchecking sets TODO.
  - A next instance, and every new task, starts as TODO. Quick-add has no status syntax.
  - Sub-tasks have only the checkbox. Indent clears the task's status back to TODO or DONE (undoable).
- Fallback: when a task's status is deleted, removed from its list, or missing from the list it moves to, an open task becomes TODO and a closed task becomes DONE. A closed task never reopens on its own. The UI confirms removals and deletions with the number of tasks affected.
- D14 repairs, so concurrent edits converge:
  - A status whose category disagrees with `completed_at` (an older build wrote only one field) becomes TODO or DONE to match `completed_at`.
  - A task whose status is deleted, or not in its list's set, falls back as above.
  - A sub-task with a status other than TODO or DONE is reset.
- CalDAV (7.1): Open maps to `NEEDS-ACTION`, Active and Stalled to `IN-PROCESS`, Done to `COMPLETED` and Cancelled to `CANCELLED`.

*Refined in 1.12:*
- TODO and DONE are stored as NULL. The checkbox, setting TODO or DONE, the fallback and the repairs all write NULL. A TODO or DONE id stored by some other client stands only while its category agrees with `completed_at`.
- "Writes both" is a rule of the repositories' commit: on an existing task, a write that changes either field also writes the other, with its current value when the write doesn't give one, and the undo set carries both. Creates don't. Under D21 a next instance writes only fields that differ from their defaults, so it starts as TODO with no `status_id` stamp. Repairs write only `status_id`, so a repair can't stamp over a real completion or reopening.
- The migration's writes for existing lists: `4.sqm` sets `local_meta.status_backfill`, because SQL can't make HLCs. `LocalData.open` then writes, through the change engine, the `list_id` and `status_id` of ONGOING and CANCELLED for every list without those rows. It doesn't write `deleted_at`, so a device that migrates late can't undo a removal made elsewhere. The Inbox's two rows are seeds at HLC zero, like the Inbox itself, so a new install has them and never pushes them.
- A repair waits while the status hasn't arrived (its `category` has no clock) or the task's list has no row. A missing `list_status` row counts as "not in the set", which a concurrent move needs. To keep a half-delivered full push from tripping that, `FieldRegistry` lists `status` and `list_status` before `task`, so a full push and an export send a list's set before its tasks.
- Deleting a status also tombstones its `list_status` rows. It falls back live tasks only; restoring a deleted task falls it back if its status is gone or its list doesn't use it.
- Status names aren't unique; D33 doesn't ask for it.
- Unchecking an open task does nothing, whatever its status.
- The model is `TaskStatus`, because `Status` is the generated row class for the `status` table, which Swift would find first (as with `Context`).

*Refined in 2.10 (Mac):*
- **Row chips.** A row shows a chip only for a status other than TODO and DONE; the checkbox already says those. So a TODO + DONE list looks as it did, and in a list with statuses an untouched task has no chip. A task closed by a Cancelled status shows a cross in its checkbox, not a tick.
- **S and Shift+S** step to the next or previous status of the task's list, in its order, wrapping at either end. Neither key was taken in Main window keys, and S is the first letter. On a sub-task, or in a list that uses only TODO and DONE, they only say why. The Task menu and the palette have them as "Next Status: X" and "Previous Status: X".
- **Selection.** In a list, the task stays selected: a closed step opens the Completed group and the task moves there, so the next S goes on from it. Today, Planned and context views show only open tasks, so there a closed step moves the selection on, as Space does.
- **Order.** A new status goes at the end of its category: just after the last live status of the same or an earlier category (`StatusRepository.create`). Settings shows statuses grouped by category and reorders only within a group, so the global order, which S follows, stays grouped.
- **Confirmations.** Deleting a status always asks, with the number of tasks that fall back. Taking statuses off a list asks when the editor is saved, and only if some of the list's tasks have them.

*Refined in 4.2 (Android):*
- The chip follows the Mac's rule: only a status other than TODO and DONE shows one. Tapping it picks from the list's statuses. A task without a chip gets its first status from **Set status** in the row's menu, which lists with only TODO and DONE don't have.
- Closing a task that has open sub-tasks asks about them before anything is written, where the Mac completes the task first and then asks. One answer is one write and one Undo, and Back leaves the task open.

**D34. Export of the new tables.** The D20 format stays at version 1. `context`, `task_context`, `task_field`, `status` and `list_status` appear under `tables` like `list` and `task`, with per-field HLCs. So import stays merge-safe, and older readers skip what they don't know. There's no separate export with tasks nested inside contexts.

**D35. Dock icon.** Settings › General gets "Show in Dock: Always / While a window is open". The default is Always, which is how the app behaves now.
- With the second option, the app switches to `.accessory` when its last ordinary window closes, and back to `.regular` when one opens. Ordinary windows are the main window and Settings. The menu bar window and the quick-add panel don't count.
- Always hiding was rejected: an accessory app has no menu bar and no Cmd+Tab entry, and BackLog's commands live in its menus.
- *Refined in 2.11:* a window minimised to the Dock counts as open, so the icon stays.

**D36. No Android backup (12 Dec 2026).** Android's cloud backup and device-to-device transfer are off for the app (`allowBackup`, `data_extraction_rules.xml`).
- The database holds the device id, and two phones stamping edits with one id would break D11's ordering.
- A cloud backup would give Google the plaintext that D18 keeps from the Worker.
- A new phone gets its tasks by pairing (4.5), or from an export (D20).

**D37. Android reminders (12 Dec 2026).**
- At most the earliest 200 reminders in the 14-day window have alarms. Android allows an app 500.
- A reminder missed because the phone was off, or the app was force-stopped, is shown as soon as BackLog next runs. After a reboot that's right after the first unlock.
- Nothing rings between a reboot and the first unlock, because the database is encrypted until then. Ringing earlier would mean keeping titles where they can be read without unlocking.

**D38. When the phone syncs (12 Dec 2026).** The spec's triggers (a change while the app is open, opening the app, a job every 15 min) leave an open phone up to 15 minutes behind the Mac. Added:
- While BackLog is on the phone's screen it pulls every 30 s. The Mac does the same while it's the app in front; otherwise it keeps its 5 minutes. A pull with nothing new reads about 3 rows, so an hour open costs about 360 of the 250,000 rows a day that 5% allows.
- A change made in the background, such as a reminder's Complete, or not yet sent when the app is left, gets a one-off background job that runs as soon as the phone is online.
- On the phone, having had no connection doesn't delay the next try (D17's backoff). Nothing reaches the Worker while offline, and a phone loses its connection all the time. Every other failure still backs off, up to 15 min.
- A failure is told in a notification once it has lasted an hour, or a day for the kinds that tend to pass (no connection, a Worker error, the daily limit). It's told once until a sync works again.
- BackLog doesn't register `backlog://` links with Android. Any web page could then offer a link that pairs the phone with someone else's Worker.

**D39. Android capture paths (13 Dec 2026).**
- **An unknown `+list` in the widget's window.** The spec has the widget "file the task in the Inbox and flag it", written for a widget with no room to ask. The window is the sheet's editor, so it shows the same warning chip and Create list offer before saving. Enter without the offer files the task in the default list, as the Mac panel does (2.5), and the toast that confirms the save adds "No list starts with “x”". That message is the flag; no field or marker is stored on the task.
- **Confirming a save.** The window closes as it saves, so a toast says where the task went, with no Undo. The task is a tap away in the app.
- **Shared text.** A link goes in the notes. The title is the share's subject (Chrome sends the page's title), else the text around the link, else the link's host. Plain text without a link is the title, cut at a word after 120 characters, with all of it in the notes when it's longer or has several lines. The shared title is plain text and never read as quick-add, so a headline's "today" can't set a date; what's typed after it is read as usual.
- **The window closes whenever it's left,** except for speech input. Its text waits a minute, as the sheet's does.
- **The bar widget has a mic too,** which opens the window listening.

**D40. The list widget (13 Dec 2026).**
- It shows open top-level tasks only: a list's, or Today's overdue and today's (D10). Completed tasks never show.
- **A tick waits 3 s before it's written,** and shows done meanwhile, so a second tap takes it back with nothing written. A widget has no room for an Undo. It's a plain completion (DONE, D33), and like the notification's Complete it leaves open sub-tasks open, because a widget can't ask.
- Today's `+` makes the task due today unless the text gives a date, as Today's own button does.
- Widgets roll over at midnight even when BackLog isn't running, by an alarm that doesn't wake the phone.

**D41. Android redesign (13 Dec 2026).** Your handoff in [docs/design/android-redesign/](../design/android-redesign/HANDOFF.md) restyles Home, the task list, a new filter sheet and task details in Material 3 Expressive (material3 1.5.0, from the Compose BOM). Tasks 5.5–5.9 build it. Where the handoff and this entry disagree, this entry wins.
- **Colour.** Wallpaper colours stay the default, as the spec says. With them off, the app uses BackLog's own scheme: the handoff's dark scheme, and a light scheme made from the same seeds, because the handoff has none. Tiles, badges and pills use scheme roles (`primaryContainer`, `tertiaryContainer`, …), so they follow the wallpaper too.
- **Black theme.** Settings › Theme gets a "Black background" switch for OLED screens. In dark mode it makes the background and surface pure black, and lowers the surface-container steps so cards still stand out from the background. It works with either scheme. With Theme set to System, it applies only while the phone is dark.
- **List colours.** The eight synced names stay, as the spec says. The handoff's blue, green, pink and yellow are sky, mint, rose and amber. Coral, violet, slate and teal get pairs made the same way. Each name has an accent and a tonal container for light, dark and black. They belong to the list, so they don't follow the wallpaper. The calendar's dots and the list widget use the accent.
- **Contexts** use the handoff's purple pair on Android. The Mac keeps indigo.
- **Font.** Roboto Flex, bundled in `res/font` as a variable font, so it's there for the first frame and offline. It replaces the spec's system font on Android. Widgets keep the system font, because Glance offers only the system families.
- **Status checkbox.** There's one glyph per category: Open is a ring, Active a half-filled ring, Done a filled tick and Cancelled a cross (2.10). Stalled gets its own glyph in 5.5, but not a dashed ring, which marks a ghost (D26). The details screen's title checkbox uses the same glyphs; the mockup's plain ring there, on an Ongoing task, is a slip.
  - A long press on the checkbox opens the list's statuses, in lists that use more than TODO and DONE. A long press anywhere else on a row still opens its menu or starts a drag.
  - A row shows the status pill for any status other than TODO and DONE, Stalled ones included (D33's 4.2 refinement). The handoff mentions only Active.
- **Task list filter.** Options in the same group are alternatives (any one matches); options in different groups must all match. The filter is kept per list on the phone (`AppSettings`), not synced. It's on list screens only, not Today, Planned or context views.
  - The quick chips under the title are All plus the list's statuses other than TODO and DONE. They show and set the status part of the filter. The mockup's "Due soon" chip is dropped, because the sheet's Due group covers it.
  - *Refined in 5.8:*
    - **Due:** Overdue is open tasks due before today (a completed task is never overdue, as its row's chip says). Today is the due date alone. This week runs from today to the last day of D10's week, so it includes Today and Tomorrow but not the earlier, overdue days. No date has no due date.
    - The filter applies to both the open tasks and the Completed group. Choosing a closed status opens the Completed group.
    - "Show N tasks" counts the open tasks that match, plus the completed ones when a closed status is chosen: the rows the list then shows.
    - A status the list no longer uses, or a deleted context, drops out of the filter, and a group left empty is off.
    - The sheet edits a copy: Show applies it, dismissing the sheet changes nothing.
    - A quick chip chooses its status alone; tapping the only chosen one, or All, clears the status part.
    - The Context group shows the chosen contexts and up to 8 others: those the list's tasks carry, or those whose name contains the typed text.
    - Drag to reorder still works while a filter is on. A dropped task goes just after the row shown above it, so hidden rows keep their places.
  - *Home, refined in 5.9:*
    - The sync line uses the Mac's words ("Up to date", not the handoff's "Synced") and the spec's amber for a failure. It shows only once the phone is paired.
    - New context makes an empty context and opens it. A name that exists, ignoring case, opens that context (D31 keeps names unique).
    - Drag to reorder lists is off while Home's search has text; the long-press menu still works.
    - In landscape the header, tiles and toggle sit left of the pager.
- **Left out (your call, 13 Dec 2026):**
  - Sort in the task list's top bar. No sort exists: lists use manual order (spec), and the Mac has none.
  - Duplicate in task details' More menu. It needs a new shared write that copies contexts, fields and sub-tasks.

  Either can return later as its own task, for both platforms.
- **Screens the handoff doesn't cover.** Today, Planned, context views, search and the calendar's agenda take the new rows and groups (5.5, 5.7). Settings, the quick-add sheet and the dialogs get only the theme and the font.

**D42. Motion (14 Dec 2026, 5.4).** How the spec's Animated moments behave. Android built them first, and the Mac (5.3) follows the same timings and rules. The timings are in `Motion` (`androidApp/…/ui/common/Motion.kt`).
- **Complete.** The checkbox fills in the list's colour, then the tick (or a cancelled status's cross) draws itself, with a small bump on a spring: 340 ms in all, with the fill in the first half and the tick from 40 %. The strike-through sweeps left to right over 300 ms, starting 120 ms in, and the title greys. Unticking runs the same timeline back in 200 ms.
- **The row waits, not the write.** The task is saved on the tap, so Undo, sync and other screens see it at once. Only its row stays in place, drawn done, for 600 ms from the tap, then moves to the Completed group (or out of a view of open tasks) on a spring with no bounce. Ticking it again while it waits keeps it where it is, open. Only tasks closed from a row wait (its checkbox, a swipe, a closed status from its picker); a task closed anywhere else (another device, task details, a notification) moves at once.
- **All clear.** When the last open task on a list, Today, Planned or a context is closed from its row there, that screen's empty state is the "all clear" instead: a disc in the screen's colour, a tick drawing itself and eight rays that fade (900 ms), "All clear" and "Everything here is done.", with a confirm haptic. It shows once a day for each screen, counted on this device, never while a filter is on, and stays until the screen is left or gets a task.
- **Counts** roll: each number in a count slides out and the new one in, up for a bigger number and down for a smaller one, over 220 ms. The words around it stay still.
- **Quick-add** opens with a 120 ms scale from 0.96 and a fade; each chip pops in on a spring when its token is first recognised, and changes in place after that. *Refined in 8.2 (Android):* the app's sheet has no slide as it opens. Its card and scrim fade in, and the keyboard lifts the card.
- **Groups.** A segmented group's corners ease to each row's new place as rows join and leave it.
- **Remove animations** (Android's animator duration scale 0; Reduce Motion on the Mac): every moment above becomes a 150 ms crossfade, played even though the system makes other animations instant. A closed row fades out, then fades in at its new place. The calendar's new month fades in, and the drop target's glow fades. Changes of place and shape (neighbours sliding, corners, a lift) happen at once, and the sync dot doesn't pulse, since its colour already says it's syncing. Anything the app doesn't draw itself, such as navigation, sheets and menus, follows the system and is instant.
- **Haptics on Android:** a light tick for completing and a softer one for reopening, a long-press tick when a row lifts, a segment tick for each place a dragged row passes, a gesture-end tick when it's dropped, and a confirm for the all clear, besides 5.2's calendar ones.
- *Refined in 5.3 (the Mac):*
  - The timings are in `Motion` (`macApp/BackLog/Components/Motion.swift`), the same numbers.
  - A row waits when it's closed from the row or from the keys and Mark Done acting on the selected row (Space, ⌘↩, S's closed step). The selection moves to the next row at once, so the keys go on working while it waits. The menu bar's views wait too, each in its own place.
  - The calendar's chips change in place; the Mac calendar has no agenda list to wait in.
  - With Reduce Motion a table's rows never slide: sub-tasks and the Completed group open and close at once, and a closed row fades out, moves at once and fades in. A drag still draws its card, but the gap doesn't open.
  - The month slides with the weekday names still above it.
  - No haptics.
  - *(5.17)* The menu bar's window changes height in one step, never animated: at once when its list grows, and once the rows have moved out when it shrinks. Its sub-tasks unfold from their task's row and fold back up.

**D43. Mac redesign (14 Dec 2026).** Your handoff in [docs/design/mac-redesign/](../design/mac-redesign/HANDOFF.md) restyles the Mac's main window, inspector, a new filter popover and the quick-add panel in Liquid Glass, as a Mac sibling of the Android redesign (D41). Tasks 5.10–5.14 build it, before 5.3 animates it. Where the handoff and this entry disagree, this entry wins.
- **Platform (your call, 14 Dec 2026).** The deployment target goes from macOS 14 to 26, so the screens use the SDK's Liquid Glass APIs (`.glassEffect`, `GlassEffectContainer`, `.buttonStyle(.glass)` and `.glassProminent`) with no `#available` fallbacks. The app no longer runs on a Mac older than 26.
- **Colour.** The eight synced list colour names map to system colours: sky `.blue`, mint `.green`, rose `.pink`, amber `.yellow` (the handoff's four), and coral `.orange`, violet `.indigo`, slate `.gray`, teal `.teal`. Tinted fills use 0.2–0.28 opacity. Contexts become `.purple`, as on Android; this replaces D41's "the Mac keeps indigo", and is why violet lists take indigo. No hex outside the list colours.
- **Statuses.** D33's rules stand: a row shows a status chip only for a status other than TODO and DONE, and a list that uses only TODO and DONE shows no status UI (no status pop-up, quick chips or Status filter group, and no "Status" chip in quick-add). Glyphs are D41's, with Stalled's pause ring. Every status control works for any number of statuses.
- **Filter (your calls, 14 Dec 2026).** D41's filter and its 5.8 refinements apply on the Mac, on list screens only, as on Android. Today, Planned and context views have no Filter button.
  - `TaskFilter` moves from `androidApp` to `shared` (`com.backlog.model` or a sibling), with its tests, so both apps apply one set of rules.
  - Groups: Status (chips in a wrapping layout, the list's statuses in category order, multi-select), Priority (Any, Low, Medium, High, as the handoff draws it), Due (Android's Overdue, Today, This week, No date) and Context (search, chosen plus up to 8 others). Priority is new to the shared filter, so Android's sheet gets the group too, in 5.13.
  - The quick chips beside the title follow D41: All plus the list's statuses other than TODO and DONE. The handoff's "Due soon" is dropped; the Due group covers it.
  - The filter is kept per list on the Mac (UserDefaults, per profile), not synced. Active groups show as removable capsules next to the title, and the Filter toolbar button is filled with the accent colour.
- **Keys.** The existing keys stay: ⌘I for the inspector (the spec's, not the handoff's ⌥⌘I), N and Space in the list, S and ⇧S for statuses, ⌘1–⌘3, ⌘F and ⌘⌫. New menu keys: ⌘N for New Task, ⌘↩ for Complete (the inspector's Mark Done, which reopens a closed task) and ⇧⌘F for Filter. In the quick-add panel, ⇧↩ stays New Line and ⌘↩ stays Add and Show (2.5), which is the handoff's "Add & open" (your call, 14 Dec 2026); it now also opens the inspector on the task.
- **Sidebar.** Today and Planned become the two tiles. The Calendar row leaves the sidebar for the toolbar's Calendar button (⌘3 is unchanged), as Android opens it from Home's top bar. The sync line uses the Mac's words ("Up to date") and amber for a failure (5.9's refinement), not the handoff's "Synced" and red.
- **Left out**, as on Android (D41): the toolbar's Group/Sort button, and Duplicate in the inspector's "…" menu. Either can return later as its own task for both platforms.
- **Screens the handoff doesn't cover.** Search, the calendar, context views and the menu bar window take the new rows, chips and glyphs (5.10, 5.11). Settings and the palette are unchanged.
- *Refined in 5.10:*
  - Done and Cancelled glyphs are D41's filled discs, with the tick or cross cut out; rows draw them in the list's colour, the filter in the category's. Cancelled's category colour is red, as the handoff has it.
  - A tinted chip's text is lightened toward white in dark mode, as the mockup draws it. An Open status's chip is plain, as its colour is grey.
  - The priority chip shows quick-add's marks and the name ("!!! High"), not the handoff's "!! High": `!!` is Medium.
  - Quick-add's repeat token moves from purple to cyan, so purple means a context.
- *Refined in 5.11:*
  - A row's chips go in the handoff's table order (status, reminder, sub-tasks, contexts, due), with priority after the status and the repeat mark before the due date, as the Planned mockup draws them. The Inbox mockup's `@home` before `0/1` is taken as a slip.
  - Rows show a reminder chip, as Android does; a reminder at the due time is a bell in the due chip instead.
  - The selected row is drawn by the row, not the system: the table's highlight is turned off, since SwiftUI can't restyle it.
  - The toolbar's search is a plain field, not `.searchable`, so Up and Down still move through the results.
  - The sidebar gets New Context (with File › New Context…), as Android's Home has; a taken name opens that context.
- *Refined in 5.12:*
  - Each tile's popover has the field's quick-add words at the top, focused (D, R, E and P's), above the inspector's earlier editor for it, so a tile is set and cleared from the keyboard: type `fri 5pm` or `none`, Return.
  - Fields are added and edited as one `key:value` line, split at the first colon, as quick-add writes them; an existing field with its value emptied is removed (D32).
  - Notes are Edit or Preview, not side by side; the choice stays from task to task. Mark Done and ⌘↩ act as Space does in the list: on the selected row the selection moves on.
  - The inspector's menus have no keys of their own: ⌘⌫ and ⌘↩ are the menu bar's, which leave text fields their own meaning (quick-add's ⌘↩ is still Add and Show).
- *Refined in 5.13:*
  - `TaskFilter` is in `com.backlog.model`. Priority matches exactly (High is not "High or above"); null is Any. Android's Priority group is Low, Medium and High chips, one at a time, like its Due group.
  - The Mac's Due group is chips, not segments: five segments don't fit the 340 pt popover.
  - The quick chips are capsules, not the handoff's segmented picker, which can't hold 10+ statuses. They and the capsules sit right of the title when they fit, else under it, where the chips scroll sideways.
  - Every group that's on gets a capsule, Status included ("Status: 3 chosen" past two).
  - A task opened from search or quick-add that the filter hides stays selected in the inspector, and a notice says the filter hides its row. The filter isn't cleared.
- *Refined in 5.14:*
  - The handoff's `due:` isn't quick-add syntax (`due:fri` is a field named due, D32), and parsing doesn't change, so the panel's footer teaches `fri` for a date, and the add row's hint says `@context +list fri !high`.
  - Tokens are coloured text with no fill, in every quick-add field. Dates take the accent and priority orange, as their chips do.
  - The "Status:" chip shows in the panel and the menu bar, not the add rows, and names the list's TODO, which every new task starts as.
  - The footer has all nine hints; they take two lines at 680 pt, the keys right-aligned under the syntax.
- *Refined in 5.3:* the strike-through is drawn (to sweep), at the system's place and weight. A dragged row lifts as a card with the handoff's soft shadow, by a method added to the `List`'s table class (8.1; until then a subclass of each table, which crashed), since SwiftUI has no hook for the drag image.

## Second trial (15 Dec 2026)

Items 16–26 in [dogfood.md](dogfood.md), after a few days on both apps.

**D44. Undo after adding (Android).** Quick-add in the app no longer shows a snackbar after it saves: the new row is there to see, and deleting it puts it back. When the task lands somewhere the screen behind the sheet doesn't show (from Home, another list's `+name`, or the fallback list for an unknown `+name`), a short message without Undo says where it went. The quick-add window (widget, tile, share) keeps its toast, since it closes at once. Every other snackbar keeps its Undo: complete and cancel, reschedule, move, delete (task, sub-task, list, status, context), merge contexts and remove a field (your call). This is within the spec, which asks for the snackbar after complete, delete and move.

*Refined in 5.16:* each screen says which new tasks it shows. A list shows its own; a context's screen shows every task it adds, since each gets the context; Planned every dated task; Today those due today or before; the calendar those due in the selected day's month; Home none. The message is "Added “Swim” to Inbox", plus ", due Fri 27 Nov" when Today or the calendar doesn't show the task because of its date, plus ". No list starts with “travel”" for an unknown `+name`. A list's filter isn't counted: a new task its filter hides gets no message.

**D45. Editing a turned-back token (revised 16 Dec 2026, your call).** Backspace on a chip still turns it into plain title text, as one key. What happens to that text next changes. The rule: no parsing after a deletion, parsing again after typing.
- Deleting from it (Backspace, Delete, a cut) keeps the rest plain: its range shrinks with the text, and each further Backspace deletes one character. The range goes once it's empty.
- Typing a character other than whitespace in it or at its end lets the parser read the word again, whether or not you deleted from it first. So `+Persomal`, Backspace, three more to `+Perso`, then `n` gives a `+Personal` chip (5 keys); "+Personal", Backspace, deleting back to `+` and typing `Work` gives a `+Work` chip, and one more Backspace turns that back too; and `+Per`, Backspace, `sonal` is a `+Personal` chip.
- Whitespace typed at its end keeps it plain, so a word can stay in the title: `Email +Personal`, Backspace, ` about rent` stays text. (`\+Personal` still works too.) Punctuation isn't whitespace: `+work,` is the list "work," (D30).
- Replacing a selection that overlaps one drops it, as before.

*First version (15 Dec), replaced:* typing at the end of a turned-back word you hadn't deleted from kept it plain, so `+Per`, Backspace, `sonal` stayed text. That needed a "deleted from" mark on each range; the revised rule doesn't.

The rules (were `LiteralRanges.shift` on the Mac and `shifted` on Android) are in `shared` as `com.backlog.parse.LiteralRanges.edited`, and both apps call them. A shared title (Android's share target, 4.6) is plain text word by word (`LiteralRanges.words`), so typing on one word lets only that word be read. The parser's contract (D30, `QuickAddContext.literalRanges`) doesn't change.

**D46. Sorting a list (your calls, 15 Dec 2026).** This brings back the Sort button that D41 and D43 left out, and departs from the spec's manual-only order.
- Sorts: Manual (the default, the list's `sort_key` order), Created, Modified, Status changed, Title and Due date. Each but Manual has a direction; the newest first is the default for the three dates, A–Z for Title, the soonest first for Due date.
- On list screens only, like the filter, which it follows: the filter picks the rows, then the sort orders them. Today, Planned, context views, search and the calendar keep D10's order. The Completed group is sorted the same way. Sub-tasks stay in manual order.
- Kept per list on each device, next to the filter (`AppSettings.listFilters` on the Mac, the filter's settings on Android). Not synced.
- Every device must sort the same rows the same way, so the times come from synced data, never `updated_at`, which is local:
  - Created: the time in the task's UUIDv7 id. A next instance's id is a UUIDv5 (D21), so it uses the wall time of its `series_id` field's HLC, which is written once, when the instance is made. 1.13 checks that nothing writes it later (undo, import, repairs); if something does, it adds a synced `created_at` in `5.sqm` instead.
  - Modified: the newest HLC among the task's own fields, its `key:value` fields and its context links. A sub-task's edits don't count.
  - Status changed: the newer HLC of `status_id` and `completed_at`; a task whose status never changed uses Created.
  - Title: by title ignoring case and accents, compared in shared Kotlin so both platforms agree.
  - Due date: D10's order within a day (all-day before timed, then by time). Undated tasks go last in either direction.
  - Ties go by (`sort_key`, `id`), as D8.
- With any sort but Manual, rows can't be dragged to reorder, and a new task (the Mac's N, the add row) takes its place in manual order at the list's end and shows where the sort puts it. The Sort control says which sort is on, as the Filter button does.
- The rules sit next to `TaskFilter` in `com.backlog.model` (`TaskSort`), with their tests, as D43 did for the filter.

*Refined in 1.13:*
- **No `created_at`.** `series_id` is stamped only when a next instance is made. A commit skips a value that doesn't change, so completing again after an undo, which writes the tombstoned instance again in full, leaves its stamp alone. Undoing a create writes only `deleted_at`, repairs never write `series_id`, and an import applies stamps it already has as no-ops. Two devices that complete the same instance offline both stamp it; the later stamp wins on both, so they agree once synced. `5.sqm` stays free for 1.14.
- **Created** is the time in a UUIDv7 id, else the wall time of the `series_id` stamp, else the task's oldest stamp (a copied sub-task, whose id is a UUIDv5, that a repair promoted).
- **Modified** leaves out `sort_key`: inserting a task can give its neighbours new keys, and dragging isn't editing. A removed context or `key:value` field counts, as an edit to the task; renaming a context doesn't.
- **Status changed** is Created until `status_id` or `completed_at` is first written. A new task writes neither, nor does a next instance.
- Times are the stamps' wall times in ms. Ties, including two edits in the same millisecond, go by (`sort_key`, `id`) in the list's own order whichever the direction, so reversing a sort doesn't reverse equal rows.
- **Due date** reversed is the latest day first, and within a day timed tasks latest first, then all-day ones. Undated tasks stay last.
- **Title** compares a fold: lower case (Kotlin's invariant locale), the canonical decompositions of the Latin, Greek and Cyrillic blocks reduced to their base letter, combining marks dropped, and ß, æ, œ, ø, đ, ð, ł, ħ, ı, þ, ŀ and ŧ spelt out (`foldForSort`). The table is generated from Unicode 15's data, because common Kotlin has no normaliser. Digits compare as text, so "Task 10" comes before "Task 9".
- The setting is stored as `TaskSort.encode()`: `manual`, or `<sort>:asc` / `<sort>:desc`.

*Refined in 5.20 (Mac):*
- The Sort control is a toolbar menu beside Filter: the six sorts, then the sort's two directions. Which sort is on shows as a capsule beside the title, after the filter's ("Sort: Title, A–Z"), whose × goes back to Manual.
- "Rows can't be dragged" means task rows. Sub-tasks still drag within their checklist, since their manual order is what's shown.
- Every move by the list's order is off with it: ⌘↑/⌘↓ on a task, and Tab (Make Sub-task), which would put the task under the one above it in manual order, not the row above. Both say so in a notice.

*Refined in 5.21 (Android):*
- The Sort button sits between Filter and More (the handoff's place) and opens a menu: the six sorts, then the sort's two directions, as on the Mac. Which sort is on shows as a chip under the title ("Sort: Title, A–Z"); a tap on it goes back to Manual.
- Under a sort a long press on a row opens its menu, as under Home's search, and TalkBack's Move up and Move down are gone.

**D47. What rows show: sub-tasks on Android, notes and fields on both.**
- *Android sub-tasks.* A row whose task has sub-tasks can be expanded, wherever rows show the `2/5` chip: lists, Today, Planned, context views, search. The progress chip is the control, with a chevron that turns, since the checkbox has the row's left edge and the handoff has no chevron. Sub-task rows go under the task, indented to its title, with a checkbox and the title; ticking one works as in the task's details, and tapping one opens the parent's details. They can't be swiped or dragged in the list. Which tasks are open is kept per screen while the app runs, as on the Mac.
- *Notes and fields.* A row whose task has notes shows a notes mark (an icon chip, no text): Material Symbols `notes` on Android, SF Symbol `note.text` on the Mac. A task with `key:value` fields shows a chip with a tag icon and the number of fields. On the Mac the chip's help tag lists them, on Android TalkBack reads them. They go after the contexts, before the due date on the Mac (D43's order) and last on Android. Notes that are only white space don't count.

*Refined in 5.18 (Android sub-tasks):*
- **Search** isn't one of the screens: its rows are search hits, which have no `2/5` chip, and a hit can be a sub-task itself. The calendar's agenda is, since its rows are task rows with the chip; its ghosts don't expand.
- Sub-task rows are rows of the task's segmented group, after the task, so the group's corners follow them. A task lifted by a drag (to reorder, or onto a calendar day) hides its sub-tasks until it's dropped.
- "Per screen while the app runs": each list, Today, Planned, each context and the calendar keeps its own set, through a rotation and a visit elsewhere, until the process ends. Expanding a task on one screen doesn't expand it on another.
- Ticking a sub-task here shows no snackbar, as in the task's details. A closed task keeps its sub-tasks expanded under it in the Completed group.

*Refined in 5.19 (notes and fields):*
- **Order.** On the Mac: status, priority, reminder, sub-tasks, contexts, notes, fields, repeat, due. The menu bar's rows have no contexts, so the two follow the status there. On Android they come last, after the contexts, and wrap with the rest.
- **The chip and the mark.** The fields chip is the tag icon (SF Symbol `tag`, Material Symbols `sell`, as quick-add's field token) and the count. The Mac's help tag lists the fields one a line as `key: value`; VoiceOver and TalkBack say "Fields: ticket, BL-42; room, 4.12". The notes mark's help and spoken label are "Has notes". `TaskItem.hasNotes` (shared) decides, so white space alone counts the same on both.
- **A busy Mac row gives way.** A row with every chip could already be wider than the list before 5.19, and pushed the due chip out of view. Now the title gives way down to 120 pt (90 pt in the menu bar), and then the chips do, in steps: two contexts become one and a count, then the notes mark and fields go, then the reminder, contexts and repeat, then the priority and sub-task count, then the status. The due chip always stays. The inspector shows all of them. Android's chips wrap onto more lines, so they never drop.
- *(5.28)* In the menu bar's Today and Planned, the task's list name is one of the steps, shown whole or not at all: it goes after the repeat mark and before the priority. Beside the title as a plain text, it pushed rows past the window.
- **Search hits** don't get them: a hit already shows where its text matched in the notes, and has no fields (as 5.18 left search out).

**D48. Swipe to delete a completed task (Android).** On a completed task, a right-to-left swipe deletes it, with its sub-tasks, and the Undo snackbar (D44 keeps it). The action uses the error colours and the delete icon; an open task's left swipe stays Reschedule. It's on every screen whose rows swipe. A completed sub-task in the task's details doesn't swipe.

**D49. Deleting completed tasks after a while (schema delta).**
- A new synced field on `list`: `clear_completed` (`day`, `week`, `month`, `year`, or NULL for never, the default), in `5.sqm` or `6.sqm`, whichever is next when 1.14 runs (1.13 may take `5.sqm`). It joins the export with the rest of `list` (D34).
- A day is 24 hours, a week 7 days, a month 30 days and a year 365 days, counted from `completed_at`. Closed statuses count, since they set `completed_at` (D33).
- The sweep tombstones a completed top-level task, and its sub-tasks, once that time has passed. Completed sub-tasks of an open task stay: they're its checklist. Next instances of a recurring task are unaffected, because they're open.
- Every device sweeps: when it opens the database, after each sync, at midnight with the date ticker (D10), and in Android's background sync. The `deleted_at` it writes is `completed_at` plus the period, not the time of the sweep, so two devices that sweep the same task write the same value.
- A task reopened on one device while another sweeps it can end up deleted and open after a merge. That's acceptable: it was old and done on the device that swept it. 1.14 says whether a repair is needed.
- No Undo snackbar, since the sweep runs on its own. Turning the setting on asks first, with the number of completed tasks it would delete now.
- The setting is in each app's list menu (the Mac's sidebar context menu for a list, Android's More menu in a list's top bar), as "Delete completed tasks: Never, After a day, After a week, After a month, After a year".

*Refined in 1.14:*
- **Schema.** `5.sqm` adds `list.clear_completed`, a text token (`day`, `week`, `month`, `year`) or NULL. A token this version doesn't know reads as never, so a newer device's setting can't make an older one delete. The Inbox can have it too. Its seed stamps the field at HLC zero, like its other fields. The next schema change is `6.sqm`.
- **When a task goes.** A task goes once `completed_at` + the period ≤ now, so at exactly the period it goes, and 1 ms before it stays. `deleted_at` is `completed_at` + the period whenever the sweep runs, so it's never in the future, and a sweep that runs weeks late writes the same value as a punctual one.
- **What goes.** Every live sub-task of a swept task goes with it, open ones too, with the parent's `deleted_at`, so `restore` brings them back together. Completed sub-tasks of an open task stay. Only live lists are swept: a deleted list's tasks already carry the list's deletion.
- **The sweep** is `TaskRepository.sweepCompleted()`, with no argument: it reads the data's clock, as every write does, so tests that move the clock move it. It's one write, returns the number of top-level tasks it deleted, and has no undo. A second sweep finds nothing and logs nothing. The confirmation's count, `ListRepository.completedToClear(listId, period)`, counts the same top-level tasks under a period not yet saved.
- **Who runs it.** Shared code doesn't run it by itself, on open or after a sync: the apps do, at the times above (5.22), because Android must re-plan reminders and refresh widgets afterwards.
- **No repair for a reopened-and-swept task.** A task reopened on one device while another sweeps it stays deleted and open after the merge, on both devices. A repair can't tell it from an open task the user deleted, because its `completed_at` is now NULL, and bringing back deleted open tasks would undo real deletions. Nothing else breaks: no D14 rule looks at a tombstone's completion, it's never swept again, and a sub-task added to it meanwhile is deleted with it by D14's rule. `aTaskReopenedOnOneDeviceWhileTheOtherSweepsItStaysDeleted` pins this.

*Refined in 5.22 (the apps):*
- **Asking.** Any choice but Never asks when it would delete completed tasks now (`completedToClear` above 0), with their number, whether it turns the setting on, shortens it, or finds tasks an earlier sweep hasn't reached. Never, and a choice that deletes nothing, save at once.
- **When it sweeps,** beyond D49's list: once a choice is saved, so the tasks the confirmation counted go at once, even unpaired; after every sync cycle that ran, failed ones included; and on Android with the daily alarm, since its process is rarely alive at midnight. "When it opens the database" and "at midnight" are one trigger in each app: the date Flow, which emits when collected and on each new day.
- **Undo.** Android shows no snackbar for the choice. The Mac puts it on Edit › Undo like any list edit; that brings the setting back, not the tasks the sweep deleted.
- **Words.** Android: "Delete completed tasks" › Never, After a day, After a week, After a month, After a year. The Mac's menu is in title case: "Delete Completed Tasks" › "After a Day".

## Widget redesign (16 Dec 2026)

**D50. Android widget redesign.** Your handoff in [docs/design/widget-redesign/](../design/widget-redesign/HANDOFF.md) restyles the list widget and the two quick-add widgets in the redesign's look (D41), and adds a fourth widget: Today and Planned counts with a new-task button. Tasks 5.23 and 5.24 build them. Where the handoff and this entry disagree, this entry wins.
- **Colour (your call, 16 Dec 2026).** The widgets follow the app's Wallpaper colours setting. With it on (the default), they use the wallpaper's scheme, as they do now. With it off, they use BackLog's own light and dark schemes (D41), which the handoff's screenshots show. Changing the setting redraws placed widgets.
  - Light or dark follows the phone, not the app's Theme setting.
  - The Black background doesn't apply: a widget sits on the wallpaper, not in the app's window.
  - List badges and status glyphs use the list's accent and container (D41), which don't follow the wallpaper.
- **Android 12 and later only.** minSdk is 31, so the handoff's Android 8–11 fallbacks don't apply.
  - The outer corners use `system_app_widget_background_radius`.
  - Shapes with uneven corners (the grouped rows, the joined buttons, the cookie) are shape and vector drawables, tinted with the scheme's colours.
- **Status glyphs replace Glance's `CheckBox`.** The widget draws vector drawables of `StatusCheckbox`'s five categories in the list's accent. That also removes 4.7's pitfall of a checkbox refusing theme colours.
  - Tapping a glyph completes the task as D40 says: a 3 s wait, a plain DONE, and open sub-tasks stay open, whatever its status was.
  - While it waits, the row shows Done's glyph and a struck title, and a second tap takes it back.
  - TalkBack reads the glyph as the app's checkbox ("Not done", "Done"), not as an image.
- **One tag per row (your call, 16 Dec 2026).** A row shows the first of these that applies:
  1. the overdue date, in red ("14 Dec", "14 Dec · 1:00 pm");
  2. "Today" in primary, with the time if there is one;
  3. a future date, neutral, worded as the app's due chip words it ("Tomorrow", "Fri · 5:00 pm");
  4. sub-task progress, "0/1" with the checklist icon.

  On the Today widget, today's tag is only the time, and an untimed task due today has no date tag. Rows no longer show their list name.
- **Header.** The list badge, the name, and "N open · M overdue", with the overdue part in the error colour and left out at 0. Then the `+`, which opens quick-add as it does now: the list preset, due today on Today. Tapping the badge or name still opens the list in the app.
- **Planned, a third choice** (the handoff's addition). The configuration screen offers Today, Planned, then the lists.
  - Planned shows what the app's Planned shows (open dated tasks, overdue first), as one list in the same order.
  - Its `+` opens quick-add with no preset, as Planned's own button does.
- **Sizes.** The list widget switches between three layouts with `SizeMode.Responsive`: compact (2×2), medium (4×2: the header and two rows) and large (4×3 and up: the header and a scrolling list).
  - Sizes between them take the nearest layout that fits. 5.23 chooses the breakpoints in dp and lists them in its Notes.
  - A narrow, tall widget uses the compact layout with as many rows as fit, then "+N more".
  - In the compact layout, a row's glyph completes the task, through a touch area larger than the 16 dp glyph, and its title opens the task.
  - An empty list or Today shows the single "All clear" row. The not-set-up and deleted-list notices stay.
- **Quick-add hint.** The bar's hint is `@context +list fri`, not the handoff's `@context +list due:`. Quick-add has no `due:` word, and `due:fri` would make a field (5.14).
- **Placed widgets keep working.** The new-task 1×1 and the quick-add bar keep their receivers and provider files, so placed widgets take the new look instead of disappearing. The new widget gets its own receiver.
- **Smart lists (new, 4×1).**
  - Its counts are Home's tiles': `todayCount()` and Planned's tasks.
  - Today and Planned open those screens in the app; `+` opens quick-add with no preset.
  - It refreshes as the list widgets do (`ListWidgets`, the midnight alarm and the background paths' `refresh()`), since it shows data from the database.
- **Previews.** Each widget gets a generated preview (`providePreview`) on Android 15 and later. The XML `previewLayout` stays for Android 12–14. Every widget and size also has a Glance `@Preview`.
- **Unchanged:** D40, reconfiguring from the widget, the midnight rollover, the quick-add window and its taps (list preset, Today's due today, the bar's mic), and the system font (D41).
- *Refined in 5.23:*
  - **TalkBack** reads a glyph as "<title>, not checked, checkbox" (or "checked"), not the app's "Not done" and "Done": Glance can't set a state description, and it puts a checkbox's content description on a wrapper that TalkBack doesn't focus. So the glyph's checkbox carries the title as its own text, drawn clear.
  - **"N open"** is left out at 0, where the "All clear" row says it. The compact header gives the count alone, as the handoff draws it.
  - **"Today" tags** use the app's Today chip colours (primaryContainer and onPrimaryContainer), as "primary" in the handoff is read.
  - **Wallpaper colours on:** the surfaces (background, rows, neutral tags) are Android 14's surface containers, and on Android 12 and 13, which have none, the nearest tones of the wallpaper's neutral palettes. Overdue tags keep the error colours in both schemes.
- *Refined in 5.24:*
  - **Smart lists' counts** come from the database, as Home's do, so a task ticked in a list widget leaves them when it's written, 3 s later, not at the tap.
  - **TalkBack** reads its buttons as Home's tiles: "Today, 2 tasks", "Planned, 5 tasks", and "New task".
  - **Narrower than a phone's 4×1** (under 330 dp, such as 3×1) it leaves the icons out, so the counts and names keep their room. It resizes across only.
  - **The 1×1** fills its cell's shorter side with the cookie; the handoff's 88 dp is about a phone's cell.

## Device calendar events (17 Dec 2026)

**D51. Read-only device calendar events (spec delta).** Each app shows the events in its own OS calendars beside the tasks. Tasks 5.25–5.27 build it.
- **Spec delta.** The spec's calendar view is "tasks only" (Overview's table, and the Features heading). It now shows events too, read-only. Today gets a Schedule strip, Settings gets a calendar picker on each device, the Mac gets the Calendars entitlement and Android the `READ_CALENDAR` permission. Nothing else in the spec changes.
- **Source.** Each app reads its own OS's calendars live, with no OAuth and no login:
  - Android: `CalendarContract.Instances`, after asking for `READ_CALENDAR` at runtime.
  - Mac: EventKit (`EKEventStore.requestFullAccessToEvents`), with the sandbox entitlement `com.apple.security.personal-information.calendars` and an `NSCalendarsFullAccessUsageDescription`.
  - Accounts the user adds to the OS (iCloud, Google, Exchange, a CalDAV server) come along with no work in BackLog.
- **Never stored, never synced.** Events don't enter the database, the change log, the export (D20), the Worker or encryption (D18). There's no schema change and no `.sqm`. The phone and the Mac can show different events on the same day, and that's fine. `synctest` doesn't change.
- **No recurrence.** Both OS APIs return each occurrence of a repeating event. The recurrence engine (1.6) isn't involved, and events never have ghosts (D26).
- **Time.** A timed event is a fixed instant, unlike a task's floating time (D6). It's shown in the device's current zone, and laid out again when the zone changes (the same signals that call `timeChanged()`, D10). An all-day event is a run of dates, as the OS gives it. It never moves between days when the zone changes.
  - A multi-day event shows on each day it covers. A timed event that ends exactly at midnight doesn't cover the next day. One with no length covers the day it starts.
- **Read-only, like ghosts (D26).** An event can't be dragged, completed, rescheduled, edited or given a reminder. It has no checkbox and is never selected:
  - in the Mac calendar, J and K step over events, and the keys that act on the selected task (Space, D, R, E, P, M, C, S, ⌘⌫, Option+Left/Right) never reach one;
  - a drag can't start on one;
  - a drop on a day that has events reschedules onto that day as before.
- **Looks.** An event is drawn in its calendar's colour, with a coloured bar and no checkbox, so it never looks like a task or a ghost. The colour comes from the OS at run time. That's the one exception to D43's "no hex", and it's never a constant in code.
- **Where events show:**
  - **Calendar view, both apps:** every event from the chosen calendars.
    - In a day's list (the Mac's all-day band, Android's agenda), events come before the tasks, as Today's strip sits above its tasks.
    - In the Mac's month cells, tasks come first: a cell shows only what fits, and "n more" should hide events before tasks.
    - In the Mac's week, timed events sit on the timeline at their real length, beside timed tasks' 30-minute blocks.
  - **Today, both apps:** a compact Schedule strip above Overdue and Today, with today's all-day events, then today's timed events by start time. A timed event stays for the rest of the day once it has ended, faded; the "Hide events that have ended" setting drops it instead. The strip is hidden when it has nothing to show. It isn't in Planned, context views, lists, search or the filter.
  - **Nowhere else.** Events never count anywhere: not Today's badge or tile, `todayCount()`, the menu bar's count, the widgets, the D42 all clear, or a list's counts. Today with events and no tasks shows the all clear or the empty state, under the strip.
- **Settings, per device (not synced):**
  - A "Show calendar events" switch, off by default. Turning it on asks for the OS permission.
  - Under it, every calendar the OS has, grouped by account, with its colour and a checkbox, so Birthdays or Holidays can be turned off.
  - The setting stores the hidden calendars' ids, so a calendar added later shows until it's turned off.
  - "Hide events that have ended", off by default: Today's strip drops a timed event once it ends, instead of fading it. It changes only the strip; the calendar shows the whole day either way.
  - "Hide declined invitations", off by default: events you've declined are shown, like any other event, until this is turned on. It then hides them everywhere events show. Tentative and unanswered invitations always show.
  - If access is refused or later revoked, events disappear quietly. Settings says access is off and links to the OS's settings screen. Nothing asks again on its own.
- **Clicking an event.** On the Mac, a read-only popover with the title, time, calendar and location, because Calendar.app has no public link to one event. On Android, a tap opens the event in the phone's calendar app.
- **Android's month grid.** 5.2 gives a day up to three task dots. A day with events also gets a thin bar under the dots, in its first event's colour, which isn't counted as a dot.
- **Left out of this round (your call, 17 Dec 2026):**
  - *The Mac menu bar* (`upcoming()` and its Today view) shows no events. Its window is for capture and ticking, and its height logic is fragile (5.17). It can come later as its own task, using 5.26's event source.
  - *The Android list widget and smart-lists widget* show no events. Widgets redraw when the database changes (`ListWidgets`), and events change outside it. Showing them would need a calendar observer in the background, and a Today widget whose events don't match its own count.
- **Shared rules, platform reads.** `shared` owns the event model and the layout onto days and the strip (5.25), with tests, so both apps put the same event on the same days in the same order. Each app owns its OS reader, the permission flow and the picker (5.26, 5.27). `calendarRange`, `today()`, `todayCount()` and `CalendarLayout` don't change: events are a separate input to the screens, never a `CalendarEntry`. So code that walks a day's entries (keys, drops, `visibleRows`) can't reach an event.
- **CalDAV (phase 7) is unaffected, both ways.** Neither uses the other's code, and the OS already parses events, so 7.1's iCalendar reader isn't needed here. A BackLog task synced through CalDAV never shows twice:
  - on the Mac, the OS gives it to Reminders as an `EKReminder`, and events access returns only `EKEvent`s;
  - on Android, DAVx⁵ puts VTODOs in a tasks provider (OpenTasks, jtx Board), not in `CalendarContract`.
- **Your answers (17 Dec 2026)** to the open questions this entry first listed are folded in above:
  1. Today's strip keeps a timed event for the rest of the day once it has ended, faded, with a setting to hide ended events instead. (The first proposal dropped them.)
  2. Clicking an event: as proposed.
  3. Android's month grid: as proposed.
  4. Declined invitations show, with a setting to hide them. (The first proposal hid them.)
  5. New calendars show until turned off: as proposed.
  6. No menu bar or widgets in this round.
- *Refined in 5.26 (the Mac):*
  - The Settings tab is "Calendars". Only turning the switch on asks macOS, once; access is checked again each time BackLog becomes active.
  - A month cell's "n more" counts events and tasks together, and fills with tasks first. Timed events are drawn at least 20 minutes long on the week's timeline, so a title shows; at the same start an event takes the left column.
  - Today's strip has a "Schedule" heading with no count. An event's popover also says when you've declined it.
  - VoiceOver adds "ended" to an ended event in the strip.
  - Scratch profiles seeded with `BACKLOG_SEED=preview`, and previews, use made-up events, never the Mac's own calendars.
- *Refined in 5.27 (Android):*
  - Settings › Calendar events sits after Organise. Only turning the switch on asks for `READ_CALENDAR`; access is checked again whenever the app comes to the front.
  - Today's strip has a "Schedule" group header, like the Mac's. The calendar's agenda shows the selected day's events in the same strip, whole and unfaded: only Today's strip fades or hides ended events.
  - A tap opens the event in the phone's calendar app; a long press or a swipe on an event does nothing.
  - The picker lists every calendar the provider has, whatever its visibility in the phone's calendar app. An event with no colour is grey, and one with no title reads "(No title)".

## Menu bar (17 Dec 2026)

Items 27–28 in [dogfood.md](dogfood.md).

**D52. The menu bar's views (your call, 17 Dec 2026).** The menu bar window's ‹ and › (⌘[ and ⌘]) step through Today, Planned, then every list in the sidebar's order, and wrap at either end. The calendar (added in 5.1) and contexts (2.12) are no longer menu-bar views. This narrows 2.12's "the sidebar's views". Task 5.28 builds it.
- It still opens on Today each time. The main window's sidebar doesn't change.
- Quick-add in the window: Today and Planned show the rotating hint and file tasks as quick-add does; a list's view files into that list. With no context views, the window never presets a context; `@name` in the text still works.
- Code that served only the removed views goes: the calendar's sections, ghost rows, its time-only chip, `upcomingDays`, the context observation, and their prompt and empty text. `DateViewRepository.upcoming()` then has no caller in either app. It stays in `shared`, with its tests.
- D51's note that the menu bar shows no events now covers Today alone.

## Events restyled on Android (17 Dec 2026)

**D53. Android's events as grouped rows.** Your handoff, [HANDOFF-today.md](../design/android-redesign/HANDOFF-today.md) (with `designs/today.html` and two `today*.png` screenshots), replaces 5.27's Schedule strip on Today. The strip was an outlined card with coloured bars and chips. In its place, Today gets a Schedule section of event rows, in the same grouped rows, tags and spacing as tasks. You want the calendar's agenda to match, which the handoff doesn't draw. Tasks 5.29–5.31 build it. Where the handoff and this entry disagree, this entry wins. D51 still holds except where this entry changes it.
- **Android only (your call, 17 Dec 2026).** The Mac keeps 5.26's look. It can follow later as its own task, once there's a Mac mockup. The Mac's event reader still fills in the new reply field, so both apps share one model.
- **No filter on Today (your call).** The handoff's Filter button isn't built. D41 still holds: the filter is on list screens only. Today's bar keeps Back only, and the title appears in it once scrolled, as now.
- **Overdue and Today stay two groups (your call).** The handoff's single "Tasks" group isn't built. Each group gets the handoff's label row: the name, then "N open" in `onSurfaceVariant`. Overdue's name stays in the error colour. With nothing overdue, Today looks like `today.png`, except that the label says "Today" where the mockup says "Tasks". The task rows and their order don't change.
- **Today's header:**
  - The badge is the handoff's 52 dp rounded square, with 18 dp corners, `primary` on `primaryContainer`. It replaces the circle. Home's Today tile keeps its circle (D41).
  - The line under the title is "Thu 17 Dec · 5 tasks · 2 events". "N tasks" counts the open tasks shown, the number "N open" gave before. "M events" is the Schedule's count, and the part is left out when the Schedule is hidden. Both numbers roll as they do now (5.4).
  - This is the one place an event is counted. D51's "events never count" still holds everywhere else: Today's tile and badge, `todayCount()`, the widgets, the all clear and the "N open" of the groups.
  - Planned's header doesn't change.
- **The Schedule section:**
  - The label row is "Schedule", then "N events" (or "1 event"), then a Hide ⌃ / Show ⌄ text button.
  - Collapsed, only the label row shows. The collapsed state is kept on this device in `AppSettings`, not synced. `AppSettings` is SharedPreferences (4.1), so the handoff's DataStore isn't used.
  - The whole section, label row included, is gone when nothing would show. That covers no events today, access off, the setting off, every calendar hidden, and every event ended with "Hide events that have ended" on.
  - The rows come in D51's shared order: all-day events, then timed events by start.
- **Event rows:**
  - An event row is a `SegmentedRow` in a `SegmentedGroup`, sized like a task row.
  - In the checkbox's place there's a 30 dp badge with 10 dp corners, showing a calendar icon.
  - Under the title, the tags come in this order:
    - the time tag, bold, with a clock icon: "5:30 – 6:00 pm", "All day", or "Now – 6:00 pm" while the event is on;
    - the calendar tag, a neutral `MetaChip` with an 8 dp dot and the calendar's name;
    - "Tentative" or "Not responded" when that's your reply.

    The event's location isn't on the row. A tap shows it in the calendar app.
  - An ended event in Today has `onSurfaceVariant` text and its badge and tags at 60 % opacity. This replaces 5.27's 45 % fade of the whole line. "Hide events that have ended" still drops it.
  - A tap, a long press and a swipe do what they do now (5.27): a tap opens the event in the phone's calendar app, and the other two do nothing.
  - TalkBack reads the row as 5.27's words, then the reply ("tentative", "not responded") and the state ("now on", "ended"), for example "Event, Standup, 10:00 to 10:30, Work, tentative, now on".
- **Colours:**
  - Each event's pair comes from its colour, which D51 takes from the OS (the event's own colour or its calendar's). The container is that colour at 22 % over `surfaceContainer`. The content colour starts from the event's colour and moves toward white in a dark scheme, or toward black in a light one, until it has 4.5:1 contrast on the container. The handoff covers only dark; the light rule is this entry's.
  - The badge is the container with its icon in the content colour. The time tag is the container with its text and icon in the content colour. The calendar tag's dot is in the content colour.
  - The pair is computed at run time from the OS colour and the theme. As D51 says, it's never a constant in code.
  - A light yellow and a dark blue calendar must each reach 4.5:1 in the light and dark schemes and on the black background.
- **Reply (a shared model change).** `DeviceEvent.declined` becomes a reply, `EventReply`: none, accepted, tentative, needs action or declined. `declined` stays as a property derived from it, so D51's "Hide declined invitations" doesn't change. "Not responded" is only for needs action. An event you organise, or one with no attendees, reads as none and gets no tag.
  - On Android it comes from `SELF_ATTENDEE_STATUS`, where `ATTENDEE_STATUS_INVITED` means needs action.
  - On the Mac it comes from the current user's `EKParticipantStatus`, where `.pending` means needs action.
- **In progress (a shared model change).** `ScheduleItem` gets `inProgress`: a timed event that has started and not yet ended. `Schedule.nextChangeMs` then counts today's starts as well as its ends, so the tag turns to "Now" on time without polling. All-day events are never in progress. The Mac's strip ignores the flag and redraws at starts as well, which changes nothing it shows.
- **The calendar (Android):**
  - The agenda shows the selected day's events in the same rows, under a "Schedule · N events" label row without Hide or Show. When the day has events, a "Tasks" label row goes above the day's tasks, so the two groups read apart.
  - As D51 says, the agenda shows the whole day as it is. Nothing is faded, and no "Now" appears.
  - The month grid's event bar (D51) takes its first event's content colour, so a dark calendar's bar still shows on the dark grid.
- **Removed:** the strip's outlined card, its coloured side bars and its all-day chips (`ScheduleStrip` and its previews). The handoff's "calendar-name tag at the top" was one of those all-day chips.
- **Unchanged:** where events show and where they don't (D51), the settings, access, the reader, the order, and Planned.
- *Refined in 5.29:* any reply the OS has that isn't one of the four (EventKit's delegated, completed, in process or unknown; an unknown provider value) reads as none. An event with no length is never in progress, since it has ended at its start.
- *Refined in 5.30 (Today):*
  - The content colour moves until it has **6.5:1** on its container, not 4.5:1, which every pair still clears. At 4.5:1 a bright green barely changed; the handoff's own example (`#6FDDA8` on `#19412F`) has 6.8:1, and 6.5:1 comes within a few steps of it. The contrast maths is Compose's (WCAG luminance), not `ColorUtils`, so it runs in plain unit tests.
  - The line's date is the locale's `EEEdMMM` ("Thu 17 Dec", or "Thu, Dec 17" in US English). Its events part goes when the Schedule is gone, not when it's collapsed.
  - Planned's group names stay without counts; the label rows' "N open" is Today's.
  - Hide and Show is a 32 dp text button whose touch area is 48 dp.
- *Refined in 5.31 (the calendar):*
  - The agenda's label rows are Today's: "Schedule" then "N events" in `onSurfaceVariant`, with no Hide or Show, and "Tasks" with no count (the day's tasks include ghosts and completed ones, so "N open" wouldn't say what's shown).
  - A day with events and no tasks shows the "Tasks" label row above the empty text, which is about tasks. A day without events has neither label row, as before.
  - The Mac keeps its own `ScheduleStrip` (5.26): only Android's is removed.

## Daily use (18 Dec 2026)

**D54. The app icon (task 8.3).** Both apps get one icon, drawn from the checklist glyph that the menu bar and notifications show ([dogfood.md](dogfood.md) item 29).
- **The mark** starts from Material Symbols' `checklist` (Apache 2.0), not the SF Symbol: Apple's SF Symbols licence doesn't allow a symbol in an app icon. It may be redrawn heavier or simplified so it reads at 16 px, but it stays recognisably the same glyph.
- **Android (Material 3):**
  - an adaptive icon: a foreground layer with the mark inside the 66 dp safe zone of 108 dp, and a background layer;
  - a monochrome layer, for themed icons;
  - the splash screen shows it.
  - A round `roundIcon` isn't needed: adaptive icons are masked by the launcher.
- **Mac (Apple's guidelines):** a layered Icon Composer `.icon` that looks right in the default, dark, clear and tinted appearances, with the mark as a foreground layer over a background. The deployment target is macOS 26 (D43), so no older `AppIcon.appiconset` is needed.
- **Small glyphs:**
  - The notification's small icon must be a single-colour silhouette. It stays `ic_checklist`, unless the chosen mark differs from the glyph enough to need its own.
  - The menu bar keeps the SF Symbol `checklist`: an SF Symbol may be used in the interface, just not in an icon. It's replaced with a template image of the mark only if the chosen mark differs from it noticeably.
- **Your call:** 8.3 shows you two or three options, each rendered in every launcher shape, as a themed icon, and in the Mac's four appearances, light and dark. You pick one before it's built. **Picked 21 Dec 2026: "One to go"**, whose second check is an open circle. The notification gets its own glyph (`ic_backlog`); and so does the menu bar (`MenuBarGlyph`, a template image).

**D55. Releases (tasks 8.4 and 8.6).** What a release is ([dogfood.md](dogfood.md) item 30):
- **The artifacts** are an Android APK and a zipped Mac app, both built by one script, with their SHA-256 sums. They're attached to a GitHub release, tagged `v<version>`. Publishing the release needs your go-ahead.
- **Android:**
  - The release build has R8 and resource shrinking on, and is signed with a release key.
  - The keystore and its passwords live outside the repository (`~/.gradle/gradle.properties` or environment variables), never in git.
  - The application id stays `com.backlog.app`. The phone's debug-signed install can't be updated by a release-signed APK. Moving to it means uninstalling, which deletes the data, then installing it and pairing again, so the tasks come back through sync. 8.4 writes those steps, with a JSON export first as a backup, and you do it once.
- **The Mac:**
  - The Release build is zipped with `ditto`. It's signed by the Personal Team, not with a Developer ID, and isn't notarised, which needs the paid Apple Developer Program. The README says how to allow it in System Settings › Privacy & Security.
  - Developer ID signing and notarisation can come later, if you join the programme.
- **One version** for both apps, kept in one place. It sets `versionName`/`versionCode` and `MARKETING_VERSION`/`CURRENT_PROJECT_VERSION`. The first release is 0.1.0.
- **Sync for other people:** nobody uses the deployed Worker but you. The README explains how to deploy your own Worker (`worker/`) or use Syncthing.
- **Licences:**
  - The project's licence is your call, asked at the start of 8.6. MIT and Apache 2.0 let anyone reuse the code; GPL-3.0 requires changes to be shared alike. **Picked 26 Dec 2026: MIT**, with no headers in source files.
  - Both apps list their third-party code and its licences in Settings ("Open-source licences"), and the repository has a `THIRD_PARTY_NOTICES.md`.
  - Apache 2.0 code keeps its notices.

**D56. Android reminder notifications: sub-tasks and full screen (tasks 8.7 and 8.8).** ([dogfood.md](dogfood.md) items 33 and 35.)
- **Sub-tasks (8.7).**
  - A reminder for a task with sub-tasks shows the progress in its collapsed text: the due text, then "2/5".
  - Expanded, it lists the sub-tasks in their order, open ones first, with ☐ or ☑. It shows at most 6, then "+N more".
  - The list is read-only. A tap opens the task as now, and the three actions don't change.
  - While the reminder is showing, a change to its sub-tasks (from the app, a widget or a sync) updates it silently, with no new sound or heads-up.
  - Ticking sub-tasks in the notification itself isn't built: it needs a custom layout, which has little room and loses the system's look.
- **Full screen (8.8).**
  - Settings › Reminders gets "Full-screen reminders", off by default.
  - When it's on and a reminder fires while the phone is locked or its screen is off, the reminder opens full screen over the lock screen and turns the screen on. It shows the title, the due text and the sub-tasks (by 8.7's rules), with Complete, Snooze 10 min, Snooze 1 h and Dismiss.
  - While the phone is in use, Android shows it as the usual heads-up notification. That's the system's rule, and it matches Samsung Reminder.
  - It's a notification, not an alarm: its sound is the channel's, played once, and Do Not Disturb applies.
  - On Android 14 and later, turning the setting on checks `canUseFullScreenIntent()`. If the permission is off, the setting links to its page in Settings, and reminders stay ordinary notifications.
  - *Refined in 8.8 (26 Dec 2026):*
    - Several reminders show one after the other, the first to ring first, with "1 more reminder after this".
    - Dismiss clears the notification, as swiping it away does. Leaving by Back or Home keeps it.
    - If the screen goes off again, the reminder is still there when the phone wakes, unless its task was dealt with meanwhile.
    - The notification asks for full screen only if the phone is locked or asleep as it rings. Otherwise Android would keep the heads-up up, and open it full screen the next time the phone is locked.
  - *Changed 27 Dec 2026 (your call, task 8.9):* full screen is chosen per list and per task, and the global setting goes.
    - A reminder may open full screen if its list **or** its task is turned on. Both are off by default, and every other reminder is an ordinary notification. A task can't be left out of a list that's on.
    - A task's choice covers its whole repeat series.
    - The choices are kept on the phone: not synced, not exported, and not on the Mac.
    - Turning one on checks the permission at that moment, and offers the way to its page in Settings if it's off. The choice is saved either way, and until the permission is given the reminder is an ordinary notification.
    - When it opens and what it shows don't change.
  - *Refined in 8.9:*
    - A reminder that isn't chosen never joins the full-screen reminder that's up. It comes as an ordinary notification over it.
    - The task's switch shows whether or not the task has a reminder yet. Under a list that's on, it's on and can't be changed; the task's own choice is kept underneath.
    - Settings counts the lists that still exist and the tasks whose series still has an open one. A choice outlives its task, so an Undo or a sync brings both back.

## Later phases

**D27. Purging tombstones (task 6.1).** The data model says a tombstone is purged once it's more than 90 days old and every device has synced past it, but the roadmap never schedules this. Task 6.1 owns it:
- The Worker's `devices` table gives the lowest `last_pull_seq` among active devices.
- A Worker cron trigger purges the `state` rows of rows that were deleted more than 90 days ago and that every device has pulled past. Devices purge the same rows locally.
- A device whose cursor is older than the purge horizon gets a "resync required" refusal. It re-bootstraps and re-pushes its unsynced edits, so it can't bring back half a row.
- Settings gets a "Forget device" action, so a lost phone can't block purging forever.
- *Refined in 6.1:*
  - **No cron.** Values are sealed (D18), so the Worker can't tell a tombstone from a live row. Devices put old tombstones forward instead (`POST /v1/purge`), and the Worker checks what it can see: the root's `deleted_at` stamp is the one the device has and is 90 days old, and every row of the group is at or below the horizon. The Worker learns only which rows go. worker/API.md has the rules.
  - **Groups.** A purge removes a root row with the rows that hang off it, whole or not at all: a task with its `task_context` and `task_field` rows, a list or a status with its `list_status` rows, a context with its `task_context` rows. Sub-tasks and a list's tasks aren't part of the group. D14's repairs already moved or tombstoned them when the parent or list was deleted, and a tombstoned sub-task is purged as its own group.
  - **Seeds are never purged.** The Inbox, the nine statuses and the Inbox's two `list_status` rows are written at HLC zero and seeded again on every open, so a purged seed would come back at once.
  - **Active devices** are the rows in `devices`. A device that has never pulled counts as 0 and holds everything back. "Forget device" deletes its row; it's recorded again the next time it syncs.
  - **The horizon lags a cycle.** `last_pull_seq` is the `since` of a device's latest pull, so a change is past the horizon only once every device has pulled again after applying it.
  - **When.** A device checks once a day, after a successful cycle, for tombstones whose stamp is 90 days older than the Worker's clock. A failed check is tried again next cycle.
  - **Refusal.** A pull from a cursor below `purge_seq` is refused (`409 resync_required`, `reason: "purged"`) unless the Worker can vouch for the device: it's recorded, has pulled, and its cursor didn't go back. Otherwise a rebase paging from 0 would be refused on its second page. The refusal clears the device's `last_pull_seq`, so it can't be retried past.
  - **Rebase, not re-push.** On that refusal the client pulls everything from 0 and records which rows the Worker still has. It then drops each synced local row the Worker no longer has, with its unpushed edits. A row counts as synced if any of its fields has a non-zero stamp that isn't waiting to be pushed. Rows made only on this device stay. Live tasks whose list or parent went are moved to the Inbox or the top level. Only then does the device push. "Resync required" for a replaced database (`reason: "replaced"`) still pushes everything, as in 3.2. A rebase cut short starts again from 0 next cycle, and nothing is pushed until it ends.
  - Builds from before 6.1 read any 409 as a replaced database and push everything back, which could bring purged rows back whole. Every device runs 6.1 or later before tombstones turn 90 days old, so that can't happen in practice.

**D28. Syncthing files.** The folder is `backlog-sync/<device_id>/`. The spec says `todo-sync/`; it's renamed to match the app.
- Readers consume only complete lines that end in `\n`, because Syncthing can deliver a file while it's still being written. A cursor is a (file, byte offset) pair.
- Each line carries the D18 envelope, so the shared folder never holds plaintext.
- A reader that finds a snapshot newer than its cursor reads the snapshot. Applying changes is idempotent, so any overlap is harmless.
- *Refined in 6.2:*
  - Files are `<date>-<n>.ndjson`, sorted by (date, n). `n` counts the files begun on that date, and a date never goes back past the device's last file.
  - A snapshot is `<date>-<n>.snapshot.ndjson`. It holds the device's whole state, pulled fields included, and ends with `{"snapshot_end":<count>}`. A reader reads it only once that line is there. Writing it deletes the device's older files.
  - The cursor keeps a byte offset for every file after the newest snapshot read, not a single (file, offset) pair. Syncthing can deliver a later file before an earlier one, or an earlier one's last lines after a later file, and each file is still read in full.
  - A writer never appends to a file that doesn't end in `\n`. It begins a new file instead, so every whole line is a change, and readers fail closed on any line that isn't.
  - The selected transport is `sync_state.selected` (`6.sqm`). Switching forgets every transport's place and starts the new one with a full push.
- *Refined in 6.3:*
  - Apps keep the Worker's address and the folder whichever is in use, and the choice is the app's setting, which `sync_state.selected` is made to agree with. Choosing a folder, even the same one again, or pairing with a Worker restarts that transport (`restartSyncTransport`), because a place in one folder or Worker means nothing in another.
  - A pairing link may carry the secret alone (`backlog://pair?k=…`), as D19 foresaw: the device then asks for the folder. A `u` that's present must still be a usable address.
  - A rebase while the full push after a switch is still owed (`pushed_seq = -1`) drops only the tombstones the Worker lacks, with their dependents, not every row it lacks: the log was pruned against the other transport, so rows made there would count as synced and be lost (refines D27's rebase).
  - The Mac watches the folder with FSEvents, not `NSFilePresenter`, since Syncthing doesn't coordinate its writes. Android watches it only while the app is open, through content observers on the open listings, and otherwise syncs with the periodic job, which needs no network for a folder. The Android store uses `DocumentsContract`, not the `DocumentFile` wrapper.

**D29. CalDAV mapping.** Timed tasks map to `DUE` as a floating local time with no `TZID`, which matches D6. All-day tasks map to `DUE;VALUE=DATE`.
- Store each object's raw iCalendar text and ETag. On push, change only the properties BackLog owns, so fields set by Apple Reminders or Tasks.org survive.
- Edits made on the server become field changes by diffing against the stored copy, stamped with a fresh HLC at pull time.
- D18 encryption can't apply here, because the server has to read the VTODOs. The CalDAV setup screen says so.
