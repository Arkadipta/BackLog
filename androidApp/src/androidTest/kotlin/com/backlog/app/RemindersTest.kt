package com.backlog.app

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.backlog.app.data.AppContainer
import com.backlog.app.remind.AndroidReminderSystem
import com.backlog.app.remind.FullScreenChoices
import com.backlog.app.remind.ReminderEvent
import com.backlog.app.remind.ReminderIntents
import com.backlog.app.remind.ReminderSystem
import com.backlog.app.ui.TaskRoute
import com.backlog.model.TaskItem
import com.backlog.remind.PlannedReminder
import com.backlog.repo.ReminderSpec
import com.backlog.repo.TaskDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toJavaLocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneId
import java.util.TimeZone

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/** Alarms and notifications against the database, with a fake Android in between (4.4). */
@RunWith(AndroidJUnit4::class)
class RemindersTest : AppHarness() {
    private val system = FakeReminderSystem()
    private val containers = mutableListOf<AppContainer>()
    private val zone = TimeZone.getDefault()

    private fun now() = System.currentTimeMillis() + clockOffset
    private val inbox get() = lists().first { it.isInbox }.id

    /** A new process. The one before is gone, with whatever it was following. */
    private fun startProcess(): AppContainer {
        containers.forEach { it.scope.cancel() }
        return container(system).also { containers += it }
    }

    private fun AppContainer.receive(event: ReminderEvent) = runBlocking(Dispatchers.Main) { handle(event) }

    @After fun stop() {
        containers.forEach { it.scope.cancel() }
        TimeZone.setDefault(zone)
    }

    private fun add(title: String, at: Long, rrule: String? = null, due: LocalDate? = null): String = runBlocking {
        val id = data.tasks.create(inbox, TaskDraft(title, dueDate = due, rrule = rrule)).id
        data.tasks.setReminder(id, ReminderSpec.At(at))
        id
    }

    private fun task(id: String): TaskItem? = runBlocking { data.tasks.detail(id).first()?.task }
    private fun alarm(id: String) = system.alarms["reminder:$id"]
    private fun isOnScreen(id: String) = system.shown.containsKey("reminder:$id")

    /** The alarm goes off: Android forgets it, and hands it to the app. */
    private fun AppContainer.ring(id: String) {
        val reminder = system.alarms.remove("reminder:$id")!!
        clockOffset += reminder.fireAtMillis - now() + 1
        receive(ReminderEvent.Ring(reminder))
    }

    @Test fun alarmsFollowEveryChangeWhileTheAppRuns() {
        startProcess().receive(ReminderEvent.Daily)
        val at = now() + HOUR
        val id = add("Call bank", at)
        eventually { alarm(id)?.fireAtMillis == at }
        runBlocking { data.tasks.setReminder(id, ReminderSpec.At(at + HOUR)) }
        eventually { alarm(id)?.fireAtMillis == at + HOUR }
        runBlocking { data.tasks.setTitle(id, "Call the bank") }
        eventually { alarm(id)?.title == "Call the bank" }
        val done = runBlocking { data.tasks.complete(id) }
        eventually { alarm(id) == null }
        runBlocking { data.undo.undo(done.undo) }
        eventually { alarm(id) != null }
        runBlocking { data.tasks.delete(id) }
        eventually { alarm(id) == null }
    }

    @Test fun aReminderShowsOnceAndStaysUntilItsTaskIsDone() {
        val app = startProcess()
        val id = add("Call bank", now() + HOUR)
        app.receive(ReminderEvent.Daily)
        val reminder = alarm(id)!!
        app.ring(id)
        assertTrue(isOnScreen(id))
        // Swiped away, then delivered again, planned again, and planned by a new process.
        system.dismiss(reminder.notificationId)
        app.receive(ReminderEvent.Ring(reminder))
        startProcess().receive(ReminderEvent.AlarmsLost)
        assertEquals(1, system.timesShown)
        assertNull(alarm(id))
    }

