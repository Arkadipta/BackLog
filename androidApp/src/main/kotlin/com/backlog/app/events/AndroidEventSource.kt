package com.backlog.app.events

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import androidx.core.content.ContextCompat
import com.backlog.model.DeviceCalendar
import com.backlog.model.DeviceEvent
import com.backlog.model.EventWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * The calendar provider (D51, 5.27): `CalendarContract.Calendars` for the
 * picker and `CalendarContract.Instances` for events, so a repeating event
 * comes as one row per occurrence. It only reads: BackLog has `READ_CALENDAR`
 * and no `WRITE_CALENDAR`.
 *
 * Each flow reads when collected, then again whenever anything under
 * `CalendarContract.CONTENT_URI` changes, off the main thread. Without the
 * permission, or once it's revoked, they give empty lists and never throw.
 */
class AndroidEventSource(context: Context) : EventSource {
    private val app = context.applicationContext
    private val resolver: ContentResolver = app.contentResolver

    override fun hasAccess() = ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    override fun calendars(): Flow<List<DeviceCalendar>> = observing {
        resolver.query(Calendars.CONTENT_URI, CalendarRows.PROJECTION, null, null, null)?.use { cursor ->
            val row = CursorRow(cursor)
            buildList { while (cursor.moveToNext()) CalendarRows.calendar(row)?.let(::add) }
        }.orEmpty().sortedWith(CalendarRows.ORDER)
    }

    override fun events(window: EventWindow): Flow<List<DeviceEvent>> = observing {
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, window.startMs)
            ContentUris.appendId(it, window.endMs)
        }.build()
        // A cancelled occurrence of a repeating event is an exception the provider keeps.
        resolver.query(uri, InstanceRows.PROJECTION, "${Instances.STATUS} IS NULL OR ${Instances.STATUS} != ?", arrayOf("${Events.STATUS_CANCELED}"), null)?.use { cursor ->
            val row = CursorRow(cursor)
            buildList { while (cursor.moveToNext()) InstanceRows.event(row)?.let(::add) }
        }.orEmpty()
    }

    /** [read] now, then after each change to the provider, while collected. */
    private fun <T> observing(read: () -> List<T>): Flow<List<T>> = changes().map { readGranted(read) }.flowOn(Dispatchers.IO)

    /**
     * [read], or nothing without access. Just after a grant, the provider can
     * still refuse for a moment, though BackLog's own check already passes
     * (seen on Android 12), so a refusal while access holds is tried again a
     * few times before giving up. A refusal once access is gone is a
     * revocation, and gives nothing.
     */
    private suspend fun <T> readGranted(read: () -> List<T>): List<T> {
        repeat(GRANT_RETRIES) {
            if (!hasAccess()) return emptyList()
            try {
                return read()
            } catch (_: SecurityException) {
                delay(GRANT_RETRY_MILLIS)
            }
        }
        return emptyList()
    }

    private companion object {
        const val GRANT_RETRIES = 10
        const val GRANT_RETRY_MILLIS = 200L
    }

    private fun changes(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        // Registering for a provider BackLog may not read throws; then nothing is read either.
        val registered = try {
            resolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
            true
        } catch (_: SecurityException) {
            false
        }
        trySend(Unit)
        awaitClose { if (registered) resolver.unregisterContentObserver(observer) }
    }.conflate()
}

/** A [Cursor]'s current row, as [InstanceRows] and [CalendarRows] read it. */
private class CursorRow(private val cursor: Cursor) : ProviderRow {
    override fun long(column: String): Long? {
        val index = cursor.getColumnIndex(column)
        return if (index < 0 || cursor.isNull(index)) null else cursor.getLong(index)
    }

    override fun string(column: String): String? {
        val index = cursor.getColumnIndex(column)
        return if (index < 0 || cursor.isNull(index)) null else cursor.getString(index)
    }
}
