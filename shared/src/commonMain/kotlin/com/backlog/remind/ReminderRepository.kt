package com.backlog.remind

import com.backlog.repo.Completion
import com.backlog.repo.Store
import com.backlog.repo.Tables
import com.backlog.repo.UndoSet
import com.backlog.repo.WriteScope
import com.backlog.repo.completeTask
import com.backlog.repo.observe
import com.backlog.sync.FieldEdit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.withContext
import com.backlog.db.sql.Task as TaskRow

/**
 * What the platforms schedule as notifications, and the notifications' actions
 * (spec, Features › Reminders).
 */
class ReminderRepository internal constructor(private val store: Store) {
    /**
     * Every reminder due in the next 14 days on an open task or sub-task, in the
     * device's current zone, and the ones already past. See [ReminderPlan].
     *
     * @param cap at most this many upcoming reminders, the earliest ones. The Mac
     *   passes 60 (D25).
     */
    @Throws(Exception::class)
    suspend fun plan(cap: Int): ReminderPlan = withContext(store.context) { read(cap) }

    /**
     * [plan], now and after every write or sync that changes it, at the daily
     * rollover, and after [com.backlog.repo.DateViewRepository.timeChanged],
     * which the platforms call on a clock or time-zone change and on wake.
     * A reminder firing doesn't make it emit by itself.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun plans(cap: Int): Flow<ReminderPlan> =
        combine(store.days.days, store.days.nudges) { _, _ -> }
            .flatMapLatest { store.observe(Tables.TASK) { read(cap) } }
            .distinctUntilChanged()

    /**
     * Which of [seriesKeys] ([com.backlog.model.TaskItem.seriesKey]) still have an open task. A choice kept on
     * the device by series key (8.9) outlives its task, and this says which ones still matter.
     */
    fun openSeries(seriesKeys: Set<String>): Flow<Set<String>> =
        store.observe(Tables.TASK) { store.db.queries.viewQueries.openSeriesKeys(seriesKeys).executeAsList().toSet() }

    /**
     * The notification's Snooze: this task rings again [minutes] from now, on
     * every device after a sync. The reminder itself stays as it was set, so a
     * recurring task's next instance isn't affected (D24). The task may have
     * been completed or deleted, or lost its reminder, since the notification
     * was shown; then this does nothing.
     */
    @Throws(Exception::class)
    suspend fun snooze(taskId: String, minutes: Int): UndoSet {
        require(minutes > 0) { "snooze needs a positive time: $minutes" }
        return store.write {
            openTask(taskId)?.reminder_at ?: return@write UndoSet.EMPTY
            commit(listOf(FieldEdit.integer("task", taskId, "snoozed_until", now + minutes * 60_000L)))
        }
    }

    /**
     * The notification's Complete: the same as
     * [com.backlog.repo.TaskRepository.complete], leaving sub-tasks alone.
     * Returns null, and does nothing, if the task has been completed or
     * deleted since the notification was shown.
     */
    @Throws(Exception::class)
    suspend fun complete(taskId: String): Completion? = store.write {
        openTask(taskId)?.let { completeTask(it, includeSubtasks = false) }
    }

    private fun WriteScope.openTask(id: String): TaskRow? =
        q.taskById(id).executeAsOneOrNull()?.takeIf { it.deleted_at == null && it.completed_at == null }

    private fun read(cap: Int): ReminderPlan = ReminderPlanner.plan(
        rows = store.db.queries.viewQueries.openReminders(::ReminderRow).executeAsList(),
        now = store.clock.nowMillis(),
        zone = store.timeZone(),
        cap = cap,
    )
}
