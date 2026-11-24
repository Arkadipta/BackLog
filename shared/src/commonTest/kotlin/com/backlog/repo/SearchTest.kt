package com.backlog.repo

import com.backlog.db.Seeds
import com.backlog.model.SearchHit
import com.backlog.model.TextSpan
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Full-text search over titles and notes (1.5, D9). */
class SearchTest {
    private val inbox = Seeds.INBOX_ID

    private suspend fun RepoFixture.add(title: String, notes: String? = null): String =
        tasks.create(inbox, TaskDraft(title, notesMd = notes)).id

    private fun SearchHit.highlightedTitle(): List<String> = titleHighlights.map { task.title.substring(it.start, it.end) }

    private fun SearchHit.highlightedNotes(): List<String> =
        notesSnippet!!.let { s -> s.highlights.map { s.text.substring(it.start, it.end) } }

    @Test
    fun findsTitlesAndNotesByPrefix() = runTest {
        val f = RepoFixture()
        val groceries = f.add("Buy groceries")
        val bank = f.add("Call the bank", notes = "Ask about the **mortgage** rate")
        f.add("Unrelated")

        assertEquals(listOf(groceries), record(f.tasks.search("gro")).last.map { it.task.id })
        val hit = record(f.tasks.search("MORT")).last.single()
        assertEquals(bank, hit.task.id)
        assertTrue(hit.titleHighlights.isEmpty())
        assertEquals(listOf("mortgage"), hit.highlightedNotes())
        assertEquals("Ask about the **mortgage** rate", hit.notesSnippet!!.text)
        // Every word must match, in either field.
        assertEquals(listOf(bank), record(f.tasks.search("bank rate")).last.map { it.task.id })
        assertTrue(record(f.tasks.search("bank groceries")).last.isEmpty())
    }

    @Test
    fun titleHighlightsAreUtf16SpansOfTheFullTitle() = runTest {
        val f = RepoFixture()
        f.add("Crème brûlée for Zoë 🎂 party, then crème again")
        val hit = record(f.tasks.search("creme zoe party")).last.single()
        assertEquals(listOf("Crème", "Zoë", "party", "crème"), hit.highlightedTitle())
        assertNull(hit.notesSnippet)
    }

    @Test
    fun aSnippetMarksMatchesInLongNotesAndKeepsMarkdownBrackets() = runTest {
        val f = RepoFixture()
        val filler = (1..60).joinToString(" ") { "word$it" }
        f.add("Passport", notes = "$filler then book an [appointment](https://example.com) early. $filler")
        val hit = record(f.tasks.search("appoint")).last.single()
        val snippet = assertNotNull(hit.notesSnippet)
        assertEquals(listOf("appointment"), hit.highlightedNotes())
        assertTrue(snippet.text.startsWith("…") && snippet.text.endsWith("…"), snippet.text)
        assertTrue("[appointment](" in snippet.text, snippet.text)
        assertTrue('\u0002' !in snippet.text && '\u0003' !in snippet.text)
    }

    @Test
    fun ranksOpenFirstThenTitleMatchesThenMoreMatchesThenNewest() = runTest {
        val f = RepoFixture()
        val doneTitle = f.add("Milk the cow")
        f.tasks.complete(doneTitle)
        val notesOnce = f.add("Shopping", notes = "milk")
        val notesTwice = f.add("Errands", notes = "milk, and more milk")
        val titleOld = f.add("Milk")
        val titleNew = f.add("Oat milk")
        val doneNotes = f.add("Old list", notes = "milk")
        f.tasks.complete(doneNotes)

        assertEquals(
            listOf(titleNew, titleOld, notesTwice, notesOnce, doneTitle, doneNotes),
            record(f.tasks.search("milk")).last.map { it.task.id },
        )
    }

    @Test
    fun findsSubTasks() = runTest {
        val f = RepoFixture()
        val parent = f.add("Pack")
        val sub = f.tasks.createSubtask(parent, "Phone charger").id
        val hit = record(f.tasks.search("charg")).last.single()
        assertEquals(sub, hit.task.id)
        assertEquals(parent, hit.task.parentId)
    }

    @Test
    fun reEmitsAfterWritesAndHidesTombstones() = runTest {
        val f = RepoFixture()
        val id = f.add("Water plants")
        val hits = record(f.tasks.search("garden"))
        assertTrue(hits.last.isEmpty())
        f.tasks.setNotes(id, "and the garden")
        assertEquals(listOf(id), hits.last.map { it.task.id })
        f.tasks.setTitle(id, "Water the garden")
        assertEquals(listOf(TextSpan(10, 16)), hits.last.single().titleHighlights)
        f.tasks.delete(id)
        assertTrue(hits.last.isEmpty())
        f.history.undo(f.tasks.complete(f.add("Garden tools")).undo)
        assertEquals(listOf("Garden tools"), hits.last.map { it.task.title })
    }

    @Test
    fun typedTextIsNeverQuerySyntax() = runTest {
        val f = RepoFixture()
        f.add("Pay rent OR else")
        f.add("Email \"Sam\" re: NOT-urgent", notes = "e-mail first")
        f.add("Something else")
        for (blank in listOf("", "   ", "\"", "*", "-", "!?")) {
            assertTrue(record(f.tasks.search(blank)).last.isEmpty(), "'$blank'")
        }
        assertEquals(listOf("Pay rent OR else"), record(f.tasks.search("rent OR")).last.map { it.task.title })
        assertEquals(1, record(f.tasks.search("\"sam\" not-urg")).last.size)
        assertEquals(1, record(f.tasks.search("e-mail")).last.size)
        assertEquals(2, record(f.tasks.search("re:")).last.size, "re: is the prefix re, which rent also has")
        assertTrue(record(f.tasks.search("rent NEAR")).last.isEmpty(), "NEAR is a word, not an operator")
    }

    @Test
    fun buildsOnePrefixPhrasePerWord() {
        assertEquals("\"buy*\" \"milk*\"", SearchQuery.matchExpression("  buy\tmilk "))
        assertEquals("\"e-mail*\"", SearchQuery.matchExpression("\"e-mail*\""))
        assertEquals("\"re*\" \"don't*\"", SearchQuery.matchExpression("(re: don't)"))
        assertNull(SearchQuery.matchExpression(" - * \" "))
    }
}
