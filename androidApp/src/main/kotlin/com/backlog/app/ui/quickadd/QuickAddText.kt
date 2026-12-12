package com.backlog.app.ui.quickadd

import androidx.compose.ui.text.input.TextFieldValue
import com.backlog.model.TextSpan

/** One edit of the field: [start] until [end] of the old text became [length] new characters. */
internal data class TextChange(val start: Int, val end: Int, val length: Int) {
    companion object {
        /**
         * What turned [old] into [new]. Keyboards replace whole words as they
         * compose, so only the texts and the carets say what changed. If
         * deleting back from the old caret, or typing up to the new one,
         * explains it, that's the edit. Otherwise it's the smallest
         * replacement that does.
         */
        fun between(old: TextFieldValue, new: TextFieldValue): TextChange {
            val a = old.text
            val b = new.text
            if (old.selection.collapsed && new.selection.collapsed) {
                val from = old.selection.start
                val to = new.selection.start
                if (to < from && a.length - b.length == from - to && a.removeRange(to, from) == b) return TextChange(to, from, 0)
                if (to > from && b.length - a.length == to - from && b.removeRange(from, to) == a) return TextChange(from, from, to - from)
            }
            var prefix = 0
            while (prefix < a.length && prefix < b.length && a[prefix] == b[prefix]) prefix++
            var suffix = 0
            while (suffix < a.length - prefix && suffix < b.length - prefix && a[a.length - 1 - suffix] == b[b.length - 1 - suffix]) suffix++
            return TextChange(prefix, a.length - suffix, b.length - prefix - suffix)
        }
    }
}

/**
 * Ranges of plain title text, after [change]. One before it stays and one
 * after it moves. Typing inside one widens it, so it stays plain text. An edit
 * that removes or replaces any of it drops it, and the parser reads that text
 * afresh. The Mac's rules (`LiteralRanges`).
 */
internal fun List<TextSpan>.shifted(change: TextChange): List<TextSpan> {
    val delta = change.length - (change.end - change.start)
    return mapNotNull { span ->
        when {
            span.end <= change.start -> span
            span.start >= change.end -> TextSpan(span.start + delta, span.end + delta)
            change.start == change.end -> TextSpan(span.start, span.end + delta)
            else -> null
        }
    }
}

/** The unquoted `@word` that ends at the caret: what context suggestions complete. [typed] is empty just after `@`. */
internal data class ContextWord(val start: Int, val end: Int, val typed: String) {
    /** Contexts whose names start with the word, ignoring case, in [names]' order. One it already spells in full isn't a suggestion. */
    fun suggestions(names: List<String>): List<String> =
        names.filter { it.startsWith(typed, ignoreCase = true) && !it.equals(typed, ignoreCase = true) }

    companion object {
        fun at(caret: Int, text: String): ContextWord? {
            if (caret !in 1..text.length) return null
            // Only at the end of a word: a caret in the middle of one isn't asking.
            if (caret < text.length && !text[caret].isWhitespace()) return null
            var at = caret - 1
            while (at >= 0 && text[at] != '@') {
                if (text[at].isWhitespace() || text[at] == '"') return null
                at--
            }
            // A sigil starts a word (D30), and a backslash before it escapes it.
            if (at < 0 || (at > 0 && !text[at - 1].isWhitespace())) return null
            val typed = text.substring(at + 1, caret)
            return if (typed.isEmpty() || isPlainContextName(typed)) ContextWord(at, caret, typed) else null
        }
    }
}

/** Whether a context's name can follow `@` without quotes (D31). */
internal fun isPlainContextName(name: String): Boolean =
    name.isNotEmpty() && name[0].isLetterOrDigit() && name.all { it.isLetterOrDigit() || it == '_' || it == '-' }

/** `@name` as quick-add reads it back. */
internal fun contextToken(name: String): String = if (isPlainContextName(name)) "@$name" else "@\"$name\""
