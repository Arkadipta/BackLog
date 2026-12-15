package com.backlog.app.ui.quickadd

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.backlog.app.data.AppGraph
import com.backlog.app.data.AppSettings
import com.backlog.app.data.Writes
import com.backlog.app.ui.lists.nextListColor
import com.backlog.app.ui.tasks.quoted
import com.backlog.model.TaskList
import com.backlog.model.TextSpan
import com.backlog.parse.ListMatch
import com.backlog.parse.LiteralRanges
import com.backlog.parse.ParseResult
import com.backlog.parse.QuickAddHints
import com.backlog.parse.QuickAddParser
import com.backlog.repo.UndoSet
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/** What the field supplies when the text doesn't say. Typed tokens win. */
data class QuickAddDefaults(
    /** A list's own screen files into it. Null is Settings' default list. */
    val listId: String? = null,
    /** Today and Planned: due today unless a date is typed. */
    val dueToday: Boolean = false,
    /** The calendar: due on its selected day unless a date is typed (5.2). Wins over [dueToday]. */
    val dueDate: LocalDate? = null,
    /** A context's screen: the task gets this context too. */
    val contextId: String? = null,
)

/**
 * The screen behind the add sheet, and which new tasks it shows. A typed
 * `+name` or date can send a task where the screen doesn't show it; saving
 * then says where it went (D44).
 */
sealed interface QuickAddScreen {
    /** Whether a task saved to [listId], due on [dueDate], shows here when it's [today]. */
    fun shows(listId: String, dueDate: LocalDate?, today: LocalDate): Boolean

    /** The due day decides what this screen shows, so the message says it. */
    val showsByDate: Boolean get() = false

    /** Home shows tiles and lists, not tasks. */
    data object Home : QuickAddScreen {
        override fun shows(listId: String, dueDate: LocalDate?, today: LocalDate) = false
    }

    data class OfList(val id: String) : QuickAddScreen {
        override fun shows(listId: String, dueDate: LocalDate?, today: LocalDate) = listId == id
    }

    /** A context's screen gives every task it adds its context. */
    data object OfContext : QuickAddScreen {
        override fun shows(listId: String, dueDate: LocalDate?, today: LocalDate) = true
    }

    /** Overdue and today (D10). */
    data object Today : QuickAddScreen {
        override val showsByDate get() = true
        override fun shows(listId: String, dueDate: LocalDate?, today: LocalDate) = dueDate != null && dueDate <= today
    }

    data object Planned : QuickAddScreen {
        override fun shows(listId: String, dueDate: LocalDate?, today: LocalDate) = dueDate != null
    }

    /** The month grid around [selected]. */
    data class Calendar(val selected: LocalDate) : QuickAddScreen {
        override val showsByDate get() = true
        override fun shows(listId: String, dueDate: LocalDate?, today: LocalDate) =
            dueDate != null && dueDate.year == selected.year && dueDate.month == selected.month
    }
}

/**
 * The quick-add field's text and what it means (spec, Quick-add syntax),
 * wherever the field is: the sheet now, the widget's window in 4.6. The shared
 * parser reads the text on every change, and its tokens become chips.
 * Backspace at the end of one turns it back into title text.
 *
 * [follow] keeps the lists and contexts current while the field shows.
 *
 * @param now the time, for how long text left without saving is kept.
 * @param writes how saving writes, and where it says so: the app's snackbar,
 *   unless the window (4.6) gives its own.
 */
