package com.backlog.repo

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent

/** Everything a Flow has emitted so far. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class Recording<T>(private val scope: TestScope) {
    val values = mutableListOf<T>()

    /** The latest value, after letting the collector catch up. */
    val last: T get() = settle().let { values.last() }

    /** How many values arrived, after letting the collector catch up. */
    val count: Int get() = settle().let { values.size }

    private fun settle() = scope.runCurrent()
}

/** Collects [flow] in the background for the rest of the test. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> TestScope.record(flow: Flow<T>): Recording<T> {
    val recording = Recording<T>(this)
    backgroundScope.launch { flow.collect { recording.values += it } }
    runCurrent()
    return recording
}
