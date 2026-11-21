package com.backlog.repo

import com.backlog.sync.FieldEdit
import com.backlog.sync.FieldRegistry

/**
 * The inverse of one write: the previous value of every field it changed
 * (D15). Every repository write returns one. Hand it to [UndoRepository.undo]
 * to undo the write; that applies the old values as new local edits with new
 * clocks, so the undo syncs like any other edit. History is never rewritten.
 *
 * On the Mac this goes into `UndoManager`; on Android, behind the snackbar's
 * Undo. It's immutable and safe to keep on any thread.
 */
class UndoSet internal constructor(internal val edits: List<FieldEdit>) {
    /** True when the write changed nothing, so there's nothing to undo. */
    val isEmpty: Boolean get() = edits.isEmpty()

    /**
     * One set that undoes this write and then [earlier], for a UI action made
     * of several writes. [earlier] must be the inverse of a write made before
     * this one.
     */
    fun then(earlier: UndoSet): UndoSet = when {
        isEmpty -> earlier
        earlier.isEmpty -> this
        // Applied in order, so for a field both touched, earlier's older value is written last and wins.
        else -> UndoSet(edits + earlier.edits)
    }

    override fun equals(other: Any?): Boolean = other is UndoSet && other.edits == edits

    override fun hashCode(): Int = edits.hashCode()

    override fun toString(): String = "UndoSet(${edits.size} edits)"

    companion object {
        val EMPTY = UndoSet(emptyList())
    }
}

/** Applies [UndoSet]s. */
class UndoRepository internal constructor(private val store: Store) {
    /**
     * Writes the set's old values as new local edits, and returns the set
     * that redoes what was undone.
     *
     * Rows that no longer exist are skipped (a tombstone purged in 6.1). The
     * D14 repairs then run, because a remote edit that landed since the
     * original write can make an old value break an integrity rule: undoing an
     * outdent after the task gained notes on another device, for example. The
     * repair edits are ordinary local changes and aren't part of the redo set.
     */
    @Throws(Exception::class)
    suspend fun undo(set: UndoSet): UndoSet {
        if (set.isEmpty) return UndoSet.EMPTY
        return store.write {
            val edits = set.edits.filter { e ->
                val table = FieldRegistry.table(e.tbl)
                table != null && store.engine.rowExists(table, e.rowId)
            }
            val redo = commit(edits)
            store.engine.repair()
            redo
        }
    }
}
