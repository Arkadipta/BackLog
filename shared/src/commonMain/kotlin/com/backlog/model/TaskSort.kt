package com.backlog.model

/*
 * A list screen's sort (D46): what the Sort button on the Mac and Android
 * sets. The filter picks the rows, then the sort orders them, in each group.
 * Each device keeps it per list, next to the filter, and it's never synced.
 * Every device sorts the same rows the same way, because the times come from
 * synced stamps ([TaskTimes]) and titles compare here, in Kotlin.
 */

/** What a list is sorted by, in the order the Sort control offers them. */
enum class SortBy(val label: String, internal val token: String, val ascendingByDefault: Boolean) {
    /** The list's own order, `(sort_key, id)` (D8). The only one rows can be dragged in. */
    MANUAL("Manual", "manual", true),
    CREATED("Created", "created", false),
    MODIFIED("Modified", "modified", false),
    STATUS_CHANGED("Status changed", "status", false),
    TITLE("Title", "title", true),
    DUE_DATE("Due date", "due", true),
}

/**
 * The three times the date sorts read for a top-level task (D46), as UTC
 * epoch ms. They come from synced data only, so two devices agree once they
 * have synced, whatever their local `updated_at`s say.
 */
data class TaskTimes(
    /** The time in a UUIDv7 id; for a next instance (a UUIDv5, D21), the wall time of its `series_id` stamp. */
    val createdAt: Long,
    /** The newest stamp among the task's own fields (`sort_key` aside), its `key:value` fields and its context links. */
    val modifiedAt: Long,
    /** The newer stamp of `status_id` and `completed_at`; [createdAt] when neither was ever written. */
    val statusChangedAt: Long,
) {
    internal companion object {
        /** For a task the list's stamps don't cover: Created from its id where it can, and the rest from that. */
        fun fallback(id: String): TaskTimes {
            val created = com.backlog.id.uuidV7TimestampOrNull(id) ?: 0L
            return TaskTimes(created, created, created)
        }
    }
}

/**
 * [by] and its direction. [ascending] is oldest first for the dates, A–Z for
 * Title and soonest first for Due date; Manual ignores it.
 */
data class TaskSort(val by: SortBy = SortBy.MANUAL, val ascending: Boolean = by.ascendingByDefault) {
    val isManual: Boolean get() = by == SortBy.MANUAL

    /** Rows can be dragged to reorder only in manual order (D46). */
    val allowsDrag: Boolean get() = isManual

    /** What the direction reads as, such as "Newest first"; null for Manual, which has none. */
    val directionLabel: String?
        get() = when (by) {
            SortBy.MANUAL -> null
            SortBy.CREATED, SortBy.MODIFIED, SortBy.STATUS_CHANGED -> if (ascending) "Oldest first" else "Newest first"
            SortBy.TITLE -> if (ascending) "A–Z" else "Z–A"
            SortBy.DUE_DATE -> if (ascending) "Soonest first" else "Latest first"
        }

    /** The other direction; Manual stays as it is. */
    fun reversed(): TaskSort = if (isManual) this else copy(ascending = !ascending)

    /** For the app's settings: `manual`, or `<by>:asc` / `<by>:desc`. */
    fun encode(): String = if (isManual) SortBy.MANUAL.token else by.token + ":" + if (ascending) "asc" else "desc"

    companion object {
        val MANUAL = TaskSort()

        /** [by] in its default direction: Swift can't call the constructor's defaults. */
        fun of(by: SortBy): TaskSort = TaskSort(by)

        /** What [encode] wrote. Anything it can't read is Manual; a missing direction is [by]'s default. */
        fun decode(text: String?): TaskSort {
            if (text.isNullOrBlank()) return MANUAL
            val by = SortBy.entries.firstOrNull { it.token == text.substringBefore(':') } ?: return MANUAL
            if (by == SortBy.MANUAL) return MANUAL
            return when (text.substringAfter(':', "")) {
                "asc" -> TaskSort(by, ascending = true)
                "desc" -> TaskSort(by, ascending = false)
                else -> TaskSort(by)
            }
        }
    }
}

