package com.backlog.app.ui.common

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** A dialog's third button, before Cancel, given what the dialog has picked so far. */
class ExtraButton<T>(val label: String, val onClick: (T) -> Unit)

/**
 * Picks a date, starting on [initial]. The picker counts in UTC days, and
 * BackLog's dates have no zone (D6). [extra] goes on with the date picked,
 * such as to a time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateDialog(initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit, extra: ExtraButton<LocalDate>? = null) {
    val state = rememberDatePickerState(initialSelectedDateMillis = initial.toEpochDays() * DAY_MILLIS)
    val picked = state.selectedDateMillis?.let { LocalDate.fromEpochDays(it.floorDiv(DAY_MILLIS)) }
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(enabled = picked != null, onClick = { picked?.let(onPick) }) { Text("OK") }
        },
        dismissButton = {
            Row {
                if (extra != null) TextButton(enabled = picked != null, onClick = { picked?.let(extra.onClick) }) { Text(extra.label) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    ) {
        DatePicker(state, Modifier.verticalScroll(rememberScrollState()))
    }
}

/** Picks a time, starting on [initial], on the phone's 12- or 24-hour clock. [extra] is a choice besides a time, such as none. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(title: String, initial: LocalTime, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit, extra: ExtraButton<Unit>? = null) {
    val state = rememberTimePickerState(initial.hour, initial.minute, DateFormat.is24HourFormat(LocalContext.current))
    TimePickerDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        confirmButton = { TextButton(onClick = { onPick(LocalTime(state.hour, state.minute)) }) { Text("OK") } },
        dismissButton = {
            Row {
                if (extra != null) TextButton(onClick = { extra.onClick(Unit) }) { Text(extra.label) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    ) {
        TimePicker(state, Modifier.verticalScroll(rememberScrollState()))
    }
}

private const val DAY_MILLIS = 86_400_000L
