package com.backlog.app

import com.backlog.app.ui.tasks.Expansions
import com.backlog.app.ui.tasks.GroupRow
import com.backlog.app.ui.tasks.withSubtasks
import com.backlog.model.Checklist
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.StatusCategory
import com.backlog.model.SubtaskProgress
import com.backlog.model.TaskItem
import com.backlog.model.TaskStatus
import com.backlog.model.TaskSummary
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which rows a task group shows with some of its tasks expanded (5.18). */
class SubtaskRowsTest {
    private val todo = TaskStatus(TaskStatus.TODO_ID, "TODO", StatusCategory.OPEN, "a")

    private fun item(id: String, parentId: String? = null) = TaskItem(
        id = id, listId = "inbox", parentId = parentId, title = id, notesMd = null, priority = Priority.NONE,
        dueDate = null, dueTime = null, reminder = null, rrule = null, repeatFrom = RepeatFrom.DUE, seriesId = null,
        completedAt = null, sortKey = id,
    )

    private fun summary(id: String, subtasks: Int = 0) =
        TaskSummary(item(id), if (subtasks == 0) null else SubtaskProgress(0, subtasks), status = todo)

    private val rows = listOf(summary("a", subtasks = 2), summary("b"), summary("c", subtasks = 1))
    private val checklists = mapOf(
        "a" to Checklist(listOf(item("a1", "a"), item("a2", "a"))),
        "c" to Checklist(listOf(item("c1", "c"))),
    )

    private fun List<GroupRow<TaskSummary>>.keys() = map { it.key }

    @Test fun nothingExpandedIsTheRowsAsTheyAre() {
        assertEquals(listOf("a", "b", "c"), rows.withSubtasks(Expansions.NONE).keys())
    }

    @Test fun anExpandedTaskIsFollowedByItsSubtasksInOrder() {
        val shown = rows.withSubtasks(Expansions(setOf("a", "c"), checklists))
        assertEquals(listOf("a", "subtask:a1", "subtask:a2", "b", "c", "subtask:c1"), shown.keys())
        assertEquals("a", (shown[1] as GroupRow.Subtask).parent.task.id)
    }

    @Test fun subtasksWaitForTheirReadAndLeaveWithTheirTask() {
        // Expanded but not read yet: nothing under it.
        assertEquals(listOf("a", "b", "c"), rows.withSubtasks(Expansions(setOf("a"))).keys())
        // A checklist kept for a task no longer expanded doesn't show.
        assertEquals(listOf("a", "b", "c"), rows.withSubtasks(Expansions(setOf("c"), checklists - "c")).keys())
        // A task whose sub-tasks are all gone shows none, even with a stale checklist.
        val noneLeft = listOf(summary("a"), summary("b"))
        assertEquals(listOf("a", "b"), noneLeft.withSubtasks(Expansions(setOf("a"), checklists)).keys())
    }

    @Test fun aLiftedTaskLeavesItsSubtasksOut() {
        assertEquals(listOf("a", "b", "c", "subtask:c1"), rows.withSubtasks(Expansions(setOf("a", "c"), checklists), hidden = "a").keys())
    }

    @Test fun foldingRowsAreMarkedLeavingAndTheChipSaysCollapsed() {
        val expansions = Expansions(setOf("a"), checklists, folding = setOf("a"))
        val shown = rows.withSubtasks(expansions)
        assertEquals(listOf(true, true), shown.filterIsInstance<GroupRow.Subtask>().map { it.leaving })
        assertEquals(false, expansions.isExpanded("a"))
    }

    @Test fun rowsThatCantExpandShowNone() {
        // As a calendar ghost: no summary to expand.
        val shown = rows.withSubtasks(Expansions(setOf("a"), checklists), { it.task.id }, { null })
        assertEquals(listOf("a", "b", "c"), shown.map { it.key })
    }
}