/** [id]'s times, from [ListContents.times]; a row they don't cover gets [TaskTimes.fallback]. */
fun ListContents.timesOf(id: String): TaskTimes = times[id] ?: TaskTimes.fallback(id)

/**
 * The list as [sort] orders it: each group, open and Completed, on its own.
 * Apply it after the filter: `contents.filtered(filter, days).sorted(sort)`.
 * Ties go by `(sort_key, id)` (D8) in either direction, so equal rows keep
 * the list's own order. Due date puts undated tasks last in either
 * direction, and orders a day as D10 does: all-day first, then by time.
 */
fun ListContents.sorted(sort: TaskSort): ListContents {
    if (sort.isManual) return this
    val order = sort.comparator(this)
    return copy(open = open.sortedWith(order), completed = completed.sortedWith(order))
}

private val manualOrder: Comparator<TaskSummary> = compareBy({ it.task.sortKey }, { it.task.id })

private fun TaskSort.comparator(contents: ListContents): Comparator<TaskSummary> {
    val key: Comparator<TaskSummary> = when (by) {
        SortBy.MANUAL -> return manualOrder
        SortBy.CREATED -> compareBy<TaskSummary> { contents.timesOf(it.task.id).createdAt }.directed(ascending)
        SortBy.MODIFIED -> compareBy<TaskSummary> { contents.timesOf(it.task.id).modifiedAt }.directed(ascending)
        SortBy.STATUS_CHANGED -> compareBy<TaskSummary> { contents.timesOf(it.task.id).statusChangedAt }.directed(ascending)
        SortBy.TITLE -> {
            val folded = HashMap<String, String>()
            compareBy<TaskSummary> { folded.getOrPut(it.task.id) { foldForSort(it.task.title) } }.directed(ascending)
        }
        SortBy.DUE_DATE -> dueOrder(ascending)
    }
    return key.then(manualOrder)
}

private fun Comparator<TaskSummary>.directed(ascending: Boolean): Comparator<TaskSummary> = if (ascending) this else reversed()

/** By due date, then all-day (a null time) before timed on a day (D10), in [ascending] order; undated tasks last either way. */
private fun dueOrder(ascending: Boolean): Comparator<TaskSummary> {
    val dated = compareBy<TaskItem>({ it.dueDate }, { it.dueTime }).let { if (ascending) it else it.reversed() }
    return Comparator { a, b ->
        val x = a.task
        val y = b.task
        when {
            x.dueDate == null && y.dueDate == null -> 0
            x.dueDate == null -> 1
            y.dueDate == null -> -1
            else -> dated.compare(x, y)
        }
    }
}

/**
 * [text] for Title order (D46): lower case, without accents, so "école",
 * "Ecole" and "ECOLE" compare equal. Pure Kotlin, so every platform folds
 * the same way: Unicode's canonical decompositions of the Latin, Greek and
 * Cyrillic blocks (Unicode 15), combining marks dropped, and the letters
 * that don't decompose (ß, æ, ø, ł…) spelt out.
 */
internal fun foldForSort(text: String): String {
    val lower = text.lowercase()
    val out = StringBuilder(lower.length)
    for (c in lower) {
        if (c in '̀'..'ͯ') continue
        val spelt = SPELT[c]
        if (spelt != null) out.append(spelt) else out.append(FOLDS[c] ?: c)
    }
    return out.toString()
}

private val FOLDS: Map<Char, Char> by lazy {
    HashMap<Char, Char>(FROM.length * 2).apply { for (i in FROM.indices) put(FROM[i], TO[i]) }
}

/** Lower-case letters with no canonical decomposition, as their usual Latin spelling. */
private val SPELT: Map<Char, String> = mapOf(
    'ß' to "ss", 'æ' to "ae", 'œ' to "oe", 'ø' to "o", 'đ' to "d", 'ð' to "d", 'ł' to "l",
    'ħ' to "h", 'ı' to "i", 'þ' to "th", 'ŀ' to "l", 'ŧ' to "t",
)

