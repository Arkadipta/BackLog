# BackLog sync Worker: wire contract (v1)

The Worker is a relay. It keeps the winning value of every synced field and hands out changes in the order it accepted them. Clients do all the merging (spec: Sync › Phase 1). This file is the contract that 3.2's `CloudflareTransport` implements; `src/` and `test/` are the reference.

## Conventions

- Bodies are JSON (`application/json; charset=utf-8`). Responses carry `Cache-Control: no-store`.
- **Every response carries `Date`**, including errors. Clients take their clock offset from it (D17). Successful responses also carry `server_time`, the same instant in epoch ms, which is more precise than `Date`'s whole seconds.
- Unknown fields in a request body are ignored. Clients must ignore unknown fields in responses, so fields can be added later.

### HLC

D11's encoding: `<wall ms, 13 digits>-<counter, 4 lower-case hex digits>-<device id>`, for example `1796457052000-0000-0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b`. The device id is 1–64 characters of `[0-9A-Za-z_-]`. Anything else is a 400. Plain string order is clock order, so the Worker compares stamps with SQL `>`.

### Change

```json
{ "tbl": "task", "row_id": "0193…", "field": "title", "value": "\"Buy milk\"", "hlc": "1796457052000-0000-devA", "base_hlc": null }
```

| Field | Type | Notes |
| --- | --- | --- |
| `tbl`, `row_id`, `field` | string, 1–200 characters | Opaque to the Worker. Together they are the key |
| `value` | string | Opaque to the Worker. Clients send the D18 envelope: `e1.` + base64url without padding of (96-bit nonce ‖ AES-256-GCM ciphertext ‖ 128-bit tag), sealed with `tbl/row_id/field/hlc/base_hlc` as associated data (an empty last part for no base). The Worker must store and return `hlc` and `base_hlc` exactly as pushed, or the value won't open. Inside is the field's JSON text (`"\"Buy milk\""`, `"3"`, `"null"` for a cleared field). The examples here show that JSON text unsealed, for readability. Never JSON `null` |
| `hlc` | HLC | The device id stored with the row is taken from it |
| `base_hlc` | HLC or `null` | D13's base for `notes_md`. Optional on push (missing = `null`). Stored and returned as is |

## Headers

| Header | Required | Meaning |
| --- | --- | --- |
| `Authorization: Bearer <token>` | Every endpoint | The token is D18's derived auth token, set on the Worker with `npx wrangler secret put AUTH_TOKEN`. The Worker compares SHA-256 digests in constant time. The scheme is case-sensitive: `Bearer` |
| `X-BackLog-Device` | Recommended | The sending device's id, same alphabet as in an HLC. The Worker records it in `devices` (D16). A malformed id is a 400 |
| `X-BackLog-Device-Name` | Optional | The device's display name, percent-encoded UTF-8 (`encodeURIComponent`), 1–100 characters once decoded. Omitted keeps the stored name |
| `X-BackLog-Dev-Fail` | Dev only | Only when the Worker runs with `DEV_MODE=1` (tests, `wrangler dev`; never deployed). `d1-daily-read` or `d1-daily-write` makes the request fail as if D1's daily limit had been hit, so it returns the real 429. Checked after auth. For 3.4's forced-429 scenario |

`devices.last_seen_at` is written at most once an hour unless the name or `last_pull_seq` changes, to spare D1's write budget. Treat it as accurate to an hour.

## Endpoints

### `GET /v1/ping`

"Test connection" (D19). Response `200`:

```json
{ "ok": true, "server_time": 1796457052403 }
```

### `POST /v1/push`

Request: `{ "changes": [Change, …] }`, at most **500** changes. An empty list is allowed.

The Worker checks the whole request first; any malformed change makes the request a 400 and nothing is written. It then applies the changes in order, in one D1 batch, which is atomic:
- **`clock_skew`**: the HLC's wall time is more than **5 minutes** (300,000 ms) ahead of the Worker's clock. Not stored.
- **`accepted`**: there was no value for the field, or the incoming HLC is strictly higher than the stored one. The value, HLC, device and base replace the stored ones, and the row gets the next `seq`.
- **`stale`**: the stored HLC is equal or higher. Nothing changes. An equal HLC is the same change sent again, so replaying a push is harmless and returns all `stale`.

