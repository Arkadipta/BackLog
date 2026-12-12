package com.backlog.app.ui.quickadd

import androidx.annotation.DrawableRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import com.backlog.app.R
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.tasks.offsetLabel
import com.backlog.app.ui.theme.ListIcon
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.contextColor
import com.backlog.app.ui.theme.listIcon
import com.backlog.model.ListColor
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.TaskList
import com.backlog.model.TextSpan
import com.backlog.parse.ContextMatch
import com.backlog.parse.ListMatch
import com.backlog.parse.ParseResult
import com.backlog.parse.QuickAddReminder
import com.backlog.parse.QuickAddToken
import com.backlog.parse.QuickAddWarning
import com.backlog.parse.TokenKind
import kotlinx.datetime.LocalDate

/**
 * One recognised token, as the chip under the field shows it: the value it
 * resolved to, not the words typed ("Tomorrow" for `tmr`, "Finance" for
 * `+fin`). The wording is the Mac's.
 */
internal data class QuickAddChip(
    val label: String,
    @param:DrawableRes val icon: Int,
    val kind: TokenKind,
    /** A found list's colour. */
    val listColor: ListColor?,
    /** The token's place in the text, which the field colours. */
    val range: TextSpan,
)

/** The chips for a parse, in text order. */
internal fun quickAddChips(result: ParseResult, lists: List<TaskList>, today: LocalDate, formats: DateFormats): List<QuickAddChip> =
    result.tokens.map { token ->
        val list = ((token as? QuickAddToken.ListName)?.match as? ListMatch.Found)?.let { found -> lists.firstOrNull { it.name == found.name } }
        fun chip(label: String, icon: Int, kind: TokenKind = token.kind) = QuickAddChip(label, icon, kind, list?.color, token.range)
        when (token) {
            is QuickAddToken.ListName -> when (val match = token.match) {
                is ListMatch.Found -> chip(match.name, (list?.listIcon ?: ListIcon.BULLETS).drawable)
                is ListMatch.Unknown -> chip("No list “${match.name}”", R.drawable.ic_warning, TokenKind.WARNING)
            }
            is QuickAddToken.ContextName -> when (val match = token.match) {
                is ContextMatch.Found -> chip(match.name, R.drawable.ic_alternate_email)
                // Saving creates it (spec, Quick-add syntax); the chip says so first.
                is ContextMatch.New -> chip("New context “${match.name}”", R.drawable.ic_alternate_email)
            }
            is QuickAddToken.Field -> chip("${token.field.key}: ${token.field.value}", R.drawable.ic_sell)
            is QuickAddToken.PriorityLevel -> chip("${token.priority.title} priority", R.drawable.ic_priority_high)
            is QuickAddToken.DueDate -> chip(formats.due(token.date, null, today), R.drawable.ic_calendar_month)
            is QuickAddToken.DueTime -> chip(formats.time(token.time), R.drawable.ic_schedule)
            is QuickAddToken.Notes -> chip("Notes", R.drawable.ic_notes)
            is QuickAddToken.Subtask -> chip(token.title, R.drawable.ic_checklist)
            is QuickAddToken.Repeat -> chip(
                token.rule.describe() + if (token.from == RepeatFrom.COMPLETION) ", from completion" else "",
                R.drawable.ic_repeat,
            )
            is QuickAddToken.Reminder -> chip(reminderLabel(token.reminder, result.dueDate, today, formats), R.drawable.ic_notifications)
            is QuickAddToken.Warning -> when (token.warning) {
                QuickAddWarning.REMINDER_NEEDS_DUE_DATE ->
                    chip("A reminder before the due time needs a due date", R.drawable.ic_warning)
            }
        }
    }

private fun reminderLabel(reminder: QuickAddReminder, dueDate: LocalDate?, today: LocalDate, formats: DateFormats): String = when (reminder) {
    is QuickAddReminder.BeforeDue -> "Remind " + offsetLabel(reminder.minutes).replaceFirstChar(Char::lowercase)
    is QuickAddReminder.At -> if (reminder.date == dueDate) {
        "Remind at ${formats.time(reminder.time)}"
    } else {
        "Remind ${formats.due(reminder.date, reminder.time, today)}"
    }
}

val Priority.title: String get() = name.lowercase().replaceFirstChar(Char::uppercase)

internal val QuickAddChip.color: Color
    @Composable @ReadOnlyComposable
    get() = when (kind) {
        TokenKind.LIST -> (listColor ?: ListColor.SLATE).color
        TokenKind.DATE, TokenKind.TIME -> ListColor.SKY.color
        TokenKind.PRIORITY -> MaterialTheme.colorScheme.error
        TokenKind.REPEAT -> ListColor.VIOLET.color
        TokenKind.REMINDER -> ListColor.ROSE.color
        TokenKind.NOTES -> MaterialTheme.colorScheme.onSurfaceVariant
        TokenKind.SUBTASK -> ListColor.TEAL.color
        TokenKind.WARNING -> ListColor.AMBER.color
        TokenKind.CONTEXT -> contextColor
        TokenKind.FIELD -> if (isSystemInDarkTheme()) Color(0xFFD7B08C) else Color(0xFF8A5A2B)
    }
