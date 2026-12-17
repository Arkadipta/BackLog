package com.backlog.synctest

import com.backlog.sync.SyncReport
import com.backlog.sync.SyncSecret
import com.backlog.sync.SyncStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.io.File

/** A scenario's check failed, or a device couldn't sync. */
class ScenarioFailure(message: String) : Exception(message)

/** Where the scenarios run: the Worker, the pairing secret and a folder for the devices' databases. */
class Env(val workerUrl: String, val secret: SyncSecret, val dir: File, val purgeAfterMillis: Long)

/** A scripted scenario. Every device it opens must hold the same dump when it ends. */
class Scenario(val name: String, val summary: String, val body: suspend ScenarioScope.() -> Unit)

/** What a scenario's script can do: open devices, sync them, and check what they hold. */
class ScenarioScope(private val scenario: String, private val env: Env) {
    val devices = mutableListOf<SimDevice>()
    val notes = mutableListOf<String>()

    /**
     * Opens a new device with its own database file. With [bootstrap] it
     * syncs once, so it starts from everything already on the Worker.
     */
    suspend fun device(name: String, clockOffsetMillis: Long = 0, bootstrap: Boolean = true, pageSize: Int = 500): SimDevice {
        val file = File(env.dir, "$scenario-${name.lowercase()}.db")
        for (suffix in listOf("", "-wal", "-shm", "-journal")) File(file.path + suffix).delete()
        val d = SimDevice.open(name, file, env.workerUrl, env.secret, clockOffsetMillis, pageSize, env.purgeAfterMillis)
        devices += d
        if (bootstrap) d.syncOk()
        return d
    }

    /** One forced cycle that must end idle. */
    suspend fun SimDevice.syncOk(): SyncReport {
        val r = sync()
        if (r.status !is SyncStatus.Idle) throw ScenarioFailure("$this failed to sync: ${r.status}")
        return r
    }

    /** Syncs [order] in turn until a whole round applies and pushes nothing. */
    suspend fun settle(vararg order: SimDevice) {
        val ds = order.ifEmpty { devices.toTypedArray() }
        repeat(MAX_ROUNDS) {
            var moved = 0
            for (d in ds) {
                val r = d.syncOk()
                moved += r.applied + r.pushed
            }
            if (moved == 0) return
        }
        throw ScenarioFailure("${ds.joinToString()} didn't settle after $MAX_ROUNDS rounds")
    }

    /**
     * Settles [order] (every device by default), then checks that every
     * device holds the same dump, values and stamps, and that the D14
     * integrity rules hold. Returns the first device's snapshot.
     */
    suspend fun converge(vararg order: SimDevice): Snapshot {
        settle(*order)
        val ds = order.ifEmpty { devices.toTypedArray() }
        val snapshots = ds.map { Snapshot(it.name, it.dump()) }
        val first = snapshots.first()
        for (other in snapshots.drop(1)) {
            val d = diff(first, other)
            if (d.isNotEmpty()) throw ScenarioFailure("dumps differ after settling\n$d")
        }
        val problems = integrityProblems(first)
        if (problems.isNotEmpty()) throw ScenarioFailure("integrity broken:\n  " + problems.joinToString("\n  "))
        return first
    }

    suspend fun snapshot(d: SimDevice) = Snapshot(d.name, d.dump())

    /**
     * Waits until a tombstone stamped at [stampMillis] (wall time) is older
     * than the Worker's `PURGE_AFTER_MS` (run.sh). The stamp, not the time
     * of the delete: a device that has received a stamp from a clock up to
     * 5 min fast stamps ahead too (HLC), as after clock-10-min-fast, which
     * is why the purge scenarios run before it.
     */
    suspend fun waitToPurge(stampMillis: Long) {
        val wait = stampMillis + env.purgeAfterMillis + 500 - System.currentTimeMillis()
        if (wait > 60_000) note("waiting ${wait / 1000} s for a stamp that's ahead of the clock")
        if (wait > 0) delay(wait)
    }

    /**
     * Forgets, through [by], every device the Worker knows that this
     * scenario didn't open: earlier scenarios' devices would otherwise hold
     * purging back for good (D27). Returns how many it forgot.
     */
    suspend fun forgetOtherScenarios(by: SimDevice): Int {
        val ours = devices.map { it.id }.toSet()
        return by.syncedDevices().filter { it.id !in ours }.count { by.forget(it.id) }
    }

    suspend fun inboxId(d: SimDevice): String = d.lists.lists().first().first { it.list.isInbox }.list.id

    /**
     * Waits a few ms, so the next edit's stamp is strictly later than the
     * last one's on any device. The HLC breaks ties by device id, which is
     * random; a scenario that expects "the later edit wins" needs it later.
     */
    suspend fun later() = delay(5)

    fun check(condition: Boolean, message: () -> String) {
        if (!condition) throw ScenarioFailure(message())
    }

    fun <T> checkEqual(expected: T, actual: T, what: String) =
        check(expected == actual) { "$what: expected $expected, got $actual" }

    /** A line for the run's output, under the scenario. */
    fun note(line: String) {
        notes += line
    }

    fun closeAll() {
        for (d in devices) runCatching { d.close() }
    }

    private companion object {
        const val MAX_ROUNDS = 10
    }
}
