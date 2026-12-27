package com.backlog.app.remind

import com.backlog.remind.PlannedReminder

/**
 * The lists and tasks whose reminders may open full screen (8.9, D56), kept
 * on this phone in `AppSettings`. Either one is enough, so a task can't be
 * left out of a list that's on. A task goes by its series key
 * ([PlannedReminder.seriesKey]), so a repeating task's next instance keeps
 * the choice.
 */
data class FullScreenChoices(val listIds: Set<String> = emptySet(), val seriesKeys: Set<String> = emptySet()) {
    /** An alarm set without the two ids is an ordinary notification. */
    fun include(reminder: PlannedReminder): Boolean = reminder.listId in listIds || reminder.seriesKey in seriesKeys

    fun withList(id: String, on: Boolean) = copy(listIds = if (on) listIds + id else listIds - id)

    fun withTask(seriesKey: String, on: Boolean) = copy(seriesKeys = if (on) seriesKeys + seriesKey else seriesKeys - seriesKey)
}
