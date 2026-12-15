package com.backlog.parse

import com.backlog.model.TextSpan

/**
 * How [QuickAddContext.literalRanges] follow a quick-add field's text as it's
 * edited (D45), on every quick-add field of both apps.
 *
 * A range is text the user turned back from a chip (Backspace on it), or a
 * word of a shared title. The parser never reads text that overlaps one.
 *
 * - An edit before a range moves it; one after it leaves it be.
 * - Deleting from a range shrinks it, so the rest stays plain and each
 *   Backspace deletes one character. It goes once it's empty.
 * - Typing a character other than whitespace in a range or at its end drops
 *   it, and the parser reads the word again: `+Perso` turned back, then `n`,
 *   is a `+Personal` chip.
 * - Whitespace typed at its end leaves it be, so a word turned back stays
 *   plain while typing goes on after it. Whitespace typed inside widens it.
 * - Replacing a selection that overlaps one drops it.
 */
object LiteralRanges {
    /**
     * [ranges] after an edit replaced [start] until [end] of the old text with
     * [length] characters, which are at [start] in [text], the text after the
     * edit. Offsets are UTF-16.
     */
    fun edited(ranges: List<TextSpan>, start: Int, end: Int, length: Int, text: String): List<TextSpan> {
        val removed = end - start
        val delta = length - removed
        val inserted = text.substring(start.coerceIn(0, text.length), (start + length).coerceIn(0, text.length))
        return ranges.filter { it.start < it.end }.mapNotNull { span ->
            when {
                // Before it, including typing just before it.
                end <= span.start ->
                    TextSpan(span.start + delta, span.end + delta)
                // After it, or whitespace typed at its end.
                start > span.end -> span
                start == span.end && (length == 0 || inserted.first().isWhitespace()) -> span
                // Typing on the word, in it or at its end.
                inserted.any { !it.isWhitespace() } -> null
                // A deletion: what's left of it, if anything.
                length == 0 -> {
                    val newStart = minOf(span.start, start)
                    val newEnd = maxOf(start, span.end - removed)
                    TextSpan(newStart, newEnd).takeIf { it.start < it.end }
                }
                // Whitespace typed inside it.
                removed == 0 -> TextSpan(span.start, span.end + delta)
                // Whitespace over a selection that overlaps it.
                else -> null
            }
        }
    }

    /**
     * One range per word of [text]: a title that came from elsewhere (a
     * shared headline) and stays plain text. Ranges per word, not one for the
     * whole, so typing on one word lets only that word be read.
     */
    fun words(text: String): List<TextSpan> {
        val words = mutableListOf<TextSpan>()
        var at = 0
        while (at < text.length) {
            while (at < text.length && text[at].isWhitespace()) at++
            val start = at
            while (at < text.length && !text[at].isWhitespace()) at++
            if (start < at) words += TextSpan(start, at)
        }
        return words
    }
}
