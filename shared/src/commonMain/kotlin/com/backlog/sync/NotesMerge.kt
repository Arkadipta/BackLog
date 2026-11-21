package com.backlog.sync

/**
 * The text side of D13: what the losing device writes when two devices edited
 * `notes_md` without seeing each other's edit.
 *
 * The result is the winning text, then a conflict line, then the lines of the
 * losing text that the winning text lacks. D13 says "then its own text"; only
 * the missing lines are kept, because both texts usually share a base. A
 * second conflict would otherwise copy that base, and the first conflict
 * block inside it, into the note again. No line of the losing text is lost:
 * each one is either in the winning text or in the new block.
 */
internal object NotesMerge {
    /** Above this many line pairs, fall back to trimming the common prefix and suffix. */
    private const val MAX_LCS_CELLS = 4_000_000

    /** The separator between non-adjacent runs of missing lines. */
    const val GAP = "…"

    fun conflictLine(deviceName: String, editTime: String) =
        "--- conflicting edit from $deviceName, $editTime ---"

    /**
     * The merged note, or null when the losing text adds nothing that the
     * winning text doesn't already have (so no conflict block is needed).
     */
    fun merge(winner: String?, loser: String, deviceName: String, editTime: String): String? {
        val missing = missingText(winner.orEmpty(), loser) ?: return null
        val block = conflictLine(deviceName, editTime) + "\n" + missing
        val head = winner.orEmpty().trimEnd()
        return if (head.isEmpty()) block else "$head\n\n$block"
    }

    /**
     * The lines of [loser] that aren't matched in a longest common
     * subsequence of lines with [winner], in runs separated by [GAP]. Blank
     * lines are neutral: they never end a run and never make one on their own.
     * Null when nothing but blank lines is missing.
     */
    fun missingText(winner: String, loser: String): String? {
        val a = winner.lines()
        val b = loser.lines()
        val matched = if (a.size.toLong() * b.size <= MAX_LCS_CELLS) matchLcs(a, b) else matchEnds(a, b)
        val runs = mutableListOf<MutableList<String>>()
        var run: MutableList<String>? = null
        for (j in b.indices) {
            if (matched[j] && b[j].isNotBlank()) {
                run = null
                continue
            }
            val current = run ?: mutableListOf<String>().also { runs += it }
            current += b[j]
            run = current
        }
        val kept = runs
            .map { r -> r.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() } }
            .filter { it.isNotEmpty() }
        if (kept.isEmpty()) return null
        return kept.joinToString("\n$GAP\n") { it.joinToString("\n") }
    }

    /** Which lines of [b] belong to a longest common subsequence with [a]. */
    private fun matchLcs(a: List<String>, b: List<String>): BooleanArray {
        val n = a.size
        val m = b.size
        // lcs[i][j] = LCS length of a[i..] and b[j..], flattened.
        val w = m + 1
        val lcs = IntArray((n + 1) * w)
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                lcs[i * w + j] = if (a[i] == b[j]) {
                    lcs[(i + 1) * w + j + 1] + 1
                } else {
                    maxOf(lcs[(i + 1) * w + j], lcs[i * w + j + 1])
                }
            }
        }
        val matched = BooleanArray(m)
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> {
                    matched[j] = true
                    i++
                    j++
                }
                lcs[(i + 1) * w + j] >= lcs[i * w + j + 1] -> i++
                else -> j++
            }
        }
        return matched
    }

    /** The cheap version for huge notes: only the common leading and trailing lines match. */
    private fun matchEnds(a: List<String>, b: List<String>): BooleanArray {
        val matched = BooleanArray(b.size)
        var p = 0
        while (p < a.size && p < b.size && a[p] == b[p]) matched[p++] = true
        var s = 0
        while (s < a.size - p && s < b.size - p && a[a.size - 1 - s] == b[b.size - 1 - s]) {
            matched[b.size - 1 - s] = true
            s++
        }
        return matched
    }
}
