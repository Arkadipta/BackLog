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

**Notes:**
- **Where things are.**

  | What | Where |
  | --- | --- |
  | `SyncTransport`, `PushResult`, `PullPage`, `ValueCodec`, `SyncFailure` | `shared/…/sync/SyncTransport.kt` |
  | The D17 cycle, backoff, coalescing of calls | `shared/…/sync/SyncEngine.kt` |
  | `SyncStatus` (`Idle`, `Syncing`, `Failed`), `SyncErrorKind`, `SyncReport` (public) | `shared/…/sync/SyncStatus.kt` |
  | API.md on Ktor, status → failure mapping, `ping()` | `shared/…/sync/CloudflareTransport.kt`, bodies in `CloudflareWire.kt` |
  | Clock offset and re-stamping | `ChangeEngine.observeServerTime` and `restamp`, `HlcClock.reset` |
  | `sync_state` and pruning queries | `Sync.sq` (bottom) |
  | The fake Worker (API.md in memory, on Ktor's `MockEngine`) and the test device | `commonTest/…/sync/FakeWorker.kt`, `SyncFixture.kt` |

- **Public API.** `LocalData.cloudflareSync(workerUrl, authToken, maxBackoffMillis)` returns a `SyncEngine` with `suspend fun sync(force = false): SyncReport` and `status: StateFlow<SyncStatus>`. `sync` never throws except to cancel. 3.3 will change the factory to take the master secret. The failed state is `SyncStatus.Failed`, not `Error`, so it doesn't shadow Swift's `Error`.
  - **3.5:** Swift calls `sync()` async, so `SyncEngine` needs a line in `KotlinSendable.swift`. `CloudflareTransport.ping()` is internal; "Test connection" needs a public wrapper.
  - **3.4:** `:synctest` sees only public API. It will need a JVM `LocalData` opener with an adjustable clock (only the Mac has `ManualClock`), and a public `dump()`.
- **Versions.** Ktor 3.6.1 from the catalog: `ktor-client-core` in common, OkHttp on Android and the JVM, Darwin on macOS, `ktor-client-mock` in tests. `shared` now applies the kotlinx-serialization plugin, for the `@Serializable` wire bodies. The Mac app links the static framework with Ktor Darwin without any `project.yml` change.
  - **4.5:** the Android app's manifest has no `INTERNET` permission yet.
- **The cycle, as built** (D17 refined, see decisions.md):
  - **Pull.** Each page is decoded, applied with `repair = false`, and its cursor saved, in one transaction under `Store.writeLock`. The Worker is only ever sent a `since` that's applied. A `local_meta` flag (`sync_repair_pending`) is set by any page that applied something and cleared by the D14 repair at the end of the pull, so a cycle cut short still owes the repair, and the next one runs it even if it pulls nothing new.
  - **Push.** The outbox is collapsed once (D12), sent in batches of `maxPushBatch`, and `pushed_seq` moves only after the last batch. A failure in batch 2 re-sends batch 1 next time, as `stale`, which is harmless. That's the fix for 1.3's warning about cursors inside a run.
  - **Full push.** A transport seen for the first time, or after `409 resync_required`, gets `pushed_seq = -1`. It then pushes `snapshot()`: every field the device has, the pulled ones included, without the seeds' zero stamps. A pruned log therefore never loses anything for a new transport (6.2).
  - **Pruning (D12).** After a successful cycle, `change_log` rows at or below the lowest `pushed_seq` in `sync_state` are deleted. With no transport configured, nothing is pruned. An export (D20) of pruned notes has no `base_hlc` to give, which D20 already allows.
  - **A failed pull doesn't stop the push**, except on 401, `not_configured` and 429, where the push would fail the same way.
  - **One cycle at a time.** Calls made while a cycle runs wait, and one more cycle then serves all of them.
- **Clock skew (D17 refined).**
  - Every 200 carries `server_time`. The engine compares it with the device clock halfway through the request. A difference over 60 s becomes the HLC's offset; anything less is taken for network delay and sets it to 0, so fixing the device clock undoes it. The offset is kept in `local_meta` (`clock_offset_ms`). Only HLC stamps use it; repository times such as `completed_at` stay on the device clock.
  - On `clock_skew`, `restamp` gives every `field_clock` stamp past `server_time + 5 min` a new stamp under this device's id, with the field's current value and its notes base, and logs it. That includes imported changes carrying another device's id (1.9's warning). Then the outbox is pushed once more. The new stamps sit at the server's limit, `server_time + 5 min`, not at the corrected now: the server may hold a peer's stamp up to 5 min ahead, and the re-stamped edit has to beat it (`aReStampedEditStillBeatsAPeerWhoseClockIsSlightlyAhead`). Local stamps then share that wall time for up to 5 minutes.
  - If any refused field wasn't re-stamped, `pushed_seq` stays put; a second refusal ends the cycle as `CLOCK_SKEW`.
