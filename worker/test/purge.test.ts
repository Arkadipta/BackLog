import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { CHECK, DELETE_GROUP, RAISE_PURGE_SEQ } from "../src/purge";
import { call, change, hlc, pullPage, pushChanges } from "./helpers";

const DAY = 86_400_000;
const OLD = Date.now() - 100 * DAY;
const RECENT = Date.now() - 10 * DAY;

const A = { "X-BackLog-Device": "devA" };
const B = { "X-BackLog-Device": "devB" };

interface Group {
  tbl: string;
  row_id: string;
  deleted_hlc: string | null;
  with?: { tbl: string; row_id: string }[];
}

async function purge(groups: Group[], headers: HeadersInit = A) {
  const res = await call("/v1/purge", {
    method: "POST",
    headers: { "Content-Type": "application/json", ...headers },
    body: JSON.stringify({ groups }),
  });
  if (res.status !== 200) throw new Error(`purge: ${res.status} ${await res.text()}`);
  return (await res.json()) as { results: string[]; purge_seq: number };
}

async function devices(headers: HeadersInit = {}) {
  const res = await call("/v1/devices", { headers });
  expect(res.status).toBe(200);
  return (await res.json()) as {
    devices: { device_id: string; name: string | null; last_pull_seq: number | null; last_seen_at: number }[];
    horizon: number;
    purge_seq: number;
  };
}

async function forget(deviceId: string, headers: HeadersInit = A) {
  const res = await call("/v1/devices/forget", {
    method: "POST",
    headers: { "Content-Type": "application/json", ...headers },
    body: JSON.stringify({ device_id: deviceId }),
  });
  expect(res.status).toBe(200);
  return ((await res.json()) as { forgotten: boolean }).forgotten;
}

async function rows() {
  const r = await env.DB.prepare("SELECT tbl, row_id, field FROM state ORDER BY seq").all<{ tbl: string; row_id: string; field: string }>();
  return r.results.map((x) => `${x.tbl}/${x.row_id}/${x.field}`);
}

/** A task deleted at [deletedAt], with one context link, and a live task beside it. Seqs 1–6. */
async function seedDeletedTask(deletedAt: number) {
  await pushChanges(
    [
      change("title", "Old", hlc(deletedAt - 1000, 0), "t1"),
      change("list_id", "inbox", hlc(deletedAt - 1000, 1), "t1"),
      change("task_id", "t1", hlc(deletedAt - 1000, 2), "l1", "task_context"),
      change("context_id", "c1", hlc(deletedAt - 1000, 3), "l1", "task_context"),
      change("deleted_at", deletedAt, hlc(deletedAt, 0), "t1"),
      change("title", "Live", hlc(Date.now() - 1000, 0), "t2"),
    ],
    A,
  );
}

/** Both devices pull everything there is. */
async function pullAllDevices(...headers: HeadersInit[]) {
  for (const h of headers) {
    const { max_seq } = await pullPage(0, 500, h);
    await pullPage(max_seq, 500, h);
  }
}

const T1 = (deletedAt: number): Group => ({
  tbl: "task",
  row_id: "t1",
  deleted_hlc: hlc(deletedAt, 0),
  with: [{ tbl: "task_context", row_id: "l1" }],
});

