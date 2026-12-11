package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.model.ContextItem
import com.backlog.model.TaskField
import com.backlog.sync.Relay
import com.backlog.sync.TagIds
import com.backlog.sync.assertIntegrity
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** Contexts (D31) and key:value fields (D32): writes, undo, the rules, views and next instances. */
class ContextRepositoryTest {
    private val inbox = Seeds.INBOX_ID

    /** Work: A (Errands, calls, Amount:1200), B (calls), C (a sub-task of B). */
    private class Seeded(val f: RepoFixture, val work: String, val a: String, val b: String, val c: String, val errands: String, val calls: String)

    private suspend fun seeded(): Seeded {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val a = f.tasks.create(work, TaskDraft("Pay rent")).id
        val b = f.tasks.create(work, TaskDraft("Call bank")).id
        val c = f.tasks.createSubtask(b, "Find the number").id
        val errands = f.contexts.create("Errands").id
        f.tick()
        val calls = f.contexts.create("calls").id
        f.contexts.attach(a, errands)
        f.contexts.attach(a, calls)
        f.contexts.attach(b, calls)
        f.tasks.setField(a, "Amount", "1200")
        return Seeded(f, work, a, b, c, errands, calls)
    }

    private fun RepoFixture.contextRow(id: String) = db.queries.repoQueries.contextById(id).executeAsOne()

    private fun RepoFixture.link(task: String, context: String) = db.queries.repoQueries.linkById(TagIds.link(task, context)).executeAsOneOrNull()

    private fun RepoFixture.field(task: String, key: String) = db.queries.repoQueries.fieldById(TagIds.field(task, key)).executeAsOneOrNull()

    /** Live context ids of a task, as indent and next instances read them. */
    private fun RepoFixture.contextsOf(task: String) = db.queries.repoQueries.liveContextIdsOfTask(task).executeAsList().toSet()

    private fun RepoFixture.fieldsOf(task: String) = db.queries.repoQueries.liveFieldsOfTask(task).executeAsList().associate { it.key to it.value_ }

    // Writes and undo (D15) -------------------------------------------------------

    private class Case(val name: String, val setup: suspend Seeded.() -> Unit = {}, val write: suspend Seeded.() -> UndoSet)

    private val cases: List<Case> = listOf(
        Case("rename") { renamed(f.contexts.rename(errands, "Shopping", merge = false)) },
        Case("rename, case only") { renamed(f.contexts.rename(calls, "Calls", merge = false)) },
        Case("rename with a merge") { renamed(f.contexts.rename(errands, "CALLS", merge = true)) },
        Case("delete") { f.contexts.delete(calls) },
        Case("attach") { f.contexts.attach(b, errands) },
        Case("attach again", setup = { f.contexts.detach(a, errands) }) { f.contexts.attach(a, errands) },
        Case("attach by name") { f.contexts.attachNamed(b, " ERRANDS ").undo },
        Case("detach") { f.contexts.detach(a, calls) },
        Case("new field") { f.tasks.setField(b, "Due", "Friday") },
        Case("change a field") { f.tasks.setField(a, "amount", "1300") },
        Case("blank value removes") { f.tasks.setField(a, "Amount", "  ") },
        Case("remove a field") { f.tasks.removeField(a, "AMOUNT") },
        Case("set a removed field", setup = { f.tasks.removeField(a, "Amount") }) { f.tasks.setField(a, "amount", "900") },
    )

    /**
     * [RepoFixture.assertUndoable], for writes that may also create rows (a
     * new link or field): the undo puts every row that existed back as it
     * was and tombstones the new ones (D15's create rule), and the redo gives
     * the written state again.
     */
    private suspend fun RepoFixture.assertUndoableCreating(write: suspend () -> UndoSet) {
        fun rows() = dump().lines().filter { it.isNotBlank() }.associateBy { it.split(' ').take(2).joinToString(" ") }
        val before = rows()
        tick()
        val undo = write()
        val after = rows()
        assertTrue(!undo.isEmpty && after != before, "the write changed nothing")
        tick()
        val redo = history.undo(undo)
        val undone = rows()
        for ((key, line) in undone) {
            val old = before[key]
            if (old != null) assertEquals(old, line, "undo didn't restore $key") else assertTrue("deleted_at=null" !in line, "undo didn't tombstone new $key")
        }
        tick()
        history.undo(redo)
        assertEquals(after, rows(), "redo didn't restore the written state")
    }

