package com.backlog.model

/*
 * Value types stored as tokens or small integers. Each one decodes leniently:
 * a newer app version may sync a value this one doesn't know, and that must
 * never break reading a row. Swift sees these as real enums (SKIE).
 */

/** Stored in `task.priority` as 0..3. */
enum class Priority(val level: Int) {
    NONE(0),
    LOW(1),
    MEDIUM(2),
    HIGH(3),
    ;

    companion object {
        /** Out-of-range values clamp to the nearest priority. */
        fun fromLevel(level: Long): Priority = when {
            level <= 0 -> NONE
            level >= 3 -> HIGH
            else -> entries[level.toInt()]
        }
    }
}

/** Stored in `task.repeat_from`. */
enum class RepeatFrom(val token: String) {
    /** The next instance is due one interval after this one's due date (the default). */
    DUE("due"),

    /** The next instance is due one interval after this one was completed. */
    COMPLETION("completion"),
    ;

    companion object {
        /** Unknown tokens read as [DUE]. */
        fun fromToken(token: String): RepeatFrom = entries.firstOrNull { it.token == token } ?: DUE
    }
}

/**
 * The eight list colours (spec, Visual design). Sync stores the token, and each
 * platform maps it to its own light and dark values.
 */
enum class ListColor(val token: String) {
    SKY("sky"),
    MINT("mint"),
    AMBER("amber"),
    CORAL("coral"),
    VIOLET("violet"),
    SLATE("slate"),
    ROSE("rose"),
    TEAL("teal"),
    ;

    companion object {
        /** Unknown tokens read as [SKY], the column's default. */
        fun fromToken(token: String): ListColor = entries.firstOrNull { it.token == token } ?: SKY
    }
}

/**
 * How long after its completion a list's completed task is deleted (D49),
 * stored in `list.clear_completed`; a list that never deletes them stores
 * NULL, which is the default. Periods are fixed lengths counted from
 * `completedAt`: a month is 30 days and a year 365, whatever the calendar.
 */
enum class ClearCompleted(val token: String, val periodMillis: Long) {
    DAY("day", DAY_MILLIS),
    WEEK("week", 7 * DAY_MILLIS),
    MONTH("month", 30 * DAY_MILLIS),
    YEAR("year", 365 * DAY_MILLIS),
    ;

    companion object {
        /** Unknown tokens read as null, never: a setting from a newer version never deletes anything here. */
        fun fromTokenOrNull(token: String?): ClearCompleted? = entries.firstOrNull { it.token == token }
    }
}

private const val DAY_MILLIS = 24 * 60 * 60 * 1000L

/**
 * A status's category (D33), stored in `status.category`. Fixed in code: logic
 * checks the category, never a status's name. A status's category is chosen
 * when it's made and never changes.
 */
enum class StatusCategory(val token: String) {
    /** Not started: TODO, PLANNING. */
    OPEN("open"),

    /** Under way: ONGOING, ALMOST. */
    ACTIVE("active"),

    /** Held up: WAITING, DELEGATED, BLOCKED. */
    STALLED("stalled"),

    /** Closed as done: DONE. Entering it completes the task. */
    DONE("done"),

    /** Closed without doing it: CANCELLED. Entering it completes the task, as [DONE] does. */
    CANCELLED("cancelled"),
    ;

    /** [DONE] and [CANCELLED]: a task in one has `completedAt` set, and in any other it doesn't. */
    val isClosed: Boolean get() = this == DONE || this == CANCELLED

    companion object {
        /** Unknown tokens read as [OPEN], the column's default. */
        fun fromToken(token: String): StatusCategory = entries.firstOrNull { it.token == token } ?: OPEN
    }
}
