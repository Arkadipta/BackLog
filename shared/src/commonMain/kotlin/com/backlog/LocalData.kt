package com.backlog

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import com.backlog.backup.BackupRepository
import com.backlog.db.LocalDatabase
import com.backlog.model.TextSpan
import com.backlog.parse.DateOrder
import com.backlog.parse.QuickAddContext
import com.backlog.remind.ReminderRepository
import com.backlog.repo.ContextRepository
import com.backlog.repo.DateViewRepository
import com.backlog.repo.ListRepository
import com.backlog.repo.StatusBackfill
import com.backlog.repo.StatusRepository
import com.backlog.repo.Store
import com.backlog.repo.TaskRepository
import com.backlog.repo.UndoRepository
import com.backlog.repo.observe
import com.backlog.db.MetaKeys
import com.backlog.diagnostics.DumpedRow
import com.backlog.sync.ChangeEngine
import com.backlog.sync.CloudflareTransport
import com.backlog.sync.ConnectionTest
import com.backlog.sync.FileStore
import com.backlog.sync.SyncEngine
import com.backlog.sync.SyncSecret
import com.backlog.sync.SyncTransportKind
import com.backlog.sync.SyncthingTransport
import com.backlog.sync.test
import com.backlog.time.Clock
import com.backlog.time.SystemClock
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.TimeZone

/**
 * The open local database and every repository over it. They share one
 * [Store], so one change engine and one write lock. An app opens one per
 * process and keeps it until it quits: `openLocalData` on each platform.
 */
class LocalData internal constructor(internal val store: Store) {
    val lists = ListRepository(store)
    val tasks = TaskRepository(store)
    val contexts = ContextRepository(store)
    val statuses = StatusRepository(store)
    val undo = UndoRepository(store)
    val dates = DateViewRepository(store)
    val reminders = ReminderRepository(store)
    val backups = BackupRepository(store)

    /**
     * This device's id: the HLCs' device part, and the folder it writes in a
     * Syncthing folder (D28), which the apps' folder watchers ignore (6.3).
     */
    val deviceId: String get() = store.db.deviceId

    /** UTC epoch ms, from the clock the rest of the data uses, so a test that moves the clock moves this too (4.3). */
    fun nowMillis(): Long = store.clock.nowMillis()

    /**
     * What [com.backlog.parse.QuickAddParser] needs besides the text, with
     * "now" and the zone read as [nowMillis] is. The Android app makes its
     * contexts here, so quick-add's dates agree with Today's (4.3).
     */
    fun quickAddContext(
        dateOrder: DateOrder,
        listNames: List<String>,
        contextNames: List<String>,
        literalRanges: List<TextSpan>,
    ) = QuickAddContext(store.clock, store.timeZone(), dateOrder, listNames, contextNames, literalRanges)

    /**
     * A sync engine for the Cloudflare Worker at [workerUrl] (3.2). Make one
     * per configuration and keep it; it runs one cycle at a time.
     *
     * [secret] gives both keys (D18): the Worker's bearer token and the data
     * key that seals every value, so the Worker never holds a plaintext value.
     *
     * @param maxBackoffMillis the longest wait after a failure: the
     *   platform's sync interval (5 min on the Mac, 15 on Android).
     */
    fun cloudflareSync(workerUrl: String, secret: SyncSecret, maxBackoffMillis: Long): SyncEngine {
        val transport = cloudflareTransport(workerUrl, secret)
        return SyncEngine(store, transport, codec = secret.codec(), maxBackoffMillis = maxBackoffMillis)
    }

    private fun cloudflareTransport(workerUrl: String, secret: SyncSecret) = CloudflareTransport(
        baseUrl = workerUrl,
        authToken = secret.authToken,
        deviceId = store.db.deviceId,
        deviceName = { store.db.queries.localMetaQueries.selectValue(MetaKeys.DEVICE_NAME).executeAsOneOrNull() },
    )

    /**
     * Asks the Worker at [workerUrl] whether it accepts [secret]'s token:
     * "Test connection" in the D19 setup. Sends one `GET /v1/ping` and
     * changes nothing. Never throws, except to cancel.
     */
    suspend fun testCloudflare(workerUrl: String, secret: SyncSecret): ConnectionTest {
        val transport = cloudflareTransport(workerUrl, secret)
        return try {
            transport.test()
        } finally {
            transport.close()
        }
    }

    /**
     * Forgets where this device got to with the Cloudflare Worker, for
     * unpairing (3.5). The next engine made by [cloudflareSync] starts as a
     * new device: it pulls everything from the Worker and pushes every field
     * it has. Drop the old engine first, and don't call this during a cycle.
     */
    @Throws(Exception::class)
    suspend fun resetCloudflareSync() {
        store.transact {
            store.db.queries.syncQueries.deleteSyncState(CloudflareTransport.ID)
            // A rebase (6.1) compares this device with the server it was paired
            // with; against another one it would drop every synced row.
            store.db.queries.localMetaQueries.deleteKey(MetaKeys.REBASE_PENDING)
            store.db.queries.localMetaQueries.deleteKey(MetaKeys.PURGE_CHECKED_AT)
        }
    }

