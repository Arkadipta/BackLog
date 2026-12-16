package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.db.toModel
import com.backlog.db.minutesToLocalTimeOrNull
import com.backlog.db.parseLocalDateOrNull
import com.backlog.db.toMinutes
import com.backlog.model.Checklist
import com.backlog.model.ClearCompleted
import com.backlog.model.ListContents
import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.model.SearchHit
import com.backlog.model.StatusCategory
import com.backlog.model.TaskDetail
import com.backlog.model.TaskItem
import com.backlog.order.FractionalIndex
import com.backlog.parse.ListMatch
import com.backlog.parse.ParseResult
import com.backlog.parse.QuickAddReminder
import com.backlog.sync.FieldEdit
import com.backlog.sync.StatusIds
import com.backlog.sync.TagIds
import com.backlog.sync.FieldValue
import com.backlog.time.timeZoneOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import com.backlog.recur.RepeatRule
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import com.backlog.db.sql.Task as TaskRow

/**
 * Writes to tasks and sub-tasks. Each write is one transaction, enforces the
 * integrity rules (spec, Data model) and returns its inverse (D15):
 * - Tasks nest two levels deep at most, and a sub-task is always in its
 *   parent's list.
 * - Sub-tasks have no notes, repeat rule, contexts, fields or sub-tasks of
 *   their own (contexts are in [ContextRepository]).
 * - Deleting a task tombstones its sub-tasks; moving it to another list takes
 *   them along, in the same batch.
 *
 * - Completing a recurring task creates its next instance (1.6).
 * - A task's status (D33) and `completed_at` agree, and every write that
 *   changes one writes both ([WriteScope.commit]). Entering a closed status
 *   is completing; leaving one is reopening.
 *
 * The Flows emit after every write or sync that changes what they show
 * (1.5).
 */
class TaskRepository internal constructor(private val store: Store) {
    private val views get() = store.db.queries.viewQueries

    /**
     * A list's open tasks, then its Completed group, each with sub-task
     * progress, in the list's order, with each task's times for sorting
     * ([ListContents.sorted], D46). Emits null while the list doesn't exist
     * or is deleted.
     */
    fun listContents(listId: String): Flow<ListContents?> = store.observe(*Tables.ROWS) {
        val list = views.liveListById(listId).executeAsOneOrNull()?.toModel() ?: return@observe null
        val progress = progressMap(
            views.progressOfList(listId).executeAsList().map { Triple(it.parent_id, it.total, it.done) },
        )
        val tags = Tags.of(views.tagsOfList(listId, ::TagRow).executeAsList())
        val statuses = StatusBook.load(store.db.queries.statusQueries)
        val rows = views.topLevelOfList(listId).executeAsList()
        val times = SortTimes.of(
            rows.map { it.id },
            views.sortStampsOfList(listId) { taskId, kind, hlc -> Triple(taskId, kind, hlc) }.executeAsList(),
        )
        val (completed, open) = rows.summaries(progress, tags, statuses).partition { it.task.isCompleted }
        ListContents(list, open, completed, statuses.setOf(listId), times)
    }

    /** A task's live sub-tasks in order, with done/total. */
    fun checklist(parentId: String): Flow<Checklist> = store.observe(Tables.TASK) {
        Checklist(views.childrenOf(parentId).executeAsList().map { it.toModel() })
    }

    /** One task with its list, parent and sub-tasks. Emits null while it doesn't exist or is deleted. */
    fun detail(taskId: String): Flow<TaskDetail?> = store.observe(*Tables.ROWS) {
        val row = views.liveTaskById(taskId).executeAsOneOrNull() ?: return@observe null
        val task = row.toModel()
        val tags = if (task.isSubtask) Tags.NONE else Tags.of(views.tagsOfTask(taskId, ::TagRow).executeAsList())
        val statuses = StatusBook.load(store.db.queries.statusQueries)
        TaskDetail(
            task = task,
            list = views.liveListById(task.listId).executeAsOneOrNull()?.toModel(),
            parent = task.parentId?.let { views.liveTaskById(it).executeAsOneOrNull()?.toModel() },
            checklist = Checklist(
                if (task.isSubtask) emptyList() else views.childrenOf(taskId).executeAsList().map { it.toModel() },
            ),
            contexts = tags.contextsOf(taskId),
            fields = tags.fieldsOf(taskId),
            status = statuses.effective(row),
            statuses = if (task.isSubtask) emptyList() else statuses.setOf(task.listId),
        )
    }

