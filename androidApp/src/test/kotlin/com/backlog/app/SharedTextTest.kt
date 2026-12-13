package com.backlog.app

import com.backlog.app.capture.SharedText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the share sheet hands the quick-add window (4.6). */
class SharedTextTest {
    private fun shared(subject: String?, text: String?) = SharedText.from(subject, text)

    @Test fun chromeSendsThePagesTitleAsTheSubjectAndTheLinkAsTheText() {
        assertEquals(
            SharedText("Network Momentum – a paper", "https://example.org/papers/nm?id=4"),
            shared("Network Momentum – a paper", "https://example.org/papers/nm?id=4"),
        )
    }

    @Test fun textAroundALinkIsTheTitle() {
        assertEquals(SharedText("Look at this thread", "https://x.com/a/status/1"), shared(null, "Look at this thread https://x.com/a/status/1"))
    }

    @Test fun textAroundALinkGoesInTheNotesWhenTheSubjectIsTheTitle() {
        assertEquals(
            SharedText("A thread", "Look at this https://x.com/a/status/1"),
            shared("A thread", "Look at this https://x.com/a/status/1"),
        )
    }

    @Test fun aTitleThenALinkGivesTheTitleAndJustTheLink() {
        // As YouTube and others write it: the text and the link on their own line.
        assertEquals(SharedText("How to fix a tap", "https://youtu.be/abc"), shared(null, "How to fix a tap\nhttps://youtu.be/abc"))
        assertEquals(SharedText("Read later", "https://a.example/b"), shared(null, "Read later - https://a.example/b"))
    }

    @Test fun aBareLinkIsTitledByItsHost() {
        assertEquals(SharedText("github.com", "https://www.github.com/a/b"), shared(null, "https://www.github.com/a/b"))
    }

    @Test fun punctuationAfterALinkIsntPartOfIt() {
        assertEquals(SharedText("Read later", "https://a.example/x"), shared(null, "Read later: https://a.example/x."))
        assertEquals(SharedText("Read", "https://a.example/x"), shared("Read", "https://a.example/x)."))
        // Wikipedia's own brackets stay.
        assertEquals(
            SharedText("Mercury", "https://en.wikipedia.org/wiki/Mercury_(planet)"),
            shared("Mercury", "https://en.wikipedia.org/wiki/Mercury_(planet)"),
        )
    }

    @Test fun plainTextIsTheTitle() {
        assertEquals(SharedText("Buy milk and eggs", null), shared(null, "  Buy milk and eggs \n"))
    }

    @Test fun severalLinesGiveTheFirstAsTitleAndAllInTheNotes() {
        assertEquals(SharedText("Packing list", "Packing list\n- charger\n- passport"), shared(null, "Packing list\n- charger\n- passport"))
    }

    @Test fun aSubjectWithTextMakesTheTextTheNotes() {
        assertEquals(SharedText("Meeting notes", "We agreed on Friday."), shared("Meeting notes", "We agreed on Friday."))
    }

    @Test fun aLongTitleIsCutAtAWord() {
        val long = "word ".repeat(40).trim()
        val result = shared(null, long)!!
        assertEquals(true, result.title.endsWith("…"))
        assertEquals(true, result.title.length <= 120)
        assertEquals(false, result.title.removeSuffix("…").endsWith(" "))
        assertEquals(long, result.notes)
    }

    @Test fun quickAddTokensAreLeftAsTheyAre() {
        // The window shows the title as plain text, so "today" and "+1" don't become a date or a list.
        assertEquals(SharedText("Top 10 things to do today +1", null), shared(null, "Top 10 things to do today +1"))
    }

    @Test fun nothingUsableIsNull() {
        assertNull(shared(null, null))
        assertNull(shared("  ", " \n "))
    }
}
