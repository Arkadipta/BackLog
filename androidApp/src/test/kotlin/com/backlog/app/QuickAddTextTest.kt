package com.backlog.app

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.backlog.app.ui.quickadd.ContextWord
import com.backlog.app.ui.quickadd.TextChange
import com.backlog.app.ui.quickadd.contextToken
import com.backlog.app.ui.quickadd.shifted
import com.backlog.model.TextSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Quick-add's text rules, which are the Mac's (4.3). */
class QuickAddTextTest {
    /** `|` is the caret. */
    private fun field(text: String) = TextFieldValue(text.replace("|", ""), TextRange(text.indexOf('|')))

    private fun change(old: String, new: String) = TextChange.between(field(old), field(new))

    @Test fun literalRangesFollowEdits() {
        val ranges = listOf(TextSpan(4, 12))
        fun shift(start: Int, end: Int, length: Int) = ranges.shifted(TextChange(start, end, length))
        assertEquals(listOf(TextSpan(7, 15)), shift(0, 0, 3))
        assertEquals(listOf(TextSpan(2, 10)), shift(0, 2, 0))
        assertEquals(ranges, shift(12, 12, 1))
        assertEquals(listOf(TextSpan(6, 14)), shift(4, 4, 2))
        // Typing inside widens it; deleting any of it drops it.
        assertEquals(listOf(TextSpan(4, 14)), shift(6, 6, 2))
        assertEquals(emptyList<TextSpan>(), shift(11, 12, 0))
        assertEquals(emptyList<TextSpan>(), shift(2, 5, 1))
    }

    @Test fun editsAreReadFromTheTextsAndCarets() {
        assertEquals(TextChange(5, 5, 4), change("Call |bank", "Call the |bank"))
        assertEquals(TextChange(1, 2, 2), change("ab|c", "aXY|c"))
        // Of the two l's, the one behind the caret went, and a repeated letter was typed at it.
        assertEquals(TextChange(2, 3, 0), change("cal|l", "ca|l"))
        assertEquals(TextChange(3, 4, 0), change("call|", "cal|"))
        assertEquals(TextChange(4, 4, 1), change("call|", "calll|"))
        // A keyboard correcting the word it composed.
        assertEquals(TextChange(3, 3, 1), change("tomr|", "tomor|"))
    }

    @Test fun contextsAreSuggestedAtTheEndOfAWord() {
        fun word(text: String) = ContextWord.at(text.indexOf('|'), text.replace("|", ""))
        assertEquals(ContextWord(4, 7, "er"), word("Buy @er|"))
        assertEquals(ContextWord(4, 5, ""), word("Buy @| milk"))
        assertNull("inside a word", word("Buy @e|r"))
        assertNull("an email address", word("me@er|"))
        assertNull("escaped", word("Buy \\@er|"))
        assertNull("quoted", word("Buy @\"er|"))
        assertNull("no sigil", word("Buy er|"))
        assertNull("the caret is elsewhere", word("Buy @er |"))
        val names = listOf("calls", "Errands", "errors", "er")
        assertEquals(listOf("Errands", "errors"), word("Buy @er|")!!.suggestions(names))
        assertEquals(names, word("Buy @|")!!.suggestions(names))
    }

    @Test fun aNameThatIsntPlainIsQuoted() {
        assertEquals("@at-home_2", contextToken("at-home_2"))
        assertEquals("@\"deep work\"", contextToken("deep work"))
    }
}