    /**
     * Every live task and sub-task, open ones first, then in the sidebar's
     * list order and each list's own order. Sub-tasks aren't grouped under
     * their parents. For the Mac command palette's fuzzy search by title
     * (2.4), which ranks them itself.
     */
    fun allTasks(): Flow<List<TaskItem>> = store.observe(Tables.LIST, Tables.TASK) {
        views.liveTasksInLiveLists().executeAsList().map { it.toModel() }
    }

    /**
     * Searches every live task and sub-task, in all lists. Each word of
     * [text] must match a word in the title or the notes as a prefix
     * (`gro` finds "groceries"), ignoring case and diacritics. Open tasks come
     * first, then title matches, then tasks with more matches, then newer
     * ones. At most 100 hits. Blank text emits an empty list.
     */
    fun search(text: String): Flow<List<SearchHit>> {
        val match = SearchQuery.matchExpression(text) ?: return flowOf(emptyList())
        return store.observe(Tables.TASK) {
            rank(
                views.searchMatches(match) { local_id, id, list_id, parent_id, title, notes_md, priority, due_date,
                    due_time, time_zone, reminder_at, reminder_offset_min, rrule, repeat_from, series_id,
                    completed_at, sort_key, updated_at, deleted_at, snoozed_until, status_id, hits, notes_snippet ->
                    SearchMatch(
                        TaskRow(
                            local_id, id, list_id, parent_id, title, notes_md, priority, due_date, due_time,
                            time_zone, reminder_at, reminder_offset_min, rrule, repeat_from, series_id,
                            completed_at, sort_key, updated_at, deleted_at, snoozed_until, status_id,
                        ),
                        hits,
                        notes_snippet,
                    )
                }.executeAsList(),
            )
        }
    }

    /** Creates a top-level task at the end of the list. */
    @Throws(Exception::class)
    suspend fun create(listId: String, draft: TaskDraft): Created = store.write {
        liveList(listId)
        val id = store.newId()
        Created(id, commit(newTask(id, listId, draft)))
    }

    /**
     * Creates the task a quick-add describes (spec, Quick-add syntax), with
     * its sub-tasks in order, contexts and fields, as one write whose
     * [UndoSet] tombstones them all.
     *
     * Each `@name` attaches the live context with that name, ignoring case,
     * or a new one spelled as typed (D31); undo deletes a context this made.
     * Each `key:value` sets a field (D32).
     *
     * The list is the live list `+name` found, by its name as spelled in the
     * parse's list names (ignoring case if the exact spelling is gone). When
     * the text names no list, names an unknown one, or names one deleted since
     * the parse, the task goes to [fallbackListId], or the Inbox when that's
     * null. The widget flags an unknown list from [ParseResult.list] itself.
     *
     * An [QuickAddReminder.At] reminder is read in the device's current zone.
     *
     * [fallbackDueDate] is the due date when the text gives none: the Mac's
     * Today and Planned add fields pass today (2.8). A typed date, time or
     * repeat wins, since each of those sets [ParseResult.dueDate].
     *
     * @throws IllegalArgumentException if the title is empty (the text held
     *   only tokens), or [fallbackListId] isn't a live list.
     */
    @Throws(Exception::class)
    suspend fun createFromQuickAdd(
        result: ParseResult,
        fallbackListId: String? = null,
        fallbackDueDate: LocalDate? = null,
    ): Created = store.write {
        val title = cleanTitle(result.title)
        if (fallbackListId != null) liveList(fallbackListId)
        val listId = (result.list as? ListMatch.Found)?.let { listNamed(it.name) } ?: fallbackListId ?: Seeds.INBOX_ID
        val reminder = when (val r = result.reminder) {
            null -> null
            is QuickAddReminder.BeforeDue -> ReminderSpec.BeforeDue(r.minutes)
            is QuickAddReminder.At -> ReminderSpec.At(atMillis(r.date, r.time, zone))
        }
        val draft = TaskDraft(
            title = title,
            priority = result.priority,
            dueDate = result.dueDate ?: fallbackDueDate,
            dueTime = result.dueTime,
            reminder = reminder,
            rrule = result.repeat?.toRRule(),
            repeatFrom = result.repeatFrom,
            notesMd = result.notes,
        )
        val id = store.newId()
        val edits = newTask(id, listId, draft)
        val keys = FractionalIndex.keysBetween(null, null, result.subtasks.size)
        result.subtasks.forEachIndexed { n, subtask ->
            val sub = store.newId()
            edits += text(sub, "list_id", listId)
            edits += text(sub, "parent_id", id)
            edits += text(sub, "title", cleanTitle(subtask))
            edits += text(sub, "sort_key", keys[n])
        }
        // Contexts and fields go in the same write, so one undo takes them all back (1.10).
        // Names are de-duplicated first: a context this write creates isn't in
        // the database yet, so a second spelling of it would create another.
        for (name in result.contexts.map { it.name.trim() }.filter { it.isNotEmpty() }.distinctBy(TagIds::contextName)) {
            edits += attachNamedEdits(id, name).second
        }
        // A key given twice writes the same row twice, and the commit keeps the last.
        for ((key, value) in result.fields.map { it.key.trim() to it.value.trim() }) {
            if (key.isNotEmpty() && value.isNotEmpty()) edits += fieldEdits(id, key, value)
        }
        Created(id, commit(edits))
    }