- **Backoff.** It starts at 5 s and doubles per failed cycle, capped at `maxBackoffMillis`, which is the platform's sync interval: 5 min on the Mac, 15 on Android. The wait is half fixed and half random. `PROTOCOL`, `CODEC` and `INTERNAL` wait the cap. `UNAUTHORIZED` and `NOT_CONFIGURED` wait for `sync(force = true)`. `RATE_LIMITED` waits for `retry_at` even when forced. `SyncStatus.Failed.retryAt` says when, so a platform can schedule the retry; calls before then return `ran = false` without a request.
- **For 3.3.** `ValueCodec.encode/decode(tbl, rowId, field, value)` is applied in the engine, on both sides of the transport. A whole page is decoded before anything is applied, so a `SyncFailure.Codec` applies nothing and saves no cursor. The push still runs. `CODEC` waits the longest backoff.
- **Costs worth knowing (3.5's soak).**
  - The Worker returns a device's own accepted changes on its next pull, and the apply ignores them: one extra read per pushed field.
  - A second device's bootstrap full-pushes what it just pulled, all `stale`: about 3 reads per field, so about 15,000 for 5,000 fields, 0.3% of a day's reads.
- **Open: a replaced database the client can't detect.** 3.1 noted that `409` only fires while a device's cursor is above the new database's `max_seq`. Once another device's full push has raised `max_seq` past it, that device pulls from its old cursor and silently misses the rows below. `aReplacedServerDatabaseIsRebuiltFromTheDevices` covers the case the contract does detect. A fix is a database epoch: a random id in the Worker's `meta`, returned in every pull, stored with the cursor, and a resync whenever it changes. It's a Worker change, so it belongs before 3.5's deploy, or in 6.1, which reuses the 409.
- **Evidence, 5 Dec 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :shared:verifySqlDelightMigration`: BUILD SUCCESSFUL. 301 tests on jvm, 301 on the Android host and 303 on macosArm64, 0 failures. The 29 new ones are `SyncEngineTest` 21 and `CloudflareTransportTest` 8.
  - The Done-when items map to these tests (all in `SyncEngineTest` unless named):
    - page boundaries: `pullsPageByPageAndSendsOnlyCursorsItHasApplied` (`since` = 0, 3, 6, …), `anExactlyFullLastPageEndsThePull`, `anInterruptedPullResumesFromTheLastAppliedPage`, `repairsRunOnceAfterTheLastPageEvenIfTheCycleIsCutShort`;
    - push succeeding while pull fails: `aPushStillGoesOutWhileThePullFails`. The reverse: `aPullIsKeptWhileThePushFails`, `aFailedSecondBatchSendsTheWholeOutboxAgain`;
    - skew re-stamping: `aFastClockIsReStampedAndPushedAgain` (10 min fast; the notes keep their base, and later edits need no re-stamp), `aReStampedEditStillBeatsAPeerWhoseClockIsSlightlyAhead`, `anImportedChangeIsReStampedUnderThisDevicesId`, `aClockSoFarOffThatReStampingFailsIsReported`;
    - the 429 pause: `theDailyLimitPausesEverythingUntilMidnightUtc` (no request, forced or not, until 00:00 UTC, then a normal cycle), `theDailyLimitOnPushAlsoPauses`, and `CloudflareTransportTest.theDailyLimitCarriesItsRetryTime` (`retry_at`, `Retry-After` as a date or in seconds, `Date`);
    - coalescing that keeps the earliest `base_hlc`: `coalescingKeepsTheEarliestBaseAcrossBatchesAndRetries` (three notes edits and two title edits, one change per push, the second push failing);
    - two in-process engines converging: `twoEnginesConvergeOnAScriptedEditSequence`, with different page and batch sizes per device. It covers rename vs complete, a notes conflict, a recurring completion and sub-task vs a list delete, an indent, and delete vs edit. It ends with identical `dump(withClocks)`, integrity holding, and both logs pruned to empty.
  - Also covered: backoff timing and reset (`networkErrorsBackOffExponentiallyWithJitterUpToTheInterval`), a refused token (`aRefusedTokenStopsUntilForced`), 409 (`aReplacedServerDatabaseIsRebuiltFromTheDevices`), call coalescing (`callsDuringACycleShareOneMoreCycle`), and the wire format against literal API.md bodies (`CloudflareTransportTest`).
  - To check that the tests can fail, I broke the code five ways, and each break failed tests:
    - moving `pushed_seq` after each batch: 3 tests;
    - no repair flag: 1;
    - ignoring `server_time`: 2;
    - `force` overriding the 429 pause: 1;
    - a re-stamp floor at the corrected now instead of the server's limit: 1.
  - A temporary JVM test, not committed, ran two engines against `npx wrangler dev` with real OkHttp, a page size of 3 and a stamp 10 minutes ahead. The first push stored 17 fields, and the second device bootstrapped them in 6 pages. The fast stamp was refused with `clock_skew`, re-stamped, and accepted. Both dumps ended identical.
  - `./gradlew :androidApp:assembleDebug`: OK. `xcodebuild -scheme BackLog build`: BUILD SUCCEEDED. `xcodebuild … test`: 118 tests in 18 suites passed.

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

**Notes:**
- **Where things are.**

  | What | Where |
  | --- | --- |
  | `SyncSecret` (generate, parse, derive, save/load/forget), `SecretStore`, `InMemorySecretStore`, `hkdfSha256` | `shared/…/sync/SyncSecret.kt` |
  | The AES-GCM `ValueCodec` and the `e1.` envelope | `shared/…/sync/SealedValueCodec.kt` |
  | The app factory, now taking the secret | `LocalData.cloudflareSync(workerUrl, secret, maxBackoffMillis)` |
  | Tests | `SyncSecretTest` (14), `SealedValueCodecTest` (14), `EncryptedSyncTest` (7), all in `commonTest/…/sync/` |

- **Public API, for 3.5 and 4.5.**
  - `SyncSecret.companion.generate()` makes a new secret (D19 step 1). `parse(encoded:)` reads one back from a QR code's `k` and throws on anything but 32 bytes of unpadded base64url. `encoded` gives the QR form, and `authToken` gives what to show next to `npx wrangler secret put AUTH_TOKEN`.
  - `secret.save(store:)`, `SyncSecret.companion.load(store:)` (nil when there's none) and `forget(store:)` (unpairing) store the secret under `sync.secret.v1`.
  - `SecretStore` is three throwing methods, `read(key:)`, `write(key:value:)` and `delete(key:)`, which Swift implements over the Keychain. A Swift `throw` arrives in Kotlin as an exception. `toString()` never shows the secret.
  - The data key is internal. Nothing outside the shared module can seal or open a value.
  - The old `cloudflareSync(workerUrl, authToken, …)` is gone, so an app can't sync without encryption. Nothing called it yet.
  - **3.5:** `SyncSecret` is immutable. Its two keys are thread-safe `lazy` values. If Swift hands it across actors, it needs a line in `KotlinSendable.swift`.
- **Providers** (recorded in D18, checked by `theExpectedProvidersImplementAesGcmAndHkdf`, which prints them). The library stays at cryptography-kotlin 0.6.0 with `provider-optimal`, already in the build since 1.1, so no new dependency.
  - macOS: `CryptographyProvider.Default` is `Composite(CryptoKit,Apple)`. CryptoKit's `CryptoKitAesGcm` and `CryptoKitHkdf` serve both, ahead of CommonCrypto, which has HKDF but no GCM. The prebuilt OpenSSL 3 provider isn't needed. The Mac app links CryptoKit's Swift interop with no `project.yml` change.
  - JVM and Android: the JDK provider. `JdkAesGcm` uses JCA's `AES/GCM/NoPadding`, and `JdkHkdf` computes HKDF itself over JCA's HMAC, not JDK 24's `javax.crypto.KDF`, which Android lacks. On Android, both run on the platform's Conscrypt.
  - **4.5:** the Android host tests run on a desktop JVM, so no real Android crypto stack has run this code yet. Run one seal and open on the `BackLog_API_31` emulator when Android sync lands.
- **Test vectors.** The HKDF tests use RFC 5869's three SHA-256 cases. Case 3 has no salt and no info, so it checks that the no-salt path matches the RFC. The keys derived from the secret `00 01 … 1f` were computed independently with Node's `crypto` (`hkdfSync`, `aes-256-gcm`), the Worker's runtime family. So were two envelopes with pinned nonces: a title without a base, and notes with one. jvm and macosArm64 seal to those exact strings, so the wire format is byte-identical across CryptoKit and the JDK. I checked the RFC values against Node before using them.
  - The JDK refuses to encrypt twice with the same key and nonce, even from two codecs, because it pools its `Cipher`s ("Cannot reuse iv for GCM encryption"). Pinned vectors therefore need a nonce each. Real sealing never repeats a nonce.
- **Stamps are sealed too** (D18 changed 6 Dec 2026, after review). At first the associated data was only `tbl/row_id/field`, as D18 said. That let a hostile server, or anyone holding the auth token, keep an old sealed value and send it again under a stamp newer than a later edit. The value would open, win the merge and quietly undo the edit: a rename, a completion, a delete. It's now `tbl/row_id/field/hlc/base_hlc`, so the codec takes the whole `Change` (`ValueCodec.encode/decode(change)`). The envelope stays `e1.`: nothing had been deployed or stored under the first form.
  - `theServerCantPutBackAnOldValueUnderANewerStamp` stages the attack. Neither device takes the value, and the device that made the rename keeps it.
  - `aReStampedChangeIsSealedUnderItsNewStamp` checks that a D17 re-stamp, sealed at push time, still opens on the other device.
  - What a hostile server can still do: withhold or drop changes, which no client can prevent, or send an old value under its own old stamp, which loses the merge.
- **Failing closed, as built.**
  - `decode` refuses a plaintext value, an unknown version (`e2.`, with an "update BackLog" message), bad base64url or padding, anything shorter than nonce + tag, a failed tag check (a flipped byte; another field, row or table; a changed `hlc` or `base_hlc`; another key) and text that isn't UTF-8. Each is a `SyncFailure.Codec`. The message names `tbl/row_id/field` and never the value.
  - As built in 3.2, a whole page is decoded before anything is applied. One bad value therefore keeps that page and its cursor back, and the push still runs.
  - Recovery needs no special code: once a device writes the field again, the server's row is replaced and every device catches up (`aDamagedValueIsASyncErrorAndNothingOnItsPageIsApplied`). Until then, every device that pulls that row stops at that page, the writer included: its next pull returns its own changes.
  - A device paired with a different secret also has a different token, so it gets a 401 and can't push values that no one else could open (`aDeviceWithAnotherSecretIsRefusedAndWritesNothing`).
- **For 3.4.** `npx wrangler dev` reads `AUTH_TOKEN` from `.dev.vars`, which CLAUDE.md sets to `dev-token`. The JVM client must sync with a `SyncSecret`, so `.dev.vars` needs that secret's derived token. The simplest choice is a fixed test secret, such as `SyncSecretTest.FIXED`, whose token is `eQoLPrIsQJMBgbR9FJNa5LGVZcW4cslnwNB-1CJLNiA`. Update CLAUDE.md's `.dev.vars` line when that's chosen.
- **Evidence, 6 Dec 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :shared:verifySqlDelightMigration :androidApp:assembleDebug`: BUILD SUCCESSFUL. 336 tests on jvm, 336 on the Android host and 338 on macosArm64, 0 failures. That's 35 new tests on each.
  - The Done-when items map to these tests:
    - round trips: `valuesRoundTrip` (JSON null, empty strings, numbers, dates, an RRULE, non-ASCII text with emoji, a 120 KB note), plus the known-answer `theEnvelopeMatchesAnIndependentImplementation`;
    - a flipped byte or the wrong associated data fails closed: `anyFlippedByteFailsClosed` (every byte of nonce, ciphertext and tag, three masks each), `theWrongFieldRowOrTableFailsClosed`, `aValueUnderOtherStampsFailsClosed`, `aValueUnderAnotherBaseFailsClosed`, `anotherKeyFailsClosed`, `aDamagedOrForeignEnvelopeFailsClosed`, `aSealedValueThatIsNotUtf8FailsClosed`, and in a sync, `aDamagedValueIsASyncErrorAndNothingOnItsPageIsApplied` (tampered, then moved from another field) and `theServerCantPutBackAnOldValueUnderANewerStamp`;
    - HKDF matches RFC 5869: `hkdfMatchesRfc5869Case1`, `Case2` and `Case3`;
    - no plaintext on the server: `theServerHoldsNoPlaintextAfterAScriptedSync`. Two paired devices, with different page and batch sizes, run a script: a list, a timed task with a reminder, a sub-task, a weekly repeat completed, a rename, a notes conflict with non-ASCII text and an emoji title. They converge. Every one of the 39 stored values is an `e1.` envelope that opens, for its own field, to exactly the value the devices hold, and no typed text of 6 or more characters appears in any stored value.
  - `theAppsFactoryUsesTheDerivedTokenAndSealsValues` checks the wiring the apps get.
  - To check that the tests can fail, I broke the code eight ways, and each break failed tests:
    - associated data without the field: 3 tests;
    - associated data without the `hlc`: 3, including the replay attack;
    - associated data without the `base_hlc`: 2;
    - the factory without the codec: 1;
    - the data key derived with the auth info: 2;
    - unsealed values passed through: 2;
    - a decrypt failure swallowed: 6;
    - lenient UTF-8: 1.
  - `xcodebuild … test`: 118 tests in 18 suites passed. The framework, now linking CryptoKit's provider for real use, builds into the app unchanged. The generated header exposes `SyncSecret`, `SecretStore` (as a protocol with throwing methods) and `cloudflareSync(workerUrl:secret:maxBackoffMillis:)`.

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

**Notes:**
- **Where things are.**

  | What | Where |
  | --- | --- |
  | Run script: a throwaway `wrangler dev`, then every scenario | `synctest/run.sh` (the command is in CLAUDE.md) |
  | The scenarios | `synctest/…/synctest/Scenarios.kt` |
  | `ScenarioScope`: open devices, `settle`, `converge`, checks | `synctest/…/Scenario.kt` |
  | A simulated device: its own SQLite file, id, `DeviceClock`, request log, dev-fail header | `synctest/…/Device.kt` |
  | Dump helpers, the field-by-field diff, the D14 integrity check | `synctest/…/Dumps.kt` |
  | Command line (`scenarios`, `list`, `device`) and `TEST_SECRET` | `synctest/…/Main.kt` |
  | jvm-only tooling API in `shared` | `shared/src/jvmMain/…/LocalData.jvm.kt` |

- **API added to `shared`.**
  - Common and public: `LocalData.dump()`, a suspend function returning `List<DumpedRow>` (`com.backlog.diagnostics`). Each row holds every synced field's JSON value and HLC. It's `ChangeEngine.dumpRows()` read under the write lock; `ChangeEngine.dump()` now prints from the same rows, so the shared tests' dumps didn't change. Swift sees it as `async`, but no app uses it.
  - jvm only, for tooling: `DeviceClock` (the system clock plus an offset that can change at any time), `openLocalData(path, clock, deviceName, timeZone)`, `LocalData.close()`, `LocalData.deviceId` and `toolingCloudflareSync(…, pageSize, onRequest)`. The last builds the same engine as `cloudflareSync`, with sealed values, plus a Ktor client plugin that calls `onRequest(method, path)` before each request and adds the headers it returns. `LocalData.open` (internal) gained an optional time zone.
- **How a run works.**
  - `run.sh` builds the client (`installDist`), starts `wrangler dev` on `127.0.0.1:8790` with `--persist-to` and `--env-file` in a temp folder, waits for `/v1/ping`, runs `synctest scenarios`, then kills wrangler and deletes the folder. `--env-file` supplies `AUTH_TOKEN` (the token of `TEST_SECRET`, bytes `00…1f`, the same secret as `SyncSecretTest.FIXED`) and `DEV_MODE=1`. It replaces `.dev.vars`: the run works while `.dev.vars` still holds `dev-token`, so 3.3's note about changing `.dev.vars` no longer applies. After a run, no `workerd` is left and the port is free.
  - Each scenario opens new devices whose files are in a temp folder (`--keep` keeps it). A device syncs once on opening, so it starts with everything earlier scenarios left on the Worker. After the script, the runner calls `converge()` over all the scenario's devices. That syncs them in turn until a whole round applies and pushes nothing, then requires equal `dump()`s, values and stamps, and checks the D14 rules over every live task. A difference prints per row and field, labelled with the task's title, with each side's value and stamp.
  - Scenarios that expect "the later edit wins" wait 5 ms between edits on the two devices. A tie in wall time and counter goes to the device id, which is random.
  - Because the Worker is shared across scenarios, a bug that leaves bad rows fails every later scenario's integrity check as well. Read the first failure. (Breaking the repairs failed the indent scenario and the four after it, all on the same row.)
- **The scenarios, and what each checks beyond converging.**
  - `rename-vs-complete`: a rename on one device and a completion on the other both survive. Each of the two arrival orders uses its own task.
  - `delete-vs-edit`: a parent with a sub-task, and a plain task, are deleted on the Mac while the phone edits the sub-task's and the task's titles. Nothing comes back, and the edited titles are kept on the tombstones. Then the phone restores the parent, which brings back the sub-task with its edit, and the Mac restores the task.
  - `notes-conflicts`: each arrival order gets its own task, with two rounds. In round 1 the phone edits last, so the Mac writes the block. Round 2 edits the merged text and the Mac edits last, so the phone writes the block. Every typed line appears exactly once, there are two `--- conflicting edit from …` lines, and each names that round's loser (`Mac`, then `Phone`; `deviceName` sets the names).
  - `recurring-completed-twice`: the phone's `DeviceClock` runs a day ahead, so the two devices complete on different days. Its first sync learns the offset, so its HLCs stay true. A daily from-due task and a weekly from-completion task, each with a sub-task, are completed offline on both devices. Both devices return the same next-instance id (D21). Exactly those two next instances are open in the list, each with one copied sub-task and the source's series. From due, the next instance is due tomorrow. From completion, the phone's later completion wins: today + 8.
  - `indents-to-three-levels`: X, Y, Z. The Mac indents Y under X, and the phone indents Z under Y. Z ends up under X.
  - `list-deleted-while-adding`: the Mac deletes a list while the phone adds a task and a sub-task to it. The list and the task it knew stay deleted. The new task and its sub-task are live in the Inbox, still parent and child.
  - `clock-10-min-fast`: after the bootstrap, the phone's clock jumps 10 min ahead, and it renames the task. The stamp is about 599 s ahead; the push gets `clock_skew`, re-stamps to about 299 s ahead (`server_time` + 5 min) and is accepted. The phone's next edit needs no re-stamp. The Mac's notes edit and both of the phone's edits all survive.
  - `forced-429`: the phone sends `X-BackLog-Dev-Fail: d1-daily-write`. Its cycle sends exactly one request, the pull, gets `RATE_LIMITED` with `retryAt` at the next 00:00 UTC, and doesn't push. A forced sync then returns `ran = false` without a request. To stand in for "after midnight", the scenario drops the header and makes a new engine on the same database, because the pause lives only in the engine. The edits both devices made during the limit converge.
  - `bootstrap-5000-fields`: the Mac creates tasks of 6 stamped fields each until there are at least 5,000 fields (834 tasks), and pushes 5,634 fields in 12 batches. A fresh device pulls everything from `since=0`, at least as many fields as were pushed, in `⌈pulled / 500⌉` or more pages, and converges.
- **Device mode, for 3.5.** `synctest device --db FILE --url URL --secret S --name N sync|add TITLE|tasks|dump` is one device whose database persists between runs. To check the Mac against the deployed Worker, give it the Mac's master secret (`SyncSecret.encoded`, the QR code's `k`). Never run `scenarios` against the deployed Worker. It writes test data into the real database, spends the D1 budget, and `forced-429` needs `DEV_MODE`, which the deployed Worker must never have.
- **For 3.5.** The 429 pause isn't persisted, so an app relaunched during the limit spends one more request, gets the 429 again and pauses again. That's harmless, but a platform that schedules work from `retryAt` should keep `retryAt` itself if it matters.
- **Evidence, 7 Dec 2026.**
  - `synctest/run.sh`: "All 9 scenarios converged." in about 11 s end to end, including the build and the Worker's start. Three more runs in a row also passed. Each scenario takes 0.2–0.8 s, and the bootstrap 2.8 s. The fresh device pulled 5,794 fields in 12 pages in about 600 ms.
  - To check that the scenarios can fail, I broke the shared code seven ways, and each break failed the scenario it should:
    - no D14 repairs: `indents-to-three-levels` ("is three levels deep"), and the four scenarios after it on the same leftover row;
    - no conflict block (D13): `notes-conflicts`;
    - a random next-instance id (D21): `recurring-completed-twice` ("next instance ids differ");
    - a forced sync running during the 429 pause: `forced-429`;
    - one pull page per cycle: `bootstrap-5000-fields` ("pulled 500, fewer than the 5634 pushed");
    - no re-stamp after `clock_skew`: `clock-10-min-fast`;
    - remote titles dropped on about half the rows: 6 scenarios, each printing the differing field, both values and both stamps.
  - `synctest device`: Alpha added a task and synced, then Beta, a new device, synced and listed it.
  - `./gradlew :shared:allTests :shared:testAndroidHostTest :shared:verifySqlDelightMigration :androidApp:assembleDebug`: BUILD SUCCESSFUL. 336 tests on jvm, 338 on macosArm64 and 336 on the Android host, 0 failures, the same counts as 3.3. The dump refactor changed no test's output.
  - `xcodebuild … test`: 118 tests in 18 suites passed, with `dump()` exported to Swift.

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

