package com.backlog.app

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.backlog.LocalData
import com.backlog.app.data.AppContainer
import com.backlog.app.remind.Channels
import com.backlog.app.sync.AndroidSyncSystem
import com.backlog.app.sync.KeystoreSecretStore
import com.backlog.app.sync.SyncController
import com.backlog.app.sync.SyncRecord
import com.backlog.app.sync.SyncSystem
import com.backlog.app.sync.SyncWorker
import com.backlog.app.widget.SmartCounts
import com.backlog.app.widget.WidgetSystem
import com.backlog.app.widget.WidgetTarget
import com.backlog.app.widget.smartCounts
import com.backlog.app.widget.widgetData
import com.backlog.model.ClearCompleted
import com.backlog.openInMemoryLocalData
import com.backlog.repo.ReminderSpec
import com.backlog.repo.TaskDraft
import com.backlog.sync.InMemorySecretStore
import com.backlog.sync.SecretStore
import com.backlog.sync.SyncEngine
import com.backlog.sync.SyncSecret
import com.backlog.sync.SyncStatus
import com.backlog.sync.SyncTransportKind
import com.backlog.sync.SyncedDevices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

private const val HOUR = 60 * 60_000L

/** Pairing, the triggers and the background sync, against a Worker in memory (4.5). */
@RunWith(AndroidJUnit4::class)
class SyncTest : AppHarness() {
    private class FakeSyncSystem(override val secrets: SecretStore = InMemorySecretStore()) : SyncSystem {
        override val deviceName = "Test phone"
        override val inForeground = MutableStateFlow(false)
        @Volatile var periodic = false
        val soon = AtomicInteger()
        @Volatile var problem: String? = null
        @Volatile var problemsShown = 0
        @Volatile var notificationsOn = true

        @Volatile var needsNetwork: Boolean? = null
        override fun syncPeriodically(needsNetwork: Boolean) {
            periodic = true
            this.needsNetwork = needsNetwork
        }
        override fun syncSoon(needsNetwork: Boolean) { soon.incrementAndGet() }
        override fun cancelWork() { periodic = false }

        /** What the folder picker answers, at once: the system's can't be driven from a test (6.3). */
        @Volatile var picked: Uri? = null
        val kept: MutableSet<Uri> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        override val folderPicker = object : ActivityResultContract<Uri?, Uri?>() {
            override fun createIntent(context: Context, input: Uri?) = Intent()
            override fun getSynchronousResult(context: Context, input: Uri?) = SynchronousResult(picked)
            override fun parseResult(resultCode: Int, intent: Intent?) = picked
        }
        override fun keepFolder(folder: Uri): Boolean = kept.add(folder).let { true }
        override fun releaseFolder(folder: Uri) { kept.remove(folder) }
        override fun folderStore(folder: Uri) = DirectoryStore(File(folder.path!!))
        override fun folderName(folder: Uri): String? = File(folder.path!!).name
        override fun watchFolder(folder: Uri, ownFolder: String, onChange: () -> Unit): AutoCloseable? = null
        override fun showProblem(text: String): Boolean {
            if (!notificationsOn) return false
            problem = text
            problemsShown++
            return true
        }
        override fun clearProblem() { problem = null }
    }

    /** Only what a test asks for: its debounce and its poll never come round by themselves. */
    private val never = SyncController.Timing(debounce = 1.hours, whileOpen = 1.hours)
    private val quick = SyncController.Timing(debounce = 50.milliseconds, whileOpen = 100.milliseconds)

    private val secret = SyncSecret.generate()
    private val worker = TestWorker(secret.authToken)
    private val system = FakeSyncSystem()
    private val reminders = FakeReminderSystem()
    private val containers = mutableListOf<AppContainer>()
    private val record get() = SyncRecord(context, SYNC)

    /** The Mac: another device with the same secret. */
    private lateinit var mac: LocalData
    private lateinit var macSync: SyncEngine

