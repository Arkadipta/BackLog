package com.backlog.app

import android.content.Intent
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.backlog.app.capture.CaptureRequest
import com.backlog.app.capture.QuickAddActivity
import com.backlog.app.capture.QuickAddWindow
import com.backlog.app.capture.SharedText
import com.backlog.app.data.AppContainer
import com.backlog.app.data.Writes
import com.backlog.app.ui.quickadd.QuickAddDefaults
import com.backlog.app.ui.quickadd.QuickAddModel
import com.backlog.model.Priority
import com.backlog.model.TaskDetail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The quick-add window (4.6), on Wed 25 Nov 2026 at 10:30, as in `QuickAddTest`. */
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class QuickAddWindowTest : AppHarness() {
    private fun millis(local: String) = LocalDateTime.parse(local).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

    @Before fun setTheClock() {
        clockOffset = millis("2026-11-25T10:30") - System.currentTimeMillis()
        runBlocking { data.dates.timeChanged() }
    }

    private var saved = 0
    private var closed = 0
    private var listened = 0
    private var model: QuickAddModel? = null

    /** One window: a new one is a new activity, so it composes afresh. */
    private class Window(
        val container: AppContainer,
        val defaults: QuickAddDefaults,
        val canListen: Boolean,
        val onReady: (QuickAddModel) -> Unit,
    )

    private val window = mutableStateOf<Window?>(null)
    private var contentSet = false

    /** The window as the activity shows it. [onReady] does what the activity does on a fresh start. */
    private fun showWindow(
        container: AppContainer = container(),
        defaults: QuickAddDefaults = QuickAddDefaults(),
        canListen: Boolean = false,
        onReady: (QuickAddModel) -> Unit = { it.willShow() },
    ) {
        model = null
        compose.runOnIdle { window.value = Window(container, defaults, canListen, onReady) }
        if (!contentSet) {
            contentSet = true
            compose.setContent {
                InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                    val w = window.value ?: return@InterceptPlatformTextInput
                    key(w) {
                        QuickAddWindow(
                            container = w.container,
                            defaults = w.defaults,
                            canListen = w.canListen,
                            onReady = {
                                model = it
                                w.onReady(it)
                            },
                            onListen = { listened++ },
                            onSaved = { saved++ },
                            // As the activity's close().
                            onClose = {
                                model?.dismiss()
                                closed++
                            },
                        )
                    }
                }
            }
        }
        eventually { model != null && isShown("Add") }
    }

    private val field: SemanticsNodeInteraction get() = compose.onNode(hasSetTextAction())
    private fun text() = field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)!!.text

    private fun tasks(): List<TaskDetail> = runBlocking {
        data.tasks.allTasks().first().filter { !it.isSubtask }.map { data.tasks.detail(it.id).first()!! }
    }

    private fun task(title: String): TaskDetail {
        eventually { tasks().any { it.task.title == title } }
        return tasks().single { it.task.title == title }
    }

    @Test fun enterSavesTheTaskAndCloses() {
        showWindow()
        field.performTextInput("Call bank tomorrow !high")
        field.performImeAction()
        eventually { saved == 1 }
        with(task("Call bank").task) {
            assertEquals(LocalDate(2026, 11, 26), dueDate)
            assertEquals(Priority.HIGH, priority)
            assertEquals(lists().first { it.isInbox }.id, listId)
        }
        assertEquals(0, closed)
    }

    @Test fun enterInAnEmptyFieldOnlyCloses() {
        showWindow()
        field.performImeAction()
        eventually { closed == 1 }
        assertEquals(0, saved)
        assertTrue(tasks().isEmpty())
    }

    @Test fun aTapOutsideTheCardClosesAndTheTextWaitsAMinute() {
        val container = container()
        showWindow(container)
        field.performTextInput("Half a thought")
        // The dim above the card.
        compose.onRoot().performTouchInput { click(center.copy(y = 40.dp.toPx())) }
        eventually { closed == 1 }
        assertTrue(tasks().isEmpty())

        // A new window, as a new activity: the text is still there.
        showWindow(container)
        assertEquals("Half a thought", text())

        // Closed again, and opened after the minute: it's gone.
        compose.onRoot().performTouchInput { click(center.copy(y = 40.dp.toPx())) }
        eventually { closed == 2 }
        clockOffset += 61_000
        showWindow(container)
        assertEquals("", text())
    }

    @Test fun aSharedLinkGoesInTheNotesAndTheTitleStaysPlainText() {
        val work = runBlocking { data.lists.create("Work").id }
        // Read as quick-add, the title would set a date, a priority and a context.
        val headline = "Agenda for today !! @home"
        showWindow(onReady = {
            it.willShow()
            it.prefill(headline, "https://a.example/agenda")
        })
        shown("https://a.example/agenda")
        // What's typed after it is quick-add.
        field.performTextInput(" +work")
        field.performImeAction()
        eventually { saved == 1 }
        with(task(headline)) {
            assertEquals(work, task.listId)
            assertNull(task.dueDate)
            assertEquals(Priority.NONE, task.priority)
            assertTrue(contexts.isEmpty())
            assertEquals("https://a.example/agenda", task.notesMd)
        }
    }

    @Test fun sharedNotesFollowTypedOnesAndCanBeLeftOut() {
        showWindow(onReady = { it.prefill("Read this", "https://a.example/x") })
        field.performTextInput(" // for the trip")
        field.performImeAction()
        eventually { saved == 1 }
        assertEquals("for the trip\n\nhttps://a.example/x", task("Read this").task.notesMd)

        saved = 0
        showWindow(onReady = { it.prefill("Read that", "https://a.example/y") })
        compose.onNodeWithContentDescription("Leave out the notes").performClick()
        gone("https://a.example/y")
        field.performImeAction()
        eventually { saved == 1 }
        assertNull(task("Read that").task.notesMd)
    }

    @Test fun whatSpeechInputHeardIsReadAsQuickAdd() {
        showWindow(canListen = true)
        compose.onNodeWithContentDescription("Speak").performClick()
        assertEquals(1, listened)
        compose.runOnUiThread { model!!.insert("Call mom tomorrow") }
        shown("Tomorrow")
        // Speech again, after typed text: a space between them.
        compose.runOnUiThread { model!!.insert("high priority !high") }
        assertEquals("Call mom tomorrow high priority !high", text())
        field.performImeAction()
        eventually { saved == 1 }
        with(task("Call mom high priority").task) {
            assertEquals(LocalDate(2026, 11, 26), dueDate)
            assertEquals(Priority.HIGH, priority)
        }
    }

    @Test fun theMicShowsOnlyWithSpeechInput() {
        showWindow(canListen = false)
        assertTrue(compose.onAllNodesWithContentDescription("Speak").fetchSemanticsNodes().isEmpty())
    }

    @Test fun aListPresetFilesThereUnlessTheTextSaysOtherwise() {
        val (work, home) = runBlocking { data.lists.create("Work").id to data.lists.create("Home").id }
        showWindow(defaults = QuickAddDefaults(listId = work))
        field.performTextInput("Send report")
        field.performImeAction()
        eventually { saved == 1 }
        assertEquals(work, task("Send report").task.listId)

        field.performTextInput("Fix tap +home")
        field.performImeAction()
        eventually { saved == 2 }
        assertEquals(home, task("Fix tap").task.listId)
    }

    @Test fun anUnknownListFilesInTheDefaultListAndSaysSo() {
        val messages = mutableListOf<String>()
        val graph = runBlocking(Dispatchers.Main) { container().graph() }
        val model = QuickAddModel(graph, writes = Writes(graph.scope) { messages += it.text })
        runBlocking(Dispatchers.Main) {
            model.edit(TextFieldValue("Buy milk +nowhere"))
            assertTrue(model.save())
        }
        assertEquals(lists().first { it.isInbox }.id, task("Buy milk").task.listId)
        assertEquals(listOf("Added “Buy milk” to Inbox. No list starts with “nowhere”"), messages)
    }

    @Test fun theWindowReadsWhatItWasOpenedWith() {
        val share = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "A page")
            .putExtra(Intent.EXTRA_TEXT, "https://a.example/page")
        assertEquals(CaptureRequest(QuickAddDefaults(), voice = false, SharedText("A page", "https://a.example/page")), CaptureRequest.from(share))

        val bar = QuickAddActivity.intent(context, listId = "L1", voice = true)
        assertEquals(CaptureRequest(QuickAddDefaults(listId = "L1"), voice = true, shared = null), CaptureRequest.from(bar))
        assertEquals(QuickAddActivity.ACTION_NEW_TASK, bar.action)
    }
}
