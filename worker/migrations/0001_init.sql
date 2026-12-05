-- The winning value of every synced field (spec: Sync › Phase 1; D16).
-- `value` is opaque to the Worker: the client's JSON text, or from 3.3 the
-- D18 envelope. `hlc` uses D11's fixed-width encoding, so `>` on TEXT
-- (BINARY collation) is clock order. `seq` is restamped every time a row is
-- accepted, so a pull `WHERE seq > ?` sees each field's latest value once.
CREATE TABLE state (
    tbl       TEXT    NOT NULL,
    row_id    TEXT    NOT NULL,
    field     TEXT    NOT NULL,
    value     TEXT    NOT NULL,
    hlc       TEXT    NOT NULL,
    device_id TEXT    NOT NULL,
    base_hlc  TEXT,
    seq       INTEGER NOT NULL,
    PRIMARY KEY (tbl, row_id, field)
) WITHOUT ROWID;

-- Mandatory (spec, Free-tier budget): without it every pull scans the table,
-- and every scanned row counts against D1's daily read limit.
CREATE UNIQUE INDEX state_seq ON state (seq);

-- `seq` is the highest sequence number ever handed out. It survives the
-- deletion of the newest rows (tombstone purging, 6.1), so a number is never
-- reused.
CREATE TABLE meta (
    key   TEXT    PRIMARY KEY NOT NULL,
    value INTEGER NOT NULL
);
INSERT INTO meta (key, value) VALUES ('seq', 0);

-- One row per device that sent X-BackLog-Device (D16). 6.1 purges tombstones
-- that every active device has pulled past (D27).
CREATE TABLE devices (
    device_id     TEXT    PRIMARY KEY NOT NULL,
    name          TEXT,
    last_pull_seq INTEGER,
    last_seen_at  INTEGER NOT NULL
);
