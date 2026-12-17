/**
 * BackLog's sync relay (spec: Sync › Phase 1; D16). It stores the winning value
 * of every field and hands out changes by sequence number; clients do all the
 * merging. The wire contract is worker/API.md.
 */
import { classifyD1Error, nextUtcMidnight, simulatedDailyLimitMessage } from "./errors";
import { isDeviceId, parseHlc } from "./hlc";
import {
  forgetDevice,
  listDevices,
  MAX_PURGE_GROUPS,
  MAX_PURGE_ROWS,
  purge,
  PURGE_AFTER_MS,
  type PurgeGroup,
  type RowRef,
} from "./purge";
import {
  type Device,
  MAX_PULL,
  MAX_PUSH,
  pull,
  push,
  type PushChange,
  ResyncRequired,
  touch,
  touchDevice,
} from "./sync";

export interface Env {
  DB: D1Database;
  /** The bearer token: D18's HKDF-derived auth token, set with `wrangler secret put`. */
  AUTH_TOKEN?: string;
  /** "1" only under `wrangler dev` and tests: enables X-BackLog-Dev-Fail and PURGE_AFTER_MS. */
  DEV_MODE?: string;
  /**
   * Dev only (DEV_MODE=1): the purge age in ms, in place of 90 days, so the
   * 6.1 scenarios can purge tombstones a few seconds old. Ignored otherwise.
   */
  PURGE_AFTER_MS?: string;
}

class BadRequest extends Error {}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const now = Date.now();
    try {
      return await handle(request, env, now);
    } catch (e) {
      return errorResponse(e, now);
    }
  },
} satisfies ExportedHandler<Env>;

async function handle(request: Request, env: Env, now: number): Promise<Response> {
  const url = new URL(request.url);
  const route = ROUTES[url.pathname];
  if (!route) return json({ error: "not_found" }, 404, now);
  if (request.method !== route.method) {
    return json({ error: "method_not_allowed" }, 405, now, { Allow: route.method });
  }

  if (!env.AUTH_TOKEN) return json({ error: "not_configured" }, 500, now);
  if (!(await authorized(request, env.AUTH_TOKEN))) {
    return json({ error: "unauthorized" }, 401, now, { "WWW-Authenticate": 'Bearer realm="backlog"' });
  }

  const device = readDevice(request);
  if (env.DEV_MODE === "1") simulateFailure(request);
  return route.handler({ request, url, env, device, now });
}

interface Context {
  request: Request;
  url: URL;
  env: Env;
  device: Device | null;
  now: number;
}

const ROUTES: Record<string, { method: string; handler: (c: Context) => Promise<Response> }> = {
  "/v1/ping": {
    method: "GET",
    handler: async ({ env, device, now }) => {
      await touch(env.DB, device, now);
      return json({ ok: true, server_time: now }, 200, now);
    },
  },
  "/v1/push": {
    method: "POST",
    handler: async ({ request, env, device, now }) => {
      const changes = parsePush(await readJson(request));
      const { results, maxSeq } = await push(env.DB, changes, device, now);
      return json({ results, max_seq: maxSeq, server_time: now }, 200, now);
    },
  },
  "/v1/purge": {
    method: "POST",
    handler: async ({ request, env, device, now }) => {
      if (!device) throw new BadRequest("purge needs X-BackLog-Device");
      const groups = parsePurge(await readJson(request));
      const { results, purgeSeq } = await purge(env.DB, groups, touchDevice(env.DB, device, now, null), now, purgeAfter(env));
      return json({ results, purge_seq: purgeSeq, server_time: now }, 200, now);
    },
  },
  "/v1/devices": {
    method: "GET",
    handler: async ({ env, device, now }) => {
      const touchSelf = device ? touchDevice(env.DB, device, now, null) : null;
      const { devices, horizon, purgeSeq } = await listDevices(env.DB, touchSelf);
      return json({ devices, horizon, purge_seq: purgeSeq, server_time: now }, 200, now);
    },
  },
  "/v1/devices/forget": {
    method: "POST",
    handler: async ({ request, env, device, now }) => {
      const body = await readJson(request);
      const id = (body as { device_id?: unknown } | null)?.device_id;
      if (typeof id !== "string" || !isDeviceId(id)) throw new BadRequest("body must be {\"device_id\": \"…\"}");
      const touchSelf = device ? touchDevice(env.DB, device, now, null) : null;
      const forgotten = await forgetDevice(env.DB, id, touchSelf);
      return json({ forgotten, server_time: now }, 200, now);
    },
  },
  "/v1/pull": {
    method: "GET",
    handler: async ({ url, env, device, now }) => {
      const since = intParam(url, "since", 0, 0, Number.MAX_SAFE_INTEGER);
      const limit = intParam(url, "limit", MAX_PULL, 1, MAX_PULL);
      const page = await pull(env.DB, since, limit, device, now);
      return json(
        { changes: page.rows, next_seq: page.nextSeq, more: page.more, max_seq: page.maxSeq, server_time: now },
        200,
        now,
      );
    },
  },
};