    /**
     * A sync engine for a folder that Syncthing shares between devices (6.2,
     * D28). Make one per folder and keep it; it runs one cycle at a time.
     *
     * [secret] gives the data key that seals every value (D18), so the folder
     * never holds a plaintext value. Every device that shares the folder needs
     * the same secret, as with Cloudflare.
     *
     * @param maxBackoffMillis the longest wait after a failure: the
     *   platform's sync interval.
     */
    fun syncthingSync(folder: FileStore, secret: SyncSecret, maxBackoffMillis: Long): SyncEngine {
        val transport = SyncthingTransport(folder, store.db.deviceId, store.clock, store.context)
        return SyncEngine(store, transport, codec = secret.codec(), maxBackoffMillis = maxBackoffMillis)
    }

    /**
     * The transport this device syncs through (6.2), kept in `sync_state`;
     * null when none is chosen. A device that synced through Cloudflare
     * before the choice existed has Cloudflare.
     */
    @Throws(Exception::class)
    suspend fun selectedSyncTransport(): SyncTransportKind? = store.transact {
        val id = store.db.queries.syncQueries.selectedTransport().executeAsOneOrNull()
        SyncTransportKind.entries.firstOrNull { it.id == id }
    }

    /**
     * Chooses the transport this device syncs through, or none. Choosing the
     * one already chosen changes nothing. Otherwise every transport's place is
     * forgotten, and [kind] starts as new: it pulls everything there is and
     * pushes every field this device has. Drop the old engine first, and
     * don't call this during a cycle.
     */
    @Throws(Exception::class)
    suspend fun selectSyncTransport(kind: SyncTransportKind?) {
        store.transact {
            val sync = store.db.queries.syncQueries
            val current = sync.selectedTransport().executeAsOneOrNull()
            if (kind == null || current != kind.id) {
                sync.deleteAllSyncState()
                // As in resetCloudflareSync: these belong to the old place.
                store.db.queries.localMetaQueries.deleteKey(MetaKeys.REBASE_PENDING)
                store.db.queries.localMetaQueries.deleteKey(MetaKeys.PURGE_CHECKED_AT)
                if (kind != null) sync.insertSelected(kind.id)
            }
        }
    }

    /**
     * Chooses [kind] and starts it as new even when it's already chosen, as
     * [selectSyncTransport] does for another: for a new place to sync with,
     * such as another Syncthing folder or another Worker (6.3). A cursor into
     * the old place would read the new one wrongly, and the new place needs
     * every field this device has. Drop the old engine first, and don't call
     * this during a cycle.
     */
    @Throws(Exception::class)
    suspend fun restartSyncTransport(kind: SyncTransportKind) {
        store.transact {
            val sync = store.db.queries.syncQueries
            sync.deleteAllSyncState()
            store.db.queries.localMetaQueries.deleteKey(MetaKeys.REBASE_PENDING)
            store.db.queries.localMetaQueries.deleteKey(MetaKeys.PURGE_CHECKED_AT)
            sync.insertSelected(kind.id)
        }
    }

    /**
     * Sets the name other devices see for this one: the Worker's `devices`
     * table (D16) and the line above a conflicting notes edit (spec, Sync).
     * Blank clears it.
     */
    @Throws(Exception::class)
    suspend fun setDeviceName(name: String) {
        val trimmed = name.trim()
        store.transact {
            val meta = store.db.queries.localMetaQueries
            if (trimmed.isEmpty()) meta.deleteKey(MetaKeys.DEVICE_NAME) else meta.upsert(MetaKeys.DEVICE_NAME, trimmed)
        }
    }

    /**
     * A number that goes up with every local change waiting to be pushed: an
     * edit, an undo, an import, a repair after a sync. Sync triggers watch it
     * (3.5: sync 2 s after a change). It never goes down, so any new value
     * means something new to push. Emits the current value first.
     */
    val localChanges: Flow<Long> = store.observe(CHANGE_LOG) {
        // AUTOINCREMENT keeps the highest seq ever used here, so pruning the
        // log (D12) doesn't lower it.
        store.db.driver.executeQuery(null, "SELECT seq FROM sqlite_sequence WHERE name = '$CHANGE_LOG'", { cursor ->
            QueryResult.Value(if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L)
        }, 0).value
    }

    /**
     * Every row of the synced tables, tombstones included, ordered by table
     * and id, with each field's JSON value and HLC. Two devices that have
     * exchanged all their changes return equal lists. For diagnostics and the
     * two-device client (3.4); apps read the repositories.
     */
    @Throws(Exception::class)
    suspend fun dump(): List<DumpedRow> = store.transact { store.engine.dumpRows() }

    internal companion object {
        private const val CHANGE_LOG = "change_log"

        /**
         * Seeds the database behind [driver] (D5), finishes a migration's
         * logged writes ([StatusBackfill]) and builds the repositories.
         * If that fails the driver is closed, so a retry starts clean.
         */
        fun open(driver: SqlDriver, clock: Clock = SystemClock, timeZone: (() -> TimeZone)? = null): LocalData = try {
            val db = LocalDatabase.open(driver, clock)
            val data = if (timeZone == null) {
                LocalData(Store(db, ChangeEngine(db, clock), clock))
            } else {
                LocalData(Store(db, ChangeEngine(db, clock, timeZone()), clock, timeZone))
            }
            // 4.sqm's lists get their ONGOING and CANCELLED rows (D33), once.
            StatusBackfill.runIfPending(db, data.store.engine)
            data
        } catch (e: Throwable) {
            driver.close()
            throw e
        }
    }
}
