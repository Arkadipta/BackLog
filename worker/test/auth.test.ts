import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import worker from "../src/index";
import { call, TOKEN } from "./helpers";

describe("auth", () => {
  it("accepts the right bearer token", async () => {
    const res = await call("/v1/ping");
    expect(res.status).toBe(200);
    const body = (await res.json()) as { ok: boolean; server_time: number };
    expect(body.ok).toBe(true);
    expect(Math.abs(body.server_time - Date.now())).toBeLessThan(60_000);
  });

  it.each([
    ["no header", null, undefined],
    ["a wrong token", "test-tokem", undefined],
    ["a shorter token", "test", undefined],
    ["a longer token", `${TOKEN}x`, undefined],
    ["an empty token", "", undefined],
    ["another scheme", null, `Basic ${btoa(`user:${TOKEN}`)}`],
    ["a lower-case scheme", null, `bearer ${TOKEN}`],
  ])("refuses %s with 401", async (_, token, raw) => {
    const headers: Record<string, string> = raw ? { Authorization: raw } : {};
    for (const [path, method] of [["/v1/ping", "GET"], ["/v1/pull?since=0", "GET"], ["/v1/push", "POST"]] as const) {
      const res = await call(path, { method, headers, body: method === "POST" ? '{"changes":[]}' : undefined }, token);
      expect(res.status).toBe(401);
      expect(res.headers.get("WWW-Authenticate")).toMatch(/^Bearer/);
      expect(await res.json()).toEqual({ error: "unauthorized" });
    }
  });

  it("refuses everything when AUTH_TOKEN isn't set", async () => {
    const req = new Request("https://sync.test/v1/ping", { headers: { Authorization: "Bearer " } });
    const res = await worker.fetch(req, { DB: env.DB });
    expect(res.status).toBe(500);
    expect(await res.json()).toEqual({ error: "not_configured" });
  });

  it("puts a Date header on every response", async () => {
    const responses = [
      await call("/v1/ping"),
      await call("/v1/ping", {}, "wrong"),
      await call("/v1/nope"),
      await call("/v1/push"),
      await call("/v1/pull?since=x"),
      await call("/v1/push", { method: "POST", body: "{" }),
    ];
    expect(responses.map((r) => r.status)).toEqual([200, 401, 404, 405, 400, 400]);
    for (const res of responses) {
      const date = Date.parse(res.headers.get("Date") ?? "");
      expect(Math.abs(date - Date.now())).toBeLessThan(60_000);
    }
  });
});

describe("devices", () => {
  async function devices() {
    return (await env.DB.prepare("SELECT * FROM devices ORDER BY device_id").all()).results;
  }

  it("records a device that names itself, with a percent-encoded name", async () => {
    const name = "Arkadipta’s MacBook — Pro";
    const res = await call("/v1/ping", {
      headers: { "X-BackLog-Device": "0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "X-BackLog-Device-Name": encodeURIComponent(name) },
    });
    expect(res.status).toBe(200);
    expect(await devices()).toEqual([
      expect.objectContaining({ device_id: "0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", name, last_pull_seq: null }),
    ]);
  });

  it("ignores requests without the header", async () => {
    await call("/v1/ping");
    expect(await devices()).toEqual([]);
  });

  it("refuses a malformed device id or name", async () => {
    expect((await call("/v1/ping", { headers: { "X-BackLog-Device": "dev A" } })).status).toBe(400);
    expect((await call("/v1/ping", { headers: { "X-BackLog-Device": "devA", "X-BackLog-Device-Name": "%E2%80" } })).status).toBe(400);
  });

  it("records last_pull_seq from pulls and keeps the name when a later request omits it", async () => {
    await call("/v1/ping", { headers: { "X-BackLog-Device": "devA", "X-BackLog-Device-Name": "Mac" } });
    await call("/v1/pull?since=0", { headers: { "X-BackLog-Device": "devA" } });
    expect(await devices()).toEqual([expect.objectContaining({ device_id: "devA", name: "Mac", last_pull_seq: 0 })]);
  });

  it("doesn't rewrite a row when only last_seen_at would change, within the hour", async () => {
    await call("/v1/ping", { headers: { "X-BackLog-Device": "devA" } });
    await env.DB.prepare("UPDATE devices SET last_seen_at = last_seen_at - 1000").run();
    const before = await devices();
    await call("/v1/ping", { headers: { "X-BackLog-Device": "devA" } });
    expect(await devices()).toEqual(before);

    await env.DB.prepare("UPDATE devices SET last_seen_at = last_seen_at - 3600000").run();
    await call("/v1/ping", { headers: { "X-BackLog-Device": "devA" } });
    const after = (await devices())[0] as { last_seen_at: number };
    expect(Math.abs(after.last_seen_at - Date.now())).toBeLessThan(60_000);
  });
});
