# Phase 3: Cloudflare sync, encrypted

This phase builds three things: a Worker + D1 relay, the shared sync engine, and end-to-end encryption from the very first push (you chose phase 3 for encryption). It's the spec roadmap's phase 3. Task 3.1 depends only on 1.1, so it can run during the phase 2 trial week.

Gate (spec): every scripted scenario converges, and a 7-day soak stays under 5% of the D1 free tier. That's 250,000 rows read and 5,000 rows written per day.

---

### 3.1 Worker and D1
**Depends on:** 1.1 · can run in parallel with phase 2 · **Spec:** Sync › Phase 1 (whole subsection), Free-tier budget; Risks (wrong clock, D1 hard stop) · **Decisions:** D11, D16, D17, D18

**Build**
- `worker/`: TypeScript, `wrangler.toml` with a D1 binding, and `migrations/0001_init.sql` creating:
  - `state`, including `base_hlc`, with primary key (tbl, row_id, field) and an index on `seq`;
  - `meta`;
  - `devices`.
- `POST /v1/push`:
  - Accepts up to 500 changes and applies them in one D1 batch.
  - Upserts only where the incoming HLC is higher, and gives each accepted row a new `seq`.
  - Rejects changes stamped more than 5 min ahead of server time.
  - Returns a result for each change (D16) and updates `devices`.
- `GET /v1/pull?since=&limit=` (limit up to 500): returns rows ordered by `seq`, plus `next_seq` and `more`, and records the device's `last_pull_seq`.
- `GET /v1/ping`.
- Auth: `Authorization: Bearer` is compared against the `AUTH_TOKEN` secret in constant time, with 401 on a mismatch. Every response carries a `Date` header.
- Find the exact error D1 raises when the daily limit is hit, and map it to 429 with `Retry-After` set to 00:00 UTC.
- `worker/API.md`: the wire contract that 3.2 implements (JSON shapes, status codes, limits).
- Tests use vitest with `@cloudflare/vitest-pool-workers`, with the migrations applied.

**Done when**
- Tests are green for:
  - auth;
  - HLC comparison, including the equal-wall-time tie broken by device id;
  - replaying a push;
  - paging with `more`;
  - skew rejection;
  - the 429 mapping.
