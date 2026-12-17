package com.backlog.app.sync

import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import com.backlog.sync.FileStore
import com.backlog.sync.SecretStore
import kotlinx.coroutines.flow.StateFlow

/** What sync needs from Android. The app uses [AndroidSyncSystem]; the tests use a fake. */
interface SyncSystem {
    val secrets: SecretStore

    /** The name other devices see for this phone (D16). */
    val deviceName: String

    /** Whether any of the app's screens is showing. */
    val inForeground: StateFlow<Boolean>

    /**
     * Syncs about every 15 minutes, with or without the app, until
     * [cancelWork]. [needsNetwork] for the Worker; a Syncthing folder is
     * read and written offline, and Syncthing sends it on later (6.3).
     */
    fun syncPeriodically(needsNetwork: Boolean)

    /** Syncs once in the background: as soon as the phone is online, if [needsNetwork]. */
    fun syncSoon(needsNetwork: Boolean)

    fun cancelWork()

    /** Posts a notification about sync. False if the phone doesn't allow it. */
    fun showProblem(text: String): Boolean

    fun clearProblem()

    // The Syncthing folder (6.3) ---------------------------------------------------

    /** Picks the Syncthing folder: the system's folder picker (Storage Access Framework). */
    val folderPicker: ActivityResultContract<Uri?, Uri?>

    /** Keeps the picker's grant to [folder] across restarts. False if Android refused. */
    fun keepFolder(folder: Uri): Boolean

    /** Gives the grant back. */
    fun releaseFolder(folder: Uri)

    /** The folder as sync reads and writes it. */
    fun folderStore(folder: Uri): FileStore

    /** How Settings names the folder, such as `Sync`; null if it can't be read. */
    fun folderName(folder: Uri): String?

    /**
     * Calls [onChange] on the main thread when another device's files change
     * in [folder], until the result is closed. [ownFolder] is this phone's,
     * whose changes are its own. Null if changes can't be watched.
     */
    fun watchFolder(folder: Uri, ownFolder: String, onChange: () -> Unit): AutoCloseable?
}
