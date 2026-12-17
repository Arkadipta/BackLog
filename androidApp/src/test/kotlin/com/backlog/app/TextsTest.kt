package com.backlog.app

import com.backlog.app.ui.settings.decodeUtf8
import com.backlog.app.ui.settings.exportFileName
import com.backlog.app.ui.settings.importedMessage
import com.backlog.app.ui.lists.counted
import com.backlog.app.ui.lists.todayLine
import com.backlog.app.ui.theme.ListIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class TextsTest {
    @Test fun exportsAreNamedAsOnTheMac() =
        assertEquals("BackLog 2026-12-03.json", exportFileName(LocalDate.of(2026, 12, 3)))

    /** Today's line under its title (D53): one task and one event in the singular, and no events part without them. */
    @Test fun todaysLine() {
        assertEquals("Thu 17 Dec · 5 tasks · 2 events", todayLine("Thu 17 Dec", 5, 2))
        assertEquals("Thu 17 Dec · 1 task · 1 event", todayLine("Thu 17 Dec", 1, 1))
        assertEquals("Thu 17 Dec · 0 tasks", todayLine("Thu 17 Dec", 0, 0))
        assertEquals("3 events", counted(3, "event"))
    }

    @Test fun onlyUtf8IsRead() {
        assertEquals("Café 🏠", decodeUtf8("Café 🏠".toByteArray()))
        assertNull(decodeUtf8(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x00)))
    }

    @Test fun importMessages() {
        assertEquals("Imported. Everything in the file was already here, or older.", importedMessage(0, 0))
        assertEquals("Imported 1 change. 2 fields this version doesn’t know were skipped.", importedMessage(1, 2))
    }

    /** `list.icon` syncs, so both apps must know the same names. */
    @Test fun theIconsAreTheMacs() {
        val swift = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "macApp/BackLog/Lists/ListStyle.swift") }.first { it.exists() }.readText()
        val names = Regex("\"([^\"]+)\"").findAll(swift.substringAfter("static let all = [").substringBefore("]"))
            .map { it.groupValues[1] }.toList()
        assertTrue(names.size >= 48)
        assertEquals(names, ListIcon.entries.map { it.symbol })
    }

    @Test fun anUnknownIconShowsAsTheDefault() {
        assertEquals(ListIcon.BULLETS, ListIcon.of("some.new.symbol", isInbox = false))
        assertEquals(ListIcon.TRAY, ListIcon.of(null, isInbox = true))
    }
}
