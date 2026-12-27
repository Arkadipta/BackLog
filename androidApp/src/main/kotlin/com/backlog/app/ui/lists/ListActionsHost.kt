package com.backlog.app.ui.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.backlog.app.ui.common.ConfirmDialog
import com.backlog.app.ui.common.FullScreenPermissionDialog
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.theme.ListIcon
import com.backlog.app.ui.theme.color
import com.backlog.app.ui.theme.drawable
import com.backlog.app.ui.theme.label
import com.backlog.app.ui.theme.tint
import com.backlog.model.ListColor
import com.backlog.model.TaskStatus
import kotlinx.coroutines.launch

/** The list editor's sheet and the dialogs around it, for any screen that has a [ListActionsViewModel]. */
@Composable
fun ListActionsHost(actions: ListActionsViewModel, onCreated: (String) -> Unit = {}) {
    actions.draft?.let { draft ->
        ListEditorSheet(draft, actions, onSave = { actions.save(onCreated) })
        actions.pendingRemoval?.let { removal ->
            ConfirmDialog(
                title = removalTitle(removal, draft.name),
                text = removalMessage(removal.taskCount),
                confirm = "Remove and save",
                onConfirm = actions::confirmRemoval,
                onDismiss = actions::cancelRemoval,
            )
        }
    }
    actions.pendingDeletion?.let { summary ->
        ConfirmDialog(
            title = "Delete “${summary.list.name}”?",
            text = listDeletionMessage(summary.openCount),
            confirm = "Delete list",
            onConfirm = actions::confirmDeletion,
            onDismiss = actions::cancelDeletion,
        )
    }
    actions.pendingClearing?.let { request ->
        ConfirmDialog(
            title = clearingTitle(request),
            text = clearingMessage(request),
            confirm = clearingConfirm(request),
            onConfirm = actions::confirmClearing,
            onDismiss = actions::cancelClearing,
        )
    }
    if (actions.needsFullScreenPermission) FullScreenPermissionDialog(actions::dismissFullScreenPermission)
}

/** Name, colour, icon and the statuses the list uses. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListEditorSheet(draft: ListDraft, actions: ListActionsViewModel, onSave: () -> Unit) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val isNew = draft.existing == null
    // A new list needs a name first. An existing one opens without the keyboard over it.
    LaunchedEffect(Unit) { if (isNew) focus.requestFocus() }
    ModalBottomSheet(onDismissRequest = actions::closeEditor, sheetState = sheet) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text(
                if (isNew) "New list" else "Edit list",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 16.dp),
            ) {
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { actions.edit { copy(name = it) } },
                    label = { Text("Name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (draft.isValid) onSave() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Colors(draft.color) { actions.edit { copy(color = it) } }
                Icons(draft) { actions.edit { copy(icon = it.symbol) } }
                if (draft.statuses.isNotEmpty()) Statuses(draft, actions::toggle)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    scope.launch { sheet.hide() }.invokeOnCompletion { actions.closeEditor() }
                }) { Text("Cancel") }
                Button(onClick = onSave, enabled = draft.isValid, modifier = Modifier.padding(start = 8.dp)) {
                    Text(if (isNew) "Create" else "Save")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Colors(selected: ListColor, onPick: (ListColor) -> Unit) {
    FlowRow(maxItemsInEachRow = ListColor.entries.size, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        for (option in ListColor.entries) {
            val color = option.color
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .then(if (option == selected) Modifier.border(2.dp, color, CircleShape) else Modifier)
                    .clickable(role = Role.RadioButton) { onPick(option) }
                    .semantics {
                        contentDescription = option.label
                        this.selected = option == selected
                    },
            ) {
                Box(Modifier.size(28.dp).background(color, CircleShape))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Icons(draft: ListDraft, onPick: (ListIcon) -> Unit) {
    val current = ListIcon.of(draft.icon, isInbox = draft.existing?.isInbox == true)
    val tint = draft.color.color
    FlowRow(maxItemsInEachRow = 8, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        for (icon in ListIcon.entries) {
            val isSelected = icon == current
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isSelected) tint.copy(alpha = 0.18f) else Color.Transparent)
                    .clickable(role = Role.RadioButton) { onPick(icon) }
                    .semantics {
                        contentDescription = icon.label
                        selected = isSelected
                    },
            ) {
                SymbolIcon(
                    icon.drawable,
                    label = null,
                    tint = if (isSelected) tint else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Every status, ticked if the list uses it. TODO and DONE are always on. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Statuses(draft: ListDraft, onToggle: (TaskStatus) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Statuses", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (status in draft.statuses) {
                FilterChip(
                    selected = status.isBuiltIn || status.id in draft.chosen,
                    onClick = { onToggle(status) },
                    enabled = !status.isBuiltIn,
                    label = { Text(status.name) },
                    leadingIcon = {
                        SymbolIcon(status.category.drawable, label = null, Modifier.size(18.dp), tint = status.category.tint)
                    },
                )
            }
        }
        Text(
            "TODO and DONE are on every list. With only those two, the list shows no statuses.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
