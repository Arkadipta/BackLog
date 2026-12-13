package com.backlog.app.capture

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** The "New task" Quick Settings tile (spec, Android app › Other fast paths): it opens the quick-add window. */
class NewTaskTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        // An action, not a switch, so it's never shown as on.
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        // On the lock screen, unlock first: the window shows tasks' lists, and saving needs the database.
        if (isLocked) unlockAndRun(::open) else open()
    }

    private fun open() {
        val intent = QuickAddActivity.intent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            startBefore14(intent)
        }
    }

    /** Android 12 and 13 have only this form; 14 replaced it with the PendingIntent one above. */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun startBefore14(intent: Intent) = startActivityAndCollapse(intent)
}
