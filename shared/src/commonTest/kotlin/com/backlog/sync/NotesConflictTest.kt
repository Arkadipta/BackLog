package com.backlog.sync

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** D13: concurrent `notes_md` edits keep both texts, and only the losing device merges. */
class NotesConflictTest {
    private val base = "Trip plan\n- book flights\n- renew passport"

    private fun String.count(part: String): Int = windowed(part.length).count { it == part }

    private fun conflictLines(notes: String) = notes.lines().filter { it.startsWith("--- conflicting edit from ") }

    @OptIn(ExperimentalTime::class)
    private fun lineFor(device: Device, stamp: Hlc): String {
        val t = Instant.fromEpochMilliseconds(stamp.wallMillis).toLocalDateTime(TimeZone.UTC)
        val time = "${t.date} ${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')}"
        return NotesMerge.conflictLine(device.name, time)
    }

    private fun notesOf(d: Device) = d.task("t1").notesMd.orEmpty()

    /** Two devices that share the task and its notes, then go offline. */
    private fun setUp(): Triple<Relay, Device, Device> {
        val relay = Relay()
        val a = Device("Mac")
        val b = Device("Phone")
        a.edit(newTask("t1", "Holiday") + taskText("t1", "notes_md", base))
        relay.settle(a, b)
        return Triple(relay, a, b)
    }

    /** The order in which the two devices sync after their offline edits. */
    private enum class Order { WINNER_FIRST, LOSER_FIRST }

    private fun oneConflict(winnerIsA: Boolean, order: Order) {
        val (relay, a, b) = setUp()
        val (winner, loser) = if (winnerIsA) a to b else b to a
        loser.advance(1_000)
        val lost = loser.edit(taskText("t1", "notes_md", "$base\n- pack the ${loser.name} charger")).single()
        winner.advance(60_000)
        val won = winner.edit(taskText("t1", "notes_md", "$base\n- hotel in ${winner.name}'s name")).single()
        assertTrue(won.hlc > lost.hlc)

        val first = if (order == Order.WINNER_FIRST) winner else loser
        val second = if (first === winner) loser else winner
        first.sync(relay)
        second.sync(relay)
        relay.settle(a, b)

        assertConverged(a, b)
        val notes = notesOf(a)
        assertEquals(
            "$base\n- hotel in ${winner.name}'s name\n\n${lineFor(loser, lost.hlc)}\n- pack the ${loser.name} charger",
            notes,
            "winner=$winner order=$order",
        )
        assertEquals(1, loser.applies.sumOf { it.notesMerges.size }, "the loser merges once")
        assertEquals(0, winner.applies.sumOf { it.notesMerges.size }, "the winner does nothing special")
    }

    @Test
    fun aConflictKeepsBothTextsWhicheverDeviceWins() {
        for (winnerIsA in listOf(true, false)) {
            for (order in Order.entries) oneConflict(winnerIsA, order)
        }
    }

    @Test
    fun twoRoundsOfConflictsLoseNoTextAndRepeatNoBlock() {
        for (order in Order.entries) {
            val (relay, a, b) = setUp()
            // Round 1: Phone wins, so Mac merges.
            a.advance(1_000)
            a.edit(taskText("t1", "notes_md", "$base\n- mac one"))
            b.advance(5_000)
            b.edit(taskText("t1", "notes_md", "$base\n- phone one"))
            relay.settle(a, b)
            val afterRound1 = notesOf(a)
            assertEquals(1, conflictLines(afterRound1).size)

            // Round 2: both edit the merged text offline. Mac wins, so Phone merges.
            b.advance(1_000)
            b.edit(taskText("t1", "notes_md", "phone two (top)\n$afterRound1"))
            a.advance(30_000)
            a.edit(taskText("t1", "notes_md", "$afterRound1\n- mac two"))
            if (order == Order.LOSER_FIRST) b.sync(relay) else a.sync(relay)
            relay.settle(a, b)

            assertConverged(a, b)
            val notes = notesOf(a)
            val lines = conflictLines(notes)
            assertEquals(2, lines.size, notes)
            assertEquals(1, notes.count(lines[0]), "round 1's block isn't copied: $notes")
            assertEquals(listOf("Mac", "Phone"), lines.map { it.removePrefix("--- conflicting edit from ").substringBefore(',') })
            for (text in listOf("- mac one", "- phone one", "- mac two", "phone two (top)", "- book flights", "- renew passport")) {
                assertEquals(1, notes.count(text), "'$text' once in:\n$notes")
            }
        }
    }

