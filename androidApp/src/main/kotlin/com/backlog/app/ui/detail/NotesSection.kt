package com.backlog.app.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography

/** Edit or Preview: a connected button group of two (D41), the chosen one on `secondaryContainer`. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun NotesModeToggle(previews: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val toggleColors = ToggleButtonDefaults.colors(
        containerColor = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
        checkedContainerColor = colors.secondaryContainer,
        checkedContentColor = colors.onSecondaryContainer,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        for ((index, label) in listOf("Edit", "Preview").withIndex()) {
            val preview = index == 1
            ToggleButton(
                checked = previews == preview,
                onCheckedChange = { onChange(preview) },
                shapes = if (preview) ButtonGroupDefaults.connectedTrailingButtonShapes() else ButtonGroupDefaults.connectedLeadingButtonShapes(),
                colors = toggleColors,
                modifier = Modifier.semantics { role = Role.RadioButton },
            ) { Text(label, style = MaterialTheme.typography.labelLarge) }
        }
    }
}

/** The notes' markdown source. */
@Composable
internal fun NotesField(notes: String, onEdit: (String) -> Unit, onLeave: () -> Unit, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface)
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = notes,
        onValueChange = onEdit,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        decorationBox = { field ->
            Box(Modifier.heightIn(min = 120.dp)) {
                if (notes.isEmpty()) Text("Notes in markdown", style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
                field()
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged {
                if (focused && !it.isFocused) onLeave()
                focused = it.isFocused
            }
            .semantics { contentDescription = "Notes" },
    )
}

/**
 * The notes as they read. `- [ ]` draws a box that can't be ticked, because
 * notes aren't sub-tasks, and images show as nothing: BackLog never fetches
 * anything a note points at.
 */
@Composable
internal fun NotesPreview(notes: String, modifier: Modifier = Modifier) {
    if (notes.isBlank()) {
        Text(
            "Nothing to preview",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(bottom = 16.dp),
        )
        return
    }
    val system = LocalUriHandler.current
    val links = remember(system) { NotesLinks(system) }
    val type = MaterialTheme.typography
    CompositionLocalProvider(LocalUriHandler provides links) {
        SelectionContainer(modifier) {
            Markdown(
                notes,
                // The library's headings are display sizes, for a page. These are notes on a task.
                typography = markdownTypography(
                    h1 = type.headlineSmall,
                    h2 = type.titleLarge,
                    h3 = type.titleMedium,
                    h4 = type.titleMedium,
                    h5 = type.titleSmall,
                    h6 = type.titleSmall,
                    textLink = TextLinkStyles(
                        type.bodyLarge.copy(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline).toSpanStyle(),
                    ),
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** What a link in the notes may open. Web and mail links go to their apps; anything else, such as another app's scheme, does nothing. */
internal class NotesLinks(private val system: UriHandler) : UriHandler {
    override fun openUri(uri: String) {
        if (!isAllowed(uri)) return
        try {
            system.openUri(uri)
        } catch (_: IllegalArgumentException) {
            // No app on the phone opens it.
        }
    }

    companion object {
        private val SCHEMES = setOf("http", "https", "mailto")

        fun isAllowed(uri: String): Boolean = uri.substringBefore(':', missingDelimiterValue = "").lowercase() in SCHEMES
    }
}