    /** The edits that create top-level task [id] at the end of [listId]; only fields that differ from their defaults, plus `list_id` and `parent_id` (D14). */
    private fun WriteScope.newTask(id: String, listId: String, draft: TaskDraft): MutableList<FieldEdit> {
        val schedule = Schedule(null, null, null, null, null, null)
        schedule.setDue(draft.dueDate, draft.dueTime, zone)
        if (draft.reminder != null) schedule.setReminder(draft.reminder, zone)
        val rrule = cleanRule(draft.rrule)
        val notes = cleanNotes(draft.notesMd)
        val edits = mutableListOf(
            text(id, "list_id", listId),
            text(id, "parent_id", null),
            text(id, "title", cleanTitle(draft.title)),
            text(id, "sort_key", Ordering.atEnd(topLevel(listId), id).getValue(id)),
        )
        if (draft.priority != Priority.NONE) edits += integer(id, "priority", draft.priority.level.toLong())
        edits += schedule.edits(id).filter { it.value != FieldValue.Null }
        if (notes != null) edits += text(id, "notes_md", notes)
        if (rrule != null) {
            edits += text(id, "rrule", rrule)
            edits += text(id, "series_id", id)
        }
        if (draft.repeatFrom != RepeatFrom.DUE) edits += text(id, "repeat_from", draft.repeatFrom.token)
        return edits
    }

    /**
     * Adds a sub-task at the end of [parentId]'s checklist, in the parent's list.
     *
     * @throws IllegalArgumentException if the parent is itself a sub-task.
     */
    @Throws(Exception::class)
    suspend fun createSubtask(parentId: String, title: String): Created = store.write {
        val parent = liveTask(parentId)
        require(parent.parent_id == null) { "$parentId is a sub-task; tasks nest two levels deep" }
        val id = store.newId()
        val edits = listOf(
            text(id, "list_id", parent.list_id),
            text(id, "parent_id", parentId),
            text(id, "title", cleanTitle(title)),
            text(id, "sort_key", Ordering.atEnd(children(parentId), id).getValue(id)),
        )
        Created(id, commit(edits))
    }

    @Throws(Exception::class)
    suspend fun setTitle(taskId: String, title: String): UndoSet = store.write {
        liveTask(taskId)
        commit(listOf(text(taskId, "title", cleanTitle(title))))
    }

    @Throws(Exception::class)
    suspend fun setPriority(taskId: String, priority: Priority): UndoSet = store.write {
        liveTask(taskId)
        commit(listOf(integer(taskId, "priority", priority.level.toLong())))
    }

    /**
     * Sets or clears the due date and time. A reminder set as an offset
     * follows the new due time; one set as an absolute time stays put (D7).
     * Clearing the date clears an offset reminder, which has nothing left to
     * be relative to.
     *
     * @throws IllegalArgumentException for a time without a date.
     */
    @Throws(Exception::class)
    suspend fun setDue(taskId: String, date: LocalDate?, time: LocalTime?): UndoSet = store.write {
        val task = liveTask(taskId)
        val schedule = Schedule.of(task)
        schedule.setDue(date, time, zone)
        commit(schedule.edits(taskId))
    }

    /**
     * Moves the task to [date], as a drag in the calendar or Option+Left and
     * Right do (5.1). With [time] it's due at that time; without one it keeps
     * its own, so an all-day task stays all-day. Otherwise it's [setDue]: an
     * offset reminder follows the new due time, and an absolute one stays put
     * (D7).
     */
    @Throws(Exception::class)
    suspend fun reschedule(taskId: String, date: LocalDate, time: LocalTime?): UndoSet = store.write {
        val task = liveTask(taskId)
        val schedule = Schedule.of(task)
        schedule.setDue(date, time ?: schedule.time, zone)
        commit(schedule.edits(taskId))
    }

