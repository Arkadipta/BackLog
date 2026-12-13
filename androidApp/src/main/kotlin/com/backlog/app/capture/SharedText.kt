package com.backlog.app.capture

/**
 * What another app shared, as a task's title and notes (spec, Android app ›
 * Other fast paths: "sharing a link or text from any app creates a task, with
 * the link in the notes").
 *
 * - A link goes in the notes. The title is the subject (Chrome sends the
 *   page's title there), else the text around the link, else the link's host.
 * - Text without a link is the title, if it fits on one line. Longer text has
 *   its first line, cut at a word, as the title, and all of it in the notes.
 * - With a subject and a text, the subject is the title and the text the notes.
 *
 * Nothing here is read as quick-add: the window shows the title as plain text.
 */
data class SharedText(val title: String, val notes: String?) {
    companion object {
        /** Null when nothing usable was shared. */
        fun from(subject: String?, text: String?): SharedText? {
            val subj = subject?.oneLine()?.takeIf { it.isNotEmpty() }
            val body = text?.trim()?.takeIf { it.isNotEmpty() }
            if (body == null) return subj?.let { SharedText(it.short(), if (it.length > MAX_TITLE) it else null) }
            val link = LINK.find(body)?.value?.let(::trimLink)
            if (link != null) {
                val around = body.replace(link, " ").oneLine().trim(*SEPARATORS, *TRAILING, '(', ')')
                val title = subj ?: around.takeIf { it.isNotEmpty() } ?: hostOf(link)
                // The text around the link goes too, unless the title already has it.
                val notes = if (around.isEmpty() || around == title) link else body
                return SharedText(title.short(), notes)
            }
            if (subj != null) return SharedText(subj.short(), body)
            val firstLine = body.lineSequence().first().oneLine()
            val whole = body.lines().size == 1 && firstLine.length <= MAX_TITLE
            return SharedText(firstLine.short(), if (whole) null else body)
        }

        private fun String.oneLine() = replace(Regex("\\s+"), " ").trim()

        /** At most [MAX_TITLE] characters, cut at a word where there's one. */
        private fun String.short(): String {
            if (length <= MAX_TITLE) return this
            val cut = take(MAX_TITLE - 1).dropLastWhile { it.isHighSurrogate() }
            val atWord = cut.substringBeforeLast(' ', "").takeIf { it.length >= MAX_TITLE / 2 } ?: cut
            return atWord.trimEnd() + "…"
        }

        /** Drops punctuation the sentence put after the link. A `)` stays if the link opened one, as Wikipedia's do. */
        private fun trimLink(link: String): String {
            var end = link.length
            while (end > 0) {
                val c = link[end - 1]
                val unbalanced = c == ')' && link.take(end).count { it == '(' } < link.take(end).count { it == ')' }
                if (c in TRAILING || unbalanced) end-- else break
            }
            return link.take(end)
        }

        private fun hostOf(link: String) = link.substringAfter("://").substringBefore('/').removePrefix("www.").ifEmpty { link }

        private const val MAX_TITLE = 120
        private val LINK = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

        /** Punctuation a sentence puts after a link, which isn't part of it. */
        private val TRAILING = charArrayOf('.', ',', ';', ':', '!', '?', '"', '\'', '”', '’')

        /** What apps put between a page's title and its link. */
        private val SEPARATORS = charArrayOf(' ', '-', '–', '—', '|', ':', '·')
    }
}