**Notes:**
- **Deployed, 10 Dec 2026.** Each command was confirmed with you first.
  - `npx wrangler login` (you, in the browser). The account has one Cloudflare account.
  - `npx wrangler d1 create backlog`: region APAC, id `6eeadc8c-b896-4530-a692-246f72445d7f`, now in `wrangler.jsonc`. Wrangler asks whether to add the binding itself; in a non-interactive shell it answers no, so the id was added by hand.
  - `npx wrangler d1 migrations apply backlog --remote`: `0001_init.sql`.
  - `npx wrangler deploy`: Worker `backlog-sync` on the account's `workers.dev` subdomain. The address is in Settings › Sync and isn't kept in the repo. Before the secret existed, `/v1/ping` answered `500 not_configured`, as API.md says.
  - `npx wrangler secret put AUTH_TOKEN`: you ran it in your own Terminal with the token from Settings › Sync, so the token never went through the session.
  - Run wrangler non-interactively with `CI=1`, or its prompts take their defaults silently.
- **API added to `shared`.**
  - `LocalData.testCloudflare(workerUrl, secret)`: one `GET /v1/ping`, returning `ConnectionTest.Connected(serverTime)` or `Refused(kind, message)` with the same `SyncErrorKind`s as a cycle. It never throws.
  - `LocalData.resetCloudflareSync()`: deletes the transport's `sync_state` row (new query `deleteSyncState`), so the next engine bootstraps from 0 and does a full push. Unpairing calls it, and so does finishing a setup.
  - `LocalData.setDeviceName(name)`: `local_meta.device_name`, sent as `X-BackLog-Device-Name` and used in notes-conflict lines. Nothing set it before. The Mac sets `Host.current().localizedName` on connect.
  - `LocalData.localChanges: Flow<Long>`: `sqlite_sequence`'s seq for `change_log`, re-read whenever `change_log` is written. It rises with every local change (edits, undo, imports, repairs, re-stamps) and never falls when a push prunes the log. Pulled changes don't touch it (`PairingTest`).
  - `SecretStore.read` now returns `""` for "none", not null. Swift can't implement a throwing Objective-C method that returns an optional (nil there means an error), so the Keychain store couldn't conform. `SyncSecret.load` treats empty as none. Android's store (4.5) follows the same contract.
  - The new functions return `Unit` on purpose. A `store.transact { query() }` body returns SQLDelight's `QueryResult`, which Swift then sees as a non-`Sendable` result.
