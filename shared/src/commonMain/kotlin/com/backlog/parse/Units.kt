package com.backlog.parse

/*
 * Splitting quick-add text into lines and the first line into units. A unit
 * is a run of non-space characters, except that a quoted run ("…", “…”) is
 * one unit even when it holds spaces. Phrases are matched over units, so a
 * token never starts or ends inside a word.
 */

/** A line of the input, without its line break. [end] is exclusive. */
internal class Line(val start: Int, val end: Int)

/** Splits at `\n`, `\r\n` and `\r`. Always returns at least one line. */
internal fun linesOf(text: String): List<Line> {
    val out = ArrayList<Line>()
    var start = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\n' || c == '\r') {
            out += Line(start, i)
            if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
            start = i + 1
        }
        i++
    }
    out += Line(start, text.length)
    return out
}

internal enum class UnitShape {
    /** Plain characters up to the next space. */
    WORD,

    /** Starts with a quote: always title text, quotes kept. */
    QUOTED,

    /** `+"List name"` or `@"Context name"`, ending at its closing quote. */
    QUOTED_SIGIL,
}

internal class TextUnit(
    val start: Int,
    val end: Int,
    val raw: String,
    val shape: UnitShape,
    /** Starts with a backslash that escapes it; the backslash isn't title text. */
    val escaped: Boolean,
    /** Quoted, escaped, or inside one of the context's literal ranges. */
    val literal: Boolean,
) {
    /** Lower-case text for matching, or null when this unit can't be part of a token. */
    val key: String? = if (literal || shape != UnitShape.WORD) null else raw.lowercase()

    val titleText: String get() = if (escaped) raw.substring(1) else raw
}

internal fun isQuote(c: Char) = c == '"' || c == '“' || c == '”'

/** `+` starts a list (D30), `@` a context (D31). */
internal fun isSigil(c: Char) = c == '+' || c == '@'

private fun closingQuote(text: String, from: Int, to: Int): Int {
    for (i in from until to) if (isQuote(text[i])) return i
    return -1
}

/** The units of `text[from, to)`. [literal] says whether a range overlaps a literal range. */
internal fun unitsOf(text: String, from: Int, to: Int, literal: (Int, Int) -> Boolean): List<TextUnit> {
    val out = ArrayList<TextUnit>()
    var i = from
    while (i < to) {
        if (text[i].isWhitespace()) {
            i++
            continue
        }
        val start = i
        val c = text[i]
        val close = when {
            isQuote(c) -> closingQuote(text, i + 1, to)
            isSigil(c) && i + 1 < to && isQuote(text[i + 1]) -> closingQuote(text, i + 2, to)
            else -> -1
        }
        var shape = UnitShape.WORD
        var escaped = false
        if (close >= 0) {
            i = close + 1
            shape = if (isSigil(c) && (i == to || text[i].isWhitespace())) UnitShape.QUOTED_SIGIL else UnitShape.QUOTED
            while (i < to && !text[i].isWhitespace()) i++
        } else {
            escaped = c == '\\' && i + 1 < to && !text[i + 1].isWhitespace()
            while (i < to && !text[i].isWhitespace()) i++
        }
        val isLiteral = escaped || shape == UnitShape.QUOTED || literal(start, i)
        out += TextUnit(start, i, text.substring(start, i), shape, escaped, isLiteral)
    }
    return out
}
