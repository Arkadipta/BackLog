package com.backlog.app.ui.common

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.backlog.app.data.AppGraph

/** The screen's `ViewModel`, made from the app's graph. [key] tells apart two of the same class on one screen. */
@Composable
inline fun <reified VM : ViewModel> graphViewModel(key: String? = null, crossinline create: (AppGraph) -> VM): VM {
    val graph = LocalGraph.current
    return viewModel(key = key, factory = viewModelFactory { initializer { create(graph) } })
}
