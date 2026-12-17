package com.backlog.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The names of a device's Syncthing files (6.2, D28). */
class LogNameTest {
    @Test
    fun parsesChangeFilesAndSnapshots() {
        assertEquals(LogName("2026-12-18", 3, snapshot = false), LogName.parse("2026-12-18-3.ndjson"))
        assertEquals(LogName("2026-12-18", 12, snapshot = true), LogName.parse("2026-12-18-12.snapshot.ndjson"))
        assertEquals("2026-12-18-12.snapshot.ndjson", LogName("2026-12-18", 12, snapshot = true).text)
    }

    @Test
    fun ignoresEverythingElse() {
        for (name in listOf(
            ".syncthing.2026-12-18-3.ndjson.tmp",
            "~syncthing~2026-12-18-3.ndjson.tmp",
            "2026-12-18-3.sync-conflict-20261218-101010-ABCDEFG.ndjson",
            "2026-12-18-0.ndjson",
            "2026-12-18-03.ndjson",
            "2026-12-18.ndjson",
            "notes.txt",
        )) {
            assertNull(LogName.parse(name), name)
        }
    }

    @Test
    fun sortsByDateThenNumber() {
        val names = listOf("2026-12-18-10.ndjson", "2026-12-19-1.ndjson", "2026-12-18-9.snapshot.ndjson", "2026-12-18-2.ndjson")
        assertEquals(
            listOf("2026-12-18-2.ndjson", "2026-12-18-9.snapshot.ndjson", "2026-12-18-10.ndjson", "2026-12-19-1.ndjson"),
            names.map { LogName.parse(it)!! }.sorted().map { it.text },
        )
        assertTrue(LogName.parse("2026-12-18-10.ndjson")!! > LogName.parse("2026-12-18-9.ndjson")!!)
    }
}