describe("purge", () => {
  it("purges an old tombstone with the rows that go with it once every device has pulled past it", async () => {
    await seedDeletedTask(OLD);
    await pullAllDevices(A, B);

    const out = await purge([T1(OLD)]);
    expect(out).toEqual(expect.objectContaining({ results: ["purged"], purge_seq: 5 }));
    expect(await rows()).toEqual(["task/t2/title"]);
    expect((await pullPage(0)).changes.map((c) => c.row_id)).toEqual(["t2"]);
  });

  it("answers purged again for a group that's already gone, so every device can drop it", async () => {
    await seedDeletedTask(OLD);
    await pullAllDevices(A, B);
    await purge([T1(OLD)]);
    expect((await purge([T1(OLD)], B)).results).toEqual(["purged"]);
    expect(await rows()).toEqual(["task/t2/title"]);
  });

  it("keeps a tombstone younger than 90 days", async () => {
    await seedDeletedTask(RECENT);
    await pullAllDevices(A, B);
    expect((await purge([T1(RECENT)])).results).toEqual(["kept"]);
    expect((await rows()).length).toBe(6);
  });

  it("keeps a row whose tombstone stamp has changed, such as a restore", async () => {
    await seedDeletedTask(OLD);
    await pushChanges([change("deleted_at", null, hlc(Date.now() - 1000, 0), "t1")], A);
    await pullAllDevices(A, B);
    expect((await purge([T1(OLD)])).results).toEqual(["kept"]);
    expect((await rows()).length).toBe(6);
  });

  it("keeps a root it has when the device says it has none", async () => {
    await seedDeletedTask(OLD);
    await pullAllDevices(A, B);
    expect((await purge([{ tbl: "task", row_id: "t1", deleted_hlc: null }])).results).toEqual(["kept"]);
  });

  it("purges rows left behind by a root that's gone", async () => {
    await pushChanges([change("task_id", "gone", hlc(OLD, 0), "l9", "task_context")], A);
    await pullAllDevices(A);
    const out = await purge([{ tbl: "task", row_id: "gone", deleted_hlc: null, with: [{ tbl: "task_context", row_id: "l9" }] }]);
    expect(out.results).toEqual(["purged"]);
    expect(await rows()).toEqual([]);
  });

  it("waits for every device to pull past the group, and a forgotten device no longer holds it back", async () => {
    await seedDeletedTask(OLD);
    await pullAllDevices(A);
    await pullPage(3, 500, B); // B has applied up to seq 3 only

    expect((await purge([T1(OLD)])).results).toEqual(["kept"]);
    expect((await devices()).horizon).toBe(3);

    expect(await forget("devB")).toBe(true);
    expect((await purge([T1(OLD)])).results).toEqual(["purged"]);
  });

  it("counts a device that never pulled as having applied nothing", async () => {
    await seedDeletedTask(OLD);
    await pullAllDevices(A);
    await call("/v1/ping", { headers: B });
    expect((await purge([T1(OLD)])).results).toEqual(["kept"]);
  });

  it("keeps the whole group when one of its rows changed after a device's cursor", async () => {
    await seedDeletedTask(OLD);
    await pullAllDevices(A, B);
    await pushChanges([change("deleted_at", Date.now(), hlc(Date.now() - 1000, 0), "l1", "task_context")], A);
    expect((await purge([T1(OLD)])).results).toEqual(["kept"]);
    expect((await rows()).length).toBe(7);
  });

  it("takes each group on its own", async () => {
    await seedDeletedTask(OLD);
    await pullAllDevices(A, B);
    const out = await purge([T1(RECENT), T1(OLD), { tbl: "task", row_id: "t2", deleted_hlc: null }]);
    expect(out.results).toEqual(["kept", "purged", "kept"]);
  });

  it("reads state by its key, never scanning it (EXPLAIN QUERY PLAN)", async () => {
    await seedDeletedTask(OLD);
    for (const sql of [CHECK, RAISE_PURGE_SEQ, DELETE_GROUP]) {
      const plan = await env.DB.prepare(`EXPLAIN QUERY PLAN ${sql}`)
        .bind(JSON.stringify([["task", "t1"]]), "task", "t1", hlc(OLD), Date.now())
        .all<{ detail: string }>();
      const details = plan.results.map((r) => r.detail);
      console.log("purge plan:", details);
      expect(details.join(" | ")).not.toMatch(/SCAN state\b|SCAN s\b/);
    }
  });

  it("refuses a malformed request, and one without a device", async () => {
    const send = (body: unknown, headers: HeadersInit = A) =>
      call("/v1/purge", { method: "POST", headers: { "Content-Type": "application/json", ...headers }, body: JSON.stringify(body) });
    expect((await send({ groups: [] }, {})).status).toBe(400);
    expect((await send({})).status).toBe(400);
    expect((await send({ groups: [{ tbl: "task" }] })).status).toBe(400);
    expect((await send({ groups: [{ tbl: "task", row_id: "x", deleted_hlc: "nope" }] })).status).toBe(400);
    expect((await send({ groups: [{ tbl: "task", row_id: "x", with: [{ tbl: "" , row_id: "y" }] }] })).status).toBe(400);
    const many = Array.from({ length: 101 }, (_, i) => ({ tbl: "task", row_id: `r${i}`, deleted_hlc: null }));
    expect((await send({ groups: many })).status).toBe(400);
    const wide = [{ tbl: "task", row_id: "r", deleted_hlc: null, with: Array.from({ length: 500 }, (_, i) => ({ tbl: "x", row_id: `${i}` })) }];
    expect((await send({ groups: wide })).status).toBe(400);
    expect((await send({ groups: [] })).status).toBe(200);
  });
});

