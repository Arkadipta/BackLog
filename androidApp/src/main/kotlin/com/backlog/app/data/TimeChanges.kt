package com.backlog.app.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.backlog.repo.DateViewRepository

/**
 * Passes on the signals that can move today's date or the week (D10), for as
 * long as the process lives. The receiver is never unregistered.
 */
internal fun forwardTimeChanges(context: Context, dates: DateViewRepository) {
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_DATE_CHANGED)
        addAction(Intent.ACTION_LOCALE_CHANGED)
    }
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = dates.timeChanged()
    }
    // System broadcasts only, so no other app can send to it.
    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
}