The same field may appear more than once in a push; each occurrence is compared against the value left by the ones before it.

Response `200`, with `results` in request order:

```json
{ "results": ["accepted", "stale", "clock_skew"], "max_seq": 42, "server_time": 1796457052431 }
```

`max_seq` is the highest `seq` the Worker has handed out, after this push.

### `GET /v1/pull?since=<seq>&limit=<n>`

- `since`: a non-negative integer, default `0`. `0` bootstraps a new device.
- `limit`: 1–500, default **500**.

Returns the rows with `seq > since`, in `seq` order. Each field is stored once, as its winning value, and gets a new `seq` whenever it's replaced. A field edited after the client's cursor therefore comes back once, with its newest value. Response `200`:

```json
{
  "changes": [
    { "seq": 41, "tbl": "task", "row_id": "r1", "field": "title", "value": "\"Buy milk\"", "hlc": "1796457052000-0000-devA", "base_hlc": null }
  ],
  "next_seq": 41,
  "more": false,
  "max_seq": 42,
  "server_time": 1796457052478
}
```

- `next_seq` is the last returned row's `seq`, or `since` when the page is empty. Pass it as the next `since`.
- `more` is `true` only when there are rows after this page; the Worker reads one row past the page to know. Keep pulling while it's `true`.
- `max_seq` is the highest `seq` handed out. It can be above the last row's `seq`, because a replaced row takes a new number and leaves a gap.
- The Worker records `since` as the device's `last_pull_seq`: the client is saying it has applied everything up to there. **Send only a `since` you have applied.** Purging goes by it (D27), so it lags one cycle: a device's last pull is recorded when it next pulls.
- **Purged cursors (6.1).** A pull with `0 < since < purge_seq` from a device the Worker can't vouch for gets `409 resync_required` with `reason: "purged"`. Rows the device hadn't pulled may be gone. The Worker vouches for a device that's in `devices` with a `last_pull_seq` that isn't `null` and isn't above `since`: one that has been pulling steadily since before the purge, or one paging through a bootstrap. An unknown or forgotten device, one that has never pulled, and a cursor that went back are refused. The 409 sets the device's `last_pull_seq` to `null`, so it's refused until it pulls from `0`. A pull from `0` is always allowed.

The query walks the `state_seq` index (`SEARCH state USING INDEX state_seq (seq>?)`); a test checks the plan.

### `POST /v1/purge`

Removes old tombstoned rows from `state` (6.1, D27). Needs `X-BackLog-Device`, or it's a 400; the device is recorded first, so it counts toward the horizon. Values are sealed, so the Worker can't see which rows are deleted: a device puts them forward, and the Worker checks what it can.

Request, at most **100** groups and **500** rows across them, roots included:

```json
{ "groups": [
  { "tbl": "task", "row_id": "r1", "deleted_hlc": "1788681052000-0000-devA",
    "with": [{ "tbl": "task_context", "row_id": "r1:c1" }, { "tbl": "task_field", "row_id": "r1:due" }] }
] }
```

- The root is the deleted row. `deleted_hlc` is its `deleted_at` stamp as the device has it, or `null` for a root the device doesn't have.
- `with` lists the rows that go with it: a task's `task_context` and `task_field` rows, a list's and a status's `list_status` rows, a context's `task_context` rows. Each row is a (`tbl`, `row_id`) pair, and every field of it goes.

A group is purged, whole and in one D1 batch, when both of these hold:
- The root's stored `deleted_at` has exactly `deleted_hlc`, and that stamp's wall time is at least the purge age (**90 days**) old. Or the root has no rows left in `state`.
- No row of the group has a `seq` above the **horizon**: the lowest `last_pull_seq` in `devices`, where a device that never pulled counts as 0. Every device has then pulled each row's last change. Forgetting a device (below) takes it out.

Otherwise the group is kept, untouched. Purging raises `purge_seq` to the highest `seq` among the rows it removed. Response `200`, with `results` in request order:

```json
{ "results": ["purged", "kept"], "purge_seq": 41, "server_time": 1796457052431 }
```

A repeated group whose rows are already gone answers `purged`. `PURGE_AFTER_MS` replaces the 90 days only when the Worker runs with `DEV_MODE=1`, for 3.4's purge scenarios.