class QuickAddModel(
    private val graph: AppGraph,
    defaults: QuickAddDefaults = QuickAddDefaults(),
    private val now: () -> Long = graph.data::nowMillis,
    private val writes: Writes = graph.writes,
) {
    /** What the text doesn't say. A screen whose defaults change, such as the calendar's selected day, updates it. */
    var defaults by mutableStateOf(defaults)

    /**
     * The screen behind the sheet. Null is the quick-add window (4.6), which
     * closes as it saves, so it always says where the task went.
     */
    var screen: QuickAddScreen? = null

    /** How a message says a due day: "Fri 27 Nov". */
    var dayLabel: (LocalDate) -> String = LocalDate::toString

    var value by mutableStateOf(TextFieldValue())
        private set

    /**
     * Notes that come with the text but aren't in it: a shared link (4.6).
     * Saving puts them after any notes typed after `//`.
     */
    var attachedNotes by mutableStateOf<String?>(null)
        private set

    /** Parts of the text that are plain title text, whatever they look like. */
    private var literalRanges by mutableStateOf(emptyList<TextSpan>())

    /** Why the last save didn't happen. */
    var problem by mutableStateOf<String?>(null)
        private set
    var isSaving by mutableStateOf(false)
        private set

    /** The empty field's example; another one each time the field opens. */
    var hint by mutableStateOf(QuickAddHints.examples[0])
        private set

    var lists by mutableStateOf(emptyList<TaskList>())
        private set
    private var contextNames by mutableStateOf(emptyList<String>())

    /** The shared core's date, for the chips' wording (D10). Null until it's read. */
    var today by mutableStateOf<LocalDate?>(null)
        private set
    private var keptUntil: Long? = null

    /** Runs while the field shows. */
    suspend fun follow(): Unit = coroutineScope {
        launch { graph.data.lists.lists().collect { all -> lists = all.map { it.list } } }
        launch { graph.data.contexts.names().collect { contextNames = it } }
        launch { graph.data.dates.currentDate.collect { today = it } }
    }

    // Reading the text -----------------------------------------------------------

    private fun parse(
        text: String,
        literal: List<TextSpan>,
        lists: List<TaskList> = this.lists,
        contexts: List<String> = contextNames,
    ): ParseResult =
        QuickAddParser.parse(text, graph.data.quickAddContext(graph.settings.dateOrder.value, lists.map { it.name }, contexts, literal))

    /** What the text means now. */
    val result: ParseResult by derivedStateOf {
        // The meaning of "fri" changes at midnight.
        today
        parse(value.text, literalRanges)
    }

    /** Where the task would go if it were saved now: `+name`, else the fallback. */
    val destination: TaskList? by derivedStateOf { destination(result, lists) }

    private fun destination(result: ParseResult, lists: List<TaskList>): TaskList? {
        val found = (result.list as? ListMatch.Found)?.name
        return lists.firstOrNull { it.name == found }
            ?: lists.firstOrNull { it.id == defaults.listId }
            ?: AppSettings.defaultList(graph.settings.defaultListId.value, lists)
    }

    /** The name after `+` when no list starts with it. */
    val unknownListName: String? get() = (result.list as? ListMatch.Unknown)?.name

    /** Existing contexts the `@word` at the caret could be. Typing on ignores them, since contexts match exactly (D31). */
    val suggestions: List<String> by derivedStateOf { contextWord?.suggestions(contextNames).orEmpty() }

    private val contextWord: ContextWord?
        get() = value.selection.takeIf { it.collapsed }?.let { ContextWord.at(it.start, value.text) }

    // Editing --------------------------------------------------------------------

    /** The field's text or caret changed. */
    fun edit(new: TextFieldValue) {
        val old = value
        if (new.text == old.text) {
            value = new
            return
        }
        val change = TextChange.between(old, new)
        if (change.isBackspace(old) && revertChip(change.end)) {
            // The key turned the chip into text and deletes nothing. Without
            // the composing region, the keyboard starts again from this text.
            value = TextFieldValue(old.text, old.selection)
            return
        }
        replace(new, change)
    }

    private fun replace(new: TextFieldValue, change: TextChange) {
        literalRanges = LiteralRanges.edited(literalRanges, change.start, change.end, change.length, new.text)
        value = new
        problem = null
    }

    /** One character, deleted from behind the caret. A whole word swiped away isn't. */
    private fun TextChange.isBackspace(old: TextFieldValue): Boolean =
        length == 0 && old.selection.collapsed && old.selection.start == end && old.text.codePointCount(start, end) == 1

    /**
     * Turns the chip that ends at [offset] back into plain title text (spec:
     * "a one-key fix for a wrong guess"). False when there's none, so the key
     * deletes. Only a change to the parse counts: a sub-task line turned back
     * is read as notes ending at the same place, and a second Backspace there
     * must delete.
     */
    private fun revertChip(offset: Int): Boolean {
        val before = result
        val token = before.tokens.lastOrNull { it.range.end == offset } ?: return false
        if (token.range in literalRanges) return false
        val literal = literalRanges + token.range
        if (parse(value.text, literal) == before) return false
        literalRanges = literal
        problem = null
        return true
    }

    /**
     * Puts [text] where the caret is, in place of any selection, with a space
     * on either side where it would touch a word: what speech input heard.
     * Unlike shared text, it's read as quick-add, so "tomorrow" sets the date.
     */
    fun insert(text: String) {
        val words = text.trim()
        if (words.isEmpty()) return
        val old = value.text
        val start = value.selection.min
        val end = value.selection.max
        val before = if (start > 0 && !old[start - 1].isWhitespace()) " " else ""
        val after = if (end < old.length && !old[end].isWhitespace()) " " else ""
        val inserted = before + words + after
        replace(
            TextFieldValue(old.replaceRange(start, end, inserted), TextRange(start + inserted.length)),
            TextChange(start, end, inserted.length),
        )
    }

    /**
     * Starts afresh with [title] and [notes], from what another app shared
     * (4.6). The title is plain text, so a headline's "today" or "+1" stays in
     * it; what's typed after it is read as quick-add. Each word is plain on
     * its own, so typing on one lets only that one be read (D45).
     */
    fun prefill(title: String, notes: String?) {
        value = TextFieldValue(title, TextRange(title.length))
        literalRanges = LiteralRanges.words(title)
        attachedNotes = notes
        problem = null
        keptUntil = null
    }

    /** Takes the shared notes off the task. */
    fun removeAttachedNotes() {
        attachedNotes = null
    }

    /** Finishes the `@word` at the caret as the context [name]. */
    fun accept(name: String) {
        val word = contextWord ?: return
        val text = value.text
        // A space after it, so typing goes on with the next word.
        val token = contextToken(name) + if (text.getOrNull(word.end)?.isWhitespace() == true) "" else " "
        val caret = word.start + token.length
        replace(
            TextFieldValue(text.replaceRange(word.start, word.end, token), TextRange(caret)),
            TextChange(word.start, word.end, token.length),
        )
    }

    // Opening and closing ----------------------------------------------------------

    /** The field is opening. Text left without saving more than a minute ago is gone. */
    fun willShow() {
        keptUntil?.let { if (now() >= it) clear() }
        keptUntil = null
        problem = null
        val others = QuickAddHints.examples - hint
        hint = others.random()
    }

    /** Closed without saving. The text waits a minute, in case it was an accident (spec, Quick-add panel keys). */
    fun dismiss() {
        keptUntil = if (value.text.isEmpty()) null else now() + KEEP_TEXT_MILLIS
    }

    private fun clear() {
        value = TextFieldValue()
        literalRanges = emptyList()
        attachedNotes = null
    }

    // Saving ---------------------------------------------------------------------

    /**
     * Saves the task and clears the field. The new row is there to see, so
     * there's no Undo (D44): only when the [screen] behind doesn't show it, or
     * a `+name` matched no list, does a message say where it went. False when
     * nothing was saved, and [problem] then says why.
     */
    suspend fun save(): Boolean {
        if (isSaving) return false
        val typed = value.text
        isSaving = true
        try {
            // Read afresh: a list made a moment ago, or a field saved as soon as it opened, must count.
            val lists = graph.data.lists.lists().first().map { it.list }
            val parsed = parse(typed, literalRanges, lists, graph.data.contexts.names().first())
            val attached = attachedNotes
            val result = if (attached == null) parsed else parsed.copy(notes = listOfNotNull(parsed.notes, attached).joinToString("\n\n"))
            val title = result.title.trim()
            if (title.isEmpty()) {
                problem = "Type a title too. Everything here reads as dates, lists or other details."
                return false
            }
            val list = destination(result, lists)
            val today = graph.data.dates.currentDate.first()
            val fallbackDue = defaults.dueDate ?: if (defaults.dueToday) today else null
            val saved = writes.launch(
                done = message(title, result, list, result.dueDate ?: fallbackDue, today),
                undo = false,
                onFailure = { problem = it },
            ) {
                val created = graph.data.tasks.createFromQuickAdd(result, list?.id, fallbackDue)
                // The context may have gone since its screen showed; then the task has only what was typed.
                val attached = defaults.contextId?.let { id ->
                    try {
                        graph.data.contexts.attach(created.id, id)
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                }
                (attached ?: UndoSet.EMPTY).then(created.undo)
            }.await()
            // Typing that landed during the save stays.
            if (saved && value.text == typed) clear()
            return saved
        } finally {
            isSaving = false
        }
    }

    /** What saving says, or null when the screen behind shows the new task as it was typed (D44). */
    private fun message(title: String, result: ParseResult, list: TaskList?, dueDate: LocalDate?, today: LocalDate): String? {
        // An unknown `+name` files the task in the fallback list. Saying so is
        // the flag the spec asks of the widget, where no chip is left to see.
        val unknown = (result.list as? ListMatch.Unknown)?.name
        val screen = screen
        val shown = screen != null && list != null && screen.shows(list.id, dueDate, today)
        if (shown && unknown == null) return null
        val due = if (screen?.showsByDate == true && !shown && dueDate != null) ", due ${dayLabel(dueDate)}" else ""
        return "Added ${quoted(title)}" + (if (list == null) "" else " to ${list.name}") + due +
            (if (unknown == null) "" else ". No list starts with ${quoted(unknown)}")
    }

    /**
     * What "Create list" names it: as typed, with a capital first letter if it
     * was all lower case. `+name` ignores case, so the text still matches it.
     */
    val proposedListName: String?
        get() = unknownListName?.let { if (it == it.lowercase()) it.replaceFirstChar(Char::uppercase) else it }

    /** Takes the "Create list" offer: the list gets a colour no other uses. */
    fun createList() {
        val name = proposedListName ?: return
        writes.launch(onFailure = { problem = it }) { graph.data.lists.create(name, nextListColor(lists)).undo }
    }

    private companion object {
        const val KEEP_TEXT_MILLIS = 60_000L
    }
}
