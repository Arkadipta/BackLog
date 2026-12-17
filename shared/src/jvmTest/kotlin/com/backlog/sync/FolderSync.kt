package com.backlog.sync

import com.backlog.db.MetaKeys
import com.backlog.repo.RepoFixture
import kotlinx.datetime.TimeZone
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * One device syncing through a folder: [RepoFixture]'s repositories on their
 * own in-memory database and clock, and a [SyncEngine] over the real
 * [SyncthingTransport], sealing values the way the apps do (D18).
 */
internal class FolderDevice(
    val name: String,
    val folder: DirectoryFileStore,
    secret: SyncSecret = SECRET,
    pageSize: Int = SyncthingTransport.MAX_BATCH,
    maxFileBytes: Long = SyncthingTransport.MAX_FILE_BYTES,
) {
    val f = RepoFixture(TimeZone.UTC)
    val clock get() = f.clock
    val id: String get() = f.db.deviceId
    val engine: SyncEngine

    init {
        f.db.queries.localMetaQueries.insertIfAbsent(MetaKeys.DEVICE_NAME, name)
        val transport = SyncthingTransport(folder, id, f.clock, EmptyCoroutineContext, pageSize, maxFileBytes)
        engine = SyncEngine(f.store, transport, secret.codec(), random = Random(7))
    }

    val tasks get() = f.tasks
    val lists get() = f.lists

    /** One cycle, forced, so a test isn't held up by a backoff it isn't about. */
    suspend fun sync(): SyncReport = engine.sync(force = true)

    /** One cycle that must succeed. */
    suspend fun syncOk(): SyncReport = sync().also { if (it.status !is SyncStatus.Idle) fail("$name failed to sync: ${it.status}") }

    var pullCursor: String?
        get() = f.db.queries.syncQueries.syncState(SyncthingTransport.ID).executeAsOneOrNull()?.pull_cursor
        set(value) {
            f.db.queries.syncQueries.setPullCursor(value, SyncthingTransport.ID)
        }

    /** This device's own files in its copy of the folder, oldest first. */
    fun ownFiles(): List<String> = filesOf(this)

    /** [device]'s files as this device's copy of the folder has them, oldest first. */
    fun filesOf(device: FolderDevice): List<String> =
        folder.list("${SyncthingTransport.ROOT}/${device.id}").map { it.name }.sortedBy { LogName.parse(it) ?: fail("odd file $it") }

    fun ownPath(file: String) = folder.root.resolve("${SyncthingTransport.ROOT}/$id/$file")

    fun title(taskId: String): String? = f.db.queries.inspectQueries.taskById(taskId).executeAsOneOrNull()?.title

    fun logSize() = f.logSize()

    fun dump() = f.engine.dump(withClocks = true)

    override fun toString() = name

    companion object {
        val SECRET: SyncSecret = SyncSecret.generate()
    }
}

/** Moves every device's clock on together. */
internal fun tick(vararg devices: FolderDevice, millis: Long) {
    for (d in devices) d.clock.advanceMillis(millis)
}

internal fun assertSynced(vararg devices: FolderDevice) {
    val first = devices.first()
    for (d in devices.drop(1)) assertEquals(first.dump(), d.dump(), "$first and $d diverged")
}

/**
 * Syncthing between devices that each have their own copy of the folder.
 * [deliver] brings one device's files to another, and can hold some back or
 * deliver one cut short, as Syncthing can while a file is being written.
 */
internal object FakeSyncthing {
    /**
     * Makes [to]'s copy of [from]'s folder match [from]'s: new and grown
     * files are copied, deleted ones deleted. Files named in [hold] are left
     * as they are in [to]'s copy; a file in [cut] arrives with only that many
     * bytes.
     */
    fun deliver(from: FolderDevice, to: FolderDevice, hold: Set<String> = emptySet(), cut: Map<String, Int> = emptyMap()) {
        val dir = "${SyncthingTransport.ROOT}/${from.id}"
        val source = from.folder.root.resolve(dir)
        val target = to.folder.root.resolve(dir)
        Files.createDirectories(target)
        val names = from.folder.list(dir).map { it.name }.toSet()
        for (name in names - hold) {
            val bytes = Files.readAllBytes(source.resolve(name))
            Files.write(target.resolve(name), cut[name]?.let { bytes.copyOf(it) } ?: bytes)
        }
        for (name in to.folder.list(dir).map { it.name }) {
            if (name !in names && name !in hold) Files.delete(target.resolve(name))
        }
    }

    /** Delivers every device's files to every other. */
    fun deliverAll(vararg devices: FolderDevice) {
        for (from in devices) for (to in devices) if (from !== to) deliver(from, to)
    }
}
