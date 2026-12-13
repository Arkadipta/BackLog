package com.backlog.app.ui.detail

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.backlog.app.R
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.theme.drawable
import com.backlog.app.ui.theme.tint
import com.backlog.model.TaskStatus

/**
 * The status after [current] in its list's [statuses], wrapping at the end, as
 * the Mac's S steps (2.10). A status the list doesn't use steps to the first.
 * Null when there's nothing to step to.
 */
fun statusAfter(current: TaskStatus, statuses: List<TaskStatus>): TaskStatus? {
    if (statuses.size < 2) return null
    val index = statuses.indexOfFirst { it.id == current.id }
    return if (index < 0) statuses.first() else statuses[(index + 1) % statuses.size]
}

/**
 * Task details' status (D41): the leading part shows the status and steps to
 * the list's next one; the chevron opens the list's statuses. Only for a
 * top-level task in a list that uses more than TODO and DONE (D33).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StatusSplitButton(status: TaskStatus, statuses: List<TaskStatus>, onPick: (TaskStatus) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val next = statusAfter(status, statuses)
    val turn by animateFloatAsState(if (open) 180f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "chevron")
    Box(modifier) {
        SplitButtonLayout(
            leadingButton = {
                SplitButtonDefaults.TonalLeadingButton(
                    onClick = { next?.let(onPick) },
                    modifier = Modifier.semantics {
                        stateDescription = "Status"
                        if (next != null) onClick("Set ${next.name}") { onPick(next); true }
                    },
                ) {
                    SymbolIcon(status.category.drawable, label = null, Modifier.size(SplitButtonDefaults.LeadingIconSize))
                    Text(
                        status.name,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 132.dp).padding(start = 8.dp),
                    )
                }
            },
            trailingButton = {
                SplitButtonDefaults.TonalTrailingButton(checked = open, onCheckedChange = { open = it }) {
                    SymbolIcon(
                        R.drawable.ic_keyboard_arrow_down,
                        "Choose status",
                        Modifier.size(SplitButtonDefaults.TrailingIconSize).rotate(turn),
                    )
                }
            },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (option in statuses) {
                val current = option.id == status.id
                DropdownMenuItem(
                    text = { Text(option.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        open = false
                        if (!current) onPick(option)
                    },
                    leadingIcon = { SymbolIcon(option.category.drawable, label = null, tint = option.category.tint) },
                    trailingIcon = if (current) ({ SymbolIcon(R.drawable.ic_check, "Current") }) else null,
                )
            }
        }
    }
}
