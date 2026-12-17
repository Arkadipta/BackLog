import { parseHlc } from "./hlc";

export const MAX_PUSH = 500;
export const MAX_PULL = 500;
/** Changes stamped further ahead of the Worker's clock are refused (spec, Risks). */
export const MAX_SKEW_MS = 5 * 60 * 1000;
/** `devices.last_seen_at` is rewritten at most this often when nothing else changed. */
export const LAST_SEEN_RESOLUTION_MS = 60 * 60 * 1000;

export interface PushChange {
  tbl: string;
  row_id: string;
  field: string;
  value: string;
  hlc: string;
  base_hlc: string | null;
}

export type PushResult = "accepted" | "stale" | "clock_skew";

export interface PullRow {
  seq: number;
  tbl: string;
  row_id: string;
  field: string;
  value: string;
  hlc: string;
  base_hlc: string | null;
}

export interface Device {
  id: string;
  name: string | null;
}

/**
 * Upserts one field where the incoming HLC is strictly higher (an equal HLC is
 * the same change replayed), and stamps it with the next `seq`.
 *
 * The next number is one above both the counter in `meta` and the highest
 * `seq` in `state`. Within a push, `meta` is only raised after the last
 * upsert, so each accepted change gets the number after the one before it, and
 * a stale change takes none. `max(seq)` reads one entry of `state_seq`.
 * `RETURNING` yields a row only when the change was written.
 */
const UPSERT = `
INSERT INTO state (tbl, row_id, field, value, hlc, device_id, base_hlc, seq)
VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7,
        max((SELECT value FROM meta WHERE key = 'seq'), coalesce((SELECT max(seq) FROM state), 0)) + 1)
ON CONFLICT (tbl, row_id, field) DO UPDATE SET
    value = excluded.value,
    hlc = excluded.hlc,
    device_id = excluded.device_id,
    base_hlc = excluded.base_hlc,
    seq = excluded.seq
WHERE excluded.hlc > state.hlc
RETURNING seq`;

const RAISE_COUNTER = `
UPDATE meta SET value = (SELECT max(seq) FROM state)
WHERE key = 'seq' AND value < coalesce((SELECT max(seq) FROM state), 0)`;

const READ_COUNTER = `SELECT value FROM meta WHERE key = 'seq'`;

/** The pull query. It must walk `state_seq` (spec); a test checks its plan. */
export const PULL = `
SELECT seq, tbl, row_id, field, value, hlc, base_hlc
FROM state
WHERE seq > ?1
ORDER BY seq
LIMIT ?2`;

/**
 * Records the device (D16). To spare D1's write budget, a request that changes
 * nothing but `last_seen_at` writes only when the stored time is over an hour
 * old; an idle device polling every 5 min would otherwise write 288 rows a day.
 */
const TOUCH_DEVICE = `
INSERT INTO devices (device_id, name, last_pull_seq, last_seen_at)
VALUES (?1, ?2, ?3, ?4)
ON CONFLICT (device_id) DO UPDATE SET
    name = coalesce(excluded.name, devices.name),
    last_pull_seq = coalesce(excluded.last_pull_seq, devices.last_pull_seq),
    last_seen_at = excluded.last_seen_at
WHERE (excluded.name IS NOT NULL AND excluded.name IS NOT devices.name)
   OR (excluded.last_pull_seq IS NOT NULL AND excluded.last_pull_seq IS NOT devices.last_pull_seq)
   OR devices.last_seen_at <= excluded.last_seen_at - ${LAST_SEEN_RESOLUTION_MS}`;

export function touchDevice(db: D1Database, device: Device, now: number, lastPullSeq: number | null) {
  return db.prepare(TOUCH_DEVICE).bind(device.id, device.name, lastPullSeq, now);
}

export async function touch(db: D1Database, device: Device | null, now: number): Promise<void> {
  if (device) await touchDevice(db, device, now, null).run();
}

/**
 * Applies a validated push in one D1 batch, which is atomic and counts as one
 * query against the per-invocation limit. Changes stamped too far ahead never
 * reach the database.
 */
