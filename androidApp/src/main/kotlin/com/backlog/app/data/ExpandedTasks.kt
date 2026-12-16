package com.backlog.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Which tasks show their sub-tasks, on each screen (D47): kept while the app
 * runs, as on the Mac, so a rotation or a visit elsewhere doesn't fold them.
 * A screen is a key such as `list:<id>`, `today` or `calendar`.
 */
class ExpandedTasks {
    private val byScreen = MutableStateFlow<Map<String, Set<String>>>(emptyMap())

    fun current(screen: String): Set<String> = byScreen.value[screen].orEmpty()

    fun of(screen: String): Flow<Set<String>> = byScreen.map { it[screen].orEmpty() }.distinctUntilChanged()

    /** Expands [taskId] on [screen], or folds it if it's expanded. */
    fun toggle(screen: String, taskId: String) = byScreen.update { all ->
        val now = all[screen].orEmpty()
        all + (screen to if (taskId in now) now - taskId else now + taskId)
    }
}
