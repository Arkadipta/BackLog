package com.backlog.app.sync

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.backlog.app.appContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Syncs without the app. Android starts the process for it if it isn't running. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val again = try {
            withContext(Dispatchers.Main) { applicationContext.appContainer.syncInBackground() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Sync", "The background sync failed", e)
            false
        }
        // The periodic one comes round again anyway.
        return if (again && SOON in tags) Result.retry() else Result.success()
    }

    companion object {
        private const val PERIODIC = "sync-periodic"
        private const val SOON = "sync-soon"
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** For a Syncthing folder (6.3), which is read and written offline. */
        private val anytime = Constraints.NONE

        /**
         * Every 15 minutes, the shortest Android allows. One already set up keeps
         * its rhythm, with its constraint updated after a switch of transport.
         */
        fun periodically(context: Context, needsNetwork: Boolean) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(if (needsNetwork) online else anytime).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /** Replaces one that's waiting, or running: its cycle goes on, and the new one's call joins the next. */
        fun soon(context: Context, needsNetwork: Boolean) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(if (needsNetwork) online else anytime).addTag(SOON).build()
            WorkManager.getInstance(context).enqueueUniqueWork(SOON, ExistingWorkPolicy.REPLACE, request)
        }

        fun cancel(context: Context) {
            val work = WorkManager.getInstance(context)
            work.cancelUniqueWork(PERIODIC)
            work.cancelUniqueWork(SOON)
        }
    }
}
