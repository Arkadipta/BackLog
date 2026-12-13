package com.backlog.app.ui.quickadd

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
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
import com.backlog.app.ui.common.SymbolIcon
import com.backlog.app.ui.common.graphViewModel
import kotlinx.coroutines.launch

/** Keeps the field's text while the screen turns, and for a minute after the sheet closes. */
class QuickAddViewModel(graph: AppGraph, defaults: QuickAddDefaults) : ViewModel() {
    val model = QuickAddModel(graph, defaults)
}

/** The "New task" button, and the sheet it opens (spec, Android app › Screens › Add). For a scaffold's button slot. */
@Composable
fun QuickAddButton(defaults: QuickAddDefaults = QuickAddDefaults()) {
    val model = graphViewModel { QuickAddViewModel(it, defaults) }.model
    SideEffect { model.defaults = defaults }
    var open by rememberSaveable { mutableStateOf(false) }
    FloatingActionButton(
        onClick = {
            if (!open) model.willShow()
            open = true
        },
    ) { SymbolIcon(R.drawable.ic_add, "New task") }
    if (open) QuickAddSheet(model) { open = false }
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
        QuickAddEditor(model, focus, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 16.dp)) {
            // Enter in an empty field just closes, as on the Mac.
            if (model.value.text.isBlank()) close() else scope.launch { if (model.save()) close() }
        }
    }
}
