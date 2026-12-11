package com.backlog.parse

import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.TaskField
import com.backlog.model.TextSpan
import com.backlog.recur.RepeatRule
import com.backlog.time.Clock
import com.backlog.time.SystemClock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone

/*
 * The quick-add parser's public face (spec, Quick-add syntax). One line of
 * text, plus optional sub-task and notes lines, becomes the fields of a new
 * task; the tokens it recognised come back with their text ranges so each UI
 * can draw them as chips.
 */

/** How a numeric date such as `5/12` is read. */
enum class DateOrder {
    /** `5/12` is 5 December (the default: Indian and European order). */
    DAY_MONTH,

    /** `5/12` is 12 May. */
    MONTH_DAY,
}

/**
 * What a parse depends on besides the text.
 *
 * - [timeZone] gives "today" and "now": a time with no date means today if
 *   it's still ahead in this zone, else tomorrow.
 * - [listNames] are the lists `+name` can match, in sidebar order. A prefix
 *   that matches several picks an exact match first, then the first in order.
 * - [contextNames] are the contexts that exist. `@name` matches one exactly,
 *   ignoring case; any other name is a new context (D31).
 * - [literalRanges] are ranges of the text the user turned back into plain
 *   title text (Backspace on a chip). Any unit of text that overlaps one is
 *   never read as a token. Ranges are UTF-16 offsets into the text being
 *   parsed; the UI shifts them as the text is edited. Out-of-range or empty
 *   ranges are ignored.
 */
class QuickAddContext internal constructor(
    internal val clock: Clock,
    val timeZone: TimeZone,
    val dateOrder: DateOrder,
    val listNames: List<String>,
    val contextNames: List<String>,
    val literalRanges: List<TextSpan>,
) {
    constructor(
        timeZone: TimeZone,
        dateOrder: DateOrder = DateOrder.DAY_MONTH,
        listNames: List<String> = emptyList(),
        contextNames: List<String> = emptyList(),
        literalRanges: List<TextSpan> = emptyList(),
    ) : this(SystemClock, timeZone, dateOrder, listNames, contextNames, literalRanges)
}

/** What `+name` matched (D30). */
sealed interface ListMatch {
    /** A known list; [name] is spelled as in [QuickAddContext.listNames]. */
    data class Found(val name: String) : ListMatch

    /**
     * No list starts with [name]. The Mac panel offers to create it; the
     * widget files the task in the Inbox and flags it (spec).
     */
    data class Unknown(val name: String) : ListMatch
}

/** What `@name` matched (D31). */
sealed interface ContextMatch {
    val name: String

    /** A context that exists; [name] is spelled as in [QuickAddContext.contextNames]. */
    data class Found(override val name: String) : ContextMatch

    /** No context has this name, ignoring case: saving creates it, spelled as typed. */
    data class New(override val name: String) : ContextMatch
}

/** What a chip stands for, for styling. */
enum class TokenKind {
    LIST, PRIORITY, DATE, TIME, NOTES, SUBTASK, REPEAT, REMINDER, CONTEXT, FIELD,

    /** Text that looks like a token but couldn't be used; it stays in the title. See [QuickAddToken.Warning]. */
    WARNING,
}

/** A quick-add reminder (D7), before it's turned into a [com.backlog.repo.ReminderSpec]. */
sealed interface QuickAddReminder {
    /**
     * `^30m`, `^1h`: [minutes] before the due time, or before 09:00 on an
     * all-day task. It follows the task when it's rescheduled. Only produced
     * when the task has a due date.
     */
    data class BeforeDue(val minutes: Int) : QuickAddReminder

    /**
     * `^9am`: that wall time on [date], in the device's zone when the task is
     * created. [date] is the due date, or, for a task with no due date, today
     * if the time is still ahead, else tomorrow.
     */
    data class At(val date: LocalDate, val time: LocalTime) : QuickAddReminder
}

/** Why a [QuickAddToken.Warning] couldn't be used. */
enum class QuickAddWarning {
    /** `^30m` on a task with no due date: there's nothing to be 30 minutes before. */
    REMINDER_NEEDS_DUE_DATE,
}

/**
 * A recognised piece of the text. [range] covers it in the input, quotes,
 * sigils, `//` and the sub-task marker included, so a UI can draw it as a chip
 * and, on Backspace, pass the same range back in
 * [QuickAddContext.literalRanges].
 */