- **Mac.** The code is in `macApp/BackLog/Sync/`.
  - `KeychainSecretStore` uses the **login keychain**, not the data-protection keychain. The data-protection keychain needs `keychain-access-groups`, so a provisioning profile, and the Personal Team build gets `-34018` (errSecMissingEntitlement). A login-keychain item trusts the app that made it by its designated requirement (bundle id plus signing certificate). Debug and Release builds share that, and macOS didn't prompt when the app made or read the item. The service is `com.backlog.app.sync`, and a scratch profile uses `com.backlog.app.sync.<profile>` (`AppEnvironment.keychainService`).
  - `SyncModel` (in `ReadyModels`): the Worker's address is in UserDefaults (`AppSettings.syncWorkerUrl`) and the secret in the Keychain. The Mac counts as paired when both are there; with an address but no secret, it unpairs at launch. A setup in progress lives in the model, not the window, so closing Settings midway keeps the secret whose token is already on the Worker. The hosted tests pass no `SecretStore`, which leaves sync in memory with no triggers.
  - Setup (D19): the token and the exact `wrangler secret put` command, each with Copy. Then the address (`WorkerAddress.normalize`: https only, except `http://localhost`/`127.0.0.1` for `wrangler dev`; no path; `https://` added if missing), **Test**, then **Start Syncing**, which is enabled only once a test of the address as typed succeeds. **Addition:** "Or pair with a link" takes a `backlog://pair?u=…&k=…` link, for re-pairing after an unpair or a lost Keychain. The Worker already has that secret's token, so there's no token step.
  - Paired: status with **Sync Now**, the Worker's address, **Show Code** (the QR, CoreImage `CIQRCodeGenerator`, correction M), **Copy Pairing Link**, and **Unpair…**. Unpairing stops the triggers, forgets the secret and the address, and resets `sync_state`; tasks stay. A cycle still running when you unpair fails quietly, because its `sync_state` row is gone.
  - `SyncTriggers`: a sync at start; 2 s after the last of a burst of local changes (debounced from `localChanges`); on `didBecomeActive`; every 5 min; 3 s after wake; and once more when a failed cycle's `retryAt` comes before the next tick. The engine runs one cycle at a time and folds overlapping calls, so triggers fire freely. `maxBackoffMillis` is 5 min.
  - The sync dot (`SyncDot.swift`) is at the right of the sidebar footer, shown only when paired. Grey before the first success, green when idle, pulsing accent while syncing (opacity only with Reduce Motion), amber after a failure. Its popover has the status, `SyncModel.describe`'s wording for the failure, "Last synced … ago", Sync Settings… and Sync Now.
  - Re-planning reminders after a sync needed no code. `applyRemote` notifies `task` listeners after commit, so `ReminderRepository.plans()` emits and `ReminderScheduler` applies the diff, as it does for any edit.
  - The entitlement `com.apple.security.network.client` was added.
