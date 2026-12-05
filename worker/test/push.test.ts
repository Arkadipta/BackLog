import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { compareHlc } from "../src/hlc";
import { call, change, hlc, pullPage, pushChanges } from "./helpers";

const T = Date.now() - 60_000;

async function stateRows() {
  return (await env.DB.prepare("SELECT * FROM state ORDER BY seq").all()).results;
}

describe("HLC comparison", () => {
  // Each pair is [lower, higher]. Whichever arrives first, the higher one wins.
  const pairs: [string, string, string][] = [
    ["wall time decides first", hlc(T, 0xffff, "zzz"), hlc(T + 1, 0, "aaa")],
    ["then the counter", hlc(T, 1, "zzz"), hlc(T, 2, "aaa")],
    ["counters compare as numbers in hex", hlc(T, 0x9, "a"), hlc(T, 0xa, "a")],
    ["equal wall time and counter: device id breaks the tie", hlc(T, 0, "devA"), hlc(T, 0, "devB")],
    ["device ids compare byte-wise (upper case before lower)", hlc(T, 0, "Zed"), hlc(T, 0, "abc")],
    ["a device id that extends another sorts after it", hlc(T, 0, "dev"), hlc(T, 0, "dev-2")],
  ];

  it.each(pairs)("%s", async (_, low, high) => {
    expect(compareHlc(low, high)).toBe(-1);

    // Higher first: the lower one is stale.
    expect((await pushChanges([change("title", "high", high)])).results).toEqual(["accepted"]);
    expect((await pushChanges([change("title", "low", low)])).results).toEqual(["stale"]);
    expect(await stateRows()).toEqual([expect.objectContaining({ value: '"high"', hlc: high })]);

    // Lower first, on another field: the higher one replaces it.
    expect((await pushChanges([change("notes_md", "low", low)])).results).toEqual(["accepted"]);
    expect((await pushChanges([change("notes_md", "high", high)])).results).toEqual(["accepted"]);
    const notes = (await stateRows()).find((r) => r.field === "notes_md");
    expect(notes).toEqual(expect.objectContaining({ value: '"high"', hlc: high }));
  });
});

