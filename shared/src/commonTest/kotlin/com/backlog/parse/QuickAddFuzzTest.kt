package com.backlog.parse

import com.backlog.model.TextSpan
import kotlinx.datetime.TimeZone
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Properties over random input: the parser never throws, its tokens are
 * well-formed, and the title is empty only when everything that isn't
 * whitespace is inside a token. A warning's text stays in the title, so it
 * doesn't count as inside one.
 */
class QuickAddFuzzTest {
    /** Pieces that are, or nearly are, tokens, so random strings reach the parser's edges. */
    private val fragments = listOf(
        "tomorrow", "tod", "fri", "next", "mon", "in", "3", "days", "a", "week", "months", "on", "at", "9", "17:00",
        "5pm", "12am", "13pm", "pm", "a.m.", "noon", "morning", "dec", "May", "5", "5th", "29", "feb", "2026",
        "2027", "1000", "5/12", "31/4", "12/25/26", "2026-12-05", "2026-02-30", "99999999999", "0", "00:00",
        "@", "@work", "@h", "@\"Home admin\"", "@\"", "@“x”", "!", "!!", "!!!", "!!!!", "!high", "!low",
        "//", "// note", "https://x.y", "\\", "\\@home", "\\fri", "\"", "“", "”", "\"quoted text\"",
        "\n", "\r\n", "\r", "\n- ", "\n * ", "\n• ", "- ", "[ ]", "[x]", "\t", "\u00A0", " ", "  ",
        "every", "daily", "weekly", "monthly", "yearly", "other", "weekday", "weekend", "last", "2nd", "first",
        "day", "the", "and", "mon,", "&", "after", "done", "15th", "^", "^30m", "^1h30m", "^2d", "^9am", "^9",
        "^17:00", "^noon", "^1000m", "^abc", "min", "hours",
        "+", "+work", "+h", "+\"Home admin\"", "+\"", "+919876543210", "C++", "++", "\\+work", "@phone", "@PHONE",
        "@errands", "@new", "@\"Deep work\"", "@phone,", "a@b.com", "\\@phone", "key:value", "size:M", "SIZE:L",
        "time:10:30", "mailto:me@x.com", "C:\\tmp", "Re:", ":x", "k:", "http://x:8",
        "🎉", "👍🏽", "\uD83D", "\uDE00", "é", "ß", "İ", "Lunch", "with", "Buy", "apples", "x",
    )

    private val zones = listOf("Asia/Kolkata", "America/New_York", "Europe/London", "Pacific/Kiritimati", "UTC")

    private fun randomText(rnd: Random): String = buildString {
        repeat(rnd.nextInt(0, 14)) {
            if (rnd.nextInt(4) == 0) {
                append(rnd.nextInt(0, 0x3000).toChar())
            } else {
                append(fragments[rnd.nextInt(fragments.size)])
            }
            if (rnd.nextInt(3) != 0) append(' ')
        }
    }

    private fun randomRanges(rnd: Random, length: Int): List<TextSpan> = List(rnd.nextInt(0, 3)) {
        val a = rnd.nextInt(-2, length + 3)
        TextSpan(a, a + rnd.nextInt(-2, 8))
    }

    @Test
    fun neverThrowsAndKeepsTheTitleWhenThereIsTitleText() {
        val rnd = Random(1_7)
        repeat(10_000) { n ->
            val text = randomText(rnd)
            val ctx = context(
                now = "20${rnd.nextInt(26, 30)}-${pad(rnd.nextInt(1, 13))}-${pad(rnd.nextInt(1, 29))}" +
                    "T${pad(rnd.nextInt(0, 24))}:${pad(rnd.nextInt(0, 60))}",
                zone = TimeZone.of(zones[rnd.nextInt(zones.size)]),
                order = DateOrder.entries[rnd.nextInt(2)],
                lists = if (rnd.nextBoolean()) LISTS else emptyList(),
                contexts = if (rnd.nextBoolean()) CONTEXTS else emptyList(),
                literal = randomRanges(rnd, text.length),
            )
            val r = try {
                QuickAddParser.parse(text, ctx)
            } catch (e: Throwable) {
                fail("case $n threw on '${text.escaped()}': $e")
            }

            var last = 0
            for (t in r.tokens) {
                assertTrue(
                    t.range.start in last..<t.range.end && t.range.end <= text.length,
                    "case $n: bad or overlapping range ${t.range} in '${text.escaped()}'",
                )
                last = t.range.end
            }
            val used = r.tokens.filter { it.kind != TokenKind.WARNING }
            val outside = text.indices.filter { i -> used.none { i >= it.range.start && i < it.range.end } }
            val hasTitleText = outside.any { !text[it].isWhitespace() }
            assertTrue(
                hasTitleText == r.title.isNotEmpty(),
                "case $n: title '${r.title}' for '${text.escaped()}' (title text outside tokens: $hasTitleText)",
            )
            assertTrue(r.title == r.title.trim(), "case $n: untrimmed title '${r.title}'")
            assertTrue(r.dueTime == null || r.dueDate != null, "case $n: a time without a date")
            assertTrue(r.repeat == null || r.dueDate != null, "case $n: a repeat without a date")
            assertTrue(r.reminder !is QuickAddReminder.BeforeDue || r.dueDate != null, "case $n: an offset without a date")
            assertTrue((r.repeat == null) == r.tokens.none { it.kind == TokenKind.REPEAT }, "case $n: repeat and its token disagree")
            val contextTokens = r.tokens.filterIsInstance<QuickAddToken.ContextName>()
            assertEquals(contextTokens.map { it.match }.distinctBy { it.name.lowercase() }, r.contexts, "case $n: contexts and their tokens disagree")
            assertTrue(r.contexts.all { it.name.isNotBlank() }, "case $n: a blank context")
            assertEquals(r.tokens.filterIsInstance<QuickAddToken.Field>().map { it.field }, r.fields, "case $n: fields and their tokens disagree")
            assertEquals(r.fields.size, r.fields.map { it.key.lowercase() }.toSet().size, "case $n: a repeated key")
            assertTrue(r.fields.all { it.key.isNotEmpty() && it.value.isNotEmpty() && !it.value.startsWith("//") }, "case $n: a bad field")
        }
    }

    private fun pad(n: Int) = n.toString().padStart(2, '0')

    private fun String.escaped() = replace("\n", "\\n").replace("\r", "\\r")
}
