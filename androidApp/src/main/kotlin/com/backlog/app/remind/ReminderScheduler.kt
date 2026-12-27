package com.backlog.app.remind

import android.util.Log
import com.backlog.remind.PlannedReminder
import com.backlog.remind.ReminderPlan
import com.backlog.remind.ReminderRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps the alarms and notifications in step with the shared planner (1.9).
 * While the process lives it [follow]s the plan; [ReminderReceiver] covers the
 * rest by starting the process and calling [replan].
 *
 * The first plan of a process sets every alarm again. That one rule covers a
 * reboot, a force stop and an app update, which all lose alarms without saying so.
 */
class ReminderScheduler(private val system: ReminderSystem, private val pending: PendingReminders) {
    private val mutex = Mutex()

    /** The plan the alarms match, or null before the first. */
    private var applied: ReminderPlan? = null

    private val _hasUpcoming = MutableStateFlow(false)

    /** Whether a reminder is waiting to ring, which is when to ask for permission to notify. */
    val hasUpcoming: StateFlow<Boolean> = _hasUpcoming.asStateFlow()

    private val _rang = MutableSharedFlow<PlannedReminder>(extraBufferCapacity = 64)

    /** Each reminder as it's shown, so [ReminderActivity] can add it while it's up. */
    val rang: SharedFlow<PlannedReminder> = _rang.asSharedFlow()

    private val _dismissed = MutableSharedFlow<String>(extraBufferCapacity = 64)

    /** The id of each reminder taken off the screen, here or by a sync, so [ReminderActivity] lets go of it too. */
    val dismissed: SharedFlow<String> = _dismissed.asSharedFlow()

    /** Plans after every change, sync, midnight and clock change, for as long as it's collected. */
    suspend fun follow(reminders: ReminderRepository) = try {
        reminders.plans(CAP).collect {
            // Not the plan it was given: a [replan] may have applied a newer one meanwhile.
            try {
                replan(reminders)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Couldn’t schedule the reminders", e)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Stopped following the reminders", e)
    }

    /** Plans now, and returns once the alarms match. [afresh] sets every alarm again, for when Android dropped them. */
    suspend fun replan(reminders: ReminderRepository, afresh: Boolean = false) = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (afresh) applied = null
            apply(reminders.plan(CAP))
        }
    }

    /** An alarm went off. It doesn't need the database, so a cold start shows the notification at once. */
    suspend fun ring(reminder: PlannedReminder) = withContext(Dispatchers.Default) {
        mutex.withLock { if (pending.take(reminder)) putUp(reminder) }
    }

    /** Takes a notification off the screen whatever the plan says: its task is gone. */
    suspend fun dismiss(taskId: String) = withContext(Dispatchers.Default) {
        mutex.withLock { takeOff(notificationId(taskId)) }
    }

    private fun putUp(reminder: PlannedReminder) {
        system.show(reminder)
        _rang.tryEmit(reminder)
    }

    private fun takeOff(id: String) {
        system.dismiss(id)
        _dismissed.tryEmit(id)
    }

    private fun apply(plan: ReminderPlan) {
        val first = applied == null
        val diff = plan.diffFrom(applied ?: ReminderPlan.EMPTY)
        val waiting = pending.all()
        // Still open, and past without having rung: the phone was off, or the app was force-stopped.
        val missed = plan.elapsed.filter { waiting[it.taskId] == it.fireAtMillis }

        val cancelled = diff.cancel.toMutableSet()
        // A snoozed or moved reminder may still be on screen from last time.
        val offScreen = cancelled + diff.schedule.map { it.notificationId }
        val shown = system.shownIds()
        if (first) {
            // Nothing was applied to compare with, so go by what was left behind.
            val planned = plan.upcoming.mapTo(HashSet()) { it.taskId }
            cancelled += waiting.keys.filter { it !in planned }.map(::notificationId)
            val known = (plan.upcoming + plan.elapsed).mapTo(HashSet()) { it.notificationId }
            shown.filter { it !in known }.forEach(::takeOff)
            system.setDailyReplan()
        }
        shown.filter { it in offScreen }.forEach(::takeOff)
        missed.forEach(::putUp)

        // Before the alarms, so one that rings straight away is known.
        pending.replace(plan.upcoming)
        cancelled.forEach(system::cancelAlarm)
        diff.schedule.forEach(system::setAlarm)

        applied = plan
        _hasUpcoming.value = plan.upcoming.isNotEmpty()
    }

    private companion object {
        /** Android allows an app 500 alarms. The earliest 200 get one, and every ring plans again. */
        const val CAP = 200
        const val TAG = "Reminders"
    }
}

/** [PlannedReminder.notificationId], for a task whose reminder is no longer planned. */
internal fun notificationId(taskId: String) = "reminder:$taskId"