    @Test fun doingTheTaskInTheAppClearsItsNotification() {
        val app = startProcess()
        val id = add("Call bank", now() + HOUR)
        app.receive(ReminderEvent.Daily)
        app.ring(id)
        assertTrue(isOnScreen(id))
        runBlocking { data.tasks.complete(id) }
        eventually { !isOnScreen(id) }
    }

    @Test fun completeWorksFromAColdStart() {
        val id = add("Water plants", now() + HOUR, rrule = "FREQ=DAILY", due = LocalDate(2027, 1, 4))
        val sub = runBlocking { data.tasks.createSubtask(id, "Fill the can").id }
        startProcess().run {
            receive(ReminderEvent.Daily)
            ring(id)
        }
        startProcess().receive(ReminderEvent.Complete(id))
        assertTrue(task(id)!!.isCompleted)
        assertFalse("sub-tasks are left alone", task(sub)!!.isCompleted)
        assertFalse(isOnScreen(id))
        // The next instance has its own alarm, a day later.
        val next = system.alarms.values.single()
        assertEquals("Water plants", next.title)
        assertEquals(LocalDate(2027, 1, 5).toJavaLocalDate(), next.dueDate!!.toJavaLocalDate())
    }

    @Test fun snoozeRingsAgainLaterAndLeavesTheReminderAlone() {
        for (minutes in listOf(10, 60)) {
            val id = add("Call bank", now() + HOUR)
            startProcess().run {
                receive(ReminderEvent.Daily)
                ring(id)
            }
            val reminder = task(id)!!.reminder
            val before = now()
            startProcess().receive(ReminderEvent.Snooze(id, minutes))
            assertFalse(isOnScreen(id))
            assertTrue(alarm(id)!!.fireAtMillis in (before + minutes * MINUTE)..(now() + minutes * MINUTE))
            assertEquals(reminder, task(id)!!.reminder)
            containers.last().ring(id)
            assertTrue("it rings again", isOnScreen(id))
        }
    }

    @Test fun aButtonOnAnOutOfDateNotificationOnlyClearsIt() {
        val id = add("Call bank", now() + HOUR)
        val app = startProcess()
        app.receive(ReminderEvent.Daily)
        app.ring(id)
        val shown = system.shown.values.single()
        runBlocking { data.tasks.delete(id) }
        eventually { !isOnScreen(id) }
        for (event in listOf(ReminderEvent.Complete(id), ReminderEvent.Snooze(id, 10))) {
            system.shown[shown.notificationId] = shown
            app.receive(event)
            assertFalse(isOnScreen(id))
            assertNull(alarm(id))
        }
    }

    @Test fun aRebootSetsEveryAlarmAgainAndShowsWhatWasMissed() {
        val missed = add("Missed", now() + HOUR)
        val ahead = add("Ahead", now() + 5 * HOUR)
        startProcess().receive(ReminderEvent.Daily)
        assertEquals(2, system.alarms.size)
        // Off for two hours. A reboot drops alarms and notifications.
        containers.last().scope.cancel()
        system.alarms.clear()
        clockOffset += 2 * HOUR
        startProcess().receive(ReminderEvent.AlarmsLost)
        assertEquals(setOf("reminder:$ahead"), system.alarms.keys.toSet())
        assertEquals(setOf("reminder:$missed"), system.shown.keys.toSet())
        assertEquals(1, system.timesShown)
        // It was missed once; the next start has nothing more to say about it.
        system.shown.clear()
        startProcess().receive(ReminderEvent.AlarmsLost)
        assertEquals(1, system.timesShown)
    }

    @Test fun aNewProcessTidiesWhatTheLastOneLeft() {
        val waiting = add("Waiting", now() + 3 * HOUR)
        val rungOpen = add("Rung, open", now() + HOUR)
        val rungDone = add("Rung, done", now() + HOUR + MINUTE)
        startProcess().run {
            receive(ReminderEvent.Daily)
            ring(rungOpen)
            ring(rungDone)
            // It dies before it can follow these.
            scope.cancel()
        }
        runBlocking {
            data.tasks.complete(waiting)
            data.tasks.complete(rungDone)
        }
        assertNotNull(alarm(waiting))
        startProcess().receive(ReminderEvent.Daily)
        assertTrue(system.alarms.isEmpty())
        assertEquals(setOf("reminder:$rungOpen"), system.shown.keys.toSet())
    }

