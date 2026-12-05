import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { classifyD1Error, nextUtcMidnight, simulatedDailyLimitMessage } from "../src/errors";
import worker, { type Env } from "../src/index";
import { call, change, hlc, TOKEN } from "./helpers";

/** A D1 binding whose every call fails with `message`, as D1 does once the daily limit is hit. */
function failingDb(message: string): D1Database {
  const fail = () => Promise.reject(new Error(message));
  const statement = { bind: () => statement, run: fail, all: fail, first: fail, raw: fail };
  return { prepare: () => statement, batch: fail, exec: fail } as unknown as D1Database;
}

function request(path: string, init: RequestInit = {}) {
  const headers = new Headers(init.headers);
  headers.set("Authorization", `Bearer ${TOKEN}`);
  return new Request(`https://sync.test${path}`, { ...init, headers });
}

const PUSH = () =>
  request("/v1/push", { method: "POST", body: JSON.stringify({ changes: [change("title", "x", hlc(Date.now()))] }) });

describe("D1 errors", () => {
  it.each([
    ["the documented read message", "Your account has exceeded D1's free tier daily row read limit. Upgrade to a paid plan or wait until tomorrow (midnight UTC) to continue.", "read"],
    ["the documented write message", "Your account has exceeded D1's free tier daily row write limit. Upgrade to a paid plan or wait until tomorrow (midnight UTC) to continue.", "write"],
    ["a D1_ERROR prefix and a link", simulatedDailyLimitMessage("write"), "write"],
    ["a curly apostrophe", "D1_ERROR: Your account has exceeded D1’s free tier daily row read limit.", "read"],
  ])("recognises the daily limit in %s", (_, message, which) => {
    expect(classifyD1Error(new Error(message))).toEqual({ kind: "daily_limit", which });
  });

  it.each([
    "Your account has exceeded D1's maximum account storage limit, please contact Cloudflare to raise your limit",
    "Exceeded maximum DB size.",
    "Too many API requests by single Worker invocation",
    "D1_ERROR: UNIQUE constraint failed: state.seq: SQLITE_CONSTRAINT",
  ])("doesn't take '%s' for the daily limit", (message) => {
    expect(classifyD1Error(new Error(message))).toEqual({ kind: "other" });
  });

  it("recognises an overloaded database", () => {
    expect(classifyD1Error(new Error("D1 DB is overloaded. Too many requests queued."))).toEqual({ kind: "overloaded" });
  });

  it.each([
    ["mid-day", "2026-12-05T14:30:00.000Z", "2026-12-06T00:00:00.000Z"],
    ["exactly midnight", "2026-12-05T00:00:00.000Z", "2026-12-06T00:00:00.000Z"],
    ["the last millisecond", "2026-12-05T23:59:59.999Z", "2026-12-06T00:00:00.000Z"],
    ["a month end", "2027-02-28T08:00:00.000Z", "2027-03-01T00:00:00.000Z"],
    ["a leap day", "2028-02-28T08:00:00.000Z", "2028-02-29T00:00:00.000Z"],
    ["a year end", "2026-12-31T23:00:00.000Z", "2027-01-01T00:00:00.000Z"],
  ])("finds the next 00:00 UTC at %s", (_, now, next) => {
    expect(new Date(nextUtcMidnight(Date.parse(now))).toISOString()).toBe(next);
  });
});

describe("429 mapping", () => {
  it.each(["read", "write"] as const)("maps the daily %s limit on push, pull and ping to 429 until 00:00 UTC", async (which) => {
    const e: Env = { DB: failingDb(simulatedDailyLimitMessage(which)), AUTH_TOKEN: TOKEN };
    for (const req of [PUSH(), request("/v1/pull?since=0"), request("/v1/ping", { headers: { "X-BackLog-Device": "devA" } })]) {
      const before = Date.now();
      const res = await worker.fetch(req, e);
      expect(res.status).toBe(429);
      const body = (await res.json()) as { error: string; limit: string; retry_at: number };
      expect(body).toEqual({ error: "d1_daily_limit", limit: which, retry_at: nextUtcMidnight(before) });
      expect(res.headers.get("Retry-After")).toBe(new Date(body.retry_at).toUTCString());
      expect(res.headers.get("Retry-After")).toMatch(/ 00:00:00 GMT$/);
      expect(res.headers.get("Date")).not.toBeNull();
    }
  });

  it("maps an overloaded database to 503", async () => {
    const res = await worker.fetch(PUSH(), { DB: failingDb("D1 DB is overloaded. Requests queued for too long."), AUTH_TOKEN: TOKEN });
    expect(res.status).toBe(503);
    expect(res.headers.get("Retry-After")).toBe("10");
  });

  it("maps any other failure to 500 without leaking the message", async () => {
    const res = await worker.fetch(PUSH(), { DB: failingDb("D1_ERROR: no such table: state"), AUTH_TOKEN: TOKEN });
    expect(res.status).toBe(500);
    expect(await res.json()).toEqual({ error: "internal" });
  });

  it("forces the limit with X-BackLog-Dev-Fail when DEV_MODE is on", async () => {
    const res = await call("/v1/pull?since=0", { headers: { "X-BackLog-Dev-Fail": "d1-daily-read" } });
    expect(res.status).toBe(429);
    expect(await res.json()).toEqual(expect.objectContaining({ error: "d1_daily_limit", limit: "read" }));
    const write = await call("/v1/ping", { headers: { "X-BackLog-Dev-Fail": "d1-daily-write" } });
    expect(write.status).toBe(429);
  });

  it("ignores X-BackLog-Dev-Fail without DEV_MODE", async () => {
    const res = await worker.fetch(request("/v1/ping", { headers: { "X-BackLog-Dev-Fail": "d1-daily-read" } }), {
      DB: env.DB,
      AUTH_TOKEN: TOKEN,
    });
    expect(res.status).toBe(200);
  });

  it("still checks auth before forcing anything", async () => {
    const res = await call("/v1/ping", { headers: { "X-BackLog-Dev-Fail": "d1-daily-read" } }, "wrong");
    expect(res.status).toBe(401);
  });
});
