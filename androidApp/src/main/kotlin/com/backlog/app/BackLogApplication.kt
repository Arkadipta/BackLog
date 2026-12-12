package com.backlog.app

import android.app.Application
import android.content.Context
import com.backlog.app.data.AppContainer
import com.backlog.app.remind.AndroidReminderSystem
import com.backlog.app.remind.Channels
import com.backlog.app.sync.AndroidSyncSystem
import com.backlog.openLocalData

/** Owns the process-wide [AppContainer]. */
class BackLogApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        Channels.create(this)
        container = AppContainer(
            this,
            reminderSystem = AndroidReminderSystem(this),
            syncSystem = AndroidSyncSystem(this),
        ) { openLocalData(this) }
    }
}

/** The process's container: for the activity, receivers, and widgets later. */
val Context.appContainer: AppContainer get() = (applicationContext as BackLogApplication).container
