package com.backlog.app

import com.backlog.app.sync.PairingLink
import com.backlog.app.sync.normalizeWorkerAddress
import com.backlog.sync.SyncSecret
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The same cases as the Mac's `SyncTests`, since the phone reads what the Mac writes. */
class PairingLinkTest {
    private val secret = SyncSecret.generate()
    private val k = secret.encoded

    @Test fun readsTheMacsLink() {
        val link = PairingLink.parse("  backlog://pair?u=https%3A%2F%2Fbacklog-sync.you.workers.dev&k=$k\n")!!
        assertEquals("https://backlog-sync.you.workers.dev", link.workerUrl)
        assertEquals(secret, link.secret)
        assertFalse(k in "$link")
    }

    /** A Mac that syncs only through Syncthing (6.3). */
    @Test fun readsALinkWithoutAWorker() {
        val link = PairingLink.parse("backlog://pair?k=$k")!!
        assertNull(link.workerUrl)
        assertEquals(secret, link.secret)
    }

    @Test fun needsAWellFormedSecretAndAUsableAddressIfAny() {
        assertNotNull(PairingLink.parse("backlog://pair?k=$k&u=https://a.workers.dev"))
        for (bad in listOf(
            "backlog://pair?u=https://a.workers.dev&k=short",
            "backlog://pair?u=https://a.workers.dev",
            "backlog://pair?u=backlog&k=$k",
            "backlog://pair?u=&k=$k",
            "backlog://pair?u=http://a.workers.dev&k=$k",
            "backlog://pair?u=%zz&k=$k",
            "backlog://other?u=https://a.workers.dev&k=$k",
            "https://pair?u=https://a.workers.dev&k=$k",
            "backlog://pair",
            "WIFI:S:home;T:WPA;P:secret;;",
            "hello",
            "",
        )) assertNull(bad, PairingLink.parse(bad))
    }

    @Test fun addressesAreNormalised() {
        assertEquals("https://backlog-sync.you.workers.dev", normalizeWorkerAddress(" backlog-sync.you.workers.dev "))
        assertEquals("https://backlog-sync.you.workers.dev", normalizeWorkerAddress("https://Backlog-Sync.you.workers.dev/"))
        assertEquals("http://localhost:8787", normalizeWorkerAddress("http://localhost:8787"))
        assertEquals("http://127.0.0.1:8787", normalizeWorkerAddress("http://127.0.0.1:8787"))
        for (bad in listOf(
            "http://backlog-sync.you.workers.dev", "https://backlog-sync.you.workers.dev/v1/ping",
            "https://backlog-sync.you.workers.dev?x=1", "https://me@backlog-sync.you.workers.dev", "backlog", "",
        )) assertNull(bad, normalizeWorkerAddress(bad))
    }
}
