package com.backlog.app.ui.settings

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import com.backlog.app.data.AppGraph
import com.backlog.backup.ImportRefusal
import com.backlog.backup.ImportResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.LocalDate

/** What the last export or import did, or why it couldn't. */
data class BackupOutcome(val text: String, val ok: Boolean)

/** Settings › Data: export everything as one JSON file and import it back (D20), through the system's file picker. */
class BackupViewModel(private val graph: AppGraph, private val files: ContentResolver) : ViewModel() {
    private val _outcome = MutableStateFlow<BackupOutcome?>(null)
    val outcome: StateFlow<BackupOutcome?> = _outcome.asStateFlow()

    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working.asStateFlow()

    /** Writes every list and task, deleted ones included, to the file the user just created. */
    fun exportTo(uri: Uri) = run {
        val json = graph.data.backups.exportJson()
        val name = withContext(Dispatchers.IO) {
            try {
                val out = files.openOutputStream(uri, "wt") ?: throw IOException("the file can’t be written")
                out.use { it.write(json.toByteArray()) }
            } catch (e: IOException) {
                // Half an export looks like a backup and isn't one.
                runCatching { DocumentsContract.deleteDocument(files, uri) }
                throw e
            }
            displayName(uri)
        }
        BackupOutcome("Saved “$name”.", ok = true)
    }

    /** Merges the file field by field, as a sync does: a newer edit here is never overwritten. */
    fun importFrom(uri: Uri) = run {
        val text = withContext(Dispatchers.IO) {
            val input = files.openInputStream(uri) ?: throw IOException("the file can’t be read")
            decodeUtf8(input.use { it.readBytes() })
        }
        if (text == null) return@run BackupOutcome(refusalMessage(ImportRefusal.NOT_A_BACKUP), ok = false)
        when (val result = graph.data.backups.importJson(text)) {
            is ImportResult.Imported -> BackupOutcome(importedMessage(result.applied, result.skipped), ok = true)
            is ImportResult.Refused -> BackupOutcome(refusalMessage(result.reason), ok = false)
        }
    }

    /** In the app's scope, so leaving Settings doesn't cut a file short. */
    private fun run(body: suspend () -> BackupOutcome) {
        if (_working.value) return
        _working.value = true
        _outcome.value = null
        graph.scope.launch {
            _outcome.value = try {
                body()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupOutcome("That didn’t work: ${e.message ?: e}", ok = false)
            } finally {
                _working.value = false
            }
        }
    }

    private fun displayName(uri: Uri): String =
        files.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { row ->
            if (row.moveToFirst()) row.getString(0) else null
        } ?: "the export"
}

/** `BackLog 2026-12-03.json`, as on the Mac. */
internal fun exportFileName(today: LocalDate = LocalDate.now()): String = "BackLog $today.json"

/** Null if it isn't UTF-8, so a photo isn't read as a text full of replacement characters. */
internal fun decodeUtf8(bytes: ByteArray): String? = try {
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    null
}

internal fun importedMessage(applied: Int, skipped: Int): String {
    val done = when (applied) {
        0 -> "Imported. Everything in the file was already here, or older."
        1 -> "Imported 1 change."
        else -> "Imported $applied changes."
    }
    return when (skipped) {
        0 -> done
        1 -> "$done 1 field this version doesn’t know was skipped."
        else -> "$done $skipped fields this version doesn’t know were skipped."
    }
}

internal fun refusalMessage(reason: ImportRefusal): String = when (reason) {
    ImportRefusal.NOT_A_BACKUP -> "That file isn’t a BackLog export. Nothing was imported."
    ImportRefusal.NEWER_VERSION -> "That file comes from a newer version of BackLog. Update BackLog, then import it again."
    ImportRefusal.DAMAGED -> "That export is damaged: something in it is missing or malformed. Nothing was imported."
}
