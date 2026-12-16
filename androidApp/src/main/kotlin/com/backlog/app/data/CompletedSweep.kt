package com.backlog.app.data

import android.util.Log
import com.backlog.LocalData
import kotlinx.coroutines.CancellationException

/**
 * Deletes each list's old completed tasks, by its "Delete completed tasks"
 * setting (D49, 5.22), and returns how many top-level tasks went. The sweep is
 * shared (`TaskRepository.sweepCompleted`); the app runs it when the database
 * opens, at midnight, after each sync, with the daily alarm and when a list's
 * setting changes. A failure is logged: there's nobody to tell, and the next
 * sweep tries again. A sweep with nothing to do writes nothing.
 */
internal suspend fun LocalData.sweepCompleted(): Int = try {
    tasks.sweepCompleted().also { if (it > 0) Log.i(TAG, "Deleted $it old completed tasks") }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Log.e(TAG, "Deleting old completed tasks failed", e)
    0
}

private const val TAG = "CompletedSweep"
