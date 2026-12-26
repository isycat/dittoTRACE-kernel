package dittotrace.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextQueryTest {
    @Test
    fun plainTextIsFoundWhateverItsCase() {
        assertEquals(listOf(0..2, 4..6), TextQuery("10k").find("10K 10k"))
        assertEquals(listOf(4..6), TextQuery("10k", matchesCase = true).find("10K 10k"))
        assertEquals("a.b x", TextQuery("*").replace("a.b *", "x"))
        assertEquals("\$1", TextQuery("a").replace("a", "\$1"))
    }

    @Test
    fun wholeWordsStandAlone() {
        val word = TextQuery("R1", isWholeWord = true)
        assertEquals("R2, R10, AR1, R1_, R2", word.replace("R1, R10, AR1, R1_, r1", "R2"))
        assertFalse(word.isIn("R12"))
    }

    @Test
    fun wildcardsAreForAllOfAText() {
        val query = TextQuery("C?_*", TextQuery.Kind.WILDCARDS)
        assertTrue(query.isIn("C1_0402"))
        assertFalse(query.isIn("XC1_0402"))
        assertEquals("new", query.replace("c2_", "new"))
    }

    @Test
    fun patternsCanUseWhatTheyFound() {
        val query = TextQuery("""(\d+)uF""", TextQuery.Kind.PATTERN)
        assertEquals("100 µF, 4 µF \$", query.replace("100uF, 4uF \$", "\$1 µF"))
        assertEquals("\$", query.replace("1uF", "$$"))
        assertEquals("", query.replace("1uF", "\$7"))
        assertFalse(TextQuery("(", TextQuery.Kind.PATTERN).isRight)
        assertEquals("(", TextQuery("(", TextQuery.Kind.PATTERN).replace("(", "x"))
    }

    @Test
    fun nothingIsNowhere() {
        assertFalse(TextQuery("").isIn("a"))
        assertFalse(TextQuery("x*", TextQuery.Kind.PATTERN).isIn("abc"))
    }
}
