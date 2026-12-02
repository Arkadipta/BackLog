package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.model.Checklist
import com.backlog.model.SubtaskProgress
import com.backlog.sync.newTask
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The sidebar, list, checklist and detail Flows (1.5). */
class ViewQueriesTest {
    private val inbox = Seeds.INBOX_ID

    @Test
    fun listsCountOpenTopLevelTasksInSidebarOrder() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val home = f.lists.create("Home").id
        val a = f.tasks.create(work, TaskDraft("Report")).id
        f.tasks.createSubtask(a, "Draft")
        f.tasks.create(work, TaskDraft("Slides"))
        val done = f.tasks.create(work, TaskDraft("Done already")).id
        f.tasks.complete(done)
        val gone = f.tasks.create(work, TaskDraft("Deleted")).id
        f.tasks.delete(gone)
        f.tasks.create(home, TaskDraft("Laundry"))

        val lists = record(f.lists.lists())
        assertEquals(listOf("Inbox" to 0, "Work" to 2, "Home" to 1), lists.last.map { it.list.name to it.openCount })
        assertTrue(lists.last.first().list.isInbox)

        f.tasks.create(home, TaskDraft("Dishes"))
        assertEquals(2, lists.last.single { it.list.id == home }.openCount, "re-emits after a task write")
        f.lists.reorder(home, null)
        assertEquals(listOf("Home", "Inbox", "Work"), lists.last.map { it.list.name }, "re-emits after a list write")
        f.lists.delete(work)
        assertEquals(listOf("Home", "Inbox"), lists.last.map { it.list.name })
    }

    @Test
    fun listContentsSplitsOpenAndCompletedInListOrderWithProgress() = runTest {
        val f = RepoFixture()
        val a = f.tasks.create(inbox, TaskDraft("A")).id
        val b = f.tasks.create(inbox, TaskDraft("B")).id
        val c = f.tasks.create(inbox, TaskDraft("C")).id
        val d = f.tasks.create(inbox, TaskDraft("D")).id
        val s1 = f.tasks.createSubtask(a, "one").id
        f.tasks.createSubtask(a, "two")
        f.tasks.complete(s1)
        f.tasks.complete(c)
        f.tasks.complete(b)

        val contents = record(f.tasks.listContents(inbox))
        val now = assertNotNull(contents.last)
        assertEquals("Inbox", now.list.name)
        assertEquals(listOf(a, d), now.open.map { it.task.id })
        assertEquals(listOf(b, c), now.completed.map { it.task.id }, "Completed keeps list order, not completion order")
        assertEquals(SubtaskProgress(1, 2), now.open.first().progress)
        assertNull(now.open.last().progress, "no sub-tasks, no progress")

        f.tasks.uncomplete(b)
        assertEquals(listOf(a, b, d), contents.last!!.open.map { it.task.id })
    }

    @Test
    fun allTasksListsLiveTasksOpenFirstInSidebarAndListOrder() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val home = f.lists.create("Home").id
        val laundry = f.tasks.create(home, TaskDraft("Laundry")).id
        val report = f.tasks.create(work, TaskDraft("Report")).id
        val draft = f.tasks.createSubtask(report, "Draft").id
        val slides = f.tasks.create(work, TaskDraft("Slides")).id
        val idea = f.tasks.create(inbox, TaskDraft("Idea")).id
        f.tasks.complete(slides)
        f.tasks.delete(f.tasks.create(work, TaskDraft("Deleted")).id)
        val gone = f.lists.create("Gone").id
        f.tasks.create(gone, TaskDraft("In a deleted list"))
        f.lists.delete(gone)

        val all = record(f.tasks.allTasks())
        assertEquals(listOf(idea, report, draft, laundry, slides), all.last.map { it.id })

        f.lists.reorder(home, null)
        assertEquals(listOf(laundry, idea, report, draft, slides), all.last.map { it.id }, "re-emits after a list write")
        f.tasks.setTitle(laundry, "Wash")
        assertEquals("Wash", all.last.first().title, "re-emits after a task write")
    }

    @Test
    fun equalSortKeysOrderById() = runTest {
        // Two devices inserting at the same spot can generate the same key
        // (D8). The rows go in out of id order, so only the id can sort them.
        val f = RepoFixture()
        f.engine.write(newTask("t-c", sortKey = "a5") + newTask("t-b", sortKey = "a5") + newTask("t-a", sortKey = "a6"))
        f.engine.write(newTask("s-b", parent = "t-b", sortKey = "a0") + newTask("s-a", parent = "t-b", sortKey = "a0"))

        assertEquals(listOf("t-b", "t-c", "t-a"), record(f.tasks.listContents(inbox)).last!!.open.map { it.task.id })
        assertEquals(listOf("s-a", "s-b"), record(f.tasks.checklist("t-b")).last.items.map { it.id })
    }

    @Test
    fun listContentsIsNullForAMissingOrDeletedList() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        f.tasks.create(work, TaskDraft("Report"))
        assertNull(record(f.tasks.listContents("no-such-list")).last)
        val contents = record(f.tasks.listContents(work))
        assertEquals(1, contents.last!!.open.size)
        f.lists.delete(work)
        assertNull(contents.last)
    }

    @Test
    fun checklistCountsDoneAndTotal() = runTest {
        val f = RepoFixture()
        val parent = f.tasks.create(inbox, TaskDraft("Pack")).id
        val checklist = record(f.tasks.checklist(parent))
        assertEquals(Checklist(emptyList()), checklist.last)
        assertNull(checklist.last.progress)

        val socks = f.tasks.createSubtask(parent, "Socks").id
        val shirts = f.tasks.createSubtask(parent, "Shirts").id
        f.tasks.createSubtask(parent, "Charger")
        f.tasks.complete(shirts)
        assertEquals(listOf("Socks", "Shirts", "Charger"), checklist.last.items.map { it.title })
        assertEquals(SubtaskProgress(1, 3), checklist.last.progress)
        f.tasks.delete(socks)
        assertEquals(SubtaskProgress(1, 2), checklist.last.progress, "a deleted sub-task leaves the count")
    }

    @Test
    fun detailCarriesListParentAndChecklistAndFollowsWrites() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val parent = f.tasks.create(work, TaskDraft("Report", notesMd = "Q3 numbers")).id
        val sub = f.tasks.createSubtask(parent, "Draft").id

        val detail = record(f.tasks.detail(parent))
        val d = assertNotNull(detail.last)
        assertEquals("Report", d.task.title)
        assertEquals("Work", d.list?.name)
        assertNull(d.parent)
        assertEquals(listOf(sub), d.checklist.items.map { it.id })

        f.lists.rename(work, "Office")
        assertEquals("Office", detail.last?.list?.name, "re-emits when the list changes")
        f.tasks.setTitle(parent, "Final report")
        assertEquals("Final report", detail.last?.task?.title)

        val subDetail = record(f.tasks.detail(sub))
        assertEquals(parent, subDetail.last?.parent?.id)
        assertTrue(subDetail.last!!.checklist.items.isEmpty())

        f.tasks.delete(parent)
        assertNull(detail.last)
        assertNull(subDetail.last, "the cascade tombstoned the sub-task too")
        assertNull(record(f.tasks.detail("no-such-task")).last)
    }

    @Test
    fun aWriteThatChangesNothingShownDoesntReEmit() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        f.tasks.create(inbox, TaskDraft("Inbox task"))
        val contents = record(f.tasks.listContents(inbox))
        assertEquals(1, contents.count)
        f.tasks.create(work, TaskDraft("Elsewhere"))
        assertEquals(1, contents.count, "a task in another list leaves the Inbox's contents equal")
        f.tasks.create(inbox, TaskDraft("Another"))
        assertEquals(2, contents.count)
    }

    @Test
    fun tombstonesNeverAppear() = runTest {
        val f = RepoFixture()
        val work = f.lists.create("Work").id
        val keep = f.tasks.create(inbox, TaskDraft("Keep")).id
        val sub = f.tasks.createSubtask(keep, "Gone sub-task").id
        val gone = f.tasks.create(inbox, TaskDraft("Gone task")).id
        f.tasks.createSubtask(gone, "Its sub-task")
        f.tasks.create(work, TaskDraft("In a gone list"))
        f.tasks.delete(sub)
        f.tasks.delete(gone)
        f.lists.delete(work)

        assertEquals(listOf(inbox), record(f.lists.lists()).last.map { it.list.id })
        val inboxNow = record(f.tasks.listContents(inbox)).last!!
        assertEquals(listOf(keep), (inboxNow.open + inboxNow.completed).map { it.task.id })
        assertNull(inboxNow.open.single().progress, "the deleted sub-task isn't counted")
        assertTrue(record(f.tasks.checklist(keep)).last.items.isEmpty())
        assertNull(record(f.tasks.detail(gone)).last)
        assertNull(record(f.tasks.detail(sub)).last)
        assertTrue(record(f.tasks.search("gone")).last.isEmpty())
    }
}
