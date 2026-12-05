/**
 * Maps D1 failures to responses a client can act on (D17).
 *
 * Since 1 Sep 2026 a free-plan account that passes its daily rows-read or
 * rows-written limit gets errors from every query until 00:00 UTC. D1's error
 * list (developers.cloudflare.com/d1/observability/debug-d1/, checked
 * 5 Dec 2026) gives the messages as
 *   "Your account has exceeded D1's free tier daily row read limit. Upgrade …"
 *   "Your account has exceeded D1's free tier daily row write limit. Upgrade …"
 * The thrown `Error.message` may carry a `D1_ERROR: ` prefix and a trailing
 * link, so only the stable middle is matched, without the apostrophe.
 */
const DAILY_LIMIT = /free tier daily row (read|write) limit/i;

/** "D1 DB is overloaded. Too many requests queued." and its two siblings. */
const OVERLOADED = /D1 DB is overloaded/i;

export type D1Failure =
  | { kind: "daily_limit"; which: "read" | "write" }
  | { kind: "overloaded" }
  | { kind: "other" };

export function classifyD1Error(e: unknown): D1Failure {
  const message = e instanceof Error ? e.message : String(e);
  const daily = DAILY_LIMIT.exec(message);
  if (daily) return { kind: "daily_limit", which: daily[1]!.toLowerCase() as "read" | "write" };
  if (OVERLOADED.test(message)) return { kind: "overloaded" };
  return { kind: "other" };
}

/** The next 00:00 UTC strictly after `nowMillis`: when D1's daily limits reset. */
export function nextUtcMidnight(nowMillis: number): number {
  const d = new Date(nowMillis);
  return Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate() + 1);
}

/** The messages D1 throws, for the dev-only failure switch (see API.md). */
export function simulatedDailyLimitMessage(which: "read" | "write"): string {
  return (
    `D1_ERROR: Your account has exceeded D1's free tier daily row ${which} limit. ` +
    "Upgrade to a paid plan or wait until tomorrow (midnight UTC) to continue. " +
    "See https://developers.cloudflare.com/d1/platform/limits/ for more details."
  );
}
