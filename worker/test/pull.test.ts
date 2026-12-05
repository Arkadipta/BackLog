import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { PULL } from "../src/sync";
import { call, change, hlc, pullPage, pushChanges, type Row } from "./helpers";

const T = Date.now() - 60_000;

async function seed(n: number) {
  await pushChanges(Array.from({ length: n }, (_, i) => change("title", `t${i}`, hlc(T, i), `row${i}`)));
}

/** Follows `next_seq` until `more` is false, as the 3.2 engine will. */
async function pullAll(since: number, limit: number) {
  const pages: { changes: Row[]; next_seq: number; more: boolean }[] = [];
  let cursor = since;
  for (;;) {
    const page = await pullPage(cursor, limit);
    pages.push(page);
    cursor = page.next_seq;
    if (!page.more) return pages;
  }
}

describe("pull", () => {
  it("pages with more and next_seq", async () => {
    await seed(7);
    const pages = await pullAll(0, 3);
    expect(pages.map((p) => [p.changes.map((r) => r.seq), p.next_seq, p.more])).toEqual([
      [[1, 2, 3], 3, true],
      [[4, 5, 6], 6, true],
      [[7], 7, false],
    ]);
    expect(pages.flatMap((p) => p.changes.map((r) => r.row_id))).toEqual(
      Array.from({ length: 7 }, (_, i) => `row${i}`),
    );
  });

  it("says no more when the last page is exactly full", async () => {
    await seed(6);
    const pages = await pullAll(0, 3);
    expect(pages.map((p) => [p.changes.length, p.more])).toEqual([
      [3, true],
      [3, false],
    ]);
  });

  it("returns an empty page at the end, keeping the cursor", async () => {
    await seed(2);
    expect(await pullPage(2, 3)).toEqual({ changes: [], next_seq: 2, more: false, max_seq: 2, server_time: expect.any(Number) });
    expect(await pullPage(0, 3)).toEqual(expect.objectContaining({ next_seq: 2, more: false, max_seq: 2 }));
  });

  it("returns every column a client needs", async () => {
    await pushChanges([{ ...change("notes_md", "x", hlc(T, 0, "devA")), base_hlc: hlc(T - 1, 0, "devB") }]);
    expect((await pullPage(0)).changes).toEqual([
      { seq: 1, tbl: "task", row_id: "row1", field: "notes_md", value: '"x"', hlc: hlc(T, 0, "devA"), base_hlc: hlc(T - 1, 0, "devB") },
    ]);
  });

  it("bootstraps a fresh device from since=0 across many pages", async () => {
    for (let batch = 0; batch < 5; batch++) {
      await pushChanges(Array.from({ length: 500 }, (_, i) => change("title", i, hlc(T, i), `b${batch}r${i}`)));
    }
    const pages = await pullAll(0, 500);
    expect(pages.map((p) => [p.changes.length, p.more])).toEqual([
      [500, true],
      [500, true],
      [500, true],
      [500, true],
      [500, false],
    ]);
    const seqs = pages.flatMap((p) => p.changes.map((r) => r.seq));
    expect(seqs).toEqual(Array.from({ length: 2500 }, (_, i) => i + 1));
  });

  it("defaults to 500 rows", async () => {
    await pushChanges(Array.from({ length: 500 }, (_, i) => change("title", i, hlc(T, i), `a${i}`)));
    await pushChanges([change("title", "last", hlc(T), "z")]);
    const page = await pullPage(0);
    expect([page.changes.length, page.more]).toEqual([500, true]);
  });

  it.each(["since=-1", "since=abc", "since=1.5", "since=0&limit=0", "since=0&limit=501", "since=0&limit=x"])(
    "refuses %s",
    async (query) => {
      const res = await call(`/v1/pull?${query}`);
      expect(res.status).toBe(400);
    },
  );

  it("asks for a resync when the cursor is past anything the server handed out", async () => {
    await seed(3);
    const res = await call("/v1/pull?since=4");
    expect(res.status).toBe(409);
    expect(await res.json()).toEqual(expect.objectContaining({ error: "resync_required", max_seq: 3 }));
  });

  it("walks the seq index (EXPLAIN QUERY PLAN)", async () => {
    await seed(10);
    const plan = await env.DB.prepare(`EXPLAIN QUERY PLAN ${PULL}`).bind(0, 501).all<{ detail: string }>();
    const details = plan.results.map((r) => r.detail);
    console.log("pull plan:", details);
    expect(details).toEqual([expect.stringMatching(/^SEARCH state USING INDEX state_seq \(seq>\?\)$/)]);
    expect(details.join(" ")).not.toMatch(/SCAN|TEMP B-TREE/);
  });
});
