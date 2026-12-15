package com.backlog.app

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.backlog.app.ui.quickadd.ContextWord
import com.backlog.app.ui.quickadd.TextChange
import com.backlog.app.ui.quickadd.contextToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Quick-add's text rules, which are the Mac's (4.3). How turned-back text follows edits is shared (`LiteralRangesTest`). */
class QuickAddTextTest {
    /** `|` is the caret. */
    private fun field(text: String) = TextFieldValue(text.replace("|", ""), TextRange(text.indexOf('|')))

    private fun change(old: String, new: String) = TextChange.between(field(old), field(new))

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