describe("resync after a purge", () => {
  it("refuses a cursor behind the purged rows, and lets a bootstrap or a newer cursor through", async () => {
    await seedDeletedTask(OLD);
    await pullAllDevices(A);
    await forget("devB");
    await purge([T1(OLD)]);

    for (const since of [1, 4]) {
      const res = await call(`/v1/pull?since=${since}`, { headers: B });
      expect(res.status).toBe(409);
      expect(await res.json()).toEqual(
        expect.objectContaining({ error: "resync_required", reason: "purged", purge_seq: 5, max_seq: 6 }),
      );
    }
    // The refused cursor isn't kept: B counts as never having pulled.
    expect((await devices()).devices.find((d) => d.device_id === "devB")?.last_pull_seq).toBeNull();
    expect((await pullPage(0, 500, B)).changes.map((c) => c.row_id)).toEqual(["t2"]);
    expect((await pullPage(5, 500, B)).changes.map((c) => c.row_id)).toEqual(["t2"]);
  });

  it("lets a device that pulled from 0 page on past the purge, as a bootstrap does", async () => {
    await seedDeletedTask(OLD);
    await pullAllDevices(A);
    await purge([T1(OLD)]);
    // B starts after the purge, one row a page: its cursors are below purge_seq.
    let since = 0;
    const seen: string[] = [];
    for (;;) {
      const page = await pullPage(since, 1, B);
      seen.push(...page.changes.map((c) => c.row_id));
      since = page.next_seq;
      if (!page.more) break;
    }
    expect(seen).toEqual(["t2"]);
  });

  it("refuses a cursor that went back below one it had pulled", async () => {
    await seedDeletedTask(OLD);
    await pullAllDevices(A, B);
    await purge([T1(OLD)]);
    const res = await call("/v1/pull?since=2", { headers: B });
    expect(res.status).toBe(409);
    expect(await res.json()).toEqual(expect.objectContaining({ reason: "purged" }));
  });

  it("refuses a cursor from a device that came back by pushing before it pulled", async () => {
    await seedDeletedTask(OLD);
    await pullAllDevices(A);
    await pullPage(3, 500, B);
    await forget("devB");
    await purge([T1(OLD)]);
    await pushChanges([change("title", "x", hlc(Date.now() - 1000), "t9")], B);
    const res = await call("/v1/pull?since=3", { headers: B });
    expect(res.status).toBe(409);
  });

  it("says why when the database was replaced", async () => {
    const res = await call("/v1/pull?since=4");
    expect(res.status).toBe(409);
    expect(await res.json()).toEqual(expect.objectContaining({ reason: "replaced", max_seq: 0 }));
  });
});

describe("devices", () => {
  it("lists devices with their cursors, and forgets one", async () => {
    await pushChanges([change("title", "x", hlc(Date.now() - 1000))], { ...A, "X-BackLog-Device-Name": "Mac" });
    await pullPage(1, 500, { ...B, "X-BackLog-Device-Name": "Phone" });
    const list = await devices();
    expect(list.devices.map((d) => [d.device_id, d.name, d.last_pull_seq]).sort()).toEqual([
      ["devA", "Mac", null],
      ["devB", "Phone", 1],
    ]);
    expect(list).toEqual(expect.objectContaining({ horizon: 0, purge_seq: 0 }));

    expect(await forget("devB")).toBe(true);
    expect(await forget("devB")).toBe(false);
    expect((await devices()).devices.map((d) => d.device_id)).toEqual(["devA"]);
  });

  it("records a forgotten device again when it syncs", async () => {
    await pullPage(0, 500, B);
    await forget("devB", {});
    await pullPage(0, 500, B);
    expect((await devices()).devices.map((d) => d.device_id)).toEqual(["devB"]);
  });

  it("refuses a malformed device id", async () => {
    const res = await call("/v1/devices/forget", { method: "POST", body: JSON.stringify({ device_id: "no spaces" }) });
    expect(res.status).toBe(400);
  });
});
