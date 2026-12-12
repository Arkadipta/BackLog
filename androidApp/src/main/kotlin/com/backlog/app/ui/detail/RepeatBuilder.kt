package com.backlog.app.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.backlog.app.R
import com.backlog.app.ui.common.DateDialog
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.tasks.DateFormats
import com.backlog.app.ui.theme.tabular
import com.backlog.model.RepeatFrom
import com.backlog.recur.Frequency
import com.backlog.recur.RepeatRule
import com.backlog.recur.RepeatRuleException
import kotlinx.coroutines.launch
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.toJavaDayOfWeek
import kotlinx.datetime.toKotlinDayOfWeek
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/** The custom repeat builder (spec, Recurring tasks; D22, D23), as a sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RepeatBuilder(
    draft: RepeatDraft,
    formats: DateFormats,
    onEdit: (RepeatDraft) -> Unit,
    onSave: (RepeatRule, RepeatFrom) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    fun closing(act: () -> Unit) {
        scope.launch { sheet.hide() }.invokeOnCompletion { act() }
    }
    val rule = draft.ruleOrProblem()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
        ) {
            Text("Repeat", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Every(draft, onEdit)
            when (draft.unit) {
                Frequency.WEEKLY -> Weekdays(draft, onEdit)
                Frequency.MONTHLY -> Monthly(draft, onEdit)
                Frequency.DAILY, Frequency.YEARLY -> Unit
            }
            Ends(draft, formats, onEdit)
            Heading("Next date")
            Column(Modifier.selectableGroup()) {
                Option("From the due date", draft.repeatFrom == RepeatFrom.DUE) { onEdit(draft.copy(repeatFrom = RepeatFrom.DUE)) }
                Option("From the day it’s done", draft.repeatFrom == RepeatFrom.COMPLETION) {
                    onEdit(draft.copy(repeatFrom = RepeatFrom.COMPLETION))
                }
            }
            Text(
                rule.first?.describe() ?: rule.second.orEmpty(),
                style = MaterialTheme.typography.titleMedium,
                color = if (rule.first == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (draft.isApproximate) {
                Text(
                    "This repeat has parts the builder can’t show. Saving replaces them.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = { closing(onDismiss) }) { Text("Cancel") }
                Button(
                    enabled = rule.first != null,
                    onClick = { rule.first?.let { made -> closing { onSave(made, draft.repeatFrom) } } },
                ) { Text("Done") }
            }
        }
    }
}

/** The rule, or what stops the draft from being one. */
internal fun RepeatDraft.ruleOrProblem(): Pair<RepeatRule?, String?> {
    if (interval < 1) return null to "Type how often, 1 or more."
    if (end == RepeatDraft.End.COUNT && count < 1) return null to "Type how many times, 1 or more."
    return try {
        rule() to null
    } catch (e: RepeatRuleException) {
        null to e.message
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Every(draft: RepeatDraft, onEdit: (RepeatDraft) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Every", style = MaterialTheme.typography.bodyLarge)
        NumberField(draft.interval, "Interval") { onEdit(draft.copy(interval = it)) }
    }
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (unit in Frequency.entries) {
            FilterChip(
                selected = unit == draft.unit,
                onClick = { onEdit(draft.copy(unit = unit)) },
                label = { Text(unit.unitName(plural = draft.interval != 1)) },
            )
        }
    }
}

private fun Frequency.unitName(plural: Boolean): String = when (this) {
    Frequency.DAILY -> "day"
    Frequency.WEEKLY -> "week"
    Frequency.MONTHLY -> "month"
    Frequency.YEARLY -> "year"
} + if (plural) "s" else ""

/** Seven circles, starting on the region's first weekday. */
@Composable
private fun Weekdays(draft: RepeatDraft, onEdit: (RepeatDraft) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for (day in weekOf(locale)) {
            val on = day in draft.weekdays
            val colors = MaterialTheme.colorScheme
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(CircleShape)
                    .toggleable(on, role = Role.Checkbox) {
                        onEdit(draft.copy(weekdays = if (it) draft.weekdays + day else draft.weekdays - day))
                    }
                    .heightIn(min = 48.dp)
                    .semantics { contentDescription = day.name(TextStyle.FULL, locale) },
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(40.dp).background(if (on) colors.primary else colors.surfaceContainerHighest, CircleShape),
                ) {
                    Text(
                        day.name(TextStyle.NARROW, locale),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (on) colors.onPrimary else colors.onSurface,
                    )
                }
            }
        }
    }
}

private fun weekOf(locale: Locale): List<DayOfWeek> {
    val first = WeekFields.of(locale).firstDayOfWeek
    return (0L..6L).map { first.plus(it).toKotlinDayOfWeek() }
}

