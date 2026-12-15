package com.backlog.parse

import com.backlog.model.TextSpan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D45: how turned-back text follows edits, and the keys it takes to change a list. */
class LiteralRangesTest {
    /** One edit of "abcdefghijklmnop", whose range [4, 12) is plain text. */
    private fun edit(start: Int, end: Int, typed: String): List<TextSpan> {
        val old = "abcdefghijklmnop"
        val new = old.replaceRange(start, end, typed)
        return LiteralRanges.edited(listOf(TextSpan(4, 12)), start, end, typed.length, new)
    }

    @Test fun anEditBeforeARangeMovesItAndOneAfterLeavesItBe() {
        assertEquals(listOf(TextSpan(7, 15)), edit(0, 0, "xyz"))
        assertEquals(listOf(TextSpan(2, 10)), edit(0, 2, ""))
        // Typing just before it.
        assertEquals(listOf(TextSpan(6, 14)), edit(4, 4, "xy"))
        assertEquals(listOf(TextSpan(4, 12)), edit(13, 13, "x"))
        assertEquals(listOf(TextSpan(4, 12)), edit(13, 15, ""))
        // Delete at its end takes what's after it.
        assertEquals(listOf(TextSpan(4, 12)), edit(12, 13, ""))
    }

    @Test fun deletingFromARangeShrinksIt() {
        assertEquals(listOf(TextSpan(4, 11)), edit(11, 12, ""))
        assertEquals(listOf(TextSpan(4, 10)), edit(6, 8, ""))
        // Partly before it, partly in it.
        assertEquals(listOf(TextSpan(2, 9)), edit(2, 5, ""))
        // Partly in it, partly after it.
        assertEquals(listOf(TextSpan(4, 10)), edit(10, 14, ""))
        // All of it.
        assertEquals(emptyList(), edit(4, 12, ""))
        assertEquals(emptyList(), edit(2, 14, ""))
    }

    @Test fun typingOnTheWordDropsItAndWhitespaceDoesnt() {
        assertEquals(emptyList(), edit(12, 12, "x"))
        assertEquals(emptyList(), edit(6, 6, "xy"))
        // Whitespace first at its end: typing goes on after it.
        assertEquals(listOf(TextSpan(4, 12)), edit(12, 12, " xy"))
        assertEquals(listOf(TextSpan(4, 12)), edit(12, 12, "\n"))
        // Whitespace inside widens it.
        assertEquals(listOf(TextSpan(4, 13)), edit(6, 6, " "))
        // Inside, anything else typed with the whitespace counts.
        assertEquals(emptyList(), edit(6, 6, " x"))
        // Typed over a selection just after it.
        assertEquals(emptyList(), edit(12, 14, "x"))
        assertEquals(listOf(TextSpan(4, 12)), edit(12, 14, " "))
    }

    @Test fun replacingASelectionThatOverlapsARangeDropsIt() {
        assertEquals(emptyList(), edit(2, 5, "x"))
        assertEquals(emptyList(), edit(10, 14, " "))
        assertEquals(emptyList(), edit(5, 7, "xy"))
    }

    @Test fun eachRangeFollowsOnItsOwn() {
        val text = "ab cd ef"
        val ranges = listOf(TextSpan(0, 2), TextSpan(3, 5), TextSpan(6, 8))
        // Typing on the middle word drops only that one.
        assertEquals(listOf(TextSpan(0, 2), TextSpan(7, 9)), LiteralRanges.edited(ranges, 5, 5, 1, "ab cdx ef"))
        // An empty range is ignored.
        assertEquals(listOf(TextSpan(0, 2)), LiteralRanges.edited(listOf(TextSpan(0, 2), TextSpan(3, 3)), 8, 8, 1, "${text}x"))
    }

    @Test fun aSharedTitleIsPlainWordByWord() {
        assertEquals(
            listOf(TextSpan(0, 6), TextSpan(7, 10), TextSpan(11, 16), TextSpan(17, 19), TextSpan(20, 25)),
            LiteralRanges.words("Agenda for today !! @home"),
        )
        assertEquals(listOf(TextSpan(2, 4)), LiteralRanges.words("  hi \n"))
        assertEquals(emptyList(), LiteralRanges.words(""))

        val field = Field("Agenda for today !! @home", LiteralRanges.words("Agenda for today !! @home"))
        assertTrue(field.parse().tokens.isEmpty())
        field.type(" +work")
        assertEquals(ListMatch.Found("Work"), field.parse().list)
        assertEquals("Agenda for today !! @home", field.parse().title)
    }