/**
 * Compares SHA-256 digests in constant time, so neither the token's content nor
 * its length leaks through timing.
 */
async function authorized(request: Request, token: string): Promise<boolean> {
  const header = request.headers.get("Authorization") ?? "";
  const match = /^Bearer (.+)$/.exec(header);
  if (!match) return false;
  const encoder = new TextEncoder();
  const [given, expected] = await Promise.all([
    crypto.subtle.digest("SHA-256", encoder.encode(match[1]!)),
    crypto.subtle.digest("SHA-256", encoder.encode(token)),
  ]);
  return crypto.subtle.timingSafeEqual(given, expected);
}

function readDevice(request: Request): Device | null {
  const id = request.headers.get("X-BackLog-Device");
  if (id === null) return null;
  if (!isDeviceId(id)) throw new BadRequest("X-BackLog-Device must match [0-9A-Za-z_-]{1,64}");
  const rawName = request.headers.get("X-BackLog-Device-Name");
  let name: string | null = null;
  if (rawName !== null) {
    try {
      name = decodeURIComponent(rawName);
    } catch {
      throw new BadRequest("X-BackLog-Device-Name must be percent-encoded UTF-8");
    }
    if (name.length === 0 || name.length > 100) throw new BadRequest("X-BackLog-Device-Name must be 1–100 characters");
  }
  return { id, name };
}

/** Dev only (DEV_MODE=1): `X-BackLog-Dev-Fail: d1-daily-read` makes D1's limit error happen now. */
function simulateFailure(request: Request): void {
  const fail = request.headers.get("X-BackLog-Dev-Fail");
  if (fail === "d1-daily-read") throw new Error(simulatedDailyLimitMessage("read"));
  if (fail === "d1-daily-write") throw new Error(simulatedDailyLimitMessage("write"));
}

async function readJson(request: Request): Promise<unknown> {
  try {
    return await request.json();
  } catch {
    throw new BadRequest("body must be JSON");
  }
}

const NAME_MAX = 200;

function parsePush(body: unknown): PushChange[] {
  if (typeof body !== "object" || body === null || !Array.isArray((body as { changes?: unknown }).changes)) {
    throw new BadRequest("body must be {\"changes\": [...]}");
  }
  const raw = (body as { changes: unknown[] }).changes;
  if (raw.length > MAX_PUSH) throw new BadRequest(`at most ${MAX_PUSH} changes per push`);
  return raw.map((c, i) => {
    const at = `changes[${i}]`;
    if (typeof c !== "object" || c === null) throw new BadRequest(`${at} must be an object`);
    const o = c as Record<string, unknown>;
    for (const key of ["tbl", "row_id", "field"] as const) {
      const v = o[key];
      if (typeof v !== "string" || v.length === 0 || v.length > NAME_MAX) {
        throw new BadRequest(`${at}.${key} must be a string of 1–${NAME_MAX} characters`);
      }
    }
    if (typeof o.value !== "string") throw new BadRequest(`${at}.value must be a string`);
    if (!parseHlc(o.hlc)) throw new BadRequest(`${at}.hlc is not a D11 HLC`);
    const base = o.base_hlc ?? null;
    if (base !== null && !parseHlc(base)) throw new BadRequest(`${at}.base_hlc is not a D11 HLC`);
    return {
      tbl: o.tbl as string,
      row_id: o.row_id as string,
      field: o.field as string,
      value: o.value,
      hlc: o.hlc as string,
      base_hlc: base as string | null,
    };
  });
}