    @Test
    fun replayingTheConflictingBatchWritesNoSecondBlock() {
        val (relay, a, b) = setUp()
        a.advance(1_000)
        a.edit(taskText("t1", "notes_md", "$base\n- mine"))
        b.advance(5_000)
        val theirs = b.edit(taskText("t1", "notes_md", "$base\n- theirs"))
        val first = a.engine.applyRemote(theirs)
        assertEquals(1, first.notesMerges.size)
        val merged = notesOf(a)

        val again = a.engine.applyRemote(theirs)
        assertEquals(0, again.applied)
        assertTrue(again.localChanges.isEmpty())
        assertEquals(merged, notesOf(a))
        relay.settle(a, b)
        assertConverged(a, b)
        assertEquals(1, conflictLines(notesOf(b)).size)
    }

    @Test
    fun sequentialEditsAreNotConflicts() {
        val (relay, a, b) = setUp()
        a.advance()
        a.edit(taskText("t1", "notes_md", "$base\n- from Mac"))
        relay.settle(a, b)
        b.advance()
        b.edit(taskText("t1", "notes_md", "$base\n- from Mac\n- and Phone"))
        b.advance()
        b.edit(taskText("t1", "notes_md", "$base\n- from Mac\n- and Phone, twice"))
        relay.settle(a, b)

        assertConverged(a, b)
        assertEquals("$base\n- from Mac\n- and Phone, twice", notesOf(a))
        assertTrue((a.applies + b.applies).all { it.notesMerges.isEmpty() })
    }

    @Test
    fun aLoserThatOnlyDeletedTextAddsNoBlock() {
        val (relay, a, b) = setUp()
        a.advance(1_000)
        a.edit(taskText("t1", "notes_md", "Trip plan\n- book flights"))
        b.advance(5_000)
        b.edit(taskText("t1", "notes_md", "$base\n- visa?"))
        relay.settle(a, b)
        assertConverged(a, b)
        assertEquals("$base\n- visa?", notesOf(a), "every line of the loser is in the winner")
    }

    @Test
    fun aLoserThatClearedTheNotesAddsNoBlock() {
        val (relay, a, b) = setUp()
        a.advance(1_000)
        a.edit(taskText("t1", "notes_md", null))
        b.advance(5_000)
        b.edit(taskText("t1", "notes_md", "$base\n- visa?"))
        relay.settle(a, b)
        assertConverged(a, b)
        assertEquals("$base\n- visa?", notesOf(a))
    }

    @Test
    fun aWinnerThatClearedTheNotesStillKeepsTheLosersText() {
        val (relay, a, b) = setUp()
        a.advance(1_000)
        val lost = a.edit(taskText("t1", "notes_md", "$base\n- keep me")).single()
        b.advance(5_000)
        b.edit(taskText("t1", "notes_md", null))
        relay.settle(a, b)
        assertConverged(a, b)
        assertEquals("${lineFor(a, lost.hlc)}\n$base\n- keep me", notesOf(a))
    }

    @Test
    fun theMergeIsAnOrdinaryLocalEditBasedOnTheWinner() {
        val (_, a, b) = setUp()
        a.advance(1_000)
        a.edit(taskText("t1", "notes_md", "$base\n- mine"))
        b.advance(5_000)
        val theirs = b.edit(taskText("t1", "notes_md", "$base\n- theirs")).single()
        val merge = a.engine.applyRemote(listOf(theirs)).notesMerges.single()
        assertEquals(theirs.hlc, merge.baseHlc)
        assertTrue(merge.hlc > theirs.hlc)
        assertEquals(a.id, merge.deviceId)
        // The unpushed run is (own edit, merge); its base must be the winner's, not the own edit's.
        assertEquals(theirs.hlc, a.engine.pending(0).changes.single { it.field == "notes_md" }.baseHlc)
    }

    @Test
    fun missingTextKeepsOnlyLinesTheWinnerLacks() {
        assertNull(NotesMerge.missingText("a\nb\nc", "a\nc"))
        assertNull(NotesMerge.missingText("a\nb", "\n\nb\n"))
        assertEquals("x", NotesMerge.missingText("a\nb\nc", "a\nx\nb\nc"))
        assertEquals("x\n${NotesMerge.GAP}\ny", NotesMerge.missingText("a\nb\nc", "x\na\nb\nc\ny"))
        assertEquals("x\ny", NotesMerge.missingText("", "x\ny"))
        assertEquals("b", NotesMerge.missingText("a\na", "a\nb\na"))
        // Huge notes take the prefix/suffix path.
        val big = (1..3_000).joinToString("\n") { "line $it" }
        assertEquals("new", NotesMerge.missingText("$big\nother", "$big\nnew"))
    }
}
