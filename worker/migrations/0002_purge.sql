-- Purging old tombstones (6.1, D27).
--
-- `purge_seq` is the highest `seq` among the rows purged so far. A device
-- whose cursor is below it may have missed a purged row's last change, so a
-- pull from there (other than a bootstrap from 0) is refused with
-- `resync_required`, reason `purged` (API.md).
INSERT INTO meta (key, value) VALUES ('purge_seq', 0);
