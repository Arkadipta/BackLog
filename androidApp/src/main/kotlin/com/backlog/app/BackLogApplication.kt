package com.backlog.app

import android.app.Application
import android.content.Context
import com.backlog.app.data.AppContainer
import com.backlog.app.data.AppSettings
import com.backlog.app.events.AndroidEventSource
import com.backlog.app.remind.AndroidReminderSystem
import com.backlog.app.remind.Channels
import com.backlog.app.sync.AndroidSyncSystem
import com.backlog.app.widget.AndroidWidgetSystem
import com.backlog.openLocalData

/** Owns the process-wide [AppContainer]. */
class BackLogApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        Channels.create(this)
        val settings = AppSettings(this)
        container = AppContainer(
            this,
            settings,
            reminderSystem = AndroidReminderSystem(this, fullScreen = { settings.fullScreen.value.include(it) }),
            syncSystem = AndroidSyncSystem(this),
            widgetSystem = AndroidWidgetSystem(this),
            eventSource = AndroidEventSource(this),
        ) { openLocalData(this) }
    }
}

/** The process's container: for the activities, receivers and widgets. */
val Context.appContainer: AppContainer get() = (applicationContext as BackLogApplication).container