    @Before fun startWorker() {
        worker.start()
        mac = runBlocking { openInMemoryLocalData(context) { System.currentTimeMillis() + clockOffset } }
        macSync = mac.cloudflareSync(worker.url, secret, 1)
    }

    @After fun stop() {
        containers.forEach { it.scope.cancel() }
        worker.stop()
    }

    private fun link(with: SyncSecret = secret) =
        "backlog://pair?u=${URLEncoder.encode(worker.url, "UTF-8")}&k=${with.encoded}"

    /** A new process. The one before is gone. */
    private fun startProcess(timing: SyncController.Timing = never, on: SyncSystem = system, widgets: WidgetSystem? = null): AppContainer {
        containers.forEach { it.scope.cancel() }
        return container(reminders, on, timing, widgets).also { containers += it }
    }

    private fun <T> AppContainer.main(block: suspend SyncController.() -> T): T =
        runBlocking(Dispatchers.Main) { graph().sync!!.block() }

    private fun AppContainer.paired() = apply {
        main { pair(link()) }
        eventually { main { workerUrl.value } != null }
    }

    private fun AppContainer.work() = runBlocking(Dispatchers.Main) { syncInBackground() }

    private fun LocalData.add(title: String): String = runBlocking {
        tasks.create(lists.lists().first().first { it.list.isInbox }.list.id, TaskDraft(title)).id
    }

    private fun LocalData.title(id: String) = runBlocking { tasks.detail(id).first()?.task?.title }
    private fun syncMac() = runBlocking { assertTrue(macSync.sync(force = true).status is SyncStatus.Idle) }
    private fun hasDot(status: String) =
        compose.onAllNodesWithContentDescription("Sync: $status").fetchSemanticsNodes().isNotEmpty()

    private fun openSettings() {
        compose.onNodeWithContentDescription("Settings").performClick()
        shown("Sync with your Mac").performClick()
    }

    private fun paste(text: String) {
        shown("Paste a pairing link").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(text)
        compose.onNodeWithText("Pair").performClick()
    }

    // Pairing ---------------------------------------------------------------------

    @Test fun pairsWithALinkAndShowsTheMacsTasks() {
        mac.add("From the Mac")
        syncMac()
        val own = data.add("From the phone")
        system.inForeground.value = true
        show(startProcess())
        assertFalse("no dot before pairing", hasDot("Not set up") || hasDot("Up to date"))
        openSettings()
        paste(link())
        shown("Up to date").assertIsDisplayed()
        shown(worker.url).assertIsDisplayed()
        compose.onNode(hasText("Last synced at", substring = true)).assertIsDisplayed()
        assertTrue(system.periodic)
        compose.onNodeWithContentDescription("Back").performClick()
        shown("Sync with your Mac")
        compose.onNodeWithContentDescription("Back").performClick()
        eventually { hasDot("Up to date") }
        shown("Inbox").performClick()
        shown("From the Mac").assertIsDisplayed()
        shown("From the phone").assertIsDisplayed()

        syncMac()
        assertEquals("From the phone", mac.title(own))
        assertEquals(runBlocking { mac.dump() }, runBlocking { data.dump() })
        assertTrue("every value is sealed", worker.values().isNotEmpty() && worker.values().all { it.startsWith("e1.") })
    }

