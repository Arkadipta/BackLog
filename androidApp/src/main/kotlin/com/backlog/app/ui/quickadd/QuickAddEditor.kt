package com.backlog.app.ui.quickadd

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.backlog.app.R
import com.backlog.app.ui.common.LocalReducedMotion
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.animatePopIn
import com.backlog.app.ui.common.onEnter
import com.backlog.app.ui.common.popIn
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.contextColor
import com.backlog.app.ui.theme.listIcon
import com.backlog.app.ui.theme.tabular
import com.backlog.parse.TokenKind

/**
 * The quick-add field, its chips, what it offers, and Add, for the sheet here
 * and the widget's window (4.6). It has no background or window of its own.
 *
 * Enter saves. Sub-tasks and notes on later lines come from a paste (spec,
 * Quick-add syntax), or from Shift+Enter on a hardware keyboard.
 *
 * @param actions buttons that go before Add, such as the window's mic (4.6).
 * @param onSubmit Enter, or the Add button.
 */
@Composable
fun QuickAddEditor(
    model: QuickAddModel,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
    onSubmit: () -> Unit,
) {
    LaunchedEffect(model) { model.follow() }
    val formats = rememberDateFormats()
    val chips = model.today?.let { quickAddChips(model.result, model.lists, it, formats) }.orEmpty()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // With large text and many chips this scrolls, and Add stays above the keyboard.
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Field(model, chips, focus, onSubmit)
            AttachedNotes(model)
            Chips(chips)
            Suggestions(model)
            CreateListOffer(model)
            model.problem?.let { problem ->
                Text(
                    problem,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Destination(model, Modifier.weight(1f))
            actions()
            Button(onClick = onSubmit, enabled = model.value.text.isNotBlank() && !model.isSaving) { Text("Add") }
        }
    }
}

@Composable
private fun Field(model: QuickAddModel, chips: List<QuickAddChip>, focus: FocusRequester, onSubmit: () -> Unit) {
    val style = MaterialTheme.typography.titleLarge.copy(color = MaterialTheme.colorScheme.onSurface)
    BasicTextField(
        value = model.value,
        onValueChange = model::edit,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        // Quick-add syntax must reach the parser as typed, so nothing corrects it.
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        maxLines = 6,
        visualTransformation = coloured(chips.map { it.range.start to it.range.end to it.color }),
        decorationBox = { field ->
            Box {
                if (model.value.text.isEmpty()) {
                    Text(
                        model.hint,
                        style = style,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                field()
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .onEnter(onSubmit)
            .semantics { contentDescription = "New task" },
    )
}

/** Each token in its chip's colour, in place. */
private fun coloured(tokens: List<Pair<Pair<Int, Int>, Color>>) = VisualTransformation { text ->
    val styled = AnnotatedString.Builder(text.text)
    for ((range, color) in tokens) {
        val end = range.second.coerceAtMost(text.length)
        if (range.first < end) styled.addStyle(SpanStyle(color = color, background = color.copy(alpha = 0.14f)), range.first, end)
    }
    TransformedText(styled.toAnnotatedString(), OffsetMapping.Identity)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(chips: List<QuickAddChip>) {
    if (chips.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Keyed by kind and place among its kind, so a chip pops in once, when its token is recognised, and
        // a date that changes ("tom" to "tomorrow 9am") updates in place.
        val seen = mutableMapOf<TokenKind, Int>()
        for (chip in chips) {
            val nth = seen.merge(chip.kind, 1, Int::plus)
            key(chip.kind, nth) { Chip(chip) }
        }
    }
}

/** One token's chip, which pops in on a spring (spec, Animated moments). */
@Composable
private fun Chip(chip: QuickAddChip) {
    val reduced = LocalReducedMotion.current
    val pop by animatePopIn()
    val color = chip.color
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .popIn({ pop }, reduced)
            .background(color.copy(alpha = 0.14f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        SymbolIcon(chip.icon, label = null, Modifier.size(16.dp), color)
        Text(
            chip.label,
            style = MaterialTheme.typography.labelLarge.tabular(),
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A shared link, which goes in the notes. The cross leaves it out. */
@Composable
private fun AttachedNotes(model: QuickAddModel) {
    val notes = model.attachedNotes ?: return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small)
            .padding(start = 12.dp),
    ) {
        SymbolIcon(R.drawable.ic_notes, label = null, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            notes,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { contentDescription = "Notes: $notes" },
        )
        IconButton(onClick = model::removeAttachedNotes) { SymbolIcon(R.drawable.ic_close, "Leave out the notes") }
    }
}

/** Existing contexts for the `@word` at the caret. A tap finishes the word. */
@Composable
private fun Suggestions(model: QuickAddModel) {
    val suggestions = model.suggestions
    if (suggestions.isEmpty()) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(suggestions, key = { it }) { name ->
            AssistChip(
                onClick = { model.accept(name) },
                label = { Text("@$name", color = contextColor, maxLines = 1) },
            )
        }
    }
}

@Composable
private fun CreateListOffer(model: QuickAddModel) {
    val typed = model.unknownListName ?: return
    val proposed = model.proposedListName ?: return
    Column {
        Text(
            "No list starts with “$typed”.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = model::createList) { Text("Create list “$proposed”") }
    }
}

/** Where Add puts the task. */
@Composable
private fun Destination(model: QuickAddModel, modifier: Modifier) {
    val list = model.destination
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) {
            if (list != null) contentDescription = "Goes to ${list.name}"
        },
    ) {
        if (list == null) return@Row
        SymbolIcon(list.listIcon.drawable, label = null, Modifier.size(20.dp), list.color.color)
        Text(
            list.name,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