    /**
     * Sets or clears the task's one reminder (D7). The device's current zone
     * is stored with it (D6).
     *
     * @throws IllegalArgumentException for [ReminderSpec.BeforeDue] on a task
     *   with no due date, or a negative offset.
     */
    @Throws(Exception::class)
    suspend fun setReminder(taskId: String, reminder: ReminderSpec?): UndoSet = store.write {
        val task = liveTask(taskId)
        val schedule = Schedule.of(task)
        if (reminder == null) schedule.clearReminder(zone) else schedule.setReminder(reminder, zone)
        commit(schedule.edits(taskId))
    }

    /**
     * Sets or clears the repeat rule. A task that starts repeating becomes the
     * first instance of its series (D21). The rule is stored in its canonical
     * form ([RepeatRule.toRRule]).
     *
     * @throws IllegalArgumentException for a rule outside the supported subset
     *   ([com.backlog.recur.RepeatRuleException], whose message says why).
     * @throws IllegalStateException on a sub-task.
     */
    @Throws(Exception::class)
    suspend fun setRepeat(taskId: String, rrule: String?, repeatFrom: RepeatFrom = RepeatFrom.DUE): UndoSet = store.write {
        val task = liveTask(taskId)
        val rule = cleanRule(rrule)
        check(rule == null || task.parent_id == null) { "sub-tasks can't repeat" }
        val edits = mutableListOf(text(taskId, "rrule", rule), text(taskId, "repeat_from", repeatFrom.token))
        if (rule != null && task.series_id == null) edits += text(taskId, "series_id", taskId)
        commit(edits)
    }

    /**
     * Sets the notes' markdown source; empty clears them.
     *
     * @throws IllegalStateException for notes on a sub-task.
     */
    @Throws(Exception::class)
    suspend fun setNotes(taskId: String, notesMd: String?): UndoSet = store.write {
        val task = liveTask(taskId)
        val notes = cleanNotes(notesMd)
        check(notes.isNullOrBlank() || task.parent_id == null) { "sub-tasks can't have notes" }
        commit(listOf(text(taskId, "notes_md", notes)))
    }

    /**
     * Sets a `key:value` field on a top-level task (D32). Keys ignore case:
     * setting `Due` where `due` is already set changes that field's value and
     * keeps its key as first typed. Both are trimmed; a blank value removes
     * the field, as [removeField] does.
     *
     * @throws IllegalArgumentException for a blank key.
     * @throws IllegalStateException on a sub-task.
     */
    @Throws(Exception::class)
    suspend fun setField(taskId: String, key: String, value: String): UndoSet = store.write {
        val task = liveTask(taskId)
        val k = key.trim()
        require(k.isNotEmpty()) { "a field needs a key" }
        val v = value.trim()
        if (v.isEmpty()) return@write commit(fieldRemoval(taskId, k))
        check(task.parent_id == null) { "sub-tasks can't have fields" }
        commit(fieldEdits(taskId, k, v))
    }

    /** Setting a top-level task's field; [key] and [value] are trimmed and not blank. */
    private fun WriteScope.fieldEdits(taskId: String, key: String, value: String): List<FieldEdit> {
        val id = TagIds.field(taskId, key)
        val existing = q.fieldById(id).executeAsOneOrNull()
        return if (existing != null && existing.deleted_at == null && existing.key.isNotEmpty()) {
            listOf(field(id, "value", value))
        } else {
            // New, or removed earlier: write every field, deleted_at too, so it
            // beats a removal another device made before this (D32).
            listOf(field(id, "task_id", taskId), field(id, "key", key), field(id, "value", value), FieldEdit.integer(TASK_FIELD, id, "deleted_at", null))
        }
    }

    /** Removes the task's field with this key, ignoring case. Removing one that isn't there does nothing. */
    @Throws(Exception::class)
    suspend fun removeField(taskId: String, key: String): UndoSet = store.write {
        liveTask(taskId)
        commit(fieldRemoval(taskId, key))
    }

    private fun WriteScope.fieldRemoval(taskId: String, key: String): List<FieldEdit> {
        val id = TagIds.field(taskId, key)
        val existing = q.fieldById(id).executeAsOneOrNull() ?: return emptyList()
        if (existing.deleted_at != null) return emptyList()
        return listOf(FieldEdit.integer(TASK_FIELD, id, "deleted_at", now))
    }