// Generated from Unicode 15.0's data (Python's unicodedata): every character in
// U+00C0–024F, U+0370–04FF and U+1E00–1FFF whose NFD is one base character
// followed only by combining marks, mapped to that base.
private const val FROM =
    "\u00c0\u00c1\u00c2\u00c3\u00c4\u00c5\u00c7\u00c8\u00c9\u00ca\u00cb\u00cc\u00cd\u00ce\u00cf\u00d1\u00d2\u00d3\u00d4\u00d5\u00d6\u00d9\u00da\u00db" +
    "\u00dc\u00dd\u00e0\u00e1\u00e2\u00e3\u00e4\u00e5\u00e7\u00e8\u00e9\u00ea\u00eb\u00ec\u00ed\u00ee\u00ef\u00f1\u00f2\u00f3\u00f4\u00f5\u00f6\u00f9" +
    "\u00fa\u00fb\u00fc\u00fd\u00ff\u0100\u0101\u0102\u0103\u0104\u0105\u0106\u0107\u0108\u0109\u010a\u010b\u010c\u010d\u010e\u010f\u0112\u0113\u0114" +
    "\u0115\u0116\u0117\u0118\u0119\u011a\u011b\u011c\u011d\u011e\u011f\u0120\u0121\u0122\u0123\u0124\u0125\u0128\u0129\u012a\u012b\u012c\u012d\u012e" +
    "\u012f\u0130\u0134\u0135\u0136\u0137\u0139\u013a\u013b\u013c\u013d\u013e\u0143\u0144\u0145\u0146\u0147\u0148\u014c\u014d\u014e\u014f\u0150\u0151" +
    "\u0154\u0155\u0156\u0157\u0158\u0159\u015a\u015b\u015c\u015d\u015e\u015f\u0160\u0161\u0162\u0163\u0164\u0165\u0168\u0169\u016a\u016b\u016c\u016d" +
    "\u016e\u016f\u0170\u0171\u0172\u0173\u0174\u0175\u0176\u0177\u0178\u0179\u017a\u017b\u017c\u017d\u017e\u01a0\u01a1\u01af\u01b0\u01cd\u01ce\u01cf" +
    "\u01d0\u01d1\u01d2\u01d3\u01d4\u01d5\u01d6\u01d7\u01d8\u01d9\u01da\u01db\u01dc\u01de\u01df\u01e0\u01e1\u01e2\u01e3\u01e6\u01e7\u01e8\u01e9\u01ea" +
    "\u01eb\u01ec\u01ed\u01ee\u01ef\u01f0\u01f4\u01f5\u01f8\u01f9\u01fa\u01fb\u01fc\u01fd\u01fe\u01ff\u0200\u0201\u0202\u0203\u0204\u0205\u0206\u0207" +
    "\u0208\u0209\u020a\u020b\u020c\u020d\u020e\u020f\u0210\u0211\u0212\u0213\u0214\u0215\u0216\u0217\u0218\u0219\u021a\u021b\u021e\u021f\u0226\u0227" +
    "\u0228\u0229\u022a\u022b\u022c\u022d\u022e\u022f\u0230\u0231\u0232\u0233\u0385\u0386\u0388\u0389\u038a\u038c\u038e\u038f\u0390\u03aa\u03ab\u03ac" +
    "\u03ad\u03ae\u03af\u03b0\u03ca\u03cb\u03cc\u03cd\u03ce\u03d3\u03d4\u0400\u0401\u0403\u0407\u040c\u040d\u040e\u0419\u0439\u0450\u0451\u0453\u0457" +
    "\u045c\u045d\u045e\u0476\u0477\u04c1\u04c2\u04d0\u04d1\u04d2\u04d3\u04d6\u04d7\u04da\u04db\u04dc\u04dd\u04de\u04df\u04e2\u04e3\u04e4\u04e5\u04e6" +
    "\u04e7\u04ea\u04eb\u04ec\u04ed\u04ee\u04ef\u04f0\u04f1\u04f2\u04f3\u04f4\u04f5\u04f8\u04f9\u1e00\u1e01\u1e02\u1e03\u1e04\u1e05\u1e06\u1e07\u1e08" +
    "\u1e09\u1e0a\u1e0b\u1e0c\u1e0d\u1e0e\u1e0f\u1e10\u1e11\u1e12\u1e13\u1e14\u1e15\u1e16\u1e17\u1e18\u1e19\u1e1a\u1e1b\u1e1c\u1e1d\u1e1e\u1e1f\u1e20" +
    "\u1e21\u1e22\u1e23\u1e24\u1e25\u1e26\u1e27\u1e28\u1e29\u1e2a\u1e2b\u1e2c\u1e2d\u1e2e\u1e2f\u1e30\u1e31\u1e32\u1e33\u1e34\u1e35\u1e36\u1e37\u1e38" +
    "\u1e39\u1e3a\u1e3b\u1e3c\u1e3d\u1e3e\u1e3f\u1e40\u1e41\u1e42\u1e43\u1e44\u1e45\u1e46\u1e47\u1e48\u1e49\u1e4a\u1e4b\u1e4c\u1e4d\u1e4e\u1e4f\u1e50" +
    "\u1e51\u1e52\u1e53\u1e54\u1e55\u1e56\u1e57\u1e58\u1e59\u1e5a\u1e5b\u1e5c\u1e5d\u1e5e\u1e5f\u1e60\u1e61\u1e62\u1e63\u1e64\u1e65\u1e66\u1e67\u1e68" +
    "\u1e69\u1e6a\u1e6b\u1e6c\u1e6d\u1e6e\u1e6f\u1e70\u1e71\u1e72\u1e73\u1e74\u1e75\u1e76\u1e77\u1e78\u1e79\u1e7a\u1e7b\u1e7c\u1e7d\u1e7e\u1e7f\u1e80" +
    "\u1e81\u1e82\u1e83\u1e84\u1e85\u1e86\u1e87\u1e88\u1e89\u1e8a\u1e8b\u1e8c\u1e8d\u1e8e\u1e8f\u1e90\u1e91\u1e92\u1e93\u1e94\u1e95\u1e96\u1e97\u1e98" +
    "\u1e99\u1e9b\u1ea0\u1ea1\u1ea2\u1ea3\u1ea4\u1ea5\u1ea6\u1ea7\u1ea8\u1ea9\u1eaa\u1eab\u1eac\u1ead\u1eae\u1eaf\u1eb0\u1eb1\u1eb2\u1eb3\u1eb4\u1eb5" +
    "\u1eb6\u1eb7\u1eb8\u1eb9\u1eba\u1ebb\u1ebc\u1ebd\u1ebe\u1ebf\u1ec0\u1ec1\u1ec2\u1ec3\u1ec4\u1ec5\u1ec6\u1ec7\u1ec8\u1ec9\u1eca\u1ecb\u1ecc\u1ecd" +
    "\u1ece\u1ecf\u1ed0\u1ed1\u1ed2\u1ed3\u1ed4\u1ed5\u1ed6\u1ed7\u1ed8\u1ed9\u1eda\u1edb\u1edc\u1edd\u1ede\u1edf\u1ee0\u1ee1\u1ee2\u1ee3\u1ee4\u1ee5" +
    "\u1ee6\u1ee7\u1ee8\u1ee9\u1eea\u1eeb\u1eec\u1eed\u1eee\u1eef\u1ef0\u1ef1\u1ef2\u1ef3\u1ef4\u1ef5\u1ef6\u1ef7\u1ef8\u1ef9\u1f00\u1f01\u1f02\u1f03" +
    "\u1f04\u1f05\u1f06\u1f07\u1f08\u1f09\u1f0a\u1f0b\u1f0c\u1f0d\u1f0e\u1f0f\u1f10\u1f11\u1f12\u1f13\u1f14\u1f15\u1f18\u1f19\u1f1a\u1f1b\u1f1c\u1f1d" +
    "\u1f20\u1f21\u1f22\u1f23\u1f24\u1f25\u1f26\u1f27\u1f28\u1f29\u1f2a\u1f2b\u1f2c\u1f2d\u1f2e\u1f2f\u1f30\u1f31\u1f32\u1f33\u1f34\u1f35\u1f36\u1f37" +
    "\u1f38\u1f39\u1f3a\u1f3b\u1f3c\u1f3d\u1f3e\u1f3f\u1f40\u1f41\u1f42\u1f43\u1f44\u1f45\u1f48\u1f49\u1f4a\u1f4b\u1f4c\u1f4d\u1f50\u1f51\u1f52\u1f53" +
    "\u1f54\u1f55\u1f56\u1f57\u1f59\u1f5b\u1f5d\u1f5f\u1f60\u1f61\u1f62\u1f63\u1f64\u1f65\u1f66\u1f67\u1f68\u1f69\u1f6a\u1f6b\u1f6c\u1f6d\u1f6e\u1f6f" +
    "\u1f70\u1f71\u1f72\u1f73\u1f74\u1f75\u1f76\u1f77\u1f78\u1f79\u1f7a\u1f7b\u1f7c\u1f7d\u1f80\u1f81\u1f82\u1f83\u1f84\u1f85\u1f86\u1f87\u1f88\u1f89" +
    "\u1f8a\u1f8b\u1f8c\u1f8d\u1f8e\u1f8f\u1f90\u1f91\u1f92\u1f93\u1f94\u1f95\u1f96\u1f97\u1f98\u1f99\u1f9a\u1f9b\u1f9c\u1f9d\u1f9e\u1f9f\u1fa0\u1fa1" +
    "\u1fa2\u1fa3\u1fa4\u1fa5\u1fa6\u1fa7\u1fa8\u1fa9\u1faa\u1fab\u1fac\u1fad\u1fae\u1faf\u1fb0\u1fb1\u1fb2\u1fb3\u1fb4\u1fb6\u1fb7\u1fb8\u1fb9\u1fba" +
    "\u1fbb\u1fbc\u1fc1\u1fc2\u1fc3\u1fc4\u1fc6\u1fc7\u1fc8\u1fc9\u1fca\u1fcb\u1fcc\u1fcd\u1fce\u1fcf\u1fd0\u1fd1\u1fd2\u1fd3\u1fd6\u1fd7\u1fd8\u1fd9" +
    "\u1fda\u1fdb\u1fdd\u1fde\u1fdf\u1fe0\u1fe1\u1fe2\u1fe3\u1fe4\u1fe5\u1fe6\u1fe7\u1fe8\u1fe9\u1fea\u1feb\u1fec\u1fed\u1fee\u1ff2\u1ff3\u1ff4\u1ff6" +
    "\u1ff7\u1ff8\u1ff9\u1ffa\u1ffb\u1ffc"