### `GET /v1/devices`

The devices the horizon waits for, most recently seen first. `X-BackLog-Device` is optional here.

```json
{
  "devices": [{ "device_id": "devA", "name": "Mac", "last_pull_seq": 40, "last_seen_at": 1796457052000 }],
  "horizon": 40,
  "purge_seq": 12,
  "server_time": 1796457052478
}
```

`last_pull_seq` is `null` for a device that hasn't pulled since it was recorded. `last_seen_at` is accurate to an hour.

### `POST /v1/devices/forget`

Settings' "Forget device" (D27). Request `{ "device_id": "devB" }`. Response `200`: `{ "forgotten": true, "server_time": … }`, or `false` when there was no such device. The device stops holding the horizon back. If it syncs again it's recorded again; if a purge passed its cursor meanwhile, its next pull gets `resync_required` with `reason: "purged"`.

## Errors

Every error body is `{ "error": "<code>", … }`.

| Status | `error` | When | What the client does |
| --- | --- | --- | --- |
| 400 | `bad_request` | Malformed body, change, HLC, query parameter or header. `message` says which | A bug: report it, don't retry the same request |
| 401 | `unauthorized` | Missing or wrong bearer token. Carries `WWW-Authenticate: Bearer` | Stop syncing and show the pairing error |
| 404 | `not_found` | Unknown path | |
| 405 | `method_not_allowed` | Wrong method. `Allow` names the right one | |
| 409 | `resync_required` | Carries `reason`, `max_seq` and `purge_seq`. `reason: "replaced"`: `since` is above `max_seq`, so the Worker never handed that number out, and its database was replaced. `reason: "purged"`: rows past the device's cursor were purged (6.1, under pull) | `replaced`: pull again from `since=0`, and push every local field again (reset the pushed cursor), so the new database gets everything. `purged`: pull everything from `since=0`, then drop the synced rows the Worker no longer has, with their unpushed edits, and push only what's left (D27). Pushing it all back would bring purged rows back |
| 429 | `d1_daily_limit` | D1's free-tier daily row read or write limit is used up. Carries `limit` (`read` or `write`), `retry_at` (epoch ms of the next 00:00 UTC) and `Retry-After` as an HTTP date (`Sun, 06 Dec 2026 00:00:00 GMT`) | Pause pushes and pulls until `retry_at`; the sync dot turns amber (D17) |
| 500 | `not_configured` | The `AUTH_TOKEN` secret isn't set | Show it as a setup error |
| 500 | `internal` | Anything else. The message is logged, not returned | Back off and retry (D17) |
| 503 | `overloaded` | D1 says the database is overloaded. `Retry-After: 10` | Back off and retry |

D1 reports the daily limit by throwing "Your account has exceeded D1's free tier daily row read limit. …" (or "… row write limit. …") from every query until 00:00 UTC (D1 error list, checked 5 Dec 2026). The Worker matches "free tier daily row (read|write) limit", ignoring case.

## Budget

Rough D1 cost per request, against the free tier's 5,000,000 rows read and 100,000 rows written a day:
- **Push:** about 3 reads per change (the field's row, the counter and the top of `state_seq`). An accepted change writes 2 rows (the row and its `state_seq` entry). The counter adds 1 write per push that accepted anything.
- **Pull:** 1 read per returned row, plus 2 (the counter and the look-ahead row).
- **Device bookkeeping:** 1 read per request. A write only when something changed, or once an hour.
- **Purge:** per group, a few reads per row for its checks, run three times (the check, `purge_seq` and the delete), plus the horizon. Each purged row writes 2 rows (the row and its `state_seq` entry). Clients send one purge a day at most, and only when they have tombstones past the age.

## Running it locally

```sh
cd worker
npm ci
printf 'AUTH_TOKEN=dev-token\nDEV_MODE=1\n' > .dev.vars        # gitignored
npx wrangler d1 migrations apply backlog --local
npx wrangler dev                                               # http://localhost:8787
npm test                                                       # vitest in the Workers runtime
npm run typecheck
```

After changing `wrangler.jsonc` or `.dev.vars`' keys, run `npx wrangler types` to regenerate `worker-configuration.d.ts`.
