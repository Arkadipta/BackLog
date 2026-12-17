package com.backlog.app.sync

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.Settings
import android.util.Log
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.backlog.app.MainActivity
import com.backlog.app.R
import com.backlog.app.remind.Channels
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** [SyncSystem] on the Keystore, WorkManager and the notifications. Make it on the main thread. */
class AndroidSyncSystem(context: Context) : SyncSystem {
    private val context = context.applicationContext
    private val notifications = NotificationManagerCompat.from(context)

    override val secrets = KeystoreSecretStore(context)

    override val deviceName: String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private val _inForeground = MutableStateFlow(false)
    override val inForeground: StateFlow<Boolean> = _inForeground.asStateFlow()

    init {
        // Covers every activity, and doesn't take a rotation for leaving.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { _inForeground.value = true }
            override fun onStop(owner: LifecycleOwner) { _inForeground.value = false }
        })
    }

    override fun syncPeriodically(needsNetwork: Boolean) = SyncWorker.periodically(context, needsNetwork)

    override fun syncSoon(needsNetwork: Boolean) = SyncWorker.soon(context, needsNetwork)

    override fun cancelWork() = SyncWorker.cancel(context)

    @SuppressLint("MissingPermission") // Checked first, which lint can't follow.
    override fun showProblem(text: String): Boolean {
        val channel = notifications.getNotificationChannel(Channels.SYNC_PROBLEMS)
        if (!notifications.areNotificationsEnabled() || channel?.importance == NotificationManager.IMPORTANCE_NONE) return false
        // As the launcher does it. The amber dot on Home leads on to Settings › Sync.
        val open = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // In no group: the reminders' summary would count it, and take it away.
        val notification = NotificationCompat.Builder(context, Channels.SYNC_PROBLEMS)
            .setSmallIcon(R.drawable.ic_warning)
            .setContentTitle("BackLog isn’t syncing")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .build()
        notifications.notify(TAG, NOTIFICATION, notification)
        return true
    }

    override fun clearProblem() = notifications.cancel(TAG, NOTIFICATION)

    // The Syncthing folder (6.3) ---------------------------------------------------

    override val folderPicker = ActivityResultContracts.OpenDocumentTree()

    override fun keepFolder(folder: Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(folder, READ_WRITE)
        true
    } catch (e: SecurityException) {
        Log.e(TAG, "Couldn’t keep the folder’s grant", e)
        false
    }

    override fun releaseFolder(folder: Uri) {
        try {
            context.contentResolver.releasePersistableUriPermission(folder, READ_WRITE)
        } catch (_: SecurityException) {
            // Not held.
        }
    }

    override fun folderStore(folder: Uri) = DocumentFileStore(context.contentResolver, folder)

    override fun folderName(folder: Uri): String? = try {
        val root = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        context.contentResolver.query(root, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (e: Exception) {
        null
    }

    override fun watchFolder(folder: Uri, ownFolder: String, onChange: () -> Unit): AutoCloseable? = try {
        DocumentFileStore(context.contentResolver, folder).watch(FOLDER_ROOT, ownFolder, onChange)
    } catch (e: Exception) {
        Log.w(TAG, "Couldn’t watch the sync folder", e)
        null
    }

    private companion object {
        const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /** The folder BackLog writes inside the shared one (D28, `SyncthingTransport.ROOT`). */
        const val FOLDER_ROOT = "backlog-sync"
        const val TAG = "sync-problem"
        const val NOTIFICATION = 1
    }
}
