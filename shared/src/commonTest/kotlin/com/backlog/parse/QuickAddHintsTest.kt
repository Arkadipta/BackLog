package com.backlog.parse

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QuickAddHintsTest {
    private val ctx = QuickAddContext(
        timeZone = TimeZone.UTC,
        listNames = listOf("Inbox", "Finance", "Work", "Travel"),
        contextNames = listOf("home", "phone", "errands"),
    )

    @Test
    fun thereAreTwelveToFifteenExamples() {
        assertTrue(QuickAddHints.examples.size in 12..15, "${QuickAddHints.examples.size} examples")
        assertEquals(QuickAddHints.examples.size, QuickAddHints.examples.toSet().size, "no repeats")
    }

    @Test
    fun everyExampleParsesCleanly() {
        for (example in QuickAddHints.examples) {
            val result = QuickAddParser.parse(example, ctx)
            assertTrue(result.tokens.none { it.kind == TokenKind.WARNING }, "a warning in: $example")
            assertTrue(result.title.isNotBlank(), "no title in: $example")
            // Every sigil and colon was read as a token, so none is left in the title.
            assertTrue(result.title.none { it in "+@:^!" }, "'${result.title}' keeps a token in: $example")
            assertTrue(result.tokens.isNotEmpty(), "no tokens in: $example")
        }
    }

    @Test
    fun eachExampleLeavesTheTitleItShows() {
        val titles = listOf(
            "Call bank", "Pay credit card", "Water plants", "Book dentist", "Buy milk and eggs", "Review the draft",
            "Send invoice", "Gym", "Read two chapters", "Call mum", "Standup", "Renew passport",
            "Return library books", "Plan the trip",
        )
        assertEquals(titles, QuickAddHints.examples.map { QuickAddParser.parse(it, ctx).title })
    }

    @Test
    fun theExamplesShowTheNewSyntax() {
        val results = QuickAddHints.examples.map { QuickAddParser.parse(it, ctx) }
        assertTrue(results.all { r -> r.list != null || r.contexts.isNotEmpty() || r.fields.isNotEmpty() }, "each has +, @ or key:value")
        assertTrue(results.count { it.list != null } >= 4)
        assertTrue(results.count { it.contexts.isNotEmpty() } >= 4)
        assertTrue(results.count { it.fields.isNotEmpty() } >= 3)
        assertTrue(results.any { r -> r.contexts.any { it is ContextMatch.New } }, "one shows a context that doesn't exist yet")
    }

    @Test
    fun pickCoversEveryExample() {
        val n = QuickAddHints.examples.size
        assertEquals(QuickAddHints.examples.indices.map { QuickAddHints.examples[it] }, (0 until n).map { QuickAddHints.pick((it + 0.5) / n) })
        assertEquals(QuickAddHints.examples.last(), QuickAddHints.pick(1.0))
        assertEquals(QuickAddHints.examples.first(), QuickAddHints.pick(0.0))
    }
}