    /**
     * Marks the task done. Its sub-tasks stay as they are unless
     * [includeSubtasks] is set; the result lists the ones still open, so the
     * UI can offer to complete them. Completing a task that's already done
     * keeps its original completion time.
     *
     * Completing an open recurring task also creates its next instance, in
     * the same write, so undoing the completion tombstones that instance and
     * its sub-tasks again (D15). The instance has the same list, title,
     * priority, notes and repeat rule, unchecked copies of the sub-tasks, a
     * due date from the rule, and a reminder moved per D7. Its ids are fixed
     * (D21), so two devices that complete the same instance offline make one
     * next instance. There's none when the series has ended (`COUNT`,
     * `UNTIL`; D22).
     */
    @Throws(Exception::class)
    suspend fun complete(taskId: String, includeSubtasks: Boolean = false): Completion = store.write {
        completeTask(liveTask(taskId), includeSubtasks)
    }

    /**
     * Marks a closed task open again, as TODO whatever closed it (D33). Its
     * sub-tasks are left alone. An open task stays as it is.
     */
    @Throws(Exception::class)
    suspend fun uncomplete(taskId: String): UndoSet = store.write {
        val task = liveTask(taskId)
        if (task.completed_at == null) return@write UndoSet.EMPTY
        commit(listOf(integer(taskId, "completed_at", null), fallBack(taskId)))
    }

    /**
     * Sets the task's status (D33). Entering a closed category (DONE,
     * CANCELLED) from an open one does exactly what [complete] does: it sets
     * `completedAt` and creates a recurring task's next instance, cancelling
     * included, and the result says so. Leaving a closed category does what
     * [uncomplete] does. Between two open ones, or two closed ones (the
     * completion time stays), only the status changes. Setting the status the
     * task has does nothing.
     *
     * @throws IllegalArgumentException for an unknown or deleted status.
     * @throws IllegalStateException for a status the task's list doesn't use,
     *   or any but TODO and DONE on a sub-task, which has only the checkbox.
     */
    @Throws(Exception::class)
    suspend fun setStatus(taskId: String, statusId: String): Completion = store.write {
        val task = liveTask(taskId)
        val target = liveStatus(statusId)
        val builtIn = StatusIds.isBuiltIn(statusId)
        check(builtIn || task.parent_id == null) { "sub-tasks have only TODO and DONE" }
        if (!builtIn) {
            val pair = store.db.queries.statusQueries.listStatusById(StatusIds.inList(task.list_id, statusId)).executeAsOneOrNull()
            check(pair != null && pair.deleted_at == null) { "list ${task.list_id} doesn't use status $statusId" }
        }
        // TODO and DONE are stored as NULL, which reads as one or the other by completed_at.
        val stored = if (builtIn) null else statusId
        val closing = StatusCategory.fromToken(target.category).isClosed
        when {
            closing && task.completed_at == null -> completeTask(task, includeSubtasks = false, statusId = stored)
            !closing && task.completed_at != null ->
                Completion(commit(listOf(integer(taskId, "completed_at", null), text(taskId, "status_id", stored))), emptyList(), null)
            else -> Completion(commit(listOf(text(taskId, "status_id", stored))), emptyList(), null)
        }
    }

    /** Tombstones the task and its live sub-tasks, all with the same `deleted_at`. */
    @Throws(Exception::class)
    suspend fun delete(taskId: String): UndoSet = store.write {
        liveTask(taskId)
        val rows = listOf(taskId) + q.liveChildren(taskId).executeAsList().map { it.id }
        commit(rows.map { integer(it, "deleted_at", now) })
    }

    /**
     * Deletes old completed tasks (D49). In every live list with a
     * [com.backlog.model.ClearCompleted] period, tombstones each completed
     * top-level task, with its live sub-tasks, once the period has passed
     * since its `completed_at`. `deleted_at` is `completed_at` plus the
     * period, not now, so two devices that sweep the same task write the same
     * value. Completed sub-tasks of an open task stay: they're its checklist.
     *
     * The apps run it at launch, after each sync, at midnight and in the
     * background sync. It has no undo. Returns how many top-level tasks it
     * deleted.
     */
    @Throws(Exception::class)
    suspend fun sweepCompleted(): Int = store.write {
        val edits = mutableListOf<FieldEdit>()
        var swept = 0
        for (list in q.liveListsClearingCompleted().executeAsList()) {
            val period = ClearCompleted.fromTokenOrNull(list.clear_completed) ?: continue
            for (task in q.completedTopLevelBefore(list.id, now - period.periodMillis).executeAsList()) {
                val deletedAt = requireNotNull(task.completed_at) + period.periodMillis
                swept++
                edits += integer(task.id, "deleted_at", deletedAt)
                for (child in q.liveChildren(task.id).executeAsList()) edits += integer(child.id, "deleted_at", deletedAt)
            }
        }
        commit(edits)
        swept
    }

