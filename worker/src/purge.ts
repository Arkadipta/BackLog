/**
 * Purging old tombstones and forgetting devices (6.1, D27). worker/API.md is
 * the contract.
 *
 * The Worker can't tell a tombstone from a live row: values are sealed (D18).
 * So devices put rows forward, in groups, and the Worker checks what it can
 * see before it deletes them:
 * - the group's root still has the tombstone stamp the device saw, and that
 *   stamp is older than the purge age; or the root is gone already;
 * - every active device has pulled past every row of the group, so none of
 *   them can miss a change to it.
 * A group goes whole or not at all, in one D1 batch, which is atomic.
 */
/** The age a tombstone's stamp must pass before it can be purged (spec, Data model). */
export const PURGE_AFTER_MS = 90 * 24 * 60 * 60 * 1000;
/** The most groups, and the most rows across them, in one purge request. */
export const MAX_PURGE_GROUPS = 100;
export const MAX_PURGE_ROWS = 500;

export interface RowRef {
  tbl: string;
  row_id: string;
}

export interface PurgeGroup extends RowRef {
  /** The root's `deleted_at` stamp as the device has it, or null for a root the device doesn't have. */
  deleted_hlc: string | null;
  /** Rows that go with the root: a task's links and fields, a list's status set. */
  with: RowRef[];
}

export type PurgeResult = "purged" | "kept";

/**
 * The lowest `last_pull_seq` among the devices in `devices`: every one of them
 * has applied everything up to it. A device that never pulled counts as 0, so
 * it holds everything back until it does.
 */
const HORIZON = `(SELECT coalesce(min(coalesce(last_pull_seq, 0)), 0) FROM devices)`;

/** The group's rows, root included, from a JSON array of [tbl, row_id] pairs (?1). */
const GROUP = `g(tbl, row_id) AS (
    SELECT json_extract(value, '$[0]'), json_extract(value, '$[1]') FROM json_each(?1))`;

/**
 * Whether the group may go. ?2/?3 are the root, ?4 its `deleted_at` stamp (or
 * null) and ?5 the newest wall time a purgeable stamp may have.
 */
const OK = `(
    ((?4 IS NOT NULL AND EXISTS (
        SELECT 1 FROM state
        WHERE tbl = ?2 AND row_id = ?3 AND field = 'deleted_at' AND hlc = ?4
          AND CAST(substr(hlc, 1, 13) AS INTEGER) <= ?5))
     OR NOT EXISTS (SELECT 1 FROM state WHERE tbl = ?2 AND row_id = ?3))
    AND NOT EXISTS (
        SELECT 1 FROM state s JOIN g ON s.tbl = g.tbl AND s.row_id = g.row_id
        WHERE s.seq > ${HORIZON}))`;

export const CHECK = `WITH ${GROUP} SELECT ${OK} AS ok`;

export const RAISE_PURGE_SEQ = `
WITH ${GROUP}
UPDATE meta SET value = max(value, coalesce(
    (SELECT max(s.seq) FROM state s JOIN g ON s.tbl = g.tbl AND s.row_id = g.row_id), 0))
WHERE key = 'purge_seq' AND ${OK}`;

export const DELETE_GROUP = `
WITH ${GROUP}
DELETE FROM state WHERE (tbl, row_id) IN (SELECT tbl, row_id FROM g) AND ${OK}`;

const READ_PURGE_SEQ = `SELECT value FROM meta WHERE key = 'purge_seq'`;

/**
 * Purges each group that passes the checks above. [touch] records the calling
 * device first, so it counts toward the horizon.
 */
export async function purge(
  db: D1Database,
  groups: PurgeGroup[],
  touch: D1PreparedStatement,
  now: number,
  purgeAfterMs: number,
): Promise<{ results: PurgeResult[]; purgeSeq: number }> {
  const cutoff = now - purgeAfterMs;
  const statements: D1PreparedStatement[] = [touch];
  for (const g of groups) {
    const rows = JSON.stringify([[g.tbl, g.row_id], ...g.with.map((r) => [r.tbl, r.row_id])]);
    const args = [rows, g.tbl, g.row_id, g.deleted_hlc, cutoff] as const;
    statements.push(
      db.prepare(CHECK).bind(...args),
      db.prepare(RAISE_PURGE_SEQ).bind(...args),
      db.prepare(DELETE_GROUP).bind(...args),
    );
  }
  statements.push(db.prepare(READ_PURGE_SEQ));
  const out = await db.batch<{ ok?: number; value?: number }>(statements);
  const results = groups.map((_, i): PurgeResult => (out[1 + i * 3]!.results[0]!.ok ? "purged" : "kept"));
  const purgeSeq = out[out.length - 1]!.results[0]!.value!;
  return { results, purgeSeq };
}

export interface DeviceRow {
  device_id: string;
  name: string | null;
  last_pull_seq: number | null;
  last_seen_at: number;
}

/** Every device the Worker counts toward the horizon, and the horizon itself. */
export async function listDevices(
  db: D1Database,
  touch: D1PreparedStatement | null,
): Promise<{ devices: DeviceRow[]; horizon: number; purgeSeq: number }> {
  const statements = [
    db.prepare(`SELECT device_id, name, last_pull_seq, last_seen_at FROM devices ORDER BY last_seen_at DESC, device_id`),
    db.prepare(`SELECT ${HORIZON} AS horizon`),
    db.prepare(READ_PURGE_SEQ),
  ];
  if (touch) statements.unshift(touch);
  const out = await db.batch<Record<string, unknown>>(statements);
  const at = touch ? 1 : 0;
  return {
    devices: out[at]!.results as unknown as DeviceRow[],
    horizon: (out[at + 1]!.results[0] as { horizon: number }).horizon,
    purgeSeq: (out[at + 2]!.results[0] as { value: number }).value,
  };
}

/**
 * Removes a device from `devices`, so it no longer holds purging back (D27's
 * "Forget device"). If it syncs again it's recorded again; a cursor that fell
 * behind a purge meanwhile gets `resync_required` (reason `purged`).
 */
export async function forgetDevice(db: D1Database, deviceId: string, touch: D1PreparedStatement | null): Promise<boolean> {
  const forget = db.prepare(`DELETE FROM devices WHERE device_id = ?1 RETURNING device_id`).bind(deviceId);
  const out = await db.batch(touch ? [touch, forget] : [forget]);
  return out[out.length - 1]!.results.length > 0;
}