    private fun renamed(result: ContextRenameResult): UndoSet = assertIs<ContextRenameResult.Renamed>(result).undo

    @Test
    fun everyWriteIsUndoneByItsInverseAndRedoneByTheUndosInverse() = runTest {
        for (case in cases) {
            val s = seeded()
            case.setup(s)
            try {
                s.f.assertUndoableCreating { case.write(s) }
            } catch (e: AssertionError) {
                fail("${case.name}: ${e.message}")
            }
            assertIntegrity("${case.name}", s.f.db)
        }
    }

    @Test
    fun undoingACreateTombstonesTheNewRows() = runTest {
        val s = seeded()
        val before = s.f.dump()
        val created = s.f.contexts.create("Home")
        val attached = s.f.contexts.attachNamed(s.b, "Garden")
        s.f.history.undo(attached.undo)
        s.f.history.undo(created.undo)
        assertNotNull(s.f.contextRow(created.id).deleted_at)
        assertNotNull(s.f.contextRow(attached.contextId).deleted_at)
        assertNotNull(s.f.link(s.b, attached.contextId)!!.deleted_at)
        val newIds = setOf(created.id, attached.contextId, TagIds.link(s.b, attached.contextId))
        assertEquals(before.lines(), s.f.dump().lines().filterNot { line -> newIds.any { line.contains(" $it ") } })
    }

    @Test
    fun writesThatChangeNothingReturnAnEmptySetAndLogNothing() = runTest {
        val s = seeded()
        val log = s.f.logSize()
        assertTrue(s.f.contexts.attach(s.a, s.errands).isEmpty, "attached already")
        assertTrue(s.f.contexts.attachNamed(s.a, "errands").undo.isEmpty)
        assertTrue(s.f.contexts.detach(s.b, s.errands).isEmpty, "never attached")
        assertTrue(renamed(s.f.contexts.rename(s.errands, " Errands ", merge = false)).isEmpty)
        assertTrue(s.f.tasks.setField(s.a, "amount", "1200").isEmpty, "same value, other casing")
        assertTrue(s.f.tasks.removeField(s.b, "Amount").isEmpty, "not there")
        assertEquals(log, s.f.logSize())
    }

    // The rules -------------------------------------------------------------------

    @Test
    fun namesAreTrimmedNeverEmptyAndUniqueIgnoringCase() = runTest {
        val s = seeded()
        val before = s.f.dump()
        assertFailsWith<IllegalArgumentException> { s.f.contexts.create("ERRANDS") }
        assertFailsWith<IllegalArgumentException> { s.f.contexts.create("  ") }
        assertFailsWith<IllegalArgumentException> { s.f.contexts.rename(s.calls, "", merge = true) }
        assertFailsWith<IllegalArgumentException> { s.f.contexts.attachNamed(s.b, " ") }
        // A taken name asks first, and writes nothing.
        assertEquals(
            ContextRenameResult.NameTaken(ContextItem(s.errands, "Errands")),
            s.f.contexts.rename(s.calls, "errands", merge = false),
        )
        assertEquals(before, s.f.dump())

        // @name attaches the existing context, keeping its casing, and makes a new one only for a new name.
        assertEquals(s.errands, s.f.contexts.attachNamed(s.b, "errands").contextId)
        val home = s.f.contexts.create("  Home office ").id
        assertEquals("Home office", s.f.contextRow(home).name)
        assertEquals(listOf("calls", "Errands", "Home office"), record(s.f.contexts.names()).last)
    }

    @Test
    fun fieldKeysIgnoreCaseAndKeepTheirFirstCasing() = runTest {
        val s = seeded()
        s.f.tasks.setField(s.a, "AMOUNT", " 1300 ")
        assertEquals(mapOf("Amount" to "1300"), s.f.fieldsOf(s.a))
        assertFailsWith<IllegalArgumentException> { s.f.tasks.setField(s.a, " ", "x") }
        // A removed key comes back with the casing typed now.
        s.f.tasks.removeField(s.a, "amount")
        assertEquals(emptyMap(), s.f.fieldsOf(s.a))
        s.f.tasks.setField(s.a, "amount", "900")
        assertEquals(mapOf("amount" to "900"), s.f.fieldsOf(s.a))
        assertEquals(TagIds.field(s.a, "Amount"), s.f.field(s.a, "AMOUNT")!!.id)
    }

