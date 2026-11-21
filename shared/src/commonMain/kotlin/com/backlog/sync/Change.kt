package com.backlog.sync

/**
 * One field's new value, stamped: the unit that `change_log` stores and every
 * transport carries (spec, Sync).
 *
 * @property value the JSON encoding of the value ([FieldValue.toJson]). It's
 *   kept as text because a remote value is only decoded when it's applied,
 *   leniently, against this version's [FieldRegistry].
 * @property baseHlc for `notes_md` only: the field's HLC just before the edit
 *   (D13). Null on other fields, and on notes changes from a source that
 *   doesn't track it, which counts as "saw nothing".
 */
internal data class Change(
    val tbl: String,
    val rowId: String,
    val field: String,
    val value: String,
    val hlc: Hlc,
    val baseHlc: Hlc? = null,
) {
    /** The device that made the change. D11 puts it in the HLC, so it can't disagree. */
    val deviceId: String get() = hlc.deviceId
}

/** A local edit before it's stamped: what repositories hand to [ChangeEngine.write]. */
internal data class FieldEdit(
    val tbl: String,
    val rowId: String,
    val field: String,
    val value: FieldValue,
) {
    companion object {
        fun text(tbl: String, rowId: String, field: String, value: String?) =
            FieldEdit(tbl, rowId, field, FieldValue.of(value))

        fun integer(tbl: String, rowId: String, field: String, value: Long?) =
            FieldEdit(tbl, rowId, field, FieldValue.of(value))
    }
}

/** What [ChangeEngine.applyRemote] did with a batch. */
internal data class ApplyResult(
    /** Changes that won and were written. */
    val applied: Int,
    /** Changes whose HLC was not above the field's: older, or already applied. */
    val ignored: Int,
    /** Changes to a table or field this version doesn't know; skipped. */
    val unknown: Int,
    /** Local changes written by D13 notes merges, now in `change_log`. */
    val notesMerges: List<Change>,
    /** Local changes written by D14 repairs, now in `change_log`. */
    val repairs: List<Change>,
) {
    /** Everything this apply added to the outbox. */
    val localChanges: List<Change> get() = notesMerges + repairs
}

/** The outbox since a transport's cursor, collapsed per field (D12). */
internal data class Outgoing(
    /** At most one change per (tbl, row, field), in the order of their latest edit. */
    val changes: List<Change>,
    /** The highest `change_log.seq` covered; the transport's next `pushed_seq`. */
    val throughSeq: Long,
)
