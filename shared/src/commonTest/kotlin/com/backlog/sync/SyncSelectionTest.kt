package com.backlog.sync

import com.backlog.LocalData
import com.backlog.db.MetaKeys
import com.backlog.db.column
import com.backlog.db.rows
import com.backlog.db.testDriver
import com.backlog.time.TestClock
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which transport a device syncs through, kept in `sync_state` (6.2). */
class SyncSelectionTest {
    private val driver = testDriver()
    private val data = LocalData.open(driver, TestClock(1_763_700_000_000))
    private val sync = data.store.db.queries.syncQueries
    private val meta = data.store.db.queries.localMetaQueries

    private fun rows() = driver.rows("SELECT transport, pushed_seq, pull_cursor, selected FROM sync_state ORDER BY transport", 4)

    @Test
    fun aNewDeviceHasNone() = runTest {
        assertNull(data.selectedSyncTransport())
    }

    @Test
    fun theFirstTransportToSyncIsSelectedWhenNoneIs() = runTest {
        // As apps from before 6.2 do: they make a Cloudflare engine and sync.
        sync.syncStateInit(CloudflareTransport.ID)
        assertEquals(SyncTransportKind.CLOUDFLARE, data.selectedSyncTransport())
        // Another transport that syncs meanwhile isn't selected over it.
        sync.syncStateInit(SyncthingTransport.ID)
        assertEquals(SyncTransportKind.CLOUDFLARE, data.selectedSyncTransport())
        assertEquals(listOf("0"), driver.column("SELECT selected FROM sync_state WHERE transport = 'syncthing'"))
    }

    @Test
    fun switchingForgetsEveryPlaceAndStartsTheNewTransportAsNew() = runTest {
        sync.syncStateInit(CloudflareTransport.ID)
        sync.setPushedSeq(7, CloudflareTransport.ID)
        sync.setPullCursor("42", CloudflareTransport.ID)
        meta.upsert(MetaKeys.REBASE_PENDING, "1")
        meta.upsert(MetaKeys.PURGE_CHECKED_AT, "1")

        data.selectSyncTransport(SyncTransportKind.SYNCTHING)
        assertEquals(SyncTransportKind.SYNCTHING, data.selectedSyncTransport())
        // A full push and a bootstrap; Cloudflare no longer holds back pruning (D12).
        assertEquals(listOf(listOf("syncthing", "-1", null, "1")), rows())
        assertEquals(emptyList(), driver.column("SELECT key FROM local_meta WHERE key IN ('sync_rebase_pending', 'sync_purge_checked_at')"))

        // Choosing it again changes nothing.
        sync.setPushedSeq(3, SyncthingTransport.ID)
        sync.setPullCursor("{}", SyncthingTransport.ID)
        data.selectSyncTransport(SyncTransportKind.SYNCTHING)
        assertEquals(listOf(listOf("syncthing", "3", "{}", "1")), rows())

        // Back to Cloudflare: as new again.
        data.selectSyncTransport(SyncTransportKind.CLOUDFLARE)
        assertEquals(listOf(listOf("cloudflare", "-1", null, "1")), rows())
    }

    @Test
    fun restartingStartsTheTransportAsNewEvenWhenItsChosen() = runTest {
        data.selectSyncTransport(SyncTransportKind.SYNCTHING)
        sync.setPushedSeq(3, SyncthingTransport.ID)
        sync.setPullCursor("{}", SyncthingTransport.ID)
        meta.upsert(MetaKeys.REBASE_PENDING, "1")
        meta.upsert(MetaKeys.PURGE_CHECKED_AT, "1")

        // Another folder (6.3): its files aren't the ones the cursor counted.
        data.restartSyncTransport(SyncTransportKind.SYNCTHING)
        assertEquals(listOf(listOf("syncthing", "-1", null, "1")), rows())
        assertEquals(emptyList(), driver.column("SELECT key FROM local_meta WHERE key IN ('sync_rebase_pending', 'sync_purge_checked_at')"))

        data.restartSyncTransport(SyncTransportKind.CLOUDFLARE)
        assertEquals(listOf(listOf("cloudflare", "-1", null, "1")), rows())
    }

    @Test
    fun choosingNoneForgetsEveryPlace() = runTest {
        data.selectSyncTransport(SyncTransportKind.CLOUDFLARE)
        data.selectSyncTransport(null)
        assertNull(data.selectedSyncTransport())
        assertEquals(emptyList(), rows())
    }
}
