package com.backlog.app.sync

import android.content.Context
import androidx.core.content.edit

/**
 * What sync remembers between processes, besides the secret: the pairing, and
 * how long it has been failing. A background sync usually has a process to
 * itself, so a failure that lasts can only be seen across them.
 */
class SyncRecord(context: Context, name: String = "sync") {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    /**
     * The Worker this phone is paired with, or null. Kept while it syncs
     * through Syncthing, for switching back. The secret is in the `SecretStore`.
     */
    var workerUrl: String?
        get() = prefs.getString(WORKER_URL, null)
        set(value) = prefs.edit { putString(WORKER_URL, value) }

    /**
     * The transport it syncs through (6.3): `cloudflare` or `syncthing`, or
     * null when not set up. A phone paired before 6.3 has only [workerUrl],
     * which means Cloudflare.
     */
    var transport: String?
        get() = prefs.getString(TRANSPORT, null)
        set(value) = prefs.edit { putString(TRANSPORT, value) }

    /** The Syncthing folder's tree URI, with a persisted grant (6.3). Kept while it syncs through the Worker. */
    var folderUri: String?
        get() = prefs.getString(FOLDER_URI, null)
        set(value) = prefs.edit { putString(FOLDER_URI, value) }

    /** When the first failure since the last success was, UTC ms; null when the last sync worked. */
    var failingSince: Long?
        get() = prefs.getLong(FAILING_SINCE, 0).takeIf { it > 0 }
        set(value) = prefs.edit { if (value == null) remove(FAILING_SINCE) else putLong(FAILING_SINCE, value) }

    /** Whether a notification has told of this run of failures. Once is enough, even if it was swiped away. */
    var toldOfProblem: Boolean
        get() = prefs.getBoolean(TOLD_OF_PROBLEM, false)
        set(value) = prefs.edit { putBoolean(TOLD_OF_PROBLEM, value) }

    fun clear() = prefs.edit { clear() }

    private companion object {
        const val WORKER_URL = "workerUrl"
        const val TRANSPORT = "transport"
        const val FOLDER_URI = "folderUri"
        const val FAILING_SINCE = "failingSince"
        const val TOLD_OF_PROBLEM = "toldOfProblem"
    }
}
