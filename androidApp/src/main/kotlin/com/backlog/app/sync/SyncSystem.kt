package com.backlog.app.sync

import com.backlog.sync.SecretStore
import kotlinx.coroutines.flow.StateFlow

/** What sync needs from Android. The app uses [AndroidSyncSystem]; the tests use a fake. */
interface SyncSystem {
    val secrets: SecretStore

    /** The name other devices see for this phone (D16). */
    val deviceName: String

    /** Whether any of the app's screens is showing. */
    val inForeground: StateFlow<Boolean>

    /** Syncs about every 15 minutes, with or without the app, until [cancelWork]. */
    fun syncPeriodically()

    /** Syncs once in the background, as soon as the phone is online. */
    fun syncSoon()

    fun cancelWork()

    /** Posts a notification about sync. False if the phone doesn't allow it. */
    fun showProblem(text: String): Boolean

    fun clearProblem()
}
