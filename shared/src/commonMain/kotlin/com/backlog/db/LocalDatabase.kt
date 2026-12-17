package com.backlog.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import com.backlog.id.NS_BACKLOG
import com.backlog.id.UuidV7Generator
import com.backlog.id.uuidV5
import com.backlog.model.ListColor
import com.backlog.order.FractionalIndex
import com.backlog.sync.FieldRegistry
import com.backlog.sync.Hlc
import com.backlog.sync.StatusIds
import com.backlog.sync.StatusSeeds
import com.backlog.time.Clock
import com.backlog.time.SystemClock

/** The file name on every platform. */
internal const val DATABASE_FILE_NAME = "backlog.db"

/**
 * An open database with its seeds in place and this device's id. Open it with
 * a platform driver whose schema is [BackLogDatabase.Schema], so the driver
 * creates or migrates the file before the first query.
 */
internal class LocalDatabase private constructor(
    val driver: SqlDriver,
    val queries: BackLogDatabase,
    /** A UUIDv7 made on first open and kept in `local_meta`. It is the HLC device id (D11). */
    val deviceId: String,
) {
    companion object {
        fun open(driver: SqlDriver, clock: Clock = SystemClock): LocalDatabase {
            val queries = BackLogDatabase(driver)
            val deviceId = queries.transactionWithResult {
                Seeds.apply(queries)
                queries.localMetaQueries.insertIfAbsent(MetaKeys.DEVICE_ID, UuidV7Generator(clock).next())
                queries.localMetaQueries.selectValue(MetaKeys.DEVICE_ID).executeAsOne()
            }
            check(Hlc.isValidDeviceId(deviceId)) { "stored device id isn't a valid HLC device id: '$deviceId'" }
            return LocalDatabase(driver, queries, deviceId)
        }
    }
}

internal object MetaKeys {
    const val DEVICE_ID = "device_id"

    /** Shown in D13 conflict lines. Optional; set by the sync setup (3.5, 4.5). */
    const val DEVICE_NAME = "device_name"

    /**
     * How far this device's clock runs ahead of the sync server's, in ms
     * (3.2). The HLC subtracts it. Missing means 0.
     */
    const val CLOCK_OFFSET = "clock_offset_ms"

    /**
     * Set while a pull cycle has applied pages without running the D14
     * repairs yet (3.2), so a cycle cut short still repairs on the next one.
     */
    const val REPAIR_PENDING = "sync_repair_pending"

    /**
     * Set by `4.sqm` when it migrates a database (1.12): its lists still need
     * their ONGOING and CANCELLED rows, which `StatusBackfill` writes on open.
     */
    const val STATUS_BACKFILL = "status_backfill"

    /**
     * Set while a rebase after a purge (6.1, D27) is under way: the device
     * is pulling everything again from 0, and pushes nothing until it ends.
     */
    const val REBASE_PENDING = "sync_rebase_pending"

    /** When the sync engine last looked for tombstones to purge (6.1), UTC ms. */
    const val PURGE_CHECKED_AT = "sync_purge_checked_at"
}

/**
 * Rows every device creates for itself with the same ids (D5): the Inbox,
 * the nine built-in statuses and the Inbox's two (D33). Each field's
 * clock is [Hlc.ZERO], so any real edit beats a seed and two seeds merge
 * silently. Seeds never reach `change_log`, and applying them again is a no-op.
 */
internal object Seeds {
    /** `uuidV5(NS_BACKLOG, "inbox")` = 8494b556-8818-5209-99e5-3f3bce5d2b0f (pinned in 1.1's tests). */
    val INBOX_ID: String by lazy { uuidV5(NS_BACKLOG, "inbox") }
    const val INBOX_NAME = "Inbox"

    /**
     * The list's synced fields, seeded at [Hlc.ZERO]. A missing clock also
     * reads as zero, so a field added to the registry later needs no new seed.
     */
    val LIST_FIELDS: List<String> get() = FieldRegistry.list.fields.map { it.name }

    fun apply(queries: BackLogDatabase) {
        queries.seedQueries.insertListIfAbsent(
            id = INBOX_ID,
            name = INBOX_NAME,
            color = ListColor.SKY.token,
            sort_key = FractionalIndex.keyBetween(null, null),
            is_inbox = 1,
        )
        val zero = Hlc.ZERO.encode()
        for (field in LIST_FIELDS) {
            queries.seedQueries.insertFieldClockIfAbsent("list", INBOX_ID, field, zero)
        }

        // D33: the built-in statuses, and the Inbox's two, which every list starts with.
        val keys = FractionalIndex.keysBetween(null, null, StatusSeeds.ALL.size)
        StatusSeeds.ALL.forEachIndexed { n, seed ->
            queries.seedQueries.insertStatusIfAbsent(seed.id, seed.name, seed.category.token, keys[n])
            for (field in FieldRegistry.status.fields) queries.seedQueries.insertFieldClockIfAbsent("status", seed.id, field.name, zero)
        }
        for (statusId in StatusSeeds.NEW_LIST) {
            val id = StatusIds.inList(INBOX_ID, statusId)
            queries.seedQueries.insertListStatusIfAbsent(id, INBOX_ID, statusId)
            for (field in FieldRegistry.listStatus.fields) queries.seedQueries.insertFieldClockIfAbsent("list_status", id, field.name, zero)
        }
    }
}

/** For probing a connection without creating any tables. */
internal object EmptySchema : SqlSchema<QueryResult.Value<Unit>> {
    override val version: Long = 1
    override fun create(driver: SqlDriver) = QueryResult.Unit
    override fun migrate(
        driver: SqlDriver,
        oldVersion: Long,
        newVersion: Long,
        vararg callbacks: app.cash.sqldelight.db.AfterVersion,
    ) = QueryResult.Unit
}