    @Test
    fun onlyTopLevelTasksHaveContextsAndFields() = runTest {
        val s = seeded()
        val before = s.f.dump()
        assertFailsWith<IllegalStateException> { s.f.contexts.attach(s.c, s.errands) }
        assertFailsWith<IllegalStateException> { s.f.contexts.attachNamed(s.c, "Errands") }
        assertFailsWith<IllegalStateException> { s.f.tasks.setField(s.c, "Due", "Friday") }
        assertFailsWith<IllegalArgumentException> { s.f.contexts.attach(s.a, "no-such-context") }
        s.f.tasks.delete(s.a)
        assertFailsWith<IllegalArgumentException> { s.f.contexts.attach(s.a, s.errands) }
        s.f.tasks.restore(s.a)
        assertEquals(before, s.f.dump())
    }

    @Test
    fun indentRefusesATaskWithAContextOrAFieldAndWritesNothing() = runTest {
        val f = RepoFixture()
        val top = f.tasks.create(inbox, TaskDraft("Top")).id
        val tagged = f.tasks.create(inbox, TaskDraft("Tagged")).id
        val fielded = f.tasks.create(inbox, TaskDraft("Fielded")).id
        f.contexts.attachNamed(tagged, "Errands")
        f.tasks.setField(fielded, "Due", "Friday")
        val before = f.dump()
        val log = f.logSize()

        assertEquals(IndentResult.Refused(IndentRefusal.HAS_CONTEXTS), f.tasks.indent(tagged))
        assertEquals(IndentResult.Refused(IndentRefusal.HAS_FIELDS), f.tasks.indent(fielded))
        assertEquals(before, f.dump())
        assertEquals(log, f.logSize())

        // A deleted context and a removed field don't count.
        f.contexts.delete(f.contextsOf(tagged).single())
        f.tasks.removeField(fielded, "due")
        assertIs<IndentResult.Indented>(f.tasks.indent(tagged))
        assertIs<IndentResult.Indented>(f.tasks.indent(fielded))
        assertEquals(listOf(tagged, fielded), f.subtasks(top))
    }

    @Test
    fun aRenameMergeKeepsTheLowerIdWithTheNewName() = runTest {
        // The lower id is renamed onto the higher's name, and the reverse.
        for (renameErrands in listOf(true, false)) {
            val t = seeded()
            val result = if (renameErrands) {
                t.f.contexts.rename(t.errands, "CALLS", merge = true)
            } else {
                t.f.contexts.rename(t.calls, "ERRANDS", merge = true)
            }
            val survivor = assertIs<ContextRenameResult.Renamed>(result).contextId
            assertEquals(t.errands, survivor, "errands was made first, so its UUIDv7 is lower")
            assertEquals(if (renameErrands) "CALLS" else "ERRANDS", t.f.contextRow(t.errands).name)
            assertNotNull(t.f.contextRow(t.calls).deleted_at)
            assertEquals(setOf(t.errands), t.f.contextsOf(t.a), "A had both: one link remains")
            assertEquals(setOf(t.errands), t.f.contextsOf(t.b), "B's link moved")
            assertIntegrity("merge", t.f.db)
        }
    }

    @Test
    fun deletingAContextKeepsItsTasksAndATasksContextsComeBackWithIt() = runTest {
        val s = seeded()
        s.f.contexts.delete(s.calls)
        assertNull(s.f.task(s.b).deleted_at)
        assertEquals(setOf(s.errands), s.f.contextsOf(s.a))

        // Deleting a task leaves its links, so a restore brings them back.
        val sidebar = record(s.f.contexts.contexts())
        s.f.tasks.delete(s.a)
        assertEquals(listOf("Errands" to 0), sidebar.last.map { it.context.name to it.openCount })
        assertEquals(setOf(s.errands), s.f.contextsOf(s.a))
        s.f.tasks.restore(s.a)
        assertEquals(listOf("Errands" to 1), sidebar.last.map { it.context.name to it.openCount })
        val detail = record(s.f.tasks.detail(s.a)).last!!
        assertEquals(listOf(ContextItem(s.errands, "Errands")), detail.contexts)
        assertEquals(listOf(TaskField("Amount", "1200")), detail.fields)
    }

