package com.backlog.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** What a row reads off a task (D47). */
class TaskItemTest {
    private fun task(notes: String?) = TaskItem(
        "t", "list", null, "T", notes, Priority.NONE, null, null, null, null, RepeatFrom.DUE, null, null, "a",
    )

    @Test fun notesThatAreOnlyWhiteSpaceDontCount() {
        val cases = mapOf(
            null to false,
            "" to false,
            " " to false,
            "\n\n  \t\n" to false,
            "  " to false,
            "x" to true,
            "  # Heading\n" to true,
            "-" to true,
        )
        for ((notes, expected) in cases) assertEquals(expected, task(notes).hasNotes, "notes: ${notes?.let { "\"$it\"" }}")
    }
}
