package com.backlog.app.data

import com.backlog.repo.UndoSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/** A snackbar: [text], with an Undo button when there's an [undo] set (D15). */
class Message(val text: String, val undo: UndoSet? = null)

/** Snackbars waiting to be shown. The root of the UI shows them, so one outlives the screen that caused it. */
class Messages {
    private val channel = Channel<Message>(Channel.BUFFERED)
    val flow: Flow<Message> = channel.receiveAsFlow()

    fun show(message: Message) {
        channel.trySend(message)
    }
}

/**
 * Runs the repositories' writes in the app's scope, so leaving a screen never
 * cancels one halfway, and turns a failure into a snackbar.
 *
 * @param show where messages go: the snackbars' [Messages] in the app, a
 *   toast in the quick-add window (4.6), which has no snackbar and closes at once.
 */
class Writes(private val scope: CoroutineScope, private val show: (Message) -> Unit) {
    /**
     * Runs [block], which returns the write's inverse. With [done], a snackbar
     * then says so and offers Undo, unless nothing changed; without [undo] it
     * only says so (D44). The result is false if the write failed; [onFailure]
     * gets the message instead of a snackbar, for a sheet that would cover one.
     */
    fun launch(
        done: String? = null,
        undo: Boolean = true,
        onFailure: ((String) -> Unit)? = null,
        block: suspend () -> UndoSet,
    ): Deferred<Boolean> = scope.async {
        try {
            val inverse = block()
            if (done != null && !inverse.isEmpty) show(Message(done, inverse.takeIf { undo }))
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val text = "That didn’t work: ${e.message ?: e}"
            if (onFailure != null) onFailure(text) else show(Message(text))
            false
        }
    }
}
