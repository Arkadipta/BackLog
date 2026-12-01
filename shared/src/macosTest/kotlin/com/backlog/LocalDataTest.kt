package com.backlog

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@OptIn(ExperimentalForeignApi::class)
class LocalDataTest {
    @Test
    fun aFileDatabaseIsSeededOnceAndKeepsItsListsWhenReopened() = runTest {
        val dir = NSTemporaryDirectory() + NSUUID().UUIDString
        NSFileManager.defaultManager.createDirectoryAtPath(dir, true, null, null)
        try {
            val first = openLocalData(dir)
            assertEquals(listOf("Inbox"), first.lists.lists().first().map { it.list.name })
            val work = first.lists.create("Work").id
            first.lists.reorder(work, null)
            first.store.db.driver.close()

            val second = openLocalData(dir)
            assertEquals(listOf("Work", "Inbox"), second.lists.lists().first().map { it.list.name })
            second.store.db.driver.close()
        } finally {
            NSFileManager.defaultManager.removeItemAtPath(dir, null)
        }
    }

    @Test
    fun aDirectoryThatDoesntExistThrows() = runTest {
        assertFailsWith<Exception> { openLocalData("/nonexistent/${NSUUID().UUIDString}") }
    }
}