private fun DayOfWeek.name(style: TextStyle, locale: Locale): String = toJavaDayOfWeek().getDisplayName(style, locale)

@Composable
private fun Monthly(draft: RepeatDraft, onEdit: (RepeatDraft) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    fun pick(kind: RepeatDraft.Monthly) = onEdit(draft.copy(monthly = kind))
    Column(Modifier.selectableGroup()) {
        Option(
            if (draft.repeatFrom == RepeatFrom.COMPLETION) "A month after it’s done" else "On the due date’s day",
            draft.monthly == RepeatDraft.Monthly.SAME_DAY,
        ) { pick(RepeatDraft.Monthly.SAME_DAY) }
        Option("On a day of the month", draft.monthly == RepeatDraft.Monthly.DAY, {
            Choice("Day of the month", (1..31).toList(), draft.monthDay, { "$it" }) { onEdit(draft.copy(monthDay = it)) }
        }) { pick(RepeatDraft.Monthly.DAY) }
        Option("On a weekday of the month", draft.monthly == RepeatDraft.Monthly.WEEKDAY, {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("Which", RepeatDraft.ORDINALS, draft.ordinal, ::ordinalName) { onEdit(draft.copy(ordinal = it)) }
                Choice("Weekday", weekOf(locale), draft.ordinalWeekday, { it.name(TextStyle.FULL, locale) }) {
                    onEdit(draft.copy(ordinalWeekday = it))
                }
            }
        }) { pick(RepeatDraft.Monthly.WEEKDAY) }
        Option("On the last day", draft.monthly == RepeatDraft.Monthly.LAST_DAY) { pick(RepeatDraft.Monthly.LAST_DAY) }
    }
}

private fun ordinalName(n: Int): String = when (n) {
    1 -> "First"
    2 -> "Second"
    3 -> "Third"
    4 -> "Fourth"
    5 -> "Fifth"
    else -> "Last"
}

@Composable
private fun Ends(draft: RepeatDraft, formats: DateFormats, onEdit: (RepeatDraft) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    fun pick(end: RepeatDraft.End) = onEdit(draft.copy(end = end))
    Heading("Ends")
    Column(Modifier.selectableGroup()) {
        Option("Never", draft.end == RepeatDraft.End.NEVER) { pick(RepeatDraft.End.NEVER) }
        Option("After a number of times", draft.end == RepeatDraft.End.COUNT, {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NumberField(draft.count, "Times") { onEdit(draft.copy(count = it)) }
                Text("this one included", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }) { pick(RepeatDraft.End.COUNT) }
        Option("On a date", draft.end == RepeatDraft.End.UNTIL, {
            OutlinedButton(
                onClick = { picking = true },
                modifier = Modifier.semantics { contentDescription = "Last date, ${formats.dayAndYear(draft.until)}" },
            ) { Text(formats.dayAndYear(draft.until)) }
        }) { pick(RepeatDraft.End.UNTIL) }
    }
    if (picking) {
        DateDialog(
            draft.until,
            onPick = {
                picking = false
                onEdit(draft.copy(until = it))
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
}

/** A radio button. [more] sets the picked option's details, under it. */
@Composable
private fun Option(label: String, selected: Boolean, more: (@Composable () -> Unit)? = null, onPick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onPick),
    ) {
        RadioButton(selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
    if (selected && more != null) Box(Modifier.padding(start = 40.dp, bottom = 8.dp)) { more() }
}

/** A button that drops down a menu. */
@Composable
private fun <T> Choice(label: String, options: List<T>, selected: T, name: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = "$label, ${name(selected)}" }) {
            Text(name(selected))
            SymbolIcon(R.drawable.ic_keyboard_arrow_down, label = null, Modifier.padding(start = 4.dp).size(18.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            for (option in options) {
                DropdownMenuItem(
                    text = { Text(name(option), color = if (option == selected) MaterialTheme.colorScheme.primary else Color.Unspecified) },
                    onClick = {
                        open = false
                        onPick(option)
                    },
                )
            }
        }
    }
}

/** 1 to 999. Empty reads as 0, which no rule takes. */
@Composable
private fun NumberField(value: Int, label: String, onChange: (Int) -> Unit) {
    OutlinedTextField(
        value = if (value == 0) "" else "$value",
        onValueChange = { text -> onChange(text.filter { it in '0'..'9' }.take(3).toIntOrNull() ?: 0) },
        singleLine = true,
        isError = value == 0,
        textStyle = MaterialTheme.typography.bodyLarge.tabular().copy(textAlign = TextAlign.Center),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.width(80.dp).semantics { contentDescription = label },
    )
}