    // Key by key, through the parser, as the apps' fields do it.

    @Test fun somethingPersonalBecomesWork() {
        val field = Field()
        field.type("Something +Personal")
        assertEquals(ListMatch.Found("Personal"), field.parse().list)
        field.presses = 0

        // The first Backspace turns the chip back and deletes nothing.
        assertEquals(0, field.backspace())
        assertEquals("Something +Personal", field.text)
        assertNull(field.parse().list)
        assertEquals("Something +Personal", field.parse().title)

        // Each one after deletes a character, and the rest stays text.
        repeat(8) {
            assertEquals(1, field.backspace())
            assertNull(field.parse().list, field.text)
        }
        assertEquals("Something +", field.text)
        assertEquals(9, field.presses)

        field.type("Work")
        assertEquals(ListMatch.Found("Work"), field.parse().list)
        assertEquals("Something", field.parse().title)
        assertEquals(13, field.presses)

        // And one more Backspace turns that chip back too.
        assertEquals(0, field.backspace())
        assertNull(field.parse().list)
    }

    @Test fun aTypoIsFixedByDeletingBackAndTypingOn() {
        val field = Field()
        field.type("Buy Groceries +Persomal")
        assertEquals(ListMatch.Unknown("Persomal"), field.parse().list)
        field.presses = 0
        field.backspace(4)
        assertEquals("Buy Groceries +Perso", field.text)
        assertNull(field.parse().list)
        field.type("n")
        assertEquals(ListMatch.Found("Personal"), field.parse().list)
        assertEquals(5, field.presses)
    }

    @Test fun typingOnATurnedBackWordReadsItAgain() {
        val field = Field()
        field.type("+Per")
        assertEquals(ListMatch.Found("Personal"), field.parse().list)
        field.backspace()
        assertNull(field.parse().list)
        field.type("s")
        assertEquals(ListMatch.Found("Personal"), field.parse().list)
        field.type("onal")
        assertEquals(ListMatch.Found("Personal"), field.parse().list)
    }

    @Test fun aSpaceAfterATurnedBackWordKeepsItText() {
        val field = Field()
        field.type("Email +Personal")
        field.backspace()
        field.type(" about rent")
        assertNull(field.parse().list)
        assertEquals("Email +Personal about rent", field.parse().title)
        // Another word after it is read as usual.
        field.type(" tomorrow")
        assertEquals("Email +Personal about rent", field.parse().title)
        assertTrue(field.parse().dueDate != null)
    }

    @Test fun aTurnedBackDateBehavesTheSame() {
        val field = Field()
        field.type("Watch Tomorrow")
        assertTrue(field.parse().dueDate != null)
        field.backspace()
        assertNull(field.parse().dueDate)
        field.backspace(2)
        assertEquals("Watch Tomorr", field.text)
        assertNull(field.parse().dueDate)
        field.type("ow")
        assertTrue(field.parse().dueDate != null)
    }

    /**
     * A quick-add field with the caret at the end, as the apps' models run it:
     * Backspace at a chip's end turns it back, else it deletes a character.
     */
    private class Field(var text: String = "", var ranges: List<TextSpan> = emptyList()) {
        /** Keys pressed: one per character typed, one per Backspace. */
        var presses = 0

        fun parse(): ParseResult = QuickAddParser.parse(text, context(literal = ranges))

        fun type(typed: String) {
            for (char in typed) {
                val at = text.length
                text += char
                ranges = LiteralRanges.edited(ranges, at, at, 1, text)
                presses++
            }
        }

        /** How many characters the key deleted. */
        fun backspace(): Int {
            presses++
            val end = text.length
            val before = parse()
            val token = before.tokens.lastOrNull { it.range.end == end }
            if (token != null && token.range !in ranges) {
                val turned = ranges + token.range
                if (QuickAddParser.parse(text, context(literal = turned)) != before) {
                    ranges = turned
                    return 0
                }
            }
            text = text.dropLast(1)
            ranges = LiteralRanges.edited(ranges, end - 1, end, 0, text)
            return 1
        }

        fun backspace(times: Int) = repeat(times) { backspace() }
    }
}
