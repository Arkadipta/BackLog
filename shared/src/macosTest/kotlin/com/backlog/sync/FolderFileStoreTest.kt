package com.backlog.sync

import com.backlog.openLocalData
import com.backlog.repo.TaskDraft
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Mac's folder for Syncthing (6.3): the [FileStore] contract, then two devices syncing through it. */
@OptIn(ExperimentalForeignApi::class)
class FolderFileStoreTest {
    private val fm = NSFileManager.defaultManager
    private val dirs = mutableListOf<String>()

    private fun tempDir(): String {
        val dir = NSTemporaryDirectory().trimEnd('/') + "/backlog-" + NSUUID().UUIDString
        fm.createDirectoryAtPath(dir, true, null, null)
        dirs += dir
        return dir
    }

    @AfterTest
    fun removeDirs() {
        for (d in dirs) fm.removeItemAtPath(d, null)
    }

    private fun ByteArray.text() = decodeToString()

    @Test
    fun itListsReadsAppendsWritesAndDeletes() {
        val store = FolderFileStore(tempDir())
        assertEquals(emptyList(), store.list("backlog-sync"))
        assertNull(store.read("backlog-sync/a/1.ndjson", 0, 10))

        store.append("backlog-sync/a/1.ndjson", "one\n".encodeToByteArray())
        store.append("backlog-sync/a/1.ndjson", "two\n".encodeToByteArray())
        assertEquals("one\ntwo\n", store.read("backlog-sync/a/1.ndjson", 0, 100)!!.text())
        assertEquals("two", store.read("backlog-sync/a/1.ndjson", 4, 3)!!.text())
        assertContentEquals(ByteArray(0), store.read("backlog-sync/a/1.ndjson", 8, 10))
        assertContentEquals(ByteArray(0), store.read("backlog-sync/a/1.ndjson", 50, 10))
        assertContentEquals(ByteArray(0), store.read("backlog-sync/a/1.ndjson", 0, 0))

        assertEquals(listOf(FileEntry("backlog-sync", 0, true)), store.list(""))
        assertEquals(listOf(FileEntry("a", 0, true)), store.list("backlog-sync"))
        assertEquals(listOf(FileEntry("1.ndjson", 8, false)), store.list("backlog-sync/a"))

        // Write replaces in one step, and leaves no temporary file behind.
        store.write("backlog-sync/a/2.snapshot.ndjson", "whole\n".encodeToByteArray())
        store.write("backlog-sync/a/2.snapshot.ndjson", "new\n".encodeToByteArray())
        assertEquals("new\n", store.read("backlog-sync/a/2.snapshot.ndjson", 0, 100)!!.text())
        assertEquals(setOf("1.ndjson", "2.snapshot.ndjson"), store.list("backlog-sync/a").map { it.name }.toSet())

        store.delete("backlog-sync/a/1.ndjson")
        store.delete("backlog-sync/a/1.ndjson")
        assertNull(store.read("backlog-sync/a/1.ndjson", 0, 10))
        assertEquals(listOf("2.snapshot.ndjson"), store.list("backlog-sync/a").map { it.name })
    }

    @Test
    fun aLargeReadComesBackWhole() {
        val store = FolderFileStore(tempDir())
        val bytes = ByteArray(600_000) { (it % 251).toByte() }
        store.write("big", bytes)
        assertContentEquals(bytes, store.read("big", 0, 1_000_000))
        assertContentEquals(bytes.copyOfRange(262_144, 524_288), store.read("big", 262_144, 262_144))
    }

    @Test
    fun aFolderThatWentFailsInsteadOfBeingMadeAgain() {
        val root = tempDir()
        val store = FolderFileStore(root)
        store.append("backlog-sync/a/1.ndjson", "x\n".encodeToByteArray())
        fm.removeItemAtPath(root, null)
        assertFailsWith<IllegalStateException> { store.list("backlog-sync") }
        assertFailsWith<IllegalStateException> { store.append("backlog-sync/a/1.ndjson", "y\n".encodeToByteArray()) }
        assertTrue(!fm.fileExistsAtPath(root), "the folder was made again")
    }

    @Test
    fun pathsStayInsideTheFolder() {
        val store = FolderFileStore(tempDir())
        assertFailsWith<IllegalArgumentException> { store.read("../escape", 0, 1) }
        assertFailsWith<IllegalArgumentException> { store.append("backlog-sync/../../x", "x".encodeToByteArray()) }
    }

    @Test
    fun twoDevicesConvergeThroughTheFolder() = runTest {
        val folder = FolderFileStore(tempDir())
        val secret = SyncSecret.generate()
        val mac = openLocalData(tempDir())
        val phone = openLocalData(tempDir())
        try {
            mac.selectSyncTransport(SyncTransportKind.SYNCTHING)
            phone.selectSyncTransport(SyncTransportKind.SYNCTHING)
            val macSync = mac.syncthingSync(folder, secret, 1_000)
            val phoneSync = phone.syncthingSync(folder, secret, 1_000)

            val list = mac.lists.create("Errands").id
            val task = mac.tasks.create(list, TaskDraft("Milk")).id
            assertIs<SyncStatus.Idle>(macSync.sync(force = true).status)
            assertIs<SyncStatus.Idle>(phoneSync.sync(force = true).status)
            assertEquals("Milk", phone.tasks.detail(task).first()?.task?.title)

            phone.tasks.setTitle(task, "Oat milk")
            assertIs<SyncStatus.Idle>(phoneSync.sync(force = true).status)
            assertIs<SyncStatus.Idle>(macSync.sync(force = true).status)
            assertEquals("Oat milk", mac.tasks.detail(task).first()?.task?.title)
            assertEquals(mac.dump(), phone.dump())

            // Each device wrote only its own folder, and nothing in plain text.
            val folders = folder.list(SyncthingTransport.ROOT).map { it.name }.toSet()
            assertEquals(2, folders.size)
            for (device in folders) {
                for (file in folder.list("${SyncthingTransport.ROOT}/$device")) {
                    val text = folder.read("${SyncthingTransport.ROOT}/$device/${file.name}", 0, 1_000_000)!!.text()
                    assertTrue("Milk" !in text, "a title in plain text")
                }
            }
        } finally {
            mac.store.db.driver.close()
            phone.store.db.driver.close()
        }
    }
}
