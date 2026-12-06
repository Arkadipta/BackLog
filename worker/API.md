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
- The Worker records `since` as the device's `last_pull_seq`: the client is saying it has applied everything up to there. **Send only a `since` you have applied.** 6.1 purges tombstones by it (D27).

The query walks the `state_seq` index (`SEARCH state USING INDEX state_seq (seq>?)`); a test checks the plan.

## Errors

Every error body is `{ "error": "<code>", … }`.

| Status | `error` | When | What the client does |
| --- | --- | --- | --- |
| 400 | `bad_request` | Malformed body, change, HLC, query parameter or header. `message` says which | A bug: report it, don't retry the same request |
| 401 | `unauthorized` | Missing or wrong bearer token. Carries `WWW-Authenticate: Bearer` | Stop syncing and show the pairing error |
| 404 | `not_found` | Unknown path | |
| 405 | `method_not_allowed` | Wrong method. `Allow` names the right one | |
| 409 | `resync_required` | `since` is above `max_seq`: the Worker never handed that number out, so its database was replaced. Carries `max_seq` | Pull again from `since=0`, and push every local field again (reset the pushed cursor), so the new database gets everything. 6.1 will also send this when a cursor is older than the purge horizon |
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