- `npx wrangler dev` serves locally.
- `EXPLAIN QUERY PLAN` shows the pull query using the `seq` index (the spec says it's mandatory).

**Out of scope:** deploying. That happens in 3.5, together with you.

**Notes:**
- **Where things are.**

  | What | Where |
  | --- | --- |
  | Wire contract for 3.2: shapes, status codes, limits, client rules, D1 cost per request | `worker/API.md` |
  | Routing, auth, header parsing, request validation, error mapping, `Date` header | `worker/src/index.ts` |
  | SQL for push, pull and `devices`, and the limits (`MAX_PUSH`, `MAX_PULL`, `MAX_SKEW_MS`) | `worker/src/sync.ts` |
  | D11 parsing and comparison | `worker/src/hlc.ts` |
  | D1 error matching, next 00:00 UTC | `worker/src/errors.ts` |
  | Schema: `state` (`WITHOUT ROWID`), `state_seq` (unique), `meta`, `devices` | `worker/migrations/0001_init.sql` |
  | Tests and the fetch helpers | `worker/test/` |

- **Versions** (`worker/package.json`, exact pins): wrangler 4.171.0 (workerd 1.20261201.1), `@cloudflare/vitest-plugin` 1.10.3, vitest 5.1.2, TypeScript 7.0.2. `compatibility_date` is 2026-12-01.
  - **`@cloudflare/vitest-pool-workers` is deprecated**, renamed to `@cloudflare/vitest-plugin`. The new one is a Vite plugin: `cloudflareTest({ wrangler, miniflare })` in `plugins`, plus `readD1Migrations` in `vitest.config.ts` and `applyD1Migrations` from `cloudflare:test`. Tests call the Worker through `exports.default.fetch` from `cloudflare:workers` (`SELF` is deprecated).
  - npm 11.20 runs no install scripts unless `package.json`'s `allowScripts` approves them. esbuild and workerd are approved (they only check for their platform binary package); fsevents is denied. After a version bump, `npm install-scripts ls` lists what needs approving.
  - Runtime and binding types come from `npx wrangler types` (`worker-configuration.d.ts`, committed). It reads `.dev.vars` for the secret names, so run it with `.dev.vars` in place.
  - `wrangler.jsonc` has no `database_id`: local D1 doesn't need one. 3.5 adds it after `npx wrangler d1 create backlog`.
- **Sequence numbers.** The upsert stamps `seq = max(meta.seq, max(state.seq)) + 1`, and one statement after the last upsert raises `meta.seq`. So within a push each accepted change gets the next number, a stale one takes none, and no `UPDATE meta` runs per change. `max(seq)` reads one `state_seq` entry. `meta.seq` exists so a number is never reused after the newest rows are deleted (6.1's purge); a test deletes the top row and checks.
- **Acceptance** is `excluded.hlc > state.hlc`, which is D11's order under SQLite's BINARY collation. `RETURNING seq` yields a row only when the change was written, which gives `accepted` vs `stale`. Skewed changes are filtered in JS before the batch. A push is one `db.batch()`: atomic, and one query against the free plan's 50 queries per invocation.
- **Pull** reads `limit + 1` rows, so `more` is exact: a last page that's exactly full says `more: false`. It also reads `meta.seq` to return `max_seq`.
- **Added beyond the brief**, each small, recorded in D16 and API.md:
  - `409 resync_required` when `since` is above `max_seq`, which happens if the Worker's database is ever recreated. Without it a client would pull nothing forever. It can't detect a recreated database that has since passed the client's cursor. 6.1 reuses the same response for its purge horizon.
  - `503 overloaded` with `Retry-After: 10` for D1's "D1 DB is overloaded" errors.
  - `X-BackLog-Dev-Fail: d1-daily-read|d1-daily-write`, honoured only with `DEV_MODE=1`, throws D1's real daily-limit message. 3.4's forced 429 uses it: run `npx wrangler dev` with `.dev.vars` holding `DEV_MODE=1`.
  - `X-BackLog-Device-Name`, percent-encoded, fills `devices.name`.
  - `server_time` (epoch ms) in every 200 body, more precise than `Date`.
  - `devices` is written only when the name or `last_pull_seq` changes, or `last_seen_at` is over an hour old. An idle Mac polling every 5 min would otherwise write 288 rows a day.
- **`last_pull_seq` is the `since` of the device's latest pull**, i.e. what it has applied, not the `next_seq` it was handed. It can go down, when a device bootstraps again from 0. **3.2: send only a `since` you've applied.**
- **D1's daily-limit error.** Cloudflare's D1 error list (debug-d1 page) and the 1 Sep 2026 changelog give "Your account has exceeded D1's free tier daily row read limit. Upgrade to a paid plan or wait until tomorrow (midnight UTC) to continue." and the same with "row write limit". The thrown message may carry a `D1_ERROR: ` prefix and a trailing link, so `errors.ts` matches only `free tier daily row (read|write) limit`, ignoring case. No error code or HTTP status is documented for it. It can't be triggered locally, so the tests use a D1 binding that throws the documented text, plus the dev header. The response is 429 with `Retry-After` as the HTTP date of the next 00:00 UTC and `retry_at` in ms. **3.5: if the real error ever reaches a client as `internal`, check the Worker log and widen the pattern.**
- **For 3.2.** Every `Change` field maps one-to-one. `value` is the change's JSON text, sent as a JSON string. A device's HLC device ids must fit D11's alphabet and be at most 64 characters (UUIDs are 36). After a `clock_skew` result, `server_time` gives the offset to the millisecond.
- **Evidence, 5 Dec 2026.**
  - `cd worker && npm test`: 4 files, 76 tests, all passing. The Done-when items map to:
    - auth: `auth.test.ts` (right token; missing, wrong, shorter, longer and empty tokens; other and lower-case schemes; `AUTH_TOKEN` unset; `Date` on every status);
    - HLC comparison: `push.test.ts > HLC comparison`, 6 pairs each sent in both orders, including **equal wall time and counter decided by device id**;
    - replaying a push: `is idempotent: replaying a push changes nothing and hands out no numbers`;
    - paging with `more`: `pull.test.ts` (7 rows in pages of 3, an exactly full last page, an empty end page, 2,500 rows bootstrapped in 500s);
    - skew rejection: `push.test.ts > clock skew` (5.5 min and 24 h ahead refused, 4 min accepted, a skewed change can't overwrite);
    - the 429 mapping: `limits.test.ts` (both documented messages, prefixed and curly-apostrophe variants, look-alikes that must not match, next midnight across month, leap-day and year ends, 429 on push, pull and ping, the dev header on and off).
  - To check the tests can fail, I broke the code five ways and each break failed tests: `>=` instead of `>` (the replay test), no look-ahead row (4 paging tests), the skew check off (2), auth always passing (5), and seq from `meta` only (14).
  - `npm run typecheck` (TypeScript 7.0.2, strict, `noUncheckedIndexedAccess`): no errors, over `src/`, `test/` and `vitest.config.ts`.
  - `npx wrangler d1 migrations apply backlog --local`, then `npx wrangler dev --port 8799`: "Ready". With curl: ping 200 with `Date`, no token 401 with `WWW-Authenticate`, a push `accepted` then `stale` on replay, a pull returning the row, and `X-BackLog-Dev-Fail: d1-daily-write` giving 429 with `Retry-After: Sun, 06 Dec 2026 00:00:00 GMT`.
  - `EXPLAIN QUERY PLAN` of the pull query is `SEARCH state USING INDEX state_seq (seq>?)`, both in the vitest runtime (asserted by `walks the seq index`) and in wrangler's local D1 (`npx wrangler d1 execute backlog --local`). No `SCAN` and no temp B-tree for the `ORDER BY`.

---

### 3.2 Sync engine and Cloudflare transport
**Depends on:** 1.3, 3.1 · **Spec:** Sync (intro, Merge rules, Phase 1 "When to sync"); Architecture (`sync/`) · **Decisions:** D12, D13, D17

**Build**
- A `SyncTransport` interface with `push(batch)` and `pull(cursor)`. Cursors are opaque and kept per transport, so Syncthing (6.2) and CalDAV (7.2) can slot in later.
- `CloudflareTransport` on Ktor, with the OkHttp engine on Android, Darwin on macOS, and a JVM engine for tests and the 3.4 client. It implements `worker/API.md`.
- `SyncEngine`:
  - Runs the D17 cycle: coalesced pushes (D12), page loops, cursor persistence, clock-skew handling, 429 handling until 00:00 UTC, and backoff with jitter.
  - Runs one cycle at a time. Deciding when to sync is left to each platform.
- A `syncStatus` Flow: idle, syncing, or error with a kind and message, plus the time of the last success.
- A `ValueCodec` hook, which is the identity function for now; 3.3 swaps in encryption.
- An in-memory fake server implementing `API.md`, used by the tests.

**Done when** fake-server tests are green on jvm and macosArm64 for:
- page boundaries;
- push succeeding while pull fails, and the reverse;
- skew re-stamping;
- the 429 pause;
- coalescing that keeps the earliest `base_hlc`;
- two in-process engines converging on a scripted edit sequence.

**Notes:** _(filled in by the session)_

---

### 3.3 End-to-end encryption
**Depends on:** 3.2 · **Spec:** Sync › "Optional, recommended before relying on it" · **Decisions:** D18, D19

**Build**
- Generate the master secret, and use HKDF-SHA256 to derive the auth token and the data key from it (D18).
- An AES-GCM `ValueCodec` with associated data and the versioned envelope. A decrypt failure becomes a sync error: it never crashes the app and never applies a bad value.
- A `SecretStore` interface. The Keychain implements it on the Mac (3.5), a Keystore-backed store on Android (4.5), and an in-memory store in tests.
- Confirm which cryptography-kotlin provider gives you AES-GCM and HKDF on `macosArm64` (the Apple/CryptoKit provider, or the prebuilt OpenSSL 3 provider), and which on Android and the JVM. Record the choice.

**Done when**
- Round-trip tests pass.
- A flipped byte or the wrong associated data fails closed.
- HKDF matches the RFC 5869 test vectors.
- After a scripted sync, a test checks that the fake server's state holds no plaintext values.

**Notes:** _(filled in by the session)_

---

### 3.4 Two-device test client and conflict scenarios
**Depends on:** 3.3, 1.6 · **Spec:** Roadmap › phase 3 (command-line test client, gate) · **Decisions:** D13, D14, D21

**Build**
- A small JVM command-line client in a `:synctest` Gradle module that depends on `:shared`. The spec puts it in `shared/jvm`; a separate module keeps test tooling out of the shared library.
- The client simulates several devices against `wrangler dev`. Each device has its own SQLite file, device id and adjustable clock.
- Scenarios:
  - Rename vs complete.
  - Delete vs edit, and a restore after a delete.
  - Notes conflicts, in both arrival orders and repeated.
  - The same recurring instance completed offline on both devices, in both repeat modes.
  - Two indents that together would make three levels.
  - A list deleted on one device while a task is added to it on the other.
  - A device whose clock runs 10 min fast.
  - A fresh device bootstrapping from `since=0` with about 5,000 fields, which exercises paging.
  - A forced 429, using a dev-only Worker flag.
- After every scenario, each device's `dump()` must be identical. If they differ, print a readable diff.

**Done when**
- Every scenario converges. This is the spec's phase 3 gate on scripted scenarios.
- The run command is in CLAUDE.md.

**Notes:** _(filled in by the session)_

---

### 3.5 Mac sync, pairing and deploy
**Depends on:** 3.4, 2.6 · **Spec:** Sync › Phase 1 (auth, pairing, when to sync); Visual design › Animated moments (sync dot) · **Decisions:** D19

**Build**
- Deploy, together with you, confirming each command before running it because they change your Cloudflare account:
  1. `npx wrangler d1 create`
  2. Apply the migrations remotely.
  3. `npx wrangler deploy`
  4. `npx wrangler secret put AUTH_TOKEN`, with the value from the Mac setup screen.
- Settings › Sync:
  - The D19 setup flow, a Keychain-backed `SecretStore` and "Test connection".
  - Unpair and reset.
  - A pairing QR code rendered with CoreImage.
- Sync triggers: 2 s after a local change (debounced), on window focus, every 5 min, and on wake.
- A sync dot in the sidebar footer: idle, pulsing while syncing, or amber, with a popover showing the error and the time of the last success.
- After any sync that changed tasks, re-plan reminders.

**Done when**
- The Mac syncs with the deployed Worker.
- The 3.4 client, acting as a second device, sees Mac edits within one cycle, and the Mac sees the client's.
- The 7-day soak has started. Under Notes, record D1 rows read and written each day from the Cloudflare dashboard. The gate is under 5% of the free tier.

**Notes:** _(filled in by the session)_
