/**
 * D11's HLC encoding: `<wall ms, 13 digits>-<counter, 4 lower-case hex>-<device id>`.
 * Device ids are `[0-9A-Za-z_-]`, so plain string order (and SQLite's BINARY
 * collation) is clock order: wall time, then counter, then device id. The
 * pattern matches `Hlc.decodeOrNull` in shared/…/sync/Hlc.kt exactly.
 */
const HLC = /^(\d{13})-[0-9a-f]{4}-([0-9A-Za-z_-]{1,64})$/;
const DEVICE_ID = /^[0-9A-Za-z_-]{1,64}$/;

export interface ParsedHlc {
  wallMillis: number;
  deviceId: string;
}

export function parseHlc(s: unknown): ParsedHlc | null {
  if (typeof s !== "string") return null;
  const m = HLC.exec(s);
  if (!m) return null;
  return { wallMillis: Number(m[1]), deviceId: m[2]! };
}

export function isDeviceId(s: unknown): s is string {
  return typeof s === "string" && DEVICE_ID.test(s);
}

/** Clock order, the same as the Worker's SQL `>` and Kotlin's `Hlc.compareTo`. */
export function compareHlc(a: string, b: string): number {
  return a < b ? -1 : a > b ? 1 : 0;
}