    /**
     * Brings a tombstoned task back, with the sub-tasks that were deleted
     * along with it (those sharing its `deleted_at`). A task whose list has
     * since been deleted comes back in the Inbox, as D14 would move it.
     * Restoring a live task does nothing.
     *
     * @throws IllegalStateException for a sub-task whose parent is deleted:
     *   restore the parent instead.
     */
    @Throws(Exception::class)
    suspend fun restore(taskId: String): UndoSet = store.write {
        val task = existingTask(taskId)
        val deletedAt = task.deleted_at ?: return@write UndoSet.EMPTY
        val listId = if (task.parent_id != null) {
            val parent = q.taskById(task.parent_id).executeAsOneOrNull()
            check(parent != null && parent.deleted_at == null) { "restore $taskId's parent instead" }
            parent.list_id
        } else {
            task.list_id.takeIf { isLiveList(it) } ?: Seeds.INBOX_ID
        }
        val edits = mutableListOf(integer(taskId, "deleted_at", null), text(taskId, "list_id", listId))
        // Its status may have been deleted meanwhile, or not be one the Inbox it comes back to uses (D33).
        edits += fallBackOnMove(task, listId)
        for (child in q.childrenDeletedWith(taskId, deletedAt).executeAsList()) {
            edits += integer(child.id, "deleted_at", null)
            edits += text(child.id, "list_id", listId)
        }
        commit(edits)
    }

    /**
     * Moves a top-level task to the end of another list, with its sub-tasks,
     * in one batch.
     *
     * @throws IllegalArgumentException for a sub-task, which only moves with
     *   its parent.
     */
    @Throws(Exception::class)
    suspend fun move(taskId: String, listId: String): UndoSet = store.write {
        val task = liveTask(taskId)
        require(task.parent_id == null) { "$taskId is a sub-task; move its parent" }
        liveList(listId)
        if (task.list_id == listId) return@write UndoSet.EMPTY
        val edits = mutableListOf(
            text(taskId, "list_id", listId),
            text(taskId, "sort_key", Ordering.atEnd(topLevel(listId), taskId).getValue(taskId)),
        )
        // A status the new list doesn't use falls back to TODO or DONE (D33).
        edits += fallBackOnMove(task, listId)
        for (child in q.liveChildren(taskId).executeAsList()) edits += text(child.id, "list_id", listId)
        commit(edits)
    }

    /**
     * Moves the task to just after [afterTaskId] among its siblings: the
     * top-level tasks of its list, or its parent's sub-tasks. Null moves it
     * first. Siblings include completed tasks, so a list's open tasks keep
     * their order whatever is completed between them.
     */
    @Throws(Exception::class)
    suspend fun reorder(taskId: String, afterTaskId: String?): UndoSet = store.write {
        val task = liveTask(taskId)
        val siblings = if (task.parent_id == null) topLevel(task.list_id) else children(task.parent_id)
        commit(Ordering.after(siblings, taskId, afterTaskId).map { (id, key) -> text(id, "sort_key", key) })
    }

    /**
     * Makes the task the last sub-task of the task above it: the previous
     * live top-level task in its list that is in the same group, open or
     * completed, as the list view shows them (1.5).
     */
    @Throws(Exception::class)
    suspend fun indent(taskId: String): IndentResult = store.write {
        val task = liveTask(taskId)
        if (task.parent_id != null) return@write IndentResult.Refused(IndentRefusal.IS_SUBTASK)
        val done = task.completed_at != null
        val group = q.liveTopLevel(task.list_id).executeAsList().filter { (it.completed_at != null) == done }
        val above = group.getOrNull(group.indexOfFirst { it.id == taskId } - 1)
            ?: return@write IndentResult.Refused(IndentRefusal.NOTHING_ABOVE)
        val reason = when {
            q.liveChildren(taskId).executeAsList().isNotEmpty() -> IndentRefusal.HAS_SUBTASKS
            !task.notes_md.isNullOrBlank() -> IndentRefusal.HAS_NOTES
            !task.rrule.isNullOrBlank() -> IndentRefusal.HAS_REPEAT
            q.liveContextIdsOfTask(taskId).executeAsList().isNotEmpty() -> IndentRefusal.HAS_CONTEXTS
            q.liveFieldsOfTask(taskId).executeAsList().isNotEmpty() -> IndentRefusal.HAS_FIELDS
            else -> null
        }
        if (reason != null) return@write IndentResult.Refused(reason)
        val edits = listOf(
            text(taskId, "parent_id", above.id),
            text(taskId, "sort_key", Ordering.atEnd(children(above.id), taskId).getValue(taskId)),
            // Sub-tasks have only the checkbox: back to TODO or DONE (D33).
            fallBack(taskId),
        )
        IndentResult.Indented(above.id, commit(edits))
    }