private const val TO =
    "\u0041\u0041\u0041\u0041\u0041\u0041\u0043\u0045\u0045\u0045\u0045\u0049\u0049\u0049\u0049\u004e\u004f\u004f\u004f\u004f\u004f\u0055\u0055\u0055" +
    "\u0055\u0059\u0061\u0061\u0061\u0061\u0061\u0061\u0063\u0065\u0065\u0065\u0065\u0069\u0069\u0069\u0069\u006e\u006f\u006f\u006f\u006f\u006f\u0075" +
    "\u0075\u0075\u0075\u0079\u0079\u0041\u0061\u0041\u0061\u0041\u0061\u0043\u0063\u0043\u0063\u0043\u0063\u0043\u0063\u0044\u0064\u0045\u0065\u0045" +
    "\u0065\u0045\u0065\u0045\u0065\u0045\u0065\u0047\u0067\u0047\u0067\u0047\u0067\u0047\u0067\u0048\u0068\u0049\u0069\u0049\u0069\u0049\u0069\u0049" +
    "\u0069\u0049\u004a\u006a\u004b\u006b\u004c\u006c\u004c\u006c\u004c\u006c\u004e\u006e\u004e\u006e\u004e\u006e\u004f\u006f\u004f\u006f\u004f\u006f" +
    "\u0052\u0072\u0052\u0072\u0052\u0072\u0053\u0073\u0053\u0073\u0053\u0073\u0053\u0073\u0054\u0074\u0054\u0074\u0055\u0075\u0055\u0075\u0055\u0075" +
    "\u0055\u0075\u0055\u0075\u0055\u0075\u0057\u0077\u0059\u0079\u0059\u005a\u007a\u005a\u007a\u005a\u007a\u004f\u006f\u0055\u0075\u0041\u0061\u0049" +
    "\u0069\u004f\u006f\u0055\u0075\u0055\u0075\u0055\u0075\u0055\u0075\u0055\u0075\u0041\u0061\u0041\u0061\u00c6\u00e6\u0047\u0067\u004b\u006b\u004f" +
    "\u006f\u004f\u006f\u01b7\u0292\u006a\u0047\u0067\u004e\u006e\u0041\u0061\u00c6\u00e6\u00d8\u00f8\u0041\u0061\u0041\u0061\u0045\u0065\u0045\u0065" +
    "\u0049\u0069\u0049\u0069\u004f\u006f\u004f\u006f\u0052\u0072\u0052\u0072\u0055\u0075\u0055\u0075\u0053\u0073\u0054\u0074\u0048\u0068\u0041\u0061" +
    "\u0045\u0065\u004f\u006f\u004f\u006f\u004f\u006f\u004f\u006f\u0059\u0079\u00a8\u0391\u0395\u0397\u0399\u039f\u03a5\u03a9\u03b9\u0399\u03a5\u03b1" +
    "\u03b5\u03b7\u03b9\u03c5\u03b9\u03c5\u03bf\u03c5\u03c9\u03d2\u03d2\u0415\u0415\u0413\u0406\u041a\u0418\u0423\u0418\u0438\u0435\u0435\u0433\u0456" +
    "\u043a\u0438\u0443\u0474\u0475\u0416\u0436\u0410\u0430\u0410\u0430\u0415\u0435\u04d8\u04d9\u0416\u0436\u0417\u0437\u0418\u0438\u0418\u0438\u041e" +
    "\u043e\u04e8\u04e9\u042d\u044d\u0423\u0443\u0423\u0443\u0423\u0443\u0427\u0447\u042b\u044b\u0041\u0061\u0042\u0062\u0042\u0062\u0042\u0062\u0043" +
    "\u0063\u0044\u0064\u0044\u0064\u0044\u0064\u0044\u0064\u0044\u0064\u0045\u0065\u0045\u0065\u0045\u0065\u0045\u0065\u0045\u0065\u0046\u0066\u0047" +
    "\u0067\u0048\u0068\u0048\u0068\u0048\u0068\u0048\u0068\u0048\u0068\u0049\u0069\u0049\u0069\u004b\u006b\u004b\u006b\u004b\u006b\u004c\u006c\u004c" +
    "\u006c\u004c\u006c\u004c\u006c\u004d\u006d\u004d\u006d\u004d\u006d\u004e\u006e\u004e\u006e\u004e\u006e\u004e\u006e\u004f\u006f\u004f\u006f\u004f" +
    "\u006f\u004f\u006f\u0050\u0070\u0050\u0070\u0052\u0072\u0052\u0072\u0052\u0072\u0052\u0072\u0053\u0073\u0053\u0073\u0053\u0073\u0053\u0073\u0053" +
    "\u0073\u0054\u0074\u0054\u0074\u0054\u0074\u0054\u0074\u0055\u0075\u0055\u0075\u0055\u0075\u0055\u0075\u0055\u0075\u0056\u0076\u0056\u0076\u0057" +
    "\u0077\u0057\u0077\u0057\u0077\u0057\u0077\u0057\u0077\u0058\u0078\u0058\u0078\u0059\u0079\u005a\u007a\u005a\u007a\u005a\u007a\u0068\u0074\u0077" +
    "\u0079\u017f\u0041\u0061\u0041\u0061\u0041\u0061\u0041\u0061\u0041\u0061\u0041\u0061\u0041\u0061\u0041\u0061\u0041\u0061\u0041\u0061\u0041\u0061" +
    "\u0041\u0061\u0045\u0065\u0045\u0065\u0045\u0065\u0045\u0065\u0045\u0065\u0045\u0065\u0045\u0065\u0045\u0065\u0049\u0069\u0049\u0069\u004f\u006f" +
    "\u004f\u006f\u004f\u006f\u004f\u006f\u004f\u006f\u004f\u006f\u004f\u006f\u004f\u006f\u004f\u006f\u004f\u006f\u004f\u006f\u004f\u006f\u0055\u0075" +
    "\u0055\u0075\u0055\u0075\u0055\u0075\u0055\u0075\u0055\u0075\u0055\u0075\u0059\u0079\u0059\u0079\u0059\u0079\u0059\u0079\u03b1\u03b1\u03b1\u03b1" +
    "\u03b1\u03b1\u03b1\u03b1\u0391\u0391\u0391\u0391\u0391\u0391\u0391\u0391\u03b5\u03b5\u03b5\u03b5\u03b5\u03b5\u0395\u0395\u0395\u0395\u0395\u0395" +
    "\u03b7\u03b7\u03b7\u03b7\u03b7\u03b7\u03b7\u03b7\u0397\u0397\u0397\u0397\u0397\u0397\u0397\u0397\u03b9\u03b9\u03b9\u03b9\u03b9\u03b9\u03b9\u03b9" +
    "\u0399\u0399\u0399\u0399\u0399\u0399\u0399\u0399\u03bf\u03bf\u03bf\u03bf\u03bf\u03bf\u039f\u039f\u039f\u039f\u039f\u039f\u03c5\u03c5\u03c5\u03c5" +
    "\u03c5\u03c5\u03c5\u03c5\u03a5\u03a5\u03a5\u03a5\u03c9\u03c9\u03c9\u03c9\u03c9\u03c9\u03c9\u03c9\u03a9\u03a9\u03a9\u03a9\u03a9\u03a9\u03a9\u03a9" +
    "\u03b1\u03b1\u03b5\u03b5\u03b7\u03b7\u03b9\u03b9\u03bf\u03bf\u03c5\u03c5\u03c9\u03c9\u03b1\u03b1\u03b1\u03b1\u03b1\u03b1\u03b1\u03b1\u0391\u0391" +
    "\u0391\u0391\u0391\u0391\u0391\u0391\u03b7\u03b7\u03b7\u03b7\u03b7\u03b7\u03b7\u03b7\u0397\u0397\u0397\u0397\u0397\u0397\u0397\u0397\u03c9\u03c9" +
    "\u03c9\u03c9\u03c9\u03c9\u03c9\u03c9\u03a9\u03a9\u03a9\u03a9\u03a9\u03a9\u03a9\u03a9\u03b1\u03b1\u03b1\u03b1\u03b1\u03b1\u03b1\u0391\u0391\u0391" +
    "\u0391\u0391\u00a8\u03b7\u03b7\u03b7\u03b7\u03b7\u0395\u0395\u0397\u0397\u0397\u1fbf\u1fbf\u1fbf\u03b9\u03b9\u03b9\u03b9\u03b9\u03b9\u0399\u0399" +
    "\u0399\u0399\u1ffe\u1ffe\u1ffe\u03c5\u03c5\u03c5\u03c5\u03c1\u03c1\u03c5\u03c5\u03a5\u03a5\u03a5\u03a5\u03a1\u00a8\u00a8\u03c9\u03c9\u03c9\u03c9" +
    "\u03c9\u039f\u039f\u03a9\u03a9\u03a9"