    // Views ------------------------------------------------------------------------

    @Test
    fun rowsAndTheDetailCarryContextsAndFieldsSortedIgnoringCase() = runTest {
        val s = seeded()
        s.f.tasks.setField(s.a, "due", "Friday")
        s.f.tasks.setField(s.a, "Bank", "HSBC")
        val contents = record(s.f.tasks.listContents(s.work))
        val rowA = contents.last!!.open.first { it.task.id == s.a }
        assertEquals(listOf("calls", "Errands"), rowA.contexts.map { it.name })
        assertEquals(listOf("Amount", "Bank", "due"), rowA.fields.map { it.key })
        assertEquals(listOf("calls"), contents.last!!.open.first { it.task.id == s.b }.contexts.map { it.name })

        val detail = record(s.f.tasks.detail(s.a))
        assertEquals(rowA.contexts, detail.last!!.contexts)
        assertEquals(rowA.fields, detail.last!!.fields)
        assertEquals(emptyList(), record(s.f.tasks.detail(s.c)).last!!.contexts, "a sub-task has none")

        // Both re-emit when only a chip changes.
        val count = contents.count
        s.f.contexts.detach(s.a, s.calls)
        assertEquals(count + 1, contents.count)
        assertEquals(listOf("Errands"), contents.last!!.open.first { it.task.id == s.a }.contexts.map { it.name })
        s.f.contexts.rename(s.errands, "errands", merge = false)
        assertEquals(listOf("errands"), detail.last!!.contexts.map { it.name })
        s.f.tasks.setField(s.a, "Amount", "1300")
        assertEquals(TaskField("Amount", "1300"), detail.last!!.fields.first())
    }

    @Test
    fun todayAndPlannedCarryChips() = runTest {
        val f = RepoFixture()
        f.setLocal(LocalDateTime(2026, 11, 24, 9, 0))
        val t = f.tasks.create(inbox, TaskDraft("Pay rent", dueDate = LocalDate(2026, 11, 24))).id
        f.contexts.attachNamed(t, "Errands")
        f.tasks.setField(t, "Amount", "1200")
        for (view in listOf(f.dates.today(), f.dates.planned())) {
            val row = record(view).last.single().tasks.single()
            assertEquals(listOf("Errands"), row.contexts.map { it.name })
            assertEquals(listOf(TaskField("Amount", "1200")), row.fields)
        }
    }

    @Test
    fun theSidebarCountsEachContextsOpenTopLevelTasks() = runTest {
        val s = seeded()
        val sidebar = record(s.f.contexts.contexts())
        assertEquals(listOf("calls" to 2, "Errands" to 1), sidebar.last.map { it.context.name to it.openCount })

        s.f.tasks.complete(s.a)
        s.f.tasks.delete(s.b)
        val empty = s.f.contexts.create("Empty").id
        assertEquals(listOf("calls" to 0, "Empty" to 0, "Errands" to 0), sidebar.last.map { it.context.name to it.openCount })
        // What deleting each takes it from: the completed task counts, the deleted one doesn't.
        assertEquals(listOf("calls" to 1, "Empty" to 0, "Errands" to 1), sidebar.last.map { it.context.name to it.taskCount })
        s.f.contexts.delete(empty)
        assertEquals(listOf("calls", "Errands"), sidebar.last.map { it.context.name })
    }

    @Test
    fun aContextsViewListsItsOpenTasksAcrossListsInSidebarOrder() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val home = f.lists.create("Home").id
        val h1 = f.tasks.create(home, TaskDraft("Water plants")).id
        val w1 = f.tasks.create(work, TaskDraft("Print invoice")).id
        val i1 = f.tasks.create(inbox, TaskDraft("Post letter")).id
        val w2 = f.tasks.create(work, TaskDraft("Buy toner")).id
        val done = f.tasks.create(work, TaskDraft("Already done")).id
        val other = f.tasks.create(work, TaskDraft("No context")).id
        val errands = f.contexts.create("Errands").id
        for (t in listOf(h1, w1, i1, w2, done)) f.contexts.attach(t, errands)
        f.tasks.complete(done)
        f.tasks.createSubtask(w1, "Find a printer")
        f.tasks.setField(w2, "Shop", "Ryman")

