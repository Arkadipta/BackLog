package com.backlog.app.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization

/** A hardware keyboard's Enter, which a field of several lines would take as a new line. Shift+Enter still is one. */
fun Modifier.onEnter(action: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
    if (!enter || event.isShiftPressed) return@onPreviewKeyEvent false
    if (event.type == KeyEventType.KeyDown) action()
    true
}

/**
 * Text edited in place: it looks like text until it's tapped, and wraps. Done,
 * leaving the field and leaving the screen each save it. A blank one goes back
 * to what it was. A [value] that changes elsewhere shows once it isn't being edited.
 */
@Composable
fun InlineField(
    value: String,
    label: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    onFocus: (Boolean) -> Unit = {},
    onSave: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val saved by rememberUpdatedState(value)
    val save by rememberUpdatedState(onSave)
    fun commit() {
        val typed = text.trim()
        if (typed.isEmpty()) text = saved else if (typed != saved) save(typed)
    }
    LaunchedEffect(value) { if (!focused) text = value }
    DisposableEffect(Unit) { onDispose { if (focused) commit() } }
    BasicTextField(
        value = text,
        // One line of text, however it's shown: a pasted line break is a space.
        onValueChange = { text = it.replace('\n', ' ') },
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = modifier
            .onEnter { focus.clearFocus() }
            .onFocusChanged {
                if (focused && !it.isFocused) commit()
                focused = it.isFocused
                onFocus(it.isFocused)
            }
            .semantics { contentDescription = label },
    )
}

/**
 * An empty line that makes something each time it's entered, and stays ready
 * for the next one. The screen's model keeps [state], so nothing typed is lost
 * when the screen turns or the line scrolls away.
 *
 * It's a [TextFieldState], not a string, because [onAdd] clears it while the
 * keyboard is up. With a string, Gboard then sometimes dropped the first
 * letters of the next line's second word (4.3).
 */
@Composable
fun AddField(state: TextFieldState, prompt: String, style: TextStyle, modifier: Modifier = Modifier, onAdd: () -> Unit) {
    val focus = LocalFocusManager.current
    fun enter() = if (state.text.isBlank()) focus.clearFocus() else onAdd()
    BasicTextField(
        state = state,
        inputTransformation = OneLine,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        onKeyboardAction = { enter() },
        decorator = { field ->
            Box {
                if (state.text.isEmpty()) Text(prompt, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
                field()
            }
        },
        modifier = modifier.onEnter { enter() }.semantics { contentDescription = prompt },
    )
}

/** A pasted line break is a space. */
private val OneLine = InputTransformation {
    for (i in 0 until length) if (charAt(i) == '\n') replace(i, i + 1, " ")
}
