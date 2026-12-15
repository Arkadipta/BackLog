package com.backlog.app.ui.quickadd

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFloatingActionButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import com.backlog.app.R
import com.backlog.app.data.AppGraph
import com.backlog.app.ui.common.LocalReducedMotion
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.animatePanelEntrance
import com.backlog.app.ui.common.graphViewModel
import com.backlog.app.ui.common.panelEntrance
import com.backlog.app.ui.tasks.rememberDateFormats
import com.backlog.app.ui.theme.BackLogShapes
import kotlinx.coroutines.launch

/** Keeps the field's text while the screen turns, and for a minute after the sheet closes. */
class QuickAddViewModel(graph: AppGraph, defaults: QuickAddDefaults) : ViewModel() {
    val model = QuickAddModel(graph, defaults)
}

/**
 * The "New task" button, and the sheet it opens (spec, Android app › Screens ›
 * Add). For a scaffold's button slot. [screen] is the screen it's on, so
 * saving can say where a task went that the screen doesn't show (D44).
 * [medium] is the task screens' 80 dp button on `primary` (D41); leave
 * [com.backlog.app.ui.common.MEDIUM_BUTTON_SPACE] under the rows for it.
 */
@Composable
fun QuickAddButton(screen: QuickAddScreen, defaults: QuickAddDefaults = QuickAddDefaults(), medium: Boolean = false) {
    val model = graphViewModel { QuickAddViewModel(it, defaults) }.model
    val formats = rememberDateFormats()
    SideEffect {
        model.defaults = defaults
        model.screen = screen
        model.dayLabel = formats::weekdayAndDay
    }
    var open by rememberSaveable { mutableStateOf(false) }
    NewTaskButton(medium) {
        if (!open) model.willShow()
        open = true
    }
    if (open) QuickAddSheet(model) { open = false }
}

/** [QuickAddButton]'s look without its sheet, for previews. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun NewTaskButton(medium: Boolean, onClick: () -> Unit) {
    if (medium) {
        val colors = MaterialTheme.colorScheme
        MediumFloatingActionButton(
            onClick = onClick,
            shape = BackLogShapes.MediumFab,
            containerColor = colors.primary,
            contentColor = colors.onPrimary,
        ) { SymbolIcon(R.drawable.ic_add, "New task", Modifier.size(32.dp)) }
    } else {
        FloatingActionButton(onClick = onClick) { SymbolIcon(R.drawable.ic_add, "New task") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickAddSheet(model: QuickAddModel, onClose: () -> Unit) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun close() {
        scope.launch { sheet.hide() }.invokeOnCompletion { onClose() }
    }
    ModalBottomSheet(
        onDismissRequest = {
            model.dismiss()
            onClose()
        },
        sheetState = sheet,
    ) {
        // Scale 0.96 to 1 and a fade, 120 ms, as the sheet rises (spec, Animated moments).
        val shown by animatePanelEntrance()
        val reduced = LocalReducedMotion.current
        QuickAddEditor(model, focus, Modifier.panelEntrance({ shown }, reduced).padding(start = 24.dp, end = 24.dp, bottom = 16.dp)) {
            // Enter in an empty field just closes, as on the Mac.
            if (model.value.text.isBlank()) close() else scope.launch { if (model.save()) close() }
        }
    }
}