export async function push(
  db: D1Database,
  changes: PushChange[],
  device: Device | null,
  now: number,
): Promise<{ results: PushResult[]; maxSeq: number }> {
  const results: PushResult[] = changes.map((c) =>
    parseHlc(c.hlc)!.wallMillis > now + MAX_SKEW_MS ? "clock_skew" : "stale",
  );
  const sent: number[] = [];
  const statements: D1PreparedStatement[] = [];
  changes.forEach((c, i) => {
    if (results[i] === "clock_skew") return;
    sent.push(i);
    statements.push(
      db.prepare(UPSERT).bind(c.tbl, c.row_id, c.field, c.value, c.hlc, parseHlc(c.hlc)!.deviceId, c.base_hlc),
    );
  });
  statements.push(db.prepare(RAISE_COUNTER), db.prepare(READ_COUNTER));
  if (device) statements.push(touchDevice(db, device, now, null));

  const out = await db.batch<{ seq?: number; value?: number }>(statements);
  sent.forEach((changeIndex, statementIndex) => {
    if (out[statementIndex]!.results.length > 0) results[changeIndex] = "accepted";
  });
  const maxSeq = out[sent.length + 1]!.results[0]!.value!;
  return { results, maxSeq };
}

const READ_PURGE_SEQ = `SELECT value FROM meta WHERE key = 'purge_seq'`;
const READ_DEVICE = `SELECT last_pull_seq FROM devices WHERE device_id = ?1`;
const UNVERIFY_DEVICE = `UPDATE devices SET last_pull_seq = NULL WHERE device_id = ?1`;

/**
 * A pull the Worker can't continue (409 `resync_required`):
 * - `replaced`: a cursor it never handed out, so its database was replaced;
 * - `purged`: a cursor behind a purge (6.1), so the device may have missed
 *   the last change to a row that's gone now.
 */
export class ResyncRequired extends Error {
  constructor(
    readonly reason: "replaced" | "purged",
    readonly since: number,
    readonly maxSeq: number,
    readonly purgeSeq: number,
  ) {
    super(
      reason === "replaced"
        ? `cursor ${since} is past the server's highest seq ${maxSeq}`
        : `cursor ${since} is behind purged rows up to seq ${purgeSeq}`,
    );
  }
}

/**
 * One page of rows above `since`, in `seq` order. Reads one row past the page
 * to learn whether there's more, and records `since` as the device's
 * `last_pull_seq`: everything up to it has been applied by that device.
 * Refuses a cursor it can't continue from ([ResyncRequired]).
 */
export async function pull(
  db: D1Database,
  since: number,
  limit: number,
  device: Device | null,
  now: number,
): Promise<{ rows: PullRow[]; nextSeq: number; more: boolean; maxSeq: number }> {
  const statements = [db.prepare(READ_COUNTER), db.prepare(READ_PURGE_SEQ), db.prepare(PULL).bind(since, limit + 1)];
  if (device) statements.push(db.prepare(READ_DEVICE).bind(device.id), touchDevice(db, device, now, since));
  const [counter, purged, page, known] = await db.batch(statements);
  const maxSeq = (counter!.results[0] as { value: number }).value;
  const purgeSeq = (purged!.results[0] as { value: number }).value;
  if (since > maxSeq) throw new ResyncRequired("replaced", since, maxSeq, purgeSeq);
  if (since > 0 && since < purgeSeq) {
    // Safe only for a device that was counted at a cursor at or below this
    // one: the horizon kept every purge at or below that cursor, so it has
    // applied every purged row's last change. Anyone else (unknown, forgotten,
    // never pulled, or a cursor gone back) may hold an old version of a
    // purged row. Its cursor isn't kept, so it counts as never having pulled
    // until it pulls from 0.
    const prior = (known?.results[0] as { last_pull_seq: number | null } | undefined)?.last_pull_seq ?? null;
    if (prior === null || since < prior) {
      if (device) await db.prepare(UNVERIFY_DEVICE).bind(device.id).run();
      throw new ResyncRequired("purged", since, maxSeq, purgeSeq);
    }
  }

  const fetched = page!.results as unknown as PullRow[];
  const more = fetched.length > limit;
  const rows = more ? fetched.slice(0, limit) : fetched;
  const nextSeq = rows.length > 0 ? rows[rows.length - 1]!.seq : since;
  return { rows, nextSeq, more, maxSeq };
}
