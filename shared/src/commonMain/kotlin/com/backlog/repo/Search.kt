package com.backlog.repo

import com.backlog.db.toModel
import com.backlog.model.SearchHit
import com.backlog.model.Snippet
import com.backlog.model.TextSpan
import com.backlog.db.sql.Task as TaskRow

/*
 * Full-text search over titles and notes (1.5, D9). The index is FTS4, which
 * has no bm25(), so results are ranked here from offsets().
 */

internal object SearchQuery {
    /**
     * Turns what the user typed into an FTS4 MATCH expression: every word
     * must match, each as a prefix. Each word becomes a quoted phrase with a
     * trailing `*`, so FTS operators (`OR`, `NOT`, `-`, `NEAR`) and
     * punctuation are plain text, and the index's tokenizer splits a word
     * like `e-mail` the same way it split the notes. Quotes and `*` typed by
     * the user are dropped, and so is punctuation at either end of a word:
     * the `*` must follow a letter or digit, or `re:` would match only the
     * whole word "re". Returns null when no word has a letter or digit,
     * which matches nothing.
     */
    fun matchExpression(text: String): String? {
        val words = text.split(' ', '\t', '\n', '\r')
            .map { word -> word.filterNot { it == '"' || it == '*' }.trim { !it.isLetterOrDigit() } }
            .filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        return words.joinToString(" ") { "\"$it*\"" }
    }
}

/** The most hits a search returns. */
internal const val MAX_SEARCH_HITS = 100

/** U+0002 and U+0003 open and close a match in `notes_snippet` (View.sq). */
private const val MARK_OPEN = '\u0002'
private const val MARK_CLOSE = '\u0003'

private const val TITLE_COLUMN = 0
private const val NOTES_COLUMN = 1

/** One searchMatches row. */
internal class SearchMatch(val row: TaskRow, offsets: String?, private val notesSnippet: String?) {
    /** offsets(): (column, term, byte offset, byte size) for every matched token. */
    private val tokens: List<IntArray> = offsets.orEmpty().trim().split(' ')
        .mapNotNull { it.toIntOrNull() }
        .chunked(4)
        .filter { it.size == 4 }
        .map { it.toIntArray() }

    private val inTitle = tokens.filter { it[0] == TITLE_COLUMN }
    private val inNotes = tokens.any { it[0] == NOTES_COLUMN }

    val isOpen: Boolean get() = row.completed_at == null
    val titleHit: Boolean get() = inTitle.isNotEmpty()
    val hitCount: Int get() = tokens.size

    fun toHit(): SearchHit = SearchHit(
        task = row.toModel(),
        titleHighlights = titleSpans(row.title, inTitle),
        notesSnippet = if (inNotes && notesSnippet != null) parseSnippet(notesSnippet) else null,
    )
}

/**
 * Ranks matches: open before completed, then title matches before
 * notes-only ones, then more matched tokens first, then newest first (ids
 * are UUIDv7, so a higher id is a newer task, and the order is the same on
 * every device).
 */
internal fun rank(matches: List<SearchMatch>): List<SearchHit> =
    matches.sortedWith(
        compareByDescending<SearchMatch> { it.isOpen }
            .thenByDescending { it.titleHit }
            .thenByDescending { it.hitCount }
            .thenByDescending { it.row.id },
    ).take(MAX_SEARCH_HITS).map { it.toHit() }

/** offsets() counts UTF-8 bytes of the column; spans count UTF-16 units. */
internal fun titleSpans(title: String, tokens: List<IntArray>): List<TextSpan> {
    if (tokens.isEmpty()) return emptyList()
    val bytes = title.encodeToByteArray()
    fun utf16At(byteOffset: Int): Int = bytes.decodeToString(0, byteOffset.coerceIn(0, bytes.size)).length
    return tokens
        .map { (_, _, offset, size) -> TextSpan(utf16At(offset), utf16At(offset + size)) }
        .filter { it.end > it.start }
        .distinct()
        .sortedBy { it.start }
}

/** Strips the match markers from snippet() output and records where they were. */
internal fun parseSnippet(marked: String): Snippet {
    val text = StringBuilder(marked.length)
    val spans = mutableListOf<TextSpan>()
    var open = -1
    for (c in marked) {
        when (c) {
            MARK_OPEN -> open = text.length
            MARK_CLOSE -> {
                if (open >= 0 && text.length > open) spans += TextSpan(open, text.length)
                open = -1
            }
            else -> text.append(c)
        }
    }
    return Snippet(text.toString(), spans)
}