- **Pitfalls.**
  - Never pair a scratch profile (`BACKLOG_PROFILE`) with the deployed Worker. It would pull your real tasks into the scratch database and push test tasks into your real ones. Test sync against `wrangler dev` there instead.
  - Setting up with a **new** secret against a Worker that already holds data sealed under an old one: the old rows can't be opened and fail every pull as `CODEC`. To start again from nothing, clear the Worker: `npx wrangler d1 execute backlog --remote --command "DELETE FROM state; UPDATE meta SET value = 0 WHERE key = 'seq'; DELETE FROM devices;"`. Every paired device then gets `409 resync_required` and bootstraps.
  - The Worker's `devices` table now also lists the test client, as `Synctest`. If 6.1 holds tombstone purging back for every device's `last_pull_seq`, it should ignore devices not seen for a while (D27 says "every active device").
- **Evidence, 10 Dec 2026.**
  - `./gradlew :shared:allTests :shared:testAndroidHostTest`: 344 tests on jvm, 346 on macosArm64 and 344 on the Android host, 0 failures. That's 3.4's 336/338/336 plus 8: `PairingTest` (7) and one assertion in `SyncSecretTest`.
  - `xcodebuild … test`: 128 tests pass, 10 of them new in `SyncTests`. They cover the Keychain round trip in the sandboxed host, the pairing link, address rules, setup, unpair, relaunch, and the trigger debounce and retry. The Release build was copied over `/Applications/BackLog.app` (`codesign --verify` passed).
  - The Mac paired through Settings › Sync. Its first sync pushed 5 lists and 53 tasks: 330 fields, every value an `e1.` envelope (checked with a read-only `d1 execute`).
  - The 3.4 client (`synctest device`, secret from the pairing link) bootstrapped 330 fields and listed 53 tasks. It added "Hello from the test client", which you saw on the Mac. You added "Hello from the Mac", and the client's next sync pulled it.
