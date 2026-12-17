#!/bin/sh
# Plays the 3.4 sync scenarios against a throwaway local Worker.
#
# Starts `wrangler dev` on a fresh local D1 in a temp folder, with DEV_MODE=1,
# a 3 s purge age (6.1) and the auth token of the scenarios' test secret
# (TEST_SECRET in Main.kt),
# runs `synctest scenarios`, then stops the Worker and deletes the folder.
# worker/.dev.vars and worker/.wrangler are left alone.
#
#   synctest/run.sh                          every scenario
#   synctest/run.sh --only notes-conflicts   some of them (comma-separated)
#   SYNCTEST_PORT=8791 synctest/run.sh       another port (default 8790)
#
# Needs JAVA_HOME (CLAUDE.md) and `npm ci` done in worker/.
set -eu

root=$(cd "$(dirname "$0")/.." && pwd)
port=${SYNCTEST_PORT:-8790}
url="http://127.0.0.1:$port"
# HKDF-derived from TEST_SECRET (D18); SyncSecretTest checks the derivation.
token=eQoLPrIsQJMBgbR9FJNa5LGVZcW4cslnwNB-1CJLNiA

state=$(mktemp -d "${TMPDIR:-/tmp}/backlog-synctest-worker.XXXXXX")
pid=
cleanup() {
    if [ -n "$pid" ]; then
        kill "$pid" 2>/dev/null || true
        wait "$pid" 2>/dev/null || true
    fi
    rm -rf "$state"
}
trap cleanup EXIT INT TERM

if curl -s -o /dev/null "$url/v1/ping"; then
    echo "Something is already listening on port $port; set SYNCTEST_PORT." >&2
    exit 1
fi

# Build first, so a compile error doesn't wait for the Worker.
(cd "$root" && ./gradlew -q :synctest:installDist)

# PURGE_AFTER_MS: the purge scenarios' tombstone age (SCENARIO_PURGE_AFTER_MS in Main.kt).
printf 'AUTH_TOKEN=%s\nDEV_MODE=1\nPURGE_AFTER_MS=3000\n' "$token" > "$state/worker.env"

cd "$root/worker"
npx wrangler d1 migrations apply backlog --local --persist-to "$state/d1" > "$state/migrations.log" 2>&1 \
    || { cat "$state/migrations.log" >&2; exit 1; }
npx wrangler dev --ip 127.0.0.1 --port "$port" --persist-to "$state/d1" --env-file "$state/worker.env" \
    > "$state/wrangler.log" 2>&1 &
pid=$!

# Ready when ping answers 200 with the test token.
tries=0
until [ "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $token" "$url/v1/ping")" = 200 ]; do
    tries=$((tries + 1))
    if [ $tries -gt 60 ] || ! kill -0 "$pid" 2>/dev/null; then
        echo "wrangler dev didn't come up on $url:" >&2
        cat "$state/wrangler.log" >&2
        exit 1
    fi
    sleep 1
done

"$root/synctest/build/install/synctest/bin/synctest" scenarios --url "$url" "$@"