    @Test fun aWrongCodeOrARefusedSecretPairsNothing() {
        show(startProcess())
        openSettings()
        paste("https://example.com")
        shown("That isn’t a pairing code. On the Mac, it’s in BackLog’s Settings › Sync.").assertIsDisplayed()
        assertTrue(worker.paths().isEmpty())
        paste(link(with = SyncSecret.generate()))
        eventually { compose.onAllNodes(hasText("The Worker refused this code", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("only the test was sent", listOf("/v1/ping"), worker.paths())
        assertNull(SyncSecret.load(system.secrets))
        assertNull(record.workerUrl)
        assertFalse(system.periodic)
        // And the right one still works after that.
        paste(link())
        shown("Unpair this phone").assertIsDisplayed()
    }

    @Test fun unpairingForgetsTheSecretAndKeepsTheTasks() {
        val task = data.add("Mine")
        show(startProcess().paired())
        containers.last().main { sync() }
        openSettings()
        shown("Unpair this phone").performClick()
        shown("Unpair").performClick()
        shown("Scan the Mac’s code").assertIsDisplayed()
        gone("Unpairing…")
        assertNull(SyncSecret.load(system.secrets))
        assertNull(record.workerUrl)
        assertFalse(system.periodic)
        val sent = worker.paths().size
        data.add("After")
        assertNull(containers.last().main { sync() })
        assertFalse(containers.last().work())
        assertEquals(sent, worker.paths().size)
        assertEquals("Mine", data.title(task))
        // Pairing again sends what was missed, and doubles nothing.
        containers.last().paired().main { sync() }
        syncMac()
        assertEquals(runBlocking { mac.dump() }, runBlocking { data.dump() })
    }

    @Test fun settingsListsTheDevicesAndForgetsOne() {
        syncMac()
        show(startProcess().paired())
        containers.last().main { sync() }
        openSettings()
        shown("Devices")
        shown("This phone")
        shown("Test phone")
        compose.onNodeWithText("Forget").performClick()
        shown("Forget “${macName()}”?")
        compose.onNode(hasText("Forget") and hasAnyAncestor(isDialog())).performClick()
        eventually { containers.last().main { (devices() as SyncedDevices.Loaded).devices.size } == 1 }
        gone("Forget")
        shown("Test phone")
    }

    private fun macName() = runBlocking { (macSync.devices() as SyncedDevices.Loaded).devices.first { it.isThisDevice }.name ?: "Unnamed device" }

    @Test fun aNewProcessPicksUpThePairing() {
        startProcess().paired()
        assertEquals(worker.url, startProcess().main { workerUrl.value })

        // The secret can't be read: it says so, and pairing again mends it.
        val broken = FakeSyncSystem(object : SecretStore {
            override fun read(key: String): String = throw IllegalStateException("no key")
            override fun write(key: String, value: String) = Unit
            override fun delete(key: String) = Unit
        })
        show(startProcess(on = broken))
        openSettings()
        eventually { compose.onAllNodes(hasText("Couldn’t read the sync secret", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        paste(link())
        shown("Unpair this phone").assertIsDisplayed()

        // The secret is gone: not paired.
        assertNull(startProcess(on = FakeSyncSystem()).main { workerUrl.value })
        assertNull(record.workerUrl)
    }

    // Syncthing (6.3) -----------------------------------------------------------------

    /** A folder Syncthing would share, here one the Mac and the phone both open. */
    private fun syncFolder(name: String = "Shared tasks"): File =
        File(context.cacheDir, "synctest-${System.nanoTime()}/$name").apply { mkdirs() }

    /** The Mac, syncing through [folder]. */
    private fun macThrough(folder: File): SyncEngine = runBlocking {
        mac.selectSyncTransport(SyncTransportKind.SYNCTHING)
        mac.syncthingSync(DirectoryStore(folder), secret, 1)
    }

    private fun shown(text: String, substring: Boolean): androidx.compose.ui.test.SemanticsNodeInteraction {
        val matcher = hasText(text, substring = substring)
        eventually { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher)
    }

    private fun SyncEngine.syncOk() = runBlocking { assertTrue(sync(force = true).status is SyncStatus.Idle) }

    @Test fun aLinkWithoutAWorkerAsksForTheFolderAndSyncsThroughIt() {
        val folder = syncFolder()
        val macFolder = macThrough(folder)
        val fromMac = mac.add("From the Mac")
        macFolder.syncOk()
        val own = data.add("From the phone")
        system.picked = Uri.fromFile(folder)
        show(startProcess())
        openSettings()
        shown("If the Mac syncs through a Syncthing folder", substring = true)
        paste("backlog://pair?k=${secret.encoded}")

        shown("Unpair this phone").assertIsDisplayed()
        shown("Change folder")
        shown("Shared tasks").assertIsDisplayed()
        compose.onNode(hasText("community versions", substring = true)).assertIsDisplayed()
        assertTrue("no Worker, so no devices", !isShown("Devices"))
        assertEquals("syncthing", record.transport)
        assertEquals(Uri.fromFile(folder).toString(), record.folderUri)
        assertTrue(Uri.fromFile(folder) in system.kept)
        assertEquals(false, system.needsNetwork)
        assertEquals(secret, SyncSecret.load(system.secrets))

        containers.last().main { sync() }
        assertEquals("From the Mac", data.title(fromMac))
        macFolder.syncOk()
        assertEquals("From the phone", mac.title(own))
        assertEquals(runBlocking { mac.dump() }, runBlocking { data.dump() })
        assertTrue("the Worker heard nothing", worker.paths().isEmpty())
        assertTrue("nothing in plain text", folder.walk().filter { it.isFile }.none { "From the" in it.readText() })
    }

    @Test fun closingTheFolderPickerPairsNothing() {
        system.picked = null
        show(startProcess())
        openSettings()
        paste("backlog://pair?k=${secret.encoded}")
        shown("Scan the Mac’s code").assertIsDisplayed()
        gone("Choose the folder Syncthing shares on this phone…")
        assertNull(SyncSecret.load(system.secrets))
        assertNull(record.transport)
        assertNull(containers.last().main { transport.value })
    }

    @Test fun switchingToAFolderAndBackKeepsBothPlaces() {
        val folder = syncFolder()
        val macFolder = macThrough(folder)
        system.picked = Uri.fromFile(folder)
        show(startProcess().paired())
        openSettings()
        shown(worker.url)
        assertEquals(true, system.needsNetwork)

        shown("Syncthing folder").performClick()
        shown("Change folder")
        eventually { containers.last().main { transport.value } == SyncTransportKind.SYNCTHING }
        assertEquals(false, system.needsNetwork)
        val task = data.add("Made after switching")
        val pulls = worker.paths().size
        containers.last().main { sync() }
        assertEquals("the Worker is left alone", pulls, worker.paths().size)
        macFolder.syncOk()
        assertEquals("Made after switching", mac.title(task))
        assertEquals(worker.url, record.workerUrl)

        // And back: the Worker gets everything; the folder stays remembered.
        compose.onNodeWithText("Cloudflare Worker").performClick()
        eventually { containers.last().main { transport.value } == SyncTransportKind.CLOUDFLARE }
        gone("Change folder")
        assertEquals(true, system.needsNetwork)
        assertEquals(Uri.fromFile(folder).toString(), record.folderUri)
        containers.last().main { sync() }
        assertTrue("task/$task" in worker.rowKeys())
        assertEquals(SyncTransportKind.CLOUDFLARE, runBlocking { data.selectedSyncTransport() })
    }

    @Test fun unpairingFromAFolderGivesItBack() {
        val folder = syncFolder()
        system.picked = Uri.fromFile(folder)
        show(startProcess())
        openSettings()
        paste("backlog://pair?k=${secret.encoded}")
        shown("Unpair this phone").performClick()
        shown("Unpair").performClick()
        shown("Scan the Mac’s code").assertIsDisplayed()
        assertTrue(system.kept.isEmpty())
        assertNull(record.folderUri)
        assertNull(SyncSecret.load(system.secrets))
        assertNull(runBlocking { data.selectedSyncTransport() })
    }

    @Test fun aNewProcessPicksUpTheFolder() {
        val folder = syncFolder()
        system.picked = Uri.fromFile(folder)
        startProcess().main {
            pair("backlog://pair?k=${secret.encoded}")
            useSyncthing(Uri.fromFile(folder))
        }
        eventually { containers.last().main { setup.value } != null }
        val next = startProcess()
        assertEquals(SyncTransportKind.SYNCTHING, next.main { transport.value })
        assertEquals("Shared tasks", next.main { setup.value?.folderName })
    }

    // When it syncs -----------------------------------------------------------------

    @Test fun withTheAppOpenAnEditOnEitherSideShowsOnTheOther() {
        system.inForeground.value = true
        val phone = show(startProcess(quick).paired())
        val task = mac.add("Call bank")
        syncMac()
        shown("Inbox").performClick()
        shown("Call bank").assertIsDisplayed()
        runBlocking { data.tasks.setTitle(task, "Call the bank") }
        eventually { syncMac(); mac.title(task) == "Call the bank" }
        runBlocking { mac.tasks.complete(task) }
        syncMac()
        gone("Call the bank")
        assertNotNull(phone.main { workerUrl.value })
    }

    @Test fun openingTheAppSyncs() {
        val phone = startProcess().paired()
        val before = worker.paths().size
        system.inForeground.value = true
        eventually { worker.paths().size > before }
        phone.main { sync() } // waits for it
        val task = mac.add("While away")
        syncMac()
        system.inForeground.value = false
        Thread.sleep(200) // or the flow would merge the two, and nothing was ever closed
        system.inForeground.value = true
        eventually { data.title(task) == "While away" }
    }

    /** The process may stop as soon as the job returns, so the widgets are drawn before then (4.7). */
    @Test fun aBackgroundSyncRedrawsTheListWidgetsBeforeItReturns() {
        val widgets = FakeWidgetSystem(setOf(WidgetTarget.Today))
        val phone = startProcess(widgets = widgets).paired()
        phone.work()
        eventually { widgets.redraws.get() > 0 }
        Thread.sleep(500)
        val before = widgets.redraws.get()
        val today = runBlocking { data.dates.currentDate.first() }
        runBlocking { mac.tasks.create(mac.lists.lists().first().first { it.list.isInbox }.list.id, TaskDraft("From the Mac", dueDate = today)) }
        syncMac()

        phone.work()
        assertTrue(widgets.redraws.get() > before)
        val shown = runBlocking { data.widgetData(WidgetTarget.Today).first() }
        assertEquals(listOf("From the Mac"), shown.tasks!!.map { it.task.title })
    }

    /** 5.24: a task that arrives by sync changes the smart-lists widget's counts, drawn before the job returns. */
    @Test fun aBackgroundSyncRedrawsTheSmartListsBeforeItReturns() {
        val widgets = FakeWidgetSystem(smartLists = true)
        val phone = startProcess(widgets = widgets).paired()
        phone.work()
        eventually { widgets.smartListRedraws.get() > 0 }
        Thread.sleep(500)
        val before = widgets.smartListRedraws.get()
        val counted = runBlocking { data.smartCounts().first() }
        val today = runBlocking { data.dates.currentDate.first() }
        runBlocking { mac.tasks.create(mac.lists.lists().first().first { it.list.isInbox }.list.id, TaskDraft("From the Mac", dueDate = today)) }
        syncMac()

        phone.work()
        assertTrue(widgets.smartListRedraws.get() > before)
        assertEquals(SmartCounts(counted.today + 1, counted.planned + 1), runBlocking { data.smartCounts().first() })
    }

    @Test fun aChangeInTheBackgroundOrJustBeforeLeavingIsSentSoon() {
        val phone = startProcess().paired()
        phone.main { sync() }
        val before = system.soon.get()
        data.add("From a notification button")
        eventually { system.soon.get() > before }
        phone.work()

        system.inForeground.value = true
        phone.main { sync() }
        val settled = system.soon.get()
        system.inForeground.value = false
        compose.waitForIdle()
        assertEquals("nothing to send, so no work", settled, system.soon.get())
        system.inForeground.value = true
        phone.main { sync() }
        val task = data.add("Just before leaving")
        Thread.sleep(300)
        assertEquals("still waiting for the edits to pause", settled, system.soon.get())
        system.inForeground.value = false
        eventually { system.soon.get() > settled }
        phone.work()
        syncMac()
        assertEquals("Just before leaving", mac.title(task))
    }

    @Test fun aChangeThatCouldNotBeSentIsStillOwedOnLeaving() {
        system.inForeground.value = true
        val phone = startProcess().paired()
        phone.main { sync() }
        worker.failure = 503 to "overloaded"
        data.add("Not yet")
        Thread.sleep(300) // for the controller to hear of it
        assertTrue(phone.main { sync(force = true) }!!.status is SyncStatus.Failed)
        val before = system.soon.get()
        system.inForeground.value = false
        eventually { system.soon.get() > before }
    }

    /** A notification's Complete starts the process, writes, and may be over before anything else runs. */
    @Test fun aChangeThatStartsTheProcessCounts() {
        startProcess().paired().main { sync() }
        val before = system.soon.get()
        val phone = startProcess()
        runBlocking(Dispatchers.Main) {
            val graph = phone.graph()
            graph.data.tasks.create(graph.data.lists.lists().first().first().list.id, TaskDraft("At once"))
        }
        eventually { system.soon.get() > before }
    }

    @Test fun havingHadNoNetworkIsNoReasonToWait() {
        val phone = startProcess().paired()
        phone.main { sync() }
        val task = data.add("Offline")
        worker.failure = 503 to "overloaded"
        assertTrue(phone.main { sync() }!!.ran)
        assertFalse("the Worker is busy, so it waits", phone.main { sync() }!!.ran)
        worker.failure = null
        assertTrue(phone.main { sync(force = true) }!!.status is SyncStatus.Idle)
        syncMac()
        assertEquals("Offline", mac.title(task))

        worker.stop()
        repeat(2) { assertTrue("no connection, so it tries every time", phone.main { sync() }!!.ran) }
        assertTrue(phone.main { status.value } is SyncStatus.Failed)
    }

    // In the background ---------------------------------------------------------------

    @Test fun aBackgroundSyncSetsTheAlarmsBeforeItReturns() {
        startProcess().paired().main { sync() }
        val phone = startProcess()
        val task = mac.add("Call bank")
        val at = System.currentTimeMillis() + HOUR
        runBlocking { mac.tasks.setReminder(task, ReminderSpec.At(at)) }
        syncMac()
        assertFalse(phone.work())
        assertEquals(at, reminders.alarms["reminder:$task"]?.fireAtMillis)
        runBlocking { mac.tasks.complete(task) }
        syncMac()
        startProcess().work()
        assertTrue(reminders.alarms.isEmpty())
    }

    /**
     * A list's "Delete completed tasks" set on the Mac reaches the phone, and
     * the background sync that brings it deletes the old completed tasks
     * before it returns, so its re-plan and widget refresh follow (5.22).
     */
    @Test fun theMacsDeleteCompletedSettingSyncsAndTheBackgroundSyncSweeps() {
        clockOffset = -8 * 24 * HOUR
        val old = data.add("Old")
        runBlocking { data.tasks.complete(old) }
        clockOffset = 0
        startProcess().paired().main { sync() }
        syncMac()
        runBlocking { mac.lists.setClearCompleted(mac.lists.lists().first().first { it.list.isInbox }.list.id, ClearCompleted.WEEK) }
        syncMac()

        val phone = startProcess()
        assertFalse(phone.work())
        assertEquals(ClearCompleted.WEEK, lists().first { it.isInbox }.clearCompleted)
        assertNull(data.title(old))
    }

    @Test fun aFailureThatLastsIsToldOnce() {
        startProcess().paired().main { sync() }
        worker.failure = 401 to "unauthorized"
        startProcess().work()
        assertNull("it has only just begun", system.problem)
        clockOffset += HOUR
        system.notificationsOn = false
        startProcess().work()
        assertNull(system.problem)
        system.notificationsOn = true
        startProcess().work()
        assertTrue(system.problem!!.startsWith("The Worker refused this phone."))
        system.problem = null // swiped away
        startProcess().work()
        assertEquals(1, system.problemsShown)
        assertNull(system.problem)

        worker.failure = null
        system.problem = "still on screen"
        startProcess().work()
        assertNull("a sync that works takes it away", system.problem)
        assertNull(record.failingSince)

        // Trouble that tends to pass gets a day.
        worker.failure = 503 to "overloaded"
        assertTrue("worth trying again soon", startProcess().work())
        clockOffset += 23 * HOUR
        startProcess().work()
        assertEquals(1, system.problemsShown)
        clockOffset += HOUR
        startProcess().work()
        assertEquals(2, system.problemsShown)
    }

    // Android's own parts ---------------------------------------------------------------

    @Test fun theKeystoreSealsTheSecret() {
        val name = "test-secret"
        context.deleteSharedPreferences(name)
        fun store() = KeystoreSecretStore(context, name, "test.backlog.sync")
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        assertNull(SyncSecret.load(store()))
        secret.save(store())
        assertEquals(secret, SyncSecret.load(store()))
        val sealed = prefs.all.values.single() as String
        assertFalse(secret.encoded in sealed)
        assertFalse(secret.encoded in String(java.util.Base64.getDecoder().decode(sealed), Charsets.ISO_8859_1))

        val other = SyncSecret.generate()
        other.save(store())
        assertEquals(other, SyncSecret.load(store()))
        // What the first key sealed doesn't open with the second.
        val key = prefs.all.keys.single()
        prefs.edit().putString(key, sealed).commit()
        assertThrows(Exception::class.java) { SyncSecret.load(store()) }

        SyncSecret.forget(store())
        assertNull(SyncSecret.load(store()))
        SyncSecret.forget(store())
        assertTrue(prefs.all.isEmpty())
    }

    /** The emulator's own copy of the app isn't paired, so the work does nothing when it runs. */
    @Test fun theBackgroundWorkWaitsForTheNetworkAndEndsWithThePairing() {
        val work = WorkManager.getInstance(context)
        fun waiting(name: String) = work.getWorkInfosForUniqueWork(name).get().filter { !it.state.isFinished }
        try {
            SyncWorker.periodically(context, needsNetwork = true)
            val first = waiting("sync-periodic").single()
            assertEquals(NetworkType.CONNECTED, first.constraints.requiredNetworkType)
            assertEquals(15 * 60_000L, first.periodicityInfo!!.repeatIntervalMillis)
            SyncWorker.periodically(context, needsNetwork = true)
            assertEquals("one already there is kept", first.id, waiting("sync-periodic").single().id)
            // A Syncthing folder needs no network (6.3): the same work, updated.
            SyncWorker.periodically(context, needsNetwork = false)
            val updated = waiting("sync-periodic").single()
            assertEquals(first.id, updated.id)
            assertEquals(NetworkType.NOT_REQUIRED, updated.constraints.requiredNetworkType)
            SyncWorker.soon(context, needsNetwork = true)
            eventually { work.getWorkInfosForUniqueWork("sync-soon").get().single().state == WorkInfo.State.SUCCEEDED }
        } finally {
            SyncWorker.cancel(context)
        }
        eventually { waiting("sync-periodic").isEmpty() }
    }

    @Test fun theProblemIsAQuietNotification() {
        if (Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val android = runBlocking(Dispatchers.Main) { AndroidSyncSystem(context) }
        val manager = context.getSystemService(NotificationManager::class.java)
        fun shown() = manager.activeNotifications.singleOrNull { it.tag == "sync-problem" }?.notification
        assertTrue(android.deviceName.isNotBlank())
        assertTrue(android.showProblem("The Worker refused this phone."))
        eventually { shown() != null }
        assertEquals("BackLog isn’t syncing", shown()!!.extras.getString("android.title"))
        assertEquals(Channels.SYNC_PROBLEMS, shown()!!.channelId)
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(Channels.SYNC_PROBLEMS).importance)
        android.clearProblem()
        eventually { shown() == null }
    }
}