- **The 7-day soak** started on 10 Dec 2026, with the Mac as the only daily device until the phone joined on 13 Dec. Figures are `npx wrangler d1 info backlog` (rolling 24 h). The gate is under 5% of the free tier: 250,000 rows read and 5,000 rows written a day.

  | Date | Rows read | Rows written | % of read / write limits | Notes |
  | --- | --- | --- | --- | --- |
  | 10 Dec | 1,722 | 684 | 0.03% / 0.68% | Setup day: the first full push of 330 fields, the client's bootstrap |
  | 11 Dec | 715 | 58 | 0.01% / 0.06% | Ordinary use on the Mac; 616 read and 39 write queries |
  | 12 Dec | 851 | 15 | 0.02% / 0.02% | Ordinary use on the Mac; 453 read and 15 write queries |
  | 13 Dec | 3,517 | 335 | 0.07% / 0.34% | Read at 01:04, just after the phone was paired (4.5): its bootstrap and first full push. From here the phone is a daily device too, and both apps pull every 30 s while in front (D38). 1,018 read and 182 write queries |
  | 14 Dec | 1,334 | 168 | 0.03% / 0.17% | Read at 12:05, the first full day with the Mac and the phone both in daily use; 975 read and 114 write queries |
  | 15 Dec | 2,793 | 552 | 0.06% / 0.55% | Read at 20:07, with the Mac and the phone in daily use; 1,602 read and 351 write queries. Writes are the highest since setup day, still about a ninth of the gate |
  | 16 Dec | 1,318 | 195 | 0.03% / 0.20% | Read at 12:08, the seventh day; the Mac and the phone in daily use; 934 read and 133 write queries |
  | 17 Dec | 2,046 | 473 | 0.04% / 0.47% | Read at 01:07, the soak's end. Its 24 h overlap the 16 Dec reading by 11 h; the Mac and the phone in daily use; 988 read and 287 write queries |

  **Result (17 Dec 2026): met.** No day came near the gate. The highest were 3,517 rows read (0.07%, the phone's pairing day) and 684 rows written (0.68%, the setup day). After setup, ordinary days with both devices stayed under 0.06% of reads and 0.55% of writes, so the 30 s foreground pulls (D38) leave ample headroom. The database is 389 KB.