describe("push", () => {
  it("stores each field once, with the device from the HLC and the base", async () => {
    const res = await pushChanges([
      { ...change("title", "Buy milk", hlc(T, 0, "devA")), base_hlc: null },
      { ...change("notes_md", "2 litres", hlc(T, 1, "devA")), base_hlc: hlc(T - 5000, 0, "devB") },
      change("title", "List", hlc(T, 2, "devA"), "list1", "list"),
      change("due_time", null, hlc(T, 3, "devA")),
    ]);
    expect(res.results).toEqual(["accepted", "accepted", "accepted", "accepted"]);
    expect(res.max_seq).toBe(4);
    expect(await stateRows()).toEqual([
      { tbl: "task", row_id: "row1", field: "title", value: '"Buy milk"', hlc: hlc(T, 0, "devA"), device_id: "devA", base_hlc: null, seq: 1 },
      { tbl: "task", row_id: "row1", field: "notes_md", value: '"2 litres"', hlc: hlc(T, 1, "devA"), device_id: "devA", base_hlc: hlc(T - 5000, 0, "devB"), seq: 2 },
      { tbl: "list", row_id: "list1", field: "title", value: '"List"', hlc: hlc(T, 2, "devA"), device_id: "devA", base_hlc: null, seq: 3 },
      { tbl: "task", row_id: "row1", field: "due_time", value: "null", hlc: hlc(T, 3, "devA"), device_id: "devA", base_hlc: null, seq: 4 },
    ]);
  });

  it("gives new numbers only to accepted changes", async () => {
    await pushChanges([change("title", "a", hlc(T + 10)), change("priority", 1, hlc(T + 10))]);
    const res = await pushChanges([
      change("title", "old", hlc(T)), // stale
      change("notes_md", "n", hlc(T + 20)), // new field
      change("priority", 0, hlc(T)), // stale
      change("priority", 3, hlc(T + 20)), // newer
    ]);
    expect(res.results).toEqual(["stale", "accepted", "stale", "accepted"]);
    expect(res.max_seq).toBe(4);
    expect((await stateRows()).map((r) => [r.field, r.seq])).toEqual([
      ["title", 1],
      ["notes_md", 3],
      ["priority", 4],
    ]);
    const counter = await env.DB.prepare("SELECT value FROM meta WHERE key = 'seq'").first("value");
    expect(counter).toBe(4);
  });

  it("is idempotent: replaying a push changes nothing and hands out no numbers", async () => {
    const batch = [
      change("title", "a", hlc(T, 0)),
      change("title", "b", hlc(T, 1)), // same field later in the batch: wins
      change("priority", 2, hlc(T, 2)),
      { ...change("notes_md", "x", hlc(T, 3)), base_hlc: hlc(T - 1, 0, "devB") },
    ];
    const first = await pushChanges(batch);
    expect(first.results).toEqual(["accepted", "accepted", "accepted", "accepted"]);
    const state = await stateRows();
    expect(state.map((r) => [r.field, r.value, r.seq])).toEqual([
      ["title", '"b"', 2],
      ["priority", "2", 3],
      ["notes_md", '"x"', 4],
    ]);

    const replay = await pushChanges(batch);
    expect(replay.results).toEqual(["stale", "stale", "stale", "stale"]);
    expect(replay.max_seq).toBe(first.max_seq);
    expect(await stateRows()).toEqual(state);
    expect((await pullPage(first.max_seq)).changes).toEqual([]);
  });

  it("re-stamps an updated field, so a pull from the old cursor sees it once", async () => {
    await pushChanges([change("title", "a", hlc(T)), change("priority", 1, hlc(T))]);
    await pushChanges([change("title", "b", hlc(T + 1))]);
    const page = await pullPage(0);
    expect(page.changes.map((r) => [r.field, r.value, r.seq])).toEqual([
      ["priority", "1", 2],
      ["title", '"b"', 3],
    ]);
  });

  it("never reuses a number after the newest row is removed", async () => {
    await pushChanges([change("title", "a", hlc(T)), change("priority", 1, hlc(T))]);
    await env.DB.prepare("DELETE FROM state WHERE seq = 2").run(); // as 6.1's purge might
    const res = await pushChanges([change("notes_md", "n", hlc(T))]);
    expect(res.max_seq).toBe(3);
    expect((await stateRows()).map((r) => r.seq)).toEqual([1, 3]);
  });

  it("accepts 500 changes in one push", async () => {
    const changes = Array.from({ length: 500 }, (_, i) => change("title", `t${i}`, hlc(T, i), `row${i}`));
    const res = await pushChanges(changes);
    expect(res.results.filter((r) => r === "accepted")).toHaveLength(500);
    expect(res.max_seq).toBe(500);
  });

  it("accepts an empty push", async () => {
    expect(await pushChanges([])).toEqual(expect.objectContaining({ results: [], max_seq: 0 }));
  });

  it.each([
    ["501 changes", { changes: Array.from({ length: 501 }, (_, i) => change("title", i, hlc(T), `r${i}`)) }],
    ["no changes array", { change: [] }],
    ["a non-object change", { changes: ["x"] }],
    ["a missing field name", { changes: [{ ...change("title", 1, hlc(T)), field: "" }] }],
    ["a non-string value", { changes: [{ ...change("title", 1, hlc(T)), value: 1 }] }],
    ["a null value", { changes: [{ ...change("title", 1, hlc(T)), value: null }] }],
    ["an upper-case counter", { changes: [change("title", 1, `${String(T).padStart(13, "0")}-000A-devA`)] }],
    ["a short wall time", { changes: [change("title", 1, `${T}`.slice(1) + "-0000-devA")] }],
    ["a device id with a space", { changes: [change("title", 1, hlc(T, 0, "dev A"))] }],
    ["a malformed base", { changes: [{ ...change("title", 1, hlc(T)), base_hlc: "yesterday" }] }],
  ])("refuses a push with %s, writing nothing", async (_, body) => {
    const changes = [change("title", "fine", hlc(T)), ...((body as { changes?: unknown[] }).changes ?? [])];
    const res = await call("/v1/push", {
      method: "POST",
      body: JSON.stringify("changes" in body ? { changes } : body),
    });
    expect(res.status).toBe(400);
    expect(await res.json()).toEqual(expect.objectContaining({ error: "bad_request" }));
    expect(await stateRows()).toEqual([]);
  });
});

describe("clock skew", () => {
  it("refuses changes stamped more than 5 min ahead and stores the rest", async () => {
    const now = Date.now();
    const res = await pushChanges([
      change("title", "fast", hlc(now + 5 * 60_000 + 30_000)),
      change("priority", 1, hlc(now + 4 * 60_000)),
      change("notes_md", "way fast", hlc(now + 24 * 3600_000)),
      change("due_date", "2026-12-05", hlc(now - 1000)),
    ]);
    expect(res.results).toEqual(["clock_skew", "accepted", "clock_skew", "accepted"]);
    expect(res.max_seq).toBe(2);
    expect((await stateRows()).map((r) => r.field)).toEqual(["priority", "due_date"]);
    expect(Math.abs(res.server_time - now)).toBeLessThan(60_000);
  });

  it("leaves the stored value alone when a skewed change would have won", async () => {
    const now = Date.now();
    await pushChanges([change("title", "real", hlc(now - 1000))]);
    const res = await pushChanges([change("title", "future", hlc(now + 10 * 60_000))]);
    expect(res.results).toEqual(["clock_skew"]);
    expect((await stateRows())[0]).toEqual(expect.objectContaining({ value: '"real"', seq: 1 }));
  });
});