        val view = record(f.contexts.contents(errands))
        // Inbox, Work, Home is the sidebar order; each list keeps its own order.
        assertEquals(listOf(i1, w1, w2, h1), view.last!!.tasks.map { it.task.id })
        assertEquals(listOf("Errands"), view.last!!.tasks.first().contexts.map { it.name })
        assertEquals(0 to 1, view.last!!.tasks[1].progress!!.let { it.done to it.total })
        assertEquals(listOf(TaskField("Shop", "Ryman")), view.last!!.tasks[2].fields)
        assertTrue(other !in view.last!!.tasks.map { it.task.id })

        f.lists.reorder(home, null)
        assertEquals(listOf(h1, i1, w1, w2), view.last!!.tasks.map { it.task.id })
        f.contexts.detach(w1, errands)
        assertEquals(listOf(h1, i1, w2), view.last!!.tasks.map { it.task.id })
        f.contexts.delete(errands)
        assertNull(view.last, "a deleted context's view closes")
    }

    // Next instances (D21, D31, D32) ------------------------------------------------

    @Test
    fun aNextInstanceGetsTheSameContextsAndFields() = runTest {
        val f = RepoFixture()
        val t = f.tasks.create(inbox, TaskDraft("Pay rent", dueDate = LocalDate(2026, 11, 24), rrule = "FREQ=MONTHLY")).id
        val errands = f.contexts.attachNamed(t, "Errands").contextId
        val gone = f.contexts.attachNamed(t, "Gone").contextId
        f.contexts.delete(gone)
        f.tasks.setField(t, "Amount", "1200")
        f.tasks.setField(t, "Old", "x")
        f.tasks.removeField(t, "Old")

        val completion = f.tasks.complete(t)
        val next = completion.nextInstanceId!!
        assertEquals(setOf(errands), f.contextsOf(next))
        assertEquals(mapOf("Amount" to "1200"), f.fieldsOf(next))
        assertNotNull(f.link(next, errands))
        assertNotNull(f.field(next, "amount"))

        // Undo tombstones the copies with the instance; completing again brings them back.
        f.history.undo(completion.undo)
        assertEquals(emptySet(), f.contextsOf(next))
        assertEquals(emptyMap(), f.fieldsOf(next))
        f.tick()
        assertEquals(next, f.tasks.complete(t).nextInstanceId)
        assertEquals(setOf(errands), f.contextsOf(next))
        assertEquals(mapOf("Amount" to "1200"), f.fieldsOf(next))
        assertIntegrity("recurring", f.db)
    }

    @Test
    fun twoDevicesCompletingTheSameInstanceOfflineMakeOneSetOfChipsAndKeepARemoval() = runTest {
        val relay = Relay()
        val a = RepoFixture()
        val b = RepoFixture()
        val t = a.tasks.create(inbox, TaskDraft("Water plants", dueDate = LocalDate(2026, 11, 24), rrule = "FREQ=DAILY")).id
        val garden = a.contexts.attachNamed(t, "Garden").contextId
        val home = a.contexts.attachNamed(t, "Home").contextId
        a.tasks.setField(t, "Where", "Balcony")
        a.sync(relay)
        b.sync(relay)

        // A completes and syncs, then takes Home and the field off the next instance.
        a.tick()
        val next = a.tasks.complete(t).nextInstanceId!!
        a.sync(relay)
        a.tick()
        a.contexts.detach(next, home)
        a.tasks.removeField(next, "where")
        a.sync(relay)
        // B, offline all along, completes the same instance later.
        b.clock.set(a.clock.nowMillis() + 60_000)
        assertEquals(next, b.tasks.complete(t).nextInstanceId)

        repeat(3) {
            a.sync(relay)
            b.sync(relay)
        }
        assertEquals(a.engine.dump(withClocks = true), b.engine.dump(withClocks = true))
        for (d in listOf(a, b)) {
            assertEquals(setOf(garden), d.contextsOf(next), "the removal stands")
            assertEquals(emptyMap(), d.fieldsOf(next))
            assertIntegrity("device", d.db)
        }
    }

    @Test
    fun movingATaskKeepsItsContexts() = runTest {
        val s = seeded()
        s.f.tasks.move(s.a, inbox)
        assertEquals(setOf(s.errands, s.calls), s.f.contextsOf(s.a))
        assertNotEquals(s.work, s.f.task(s.a).list_id)
    }
}