    /**
     * Makes a sub-task a top-level task, just below its former parent.
     * Outdenting a top-level task does nothing.
     */
    @Throws(Exception::class)
    suspend fun outdent(taskId: String): UndoSet = store.write {
        val task = liveTask(taskId)
        val parentId = task.parent_id ?: return@write UndoSet.EMPTY
        val listId = q.taskById(parentId).executeAsOneOrNull()?.list_id ?: task.list_id
        val siblings = topLevel(listId)
        val keys = if (siblings.any { it.id == parentId }) {
            Ordering.after(siblings, taskId, parentId)
        } else {
            Ordering.atEnd(siblings, taskId)
        }
        val edits = mutableListOf(text(taskId, "parent_id", null), text(taskId, "list_id", listId))
        keys.forEach { (id, key) -> edits += text(id, "sort_key", key) }
        commit(edits)
    }

    // Reads and checks, inside a write ------------------------------------------

    private fun WriteScope.existingTask(id: String): TaskRow =
        requireNotNull(q.taskById(id).executeAsOneOrNull()) { "no task $id" }

    private fun WriteScope.liveTask(id: String): TaskRow =
        existingTask(id).also { require(it.deleted_at == null) { "task $id is deleted" } }

    private fun WriteScope.isLiveList(id: String): Boolean =
        q.listById(id).executeAsOneOrNull()?.let { it.deleted_at == null } == true

    private fun WriteScope.liveList(id: String) {
        val row = requireNotNull(q.listById(id).executeAsOneOrNull()) { "no list $id" }
        require(row.deleted_at == null) { "list $id is deleted" }
    }

    /** The first live list in sidebar order named [name], exactly, else ignoring case. */
    private fun WriteScope.listNamed(name: String): String? {
        val lists = q.liveListNames().executeAsList()
        return (lists.firstOrNull { it.name == name } ?: lists.firstOrNull { it.name.equals(name, ignoreCase = true) })?.id
    }

    private fun WriteScope.topLevel(listId: String): List<Sibling> =
        q.liveTopLevel(listId).executeAsList().map { Sibling(it.id, it.sort_key) }

    private fun WriteScope.children(parentId: String): List<Sibling> =
        q.liveChildren(parentId).executeAsList().map { Sibling(it.id, it.sort_key) }

    private fun cleanTitle(title: String): String = title.trim().also { require(it.isNotEmpty()) { "a task needs a title" } }

    private fun cleanNotes(notes: String?): String? = notes?.takeIf { it.isNotEmpty() }

    private fun cleanRule(rrule: String?): String? =
        rrule?.trim()?.takeIf { it.isNotEmpty() }?.let { RepeatRule.parse(it).toRRule() }
}

/**
 * [TaskRepository.complete], inside a write; the reminder's Complete action
 * shares it (1.9), and so does [TaskRepository.setStatus] entering a closed
 * category (D33). [statusId] is the closed status to store: null is DONE.
 */
internal fun WriteScope.completeTask(task: TaskRow, includeSubtasks: Boolean, statusId: String? = null): Completion {
    val edits = mutableListOf<FieldEdit>()
    val next = if (task.completed_at == null) {
        edits += integer(task.id, "completed_at", now)
        edits += text(task.id, "status_id", statusId)
        nextInstance(task)
    } else {
        null
    }
    val open = q.liveChildren(task.id).executeAsList().filter { it.completed_at == null }.map { it.id }
    if (includeSubtasks) open.forEach { edits += integer(it, "completed_at", now) }
    if (next != null) edits += next.edits
    return Completion(commit(edits), if (includeSubtasks) emptyList() else open, next?.id)
}

private fun text(id: String, field: String, value: String?) = FieldEdit.text("task", id, field, value)

private fun integer(id: String, field: String, value: Long?) = FieldEdit.integer("task", id, field, value)

private const val TASK_FIELD = "task_field"

private fun field(id: String, name: String, value: String) = FieldEdit.text(TASK_FIELD, id, name, value)

/** A wall time in [zone]; one in a DST gap resolves forward (D6). */
@OptIn(ExperimentalTime::class)
private fun atMillis(date: LocalDate, time: LocalTime, zone: TimeZone): Long = LocalDateTime(date, time).toInstant(zone).toEpochMilliseconds()