sealed interface QuickAddToken {
    val range: TextSpan
    val kind: TokenKind

    data class ListName(override val range: TextSpan, val match: ListMatch) : QuickAddToken {
        override val kind: TokenKind get() = TokenKind.LIST
    }

    /** `@name` or `@"Name with spaces"`. */
    data class ContextName(override val range: TextSpan, val match: ContextMatch) : QuickAddToken {
        override val kind: TokenKind get() = TokenKind.CONTEXT
    }

    /** `key:value`; the key keeps the casing typed. */
    data class Field(override val range: TextSpan, val field: TaskField) : QuickAddToken {
        override val kind: TokenKind get() = TokenKind.FIELD
    }

    data class PriorityLevel(override val range: TextSpan, val priority: Priority) : QuickAddToken {
        override val kind: TokenKind get() = TokenKind.PRIORITY
    }

    /** [date] is already resolved: `fri` is the date of that Friday. */
    data class DueDate(override val range: TextSpan, val date: LocalDate) : QuickAddToken {
        override val kind: TokenKind get() = TokenKind.DATE
    }

    data class DueTime(override val range: TextSpan, val time: LocalTime) : QuickAddToken {
        override val kind: TokenKind get() = TokenKind.TIME
    }

    /** `// …` on the first line, or a later line that isn't a sub-task. */
    data class Notes(override val range: TextSpan, val text: String) : QuickAddToken {
        override val kind: TokenKind get() = TokenKind.NOTES
    }

    /** A later line starting with `- `, `* ` or `• `. */
    data class Subtask(override val range: TextSpan, val title: String) : QuickAddToken {
        override val kind: TokenKind get() = TokenKind.SUBTASK
    }

    /**
     * `every mon wed`, `monthly`, `every 3 days after done`. [rule] is final:
     * `weekly` and `monthly` repeating from the due date already carry its
     * weekday or day of the month. [from] is [RepeatFrom.COMPLETION] when the
     * phrase ends in `after done`, which is part of this token.
     */
    data class Repeat(override val range: TextSpan, val rule: RepeatRule, val from: RepeatFrom) : QuickAddToken {
        override val kind: TokenKind get() = TokenKind.REPEAT
    }

    data class Reminder(override val range: TextSpan, val reminder: QuickAddReminder) : QuickAddToken {
        override val kind: TokenKind get() = TokenKind.REMINDER
    }

    /**
     * Text that reads as a token but can't take effect, such as `^30m` with
     * no due date. Unlike every other token, its text stays in the title; the
     * UI draws it as a warning chip, and Backspace on it (a literal range)
     * makes it plain text without the warning.
     */
    data class Warning(override val range: TextSpan, val warning: QuickAddWarning) : QuickAddToken {
        override val kind: TokenKind get() = TokenKind.WARNING
    }
}

/**
 * A parsed quick-add. [title] is what's left of the first line once its
 * tokens are lifted out, with single spaces between words. It's empty only
 * when that line held nothing but tokens.
 */
data class ParseResult(
    val title: String,
    /** Null when the text names no list: the task goes to the Inbox. */
    val list: ListMatch?,
    /**
     * Every `@name`, in text order. A name typed twice (ignoring case) is
     * here once, as first typed; both its tokens leave the title.
     */
    val contexts: List<ContextMatch>,
    /** Every `key:value`, in text order. When a key repeats (ignoring case), the last one wins. */
    val fields: List<TaskField>,
    val priority: Priority,
    /**
     * Set whenever [dueTime] or [repeat] is: a time alone means today or
     * tomorrow, and a repeat alone means its first occurrence.
     */
    val dueDate: LocalDate?,
    val dueTime: LocalTime?,
    val notes: String?,
    val subtasks: List<String>,
    val repeat: RepeatRule?,
    /** [RepeatFrom.DUE] unless the repeat ends in `after done`. */
    val repeatFrom: RepeatFrom,
    val reminder: QuickAddReminder?,
    /** The tokens that took effect, plus any [QuickAddToken.Warning]s, in text order. */
    val tokens: List<QuickAddToken>,
)

object QuickAddParser {
    /** Never throws; text it doesn't recognise stays in the title. */
    fun parse(text: String, ctx: QuickAddContext): ParseResult = Parse(text, ctx).run()
}
