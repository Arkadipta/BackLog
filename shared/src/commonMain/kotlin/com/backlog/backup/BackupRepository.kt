package com.backlog.backup

import com.backlog.repo.Store
import kotlinx.coroutines.withContext

/** Why a file can't be imported. Nothing was written. */
enum class ImportRefusal {
    /** Not JSON, or not a BackLog export. */
    NOT_A_BACKUP,

    /** Made by a newer version of the app, in a format this one can't read. */
    NEWER_VERSION,

    /** A BackLog export with something missing or malformed. */
    DAMAGED,
}

sealed interface ImportResult {
    /**
     * [applied] field values were newer than what was here and were written;
     * 0 means everything in the file was already here, or older. [skipped] are
     * fields that this version of the app doesn't have.
     */
    data class Imported(val applied: Int, val skipped: Int) : ImportResult

    data class Refused(val reason: ImportRefusal) : ImportResult
}

/**
 * Export and import as one JSON file, which is also the backup (spec, Data
 * ownership; D20). The platforms read and write the file, as UTF-8.
 */
class BackupRepository internal constructor(private val store: Store) {
    /** Every list and task, deleted ones included, with each field's value and clock. */
    @Throws(Exception::class)
    suspend fun exportJson(): String = withContext(store.context) {
        val (changes, at) = store.write { store.engine.snapshot() to now }
        BackupFormat.encode(changes, at)
    }

    /**
     * Merges an exported file into this device's data, field by field, like a
     * sync: the newer edit of each field wins. So importing twice is the same
     * as importing once, an import never overwrites a newer edit, and it
     * doesn't bring back something deleted since the export. What it adds is
     * pushed at the next sync.
     */
    @Throws(Exception::class)
    suspend fun importJson(text: String): ImportResult = withContext(store.context) {
        when (val file = BackupFormat.decode(text)) {
            is BackupFormat.Decoded.Refused -> ImportResult.Refused(file.reason)
            is BackupFormat.Decoded.Changes -> {
                val result = store.write { store.engine.applyRemote(file.changes, relay = true) }
                ImportResult.Imported(result.applied, result.unknown)
            }
        }
    }
}
