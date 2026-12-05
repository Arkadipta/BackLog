import { exports } from "cloudflare:workers";

export const TOKEN = "test-token";

/** A D11 stamp. */
export function hlc(wallMillis: number, counter = 0, device = "devA"): string {
  return `${String(wallMillis).padStart(13, "0")}-${counter.toString(16).padStart(4, "0")}-${device}`;
}

export interface Change {
  tbl: string;
  row_id: string;
  field: string;
  value: string;
  hlc: string;
  base_hlc?: string | null;
}

export function change(field: string, value: unknown, stamp: string, row = "row1", tbl = "task"): Change {
  return { tbl, row_id: row, field, value: JSON.stringify(value), hlc: stamp };
}

export function call(path: string, init: RequestInit = {}, token: string | null = TOKEN): Promise<Response> {
  const headers = new Headers(init.headers);
  if (token !== null) headers.set("Authorization", `Bearer ${token}`);
  return exports.default.fetch(new Request(`https://sync.test${path}`, { ...init, headers }));
}

export async function pushChanges(changes: Change[], headers: HeadersInit = {}) {
  const res = await call("/v1/push", {
    method: "POST",
    headers: { "Content-Type": "application/json", ...headers },
    body: JSON.stringify({ changes }),
  });
  if (res.status !== 200) throw new Error(`push: ${res.status} ${await res.text()}`);
  return (await res.json()) as { results: string[]; max_seq: number; server_time: number };
}

export interface Row {
  seq: number;
  tbl: string;
  row_id: string;
  field: string;
  value: string;
  hlc: string;
  base_hlc: string | null;
}

export async function pullPage(since: number, limit?: number, headers: HeadersInit = {}) {
  const query = limit === undefined ? `since=${since}` : `since=${since}&limit=${limit}`;
  const res = await call(`/v1/pull?${query}`, { headers });
  if (res.status !== 200) throw new Error(`pull: ${res.status} ${await res.text()}`);
  return (await res.json()) as { changes: Row[]; next_seq: number; more: boolean; max_seq: number };
}