    @Test fun lostAlarmsAreSetAgainInARunningApp() {
        val id = add("Call bank", now() + HOUR)
        val app = startProcess()
        app.receive(ReminderEvent.Daily)
        val set = system.alarmsSet
        app.receive(ReminderEvent.Daily)
        assertEquals("nothing changed", set, system.alarmsSet)
        system.alarms.clear()
        app.receive(ReminderEvent.AlarmsLost)
        assertNotNull(alarm(id))
    }

    @Test fun aTimeZoneChangeKeepsTheWallTime() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        val day = java.time.LocalDate.now().plusDays(2)
        fun nineIn(zone: String) = day.atTime(9, 0).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
        val fixedTime = add("Absolute", nineIn("Asia/Kolkata"))
        val offset = runBlocking {
            val due = LocalDate(day.year, day.monthValue, day.dayOfMonth)
            val id = data.tasks.create(inbox, TaskDraft("Offset", dueDate = due, dueTime = LocalTime(9, 30))).id
            data.tasks.setReminder(id, ReminderSpec.BeforeDue(30))
            id
        }
        startProcess().receive(ReminderEvent.Daily)
        for (id in listOf(fixedTime, offset)) assertEquals(nineIn("Asia/Kolkata"), alarm(id)!!.fireAtMillis)
        // Both in the running app and in one started by the change.
        for (cold in listOf(false, true)) {
            for (zone in listOf("Europe/London", "Asia/Kolkata")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                (if (cold) startProcess() else containers.last()).receive(ReminderEvent.TimeChanged)
                for (id in listOf(fixedTime, offset)) assertEquals("$zone, cold: $cold", nineIn(zone), alarm(id)!!.fireAtMillis)
            }
        }
    }

    @Test fun reminderIntentsCarryTheWholeReminder() {
        val full = PlannedReminder("018f-a", "Pay “rent” & más", 1_790_000_000_123, LocalDate(2026, 12, 14), LocalTime(17, 5), "list-a", "series-a")
        val bare = PlannedReminder("018f-b", "Call", 5, null, null)
        for (reminder in listOf(full, bare)) {
            assertEquals(ReminderEvent.Ring(reminder), ReminderIntents.parse(ReminderIntents.ring(context, reminder)))
        }
        val id = full.notificationId
        assertEquals(ReminderEvent.Complete("018f-a"), ReminderIntents.parse(ReminderIntents.complete(context, id)))
        assertEquals(ReminderEvent.Snooze("018f-a", 10), ReminderIntents.parse(ReminderIntents.snooze10(context, id)))
        assertEquals(ReminderEvent.Snooze("018f-a", 60), ReminderIntents.parse(ReminderIntents.snooze60(context, id)))
        assertEquals(ReminderEvent.Dismiss("018f-a"), ReminderIntents.parse(ReminderIntents.dismiss(context, id)))
        for (reminder in listOf(full, bare)) assertEquals(reminder, ReminderIntents.reminderToShow(ReminderIntents.fullScreen(context, reminder)))
        assertNull(ReminderIntents.reminderToShow(ReminderIntents.ring(context, full)))
        // An alarm set without the ids still rings, as an ordinary notification whatever is turned on (8.9).
        val old = ReminderIntents.ring(context, full).apply {
            removeExtra("list")
            removeExtra("series")
        }
        val rung = (ReminderIntents.parse(old) as ReminderEvent.Ring).reminder
        assertEquals(full.copy(listId = null, seriesKey = null), rung)
        assertFalse(FullScreenChoices(setOf("list-a"), setOf("series-a")).include(rung))
        assertEquals("018f-a", ReminderIntents.taskToOpen(ReminderIntents.openTask(context, MainActivity::class.java, id)))
        assertEquals(ReminderEvent.AlarmsLost, ReminderIntents.parse(Intent(Intent.ACTION_BOOT_COMPLETED)))
        assertEquals(ReminderEvent.TimeChanged, ReminderIntents.parse(Intent(Intent.ACTION_TIMEZONE_CHANGED)))
        assertNull(ReminderIntents.parse(Intent("something else")))
        assertNull("no task", ReminderIntents.parse(Intent("com.backlog.app.COMPLETE")))
    }

    /** The real notification, not the fake. */
    @Test fun theNotificationHasItsTextAndButtons() {
        allowNotifications()
        val android = AndroidReminderSystem(context)
        val today = java.time.LocalDate.now().let { LocalDate(it.year, it.monthValue, it.dayOfMonth) }
        val reminder = PlannedReminder("ui-test", "Call bank", System.currentTimeMillis(), today, null)
        val manager = context.getSystemService(NotificationManager::class.java)
        try {
            assertTrue(android.canNotify())
            android.show(reminder)
            eventually { reminder.notificationId in android.shownIds() }
            val shown = manager.activeNotifications.single { it.tag == reminder.notificationId }.notification
            assertEquals("Call bank", shown.extras.getString("android.title"))
            assertEquals("Due today", shown.extras.getString("android.text"))
            assertEquals(listOf("Complete", "Snooze 10 min", "Snooze 1 h"), shown.actions.map { it.title.toString() })
            assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel(shown.channelId).importance)
        } finally {
            android.dismiss(reminder.notificationId)
        }
        eventually { reminder.notificationId !in android.shownIds() }
    }

    @Test fun dismissClearsTheNotificationAndLeavesTheTask() {
        val id = add("Call bank", now() + HOUR)
        val app = startProcess()
        app.receive(ReminderEvent.Daily)
        app.ring(id)
        val before = task(id)
        app.receive(ReminderEvent.Dismiss(id))
        assertFalse(isOnScreen(id))
        assertEquals(before, task(id))
        // It has rung, so no later plan shows it again.
        startProcess().receive(ReminderEvent.AlarmsLost)
        assertFalse(isOnScreen(id))
    }

    /** While the full-screen reminder is up, it's told of each chosen one that rings and each that goes. */
    @Test fun ringingAndDismissingAreAnnounced() {
        val app = startProcess()
        val heard = java.util.concurrent.CopyOnWriteArrayList<String>()
        app.scope.launch { app.rangReminders.collect { heard += "rang ${it.title}" } }
        app.scope.launch { app.dismissedReminders.collect { heard += "gone $it" } }
        val other = add("Not chosen", now() + HOUR - MINUTE)
        val id = add("Call bank", now() + HOUR)
        settings.setTaskFullScreen(id, true)
        app.receive(ReminderEvent.Daily)
        app.ring(other)
        assertTrue(isOnScreen(other))
        app.ring(id)
        eventually { heard.toList() == listOf("rang Call bank") }
        runBlocking { data.tasks.complete(id) }
        eventually { heard.toList() == listOf("rang Call bank", "gone reminder:$id") }
    }

    /** Only with its list or its task turned on (8.9), and the phone locked or asleep. */
    @Test fun onlyAChosenReminderIsFullScreenAndOnlyWhileThePhoneIsAway() {
        allowNotifications()
        val manager = context.getSystemService(NotificationManager::class.java)
        val reminder = PlannedReminder("ui-test-full", "Call bank", System.currentTimeMillis(), null, null, "list-a", "series-a")
        val list = FullScreenChoices(listIds = setOf("list-a"))
        val task = FullScreenChoices(seriesKeys = setOf("series-a"))
        val others = FullScreenChoices(setOf("list-b"), setOf("series-b"))
        for ((choices, away, full) in listOf(
            Triple(others, true, false), Triple(list, false, false), Triple(list, true, true), Triple(task, true, true),
        )) {
            val android = AndroidReminderSystem(context, fullScreen = choices::include, isAway = { away })
            assertTrue("a sideloaded app has it from the start", android.canShowFullScreen())
            try {
                android.show(reminder)
                eventually { reminder.notificationId in android.shownIds() }
                val shown = manager.activeNotifications.single { it.tag == reminder.notificationId }.notification
                assertEquals("$choices, away: $away", full, shown.fullScreenIntent != null)
                assertEquals(listOf("Complete", "Snooze 10 min", "Snooze 1 h"), shown.actions.map { it.title.toString() })
            } finally {
                android.dismiss(reminder.notificationId)
            }
            eventually { reminder.notificationId !in android.shownIds() }
        }
    }

    /** What rings is what the alarm carries, so these check the alarms (8.9). */
    @Test fun aRepeatingTaskKeepsItsChoiceAndAMovedTaskFollowsItsList() {
        fun isFull(id: String) = settings.fullScreen.value.include(alarm(id)!!)
        val today = java.time.LocalDate.now().let { LocalDate(it.year, it.monthValue, it.dayOfMonth) }
        val daily = add("Water plants", now() + HOUR, rrule = "FREQ=DAILY", due = today)
        val moved = add("Call bank", now() + HOUR)
        val work = runBlocking { data.lists.create("Work").id }
        settings.setTaskFullScreen(task(daily)!!.seriesKey, true)
        settings.setListFullScreen(work, true)
        startProcess().receive(ReminderEvent.Daily)
        assertTrue(isFull(daily))
        assertFalse("in the Inbox, which is off", isFull(moved))

        val next = runBlocking { data.tasks.complete(daily) }.nextInstanceId!!
        eventually { alarm(next) != null }
        assertTrue(next != daily && isFull(next))

        runBlocking { data.tasks.move(moved, work) }
        eventually { isFull(moved) }
        runBlocking { data.tasks.move(moved, inbox) }
        eventually { !isFull(moved) }
    }

    /** Android drops a group's children with its summary, and Android 16 makes its own group where there's none. */
    @Test fun dismissingOneOfAGroupLeavesTheOthers() {
        allowNotifications()
        val android = AndroidReminderSystem(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        fun summaries() = manager.activeNotifications.count { it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 }
        val reminders = List(3) { PlannedReminder("ui-test-$it", "Call $it", System.currentTimeMillis(), null, null) }
        val ids = reminders.map { it.notificationId }
        try {
            reminders.forEach(android::show)
            eventually { android.shownIds() == ids.toSet() && summaries() == 1 }
            for (count in 1..3) {
                android.dismiss(ids[count - 1])
                eventually { ids[count - 1] !in android.shownIds() }
                Thread.sleep(500) // for Android to take the others, if it were going to
                assertEquals(ids.drop(count).toSet(), android.shownIds())
            }
            eventually { summaries() == 0 }
        } finally {
            manager.cancelAll()
        }
    }

    private fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @Test fun tappingAReminderOpensItsTaskOverWhateverIsOpen() {
        val first = add("Call bank", now() + HOUR)
        val second = add("Pay rent", now() + HOUR)
        val app = launch(system).also { containers += it }
        app.toOpen.value = TaskRoute(first)
        eventually { isShown("Priority") && isShown("Call bank") }
        app.toOpen.value = TaskRoute(second)
        eventually { isShown("Priority") && isShown("Pay rent") }
        compose.waitForIdle()
        assertNull(app.toOpen.value)
        compose.onNodeWithContentDescription("Back").performClick()
        eventually { isShown("Priority") && isShown("Call bank") }
    }

    @Test fun theAppSaysWhenNotificationsAreOff() {
        system.notificationsOn = false
        settings.askedToNotify = true // or the phone's own dialog would cover the app
        val id = add("Call bank", now() + HOUR)
        val app = launch(system).also { containers += it }
        app.toOpen.value = TaskRoute(id)
        eventually { compose.onAllNodes(hasText("so the reminder won’t show", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Back").performClick()
        eventually { onHome() }
        compose.onNodeWithContentDescription("Settings").performClick()
        shown("Off, so reminders don’t show").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Notifications").assertIsDisplayed()
    }
}