/**
 * A task's due date, due time, reminder and zone, which change together (D6,
 * D7). The invariants:
 * - An offset reminder ([offset] set) is [offset] minutes before the due
 *   time, or before 09:00 on an all-day task, so it needs a date.
 * - [zone] is set whenever there's a due time or a reminder, and cleared
 *   when there's neither. Once set it stays, unless the reminder itself is
 *   set again: an absolute reminder's wall time is read in [zone] (D6), so
 *   changing the zone under it would move it.
 * - [snoozedUntil] only delays the reminder as it stands (D24), so setting,
 *   clearing or moving the reminder ends the snooze.
 */
internal class Schedule(
    var date: LocalDate?,
    var time: LocalTime?,
    var reminderAt: Long?,
    var offset: Long?,
    var zone: String?,
    var snoozedUntil: Long?,
) {
    fun setDue(newDate: LocalDate?, newTime: LocalTime?, current: TimeZone) {
        require(newTime == null || newDate != null) { "a due time needs a due date" }
        date = newDate
        time = newTime
        val minutes = offset
        if (minutes != null) {
            val before = reminderAt
            if (newDate == null) {
                reminderAt = null
                offset = null
            } else {
                val z = storedZone() ?: current
                reminderAt = offsetReminder(newDate, newTime, minutes, z)
                zone = z.id
            }
            if (reminderAt != before) snoozedUntil = null
        }
        settleZone(current)
    }

    fun setReminder(spec: ReminderSpec, current: TimeZone) {
        when (spec) {
            is ReminderSpec.At -> {
                reminderAt = spec.atMillis
                offset = null
            }
            is ReminderSpec.BeforeDue -> {
                require(spec.minutes >= 0) { "a reminder offset can't be negative: ${spec.minutes}" }
                val d = requireNotNull(date) { "a reminder before the due time needs a due date" }
                reminderAt = offsetReminder(d, time, spec.minutes.toLong(), current)
                offset = spec.minutes.toLong()
            }
        }
        zone = current.id
        snoozedUntil = null
    }

    /**
     * Reschedules a recurring task's next instance to [newDate] (D7). An
     * offset reminder follows the due time, as in [setDue]. An absolute one
     * moves by as many days as [shiftFrom] is from [newDate], keeping its wall
     * time in the task's zone, so 08:00 stays 08:00 across a DST change. A
     * wall time that lands in a DST gap resolves forward (D6). A snooze stays
     * behind with the instance it belongs to (D24).
     */
    @OptIn(ExperimentalTime::class)
    fun moveTo(newDate: LocalDate, shiftFrom: LocalDate, current: TimeZone) {
        snoozedUntil = null
        val at = reminderAt
        if (at != null && offset == null) {
            val z = storedZone() ?: current
            val wall = Instant.fromEpochMilliseconds(at).toLocalDateTime(z)
            val days = shiftFrom.daysUntil(newDate)
            reminderAt = LocalDateTime(wall.date.plus(days, DateTimeUnit.DAY), wall.time).toInstant(z).toEpochMilliseconds()
        }
        setDue(newDate, time, current)
    }

    fun clearReminder(current: TimeZone) {
        reminderAt = null
        offset = null
        snoozedUntil = null
        settleZone(current)
    }

    fun edits(id: String): List<FieldEdit> = listOf(
        text(id, "due_date", date?.toString()),
        integer(id, "due_time", time?.toMinutes()),
        text(id, "time_zone", zone),
        integer(id, "reminder_at", reminderAt),
        integer(id, "reminder_offset_min", offset),
        integer(id, "snoozed_until", snoozedUntil),
    )

    private fun settleZone(current: TimeZone) {
        zone = if (time != null || reminderAt != null) zone ?: current.id else null
    }

    private fun storedZone(): TimeZone? = zone?.let(::timeZoneOrNull)

    companion object {
        /** The reminder time for an all-day task (spec, Quick-add rules). */
        val ALL_DAY_REMINDER = LocalTime(9, 0)

        fun of(task: TaskRow) = Schedule(
            date = task.due_date?.let(::parseLocalDateOrNull),
            time = task.due_time?.let(::minutesToLocalTimeOrNull),
            reminderAt = task.reminder_at,
            offset = task.reminder_offset_min?.takeIf { task.reminder_at != null },
            zone = task.time_zone,
            snoozedUntil = task.snoozed_until,
        )

        /**
         * A time in a DST gap resolves forward, kotlinx-datetime's default (D6).
         * [minutes] can be any synced value, so it's a Duration, which saturates
         * instead of wrapping round to some other time.
         */
        @OptIn(ExperimentalTime::class)
        fun offsetReminder(date: LocalDate, time: LocalTime?, minutes: Long, zone: TimeZone): Long =
            (LocalDateTime(date, time ?: ALL_DAY_REMINDER).toInstant(zone) - minutes.minutes).toEpochMilliseconds()
    }
}