function purgeAfter(env: Env): number {
  if (env.DEV_MODE === "1" && env.PURGE_AFTER_MS !== undefined && /^\d+$/.test(env.PURGE_AFTER_MS)) {
    return Number(env.PURGE_AFTER_MS);
  }
  return PURGE_AFTER_MS;
}

function parseRowRef(o: unknown, at: string): RowRef {
  if (typeof o !== "object" || o === null) throw new BadRequest(`${at} must be an object`);
  const r = o as Record<string, unknown>;
  for (const key of ["tbl", "row_id"] as const) {
    const v = r[key];
    if (typeof v !== "string" || v.length === 0 || v.length > NAME_MAX) {
      throw new BadRequest(`${at}.${key} must be a string of 1–${NAME_MAX} characters`);
    }
  }
  return { tbl: r.tbl as string, row_id: r.row_id as string };
}

function parsePurge(body: unknown): PurgeGroup[] {
  if (typeof body !== "object" || body === null || !Array.isArray((body as { groups?: unknown }).groups)) {
    throw new BadRequest("body must be {\"groups\": [...]}");
  }
  const raw = (body as { groups: unknown[] }).groups;
  if (raw.length > MAX_PURGE_GROUPS) throw new BadRequest(`at most ${MAX_PURGE_GROUPS} groups per purge`);
  let rows = 0;
  const groups = raw.map((g, i) => {
    const at = `groups[${i}]`;
    const root = parseRowRef(g, at);
    const o = g as Record<string, unknown>;
    const stamp = o.deleted_hlc ?? null;
    if (stamp !== null && !parseHlc(stamp)) throw new BadRequest(`${at}.deleted_hlc is not a D11 HLC`);
    const withRaw = o.with ?? [];
    if (!Array.isArray(withRaw)) throw new BadRequest(`${at}.with must be an array`);
    const others = withRaw.map((r, j) => parseRowRef(r, `${at}.with[${j}]`));
    rows += 1 + others.length;
    return { ...root, deleted_hlc: stamp as string | null, with: others };
  });
  if (rows > MAX_PURGE_ROWS) throw new BadRequest(`at most ${MAX_PURGE_ROWS} rows per purge`);
  return groups;
}

function intParam(url: URL, name: string, fallback: number, min: number, max: number): number {
  const raw = url.searchParams.get(name);
  if (raw === null) return fallback;
  if (!/^\d+$/.test(raw)) throw new BadRequest(`${name} must be a non-negative integer`);
  const n = Number(raw);
  if (n < min || n > max) throw new BadRequest(`${name} must be between ${min} and ${max}`);
  return n;
}

function errorResponse(e: unknown, now: number): Response {
  if (e instanceof BadRequest) return json({ error: "bad_request", message: e.message }, 400, now);
  if (e instanceof ResyncRequired) {
    return json(
      { error: "resync_required", reason: e.reason, message: e.message, max_seq: e.maxSeq, purge_seq: e.purgeSeq },
      409,
      now,
    );
  }
  const failure = classifyD1Error(e);
  switch (failure.kind) {
    case "daily_limit": {
      const retryAt = nextUtcMidnight(now);
      return json({ error: "d1_daily_limit", limit: failure.which, retry_at: retryAt }, 429, now, {
        "Retry-After": new Date(retryAt).toUTCString(),
      });
    }
    case "overloaded":
      return json({ error: "overloaded" }, 503, now, { "Retry-After": "10" });
    case "other":
      console.error("request failed", e);
      return json({ error: "internal" }, 500, now);
  }
}

/** Every response carries `Date`: clients take their clock offset from it (D17). */
function json(body: unknown, status: number, now: number, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      Date: new Date(now).toUTCString(),
      ...headers,
    },
  });
}
