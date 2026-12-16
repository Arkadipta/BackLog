package com.backlog.app.ui.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.backlog.app.R
import com.backlog.app.ui.common.PreviewSurface
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.theme.BackLogShapes
import com.backlog.app.ui.theme.Tone
import com.backlog.model.SortBy
import com.backlog.model.TaskSort

/** "Title, A–Z", or "Manual": what the Sort button's state and the sort chip say, in the shared words (1.13). */
internal val TaskSort.words: String
    get() = directionLabel?.let { "${by.label}, $it" } ?: by.label

/**
 * The list's Sort button in the top bar, between Filter and More (the
 * handoff's place, D46). While a sort is on it's filled with
 * `secondaryContainer`, as the Filter button is, and TalkBack says which.
 */
@Composable
internal fun SortButton(sort: TaskSort, onChange: (TaskSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // In a box of its own, so the menu opens under this button, not at the end of the bar.
    Box {
        IconButton(
            onClick = { open = true },
            colors = if (sort.isManual) IconButtonDefaults.iconButtonColors() else IconButtonDefaults.filledTonalIconButtonColors(),
            modifier = Modifier.semantics { stateDescription = sort.words },
        ) { SymbolIcon(R.drawable.ic_sort, "Sort") }
        SortMenu(open, sort, onDismiss = { open = false }) {
            open = false
            onChange(it)
        }
    }
}

/**
 * The six sorts, then, for any but Manual, its two directions with the
 * default first ("Newest first", "Oldest first"), each group ticking the one
 * that's on. Picking a sort starts it in its default direction; picking the
 * one that's on keeps its direction. A pick closes the menu.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SortMenu(expanded: Boolean, sort: TaskSort, onDismiss: () -> Unit, onPick: (TaskSort) -> Unit) {
    DropdownMenuPopup(expanded, onDismissRequest = onDismiss) {
        SortMenuContent(sort, onPick)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SortMenuContent(sort: TaskSort, onPick: (TaskSort) -> Unit) {
    val groups = if (sort.isManual) 1 else 2
    val sorts = SortBy.entries
    // The tick on `secondaryContainer`, as the filter's chosen options; Material's tertiary would read as a context's purple (D41).
    val scheme = MaterialTheme.colorScheme
    val colors = MenuDefaults.selectableItemColors(
        selectedContainerColor = scheme.secondaryContainer,
        selectedTextColor = scheme.onSecondaryContainer,
        selectedLeadingIconColor = scheme.onSecondaryContainer,
    )
    DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, groups)) {
        MenuDefaults.DropdownMenuGroupLabel { Text("Sort by") }
        sorts.forEachIndexed { index, by ->
            SelectableDropdownMenuItem(
                selected = sort.by == by,
                onClick = { onPick(if (sort.by == by) sort else TaskSort.of(by)) },
                text = { Text(by.label) },
                shapes = MenuDefaults.itemShape(index, sorts.size),
                selectedLeadingIcon = { SymbolIcon(R.drawable.ic_check, label = null) },
                colors = colors,
            )
        }
    }
    if (!sort.isManual) {
        Spacer(Modifier.height(MenuDefaults.GroupSpacing))
        val directions = TaskSort.of(sort.by).let { listOf(it, it.reversed()) }
        DropdownMenuGroup(shapes = MenuDefaults.groupShape(1, groups)) {
            MenuDefaults.DropdownMenuGroupLabel { Text("Direction") }
            directions.forEachIndexed { index, option ->
                SelectableDropdownMenuItem(
                    selected = option == sort,
                    onClick = { onPick(option) },
                    text = { Text(option.directionLabel.orEmpty()) },
                    shapes = MenuDefaults.itemShape(index, directions.size),
                    selectedLeadingIcon = { SymbolIcon(R.drawable.ic_check, label = null) },
                    colors = colors,
                )
            }
        }
    }
}

/**
 * "Sort: Title, A–Z" under the title while a sort is on, so the list says
 * why its rows can't be dragged (D46), as the Mac's capsule does. A tap puts
 * the list back in manual order.
 */
@Composable
internal fun SortChip(sort: TaskSort, modifier: Modifier = Modifier, onClear: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = true,
        onClick = onClear,
        label = { Text("Sort: ${sort.words}", style = MaterialTheme.typography.labelLargeEmphasized, maxLines = 1) },
        leadingIcon = { SymbolIcon(R.drawable.ic_sort, label = null, Modifier.size(FilterChipDefaults.IconSize)) },
        trailingIcon = { SymbolIcon(R.drawable.ic_close, label = "Sort manually", Modifier.size(FilterChipDefaults.IconSize)) },
        shape = BackLogShapes.Pill,
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = colors.secondaryContainer,
            selectedLabelColor = colors.onSecondaryContainer,
            selectedLeadingIconColor = colors.onSecondaryContainer,
            selectedTrailingIconColor = colors.onSecondaryContainer,
        ),
        modifier = modifier.heightIn(min = 36.dp),
    )
}

/** The open menu, drawn in place: a popup doesn't show in a preview. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SortMenuPreview(tone: Tone, sort: TaskSort) = PreviewSurface(tone) {
    Column(
        Modifier
            .padding(12.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(16.dp))
            .padding(vertical = 4.dp),
    ) {
        SortMenuContent(sort) {}
        if (!sort.isManual) SortChip(sort, Modifier.padding(12.dp)) {}
    }
}

@Preview(name = "Sort menu, Title A–Z, dark", widthDp = 280)
@Composable
internal fun SortMenuDark() = SortMenuPreview(Tone.DARK, TaskSort.of(SortBy.TITLE))

@Preview(name = "Sort menu, Modified oldest first, light", widthDp = 280)
@Composable
internal fun SortMenuLight() = SortMenuPreview(Tone.LIGHT, TaskSort.of(SortBy.MODIFIED).reversed())

@Preview(name = "Sort menu, Manual, black", widthDp = 280)
@Composable
internal fun SortMenuBlack() = SortMenuPreview(Tone.BLACK, TaskSort.MANUAL)
