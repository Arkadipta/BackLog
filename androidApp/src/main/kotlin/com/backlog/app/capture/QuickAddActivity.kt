package com.backlog.app.capture

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import com.backlog.app.appContainer
import com.backlog.app.ui.quickadd.QuickAddDefaults
import com.backlog.app.ui.quickadd.QuickAddModel

/**
 * The quick-add window (spec, Android app › Widgets): a small see-through
 * window over whatever was on screen, with the field focused and the keyboard
 * up. Enter saves and closes, and the app itself never shows.
 *
 * The widgets, the "New task" shortcut, the Quick Settings tile and the share
 * sheet open it. It has its own task, out of Recents, so the app's screens
 * don't come forward behind it. Leaving it any way but for speech input closes
 * it; unsaved text waits a minute, as the sheet's does.
 *
 * Cold start stays lean: the Application makes only the container, and the
 * database opens when this asks for it, while the window draws.
 */
class QuickAddActivity : ComponentActivity() {
    /** The window's model, once the database is open. */
    private var model: QuickAddModel? = null

    /** Speech input is in front. Leaving for it isn't leaving. */
    private var listening = false

    /** What speech input heard before the model was ready. */
    private var heard: String? = null

    /** Whether there's speech input to offer: the window shows the mic only then. */
    val canListen = mutableStateOf(false)

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        listening = false
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return@registerForActivityResult
        model?.insert(text) ?: run { heard = text }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val started = SystemClock.elapsedRealtime()
        super.onCreate(savedInstanceState)
        listening = savedInstanceState?.getBoolean(LISTENING) ?: false
        enableEdgeToEdge()
        val container = appContainer
        fullyDrawnReporter.addOnReportDrawnListener(container::screenDrawn)
        container.open(forScreen = true)
        canListen.value = packageManager.queryIntentActivities(speechIntent(), 0).isNotEmpty()
        val request = CaptureRequest.from(intent)
        // A recreated window keeps its model's text; only a new start brings what it was opened with.
        val fresh = savedInstanceState == null
        setContent {
            QuickAddWindow(
                container = container,
                defaults = request.defaults,
                canListen = canListen.value,
                onReady = { ready ->
                    model = ready
                    if (fresh) {
                        ready.willShow()
                        request.shared?.let { ready.prefill(it.title, it.notes) }
                        if (request.voice && canListen.value) listen()
                    }
                    heard?.let(ready::insert)
                    heard = null
                    Log.i(TAG, "ready ${SystemClock.elapsedRealtime() - started} ms after onCreate")
                },
                onListen = ::listen,
                onSaved = {
                    Log.i(TAG, "saved ${SystemClock.elapsedRealtime() - started} ms after onCreate")
                    finish()
                },
                onClose = ::close,
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(LISTENING, listening)
    }

    override fun onStop() {
        super.onStop()
        // Home, Recents, the screen going off, another app: the window has done its job.
        if (!listening && !isChangingConfigurations) close()
    }

    /** Closes without saving; the text is kept a minute. */
    private fun close() {
        model?.dismiss()
        if (!isFinishing) finish()
    }

    private fun listen() {
        if (listening) return
        listening = true
        try {
            speech.launch(speechIntent())
        } catch (_: ActivityNotFoundException) {
            listening = false
            canListen.value = false
        }
    }

    private fun speechIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say the task")

    companion object {
        private const val TAG = "QuickAdd"
        private const val LISTENING = "listening"

        /** Files the task in this list unless the text names another: a list widget's `+`. */
        const val EXTRA_LIST_ID = "com.backlog.app.extra.LIST_ID"

        /** Due today unless the text gives a date: the Today widget's `+`. */
        const val EXTRA_DUE_TODAY = "com.backlog.app.extra.DUE_TODAY"

        /** Starts speech input as the window opens: the bar widget's mic. */
        const val EXTRA_VOICE = "com.backlog.app.extra.VOICE"

        /** The shortcut's and the tile's action. Any start without a share opens an empty window. */
        const val ACTION_NEW_TASK = "com.backlog.app.action.NEW_TASK"

        fun intent(context: Context, listId: String? = null, voice: Boolean = false, dueToday: Boolean = false): Intent =
            Intent(context, QuickAddActivity::class.java)
                .setAction(ACTION_NEW_TASK)
                .apply { if (listId != null) putExtra(EXTRA_LIST_ID, listId) }
                .apply { if (dueToday) putExtra(EXTRA_DUE_TODAY, true) }
                .apply { if (voice) putExtra(EXTRA_VOICE, true) }
    }
}

/** What the window was opened with. */
internal data class CaptureRequest(
    val defaults: QuickAddDefaults,
    val voice: Boolean,
    /** From the share sheet. */
    val shared: SharedText?,
) {
    companion object {
        fun from(intent: Intent): CaptureRequest {
            val shared = if (intent.action == Intent.ACTION_SEND) {
                SharedText.from(
                    intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: intent.getStringExtra(Intent.EXTRA_TITLE),
                    intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
                )
            } else {
                null
            }
            return CaptureRequest(
                defaults = QuickAddDefaults(
                    listId = intent.getStringExtra(QuickAddActivity.EXTRA_LIST_ID),
                    dueToday = intent.getBooleanExtra(QuickAddActivity.EXTRA_DUE_TODAY, false),
                ),
                voice = intent.getBooleanExtra(QuickAddActivity.EXTRA_VOICE, false),
                shared = shared,
            )
        }
    }
}
