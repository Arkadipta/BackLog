package com.backlog.sync

import com.backlog.LocalData
import com.backlog.db.MetaKeys
import com.backlog.db.Seeds
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the Mac's Settings › Sync uses (3.5): test connection, unpair, the device name, and the change signal. */
class PairingTest {
    private val secret = SyncSecret.generate()
    private val server = FakeWorker(token = secret.authToken)

    @Test
    fun testConnectionReportsTheServersClockForTheRightToken() = runTest {
        val result = server.transport("devA", token = secret.authToken).test()
        assertEquals(ConnectionTest.Connected(server.clock.nowMillis()), result)
        assertEquals("/v1/ping", server.requests.single().path)
    }

    @Test
    fun testConnectionReportsARefusedToken() = runTest {
        val result = server.transport("devA", token = SyncSecret.generate().authToken).test()
        assertEquals(SyncErrorKind.UNAUTHORIZED, assertIs<ConnectionTest.Refused>(result).kind)
    }

    @Test
    fun testConnectionReportsAWorkerWithoutItsSecret() = runTest {
        server.down = FakeWorker.Fault.Status(500, """{"error":"not_configured"}""")
        val result = server.transport("devA", token = secret.authToken).test()
        assertEquals(SyncErrorKind.NOT_CONFIGURED, assertIs<ConnectionTest.Refused>(result).kind)
    }

    @Test
    fun testConnectionReportsNoAnswerAsANetworkFailure() = runTest {
        server.down = FakeWorker.Fault.Disconnect
        val result = server.transport("devA", token = secret.authToken).test()
        assertEquals(SyncErrorKind.NETWORK, assertIs<ConnectionTest.Refused>(result).kind)
    }

    /** After unpairing, pairing again starts like a new device: a bootstrap pull and a full push. */
    @Test
    fun resetMakesTheNextCycleBootstrapAndPushEverything() = runTest {
        val a = SyncDevice(server, "Mac", secret = secret)
        val b = SyncDevice(server, "Phone", secret = secret)
        a.tasks.create(Seeds.INBOX_ID, TaskDraft("Buy milk"))
        a.sync()
        b.tasks.create(Seeds.INBOX_ID, TaskDraft("Call the bank"))
        b.sync()
        a.sync()
        val fieldsOnServer = server.state.size

        LocalData(a.f.store).resetCloudflareSync()
        assertNull(a.f.db.queries.syncQueries.syncState(CloudflareTransport.ID).executeAsOneOrNull())
        val before = server.requests.size
        a.sync()

        val requests = server.requests.drop(before)
        assertEquals(0L, requests.first { it.path == "/v1/pull" }.since)
        // Every field it has, including the ones it pulled from the phone.
        assertEquals(fieldsOnServer, requests.filter { it.path == "/v1/push" }.sumOf { it.pushed })
        assertEquals(a.f.engine.dump(), b.f.engine.dump())
    }

    @Test
    fun theDeviceNameIsSetTrimmedAndClearedWhenBlank() = runTest {
        val a = SyncDevice(server, "Mac", secret = secret)
        val data = LocalData(a.f.store)
        data.setDeviceName("  Arka’s MacBook Air ")
        assertEquals("Arka’s MacBook Air", a.meta(MetaKeys.DEVICE_NAME))
        data.setDeviceName(" ")
        assertNull(a.meta(MetaKeys.DEVICE_NAME))
    }

    /** The trigger for "sync 2 s after a change": it rises with each edit and never falls, even when a push prunes the log. */
    @Test
    fun localChangesRisesWithEditsAndNotWithPruning() = runTest {
        val a = SyncDevice(server, "Mac", secret = secret)
        val changes = LocalData(a.f.store).localChanges
        val start = changes.first()

        val next = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { changes.first { it > start } } }
        a.tasks.create(Seeds.INBOX_ID, TaskDraft("Buy milk"))
        val afterEdit = next.await()

        a.sync()
        assertEquals(0, a.logSize(), "the push pruned the log")
        assertEquals(afterEdit, changes.first())

        a.tasks.create(Seeds.INBOX_ID, TaskDraft("Call the bank"))
        assertTrue(changes.first() > afterEdit)
    }

    /** Pulling another device's edits isn't a local change, so it doesn't set off another sync. */
    @Test
    fun localChangesIgnoresWhatASyncPulls() = runTest {
        val a = SyncDevice(server, "Mac", secret = secret)
        val b = SyncDevice(server, "Phone", secret = secret)
        b.tasks.create(Seeds.INBOX_ID, TaskDraft("Call the bank"))
        b.sync()
        val changes = LocalData(a.f.store).localChanges
        val before = changes.first()
        assertTrue(a.sync().applied > 0)
        assertEquals(before, changes.first())
    }
}
