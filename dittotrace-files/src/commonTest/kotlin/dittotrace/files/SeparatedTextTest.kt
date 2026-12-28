package dittotrace.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SeparatedTextTest {
    @Test
    fun cellsAreFoundByTheirTitles() {
        val table = SeparatedText("\uFEFFPart,Stock\r\nC1,20\r\n\r\nC2\r\n")
        assertTrue(table.has("part") && !table.has("price"))
        assertEquals(listOf("C1" to "20", "C2" to ""), table.rows.map { it["PART"] to it["Stock"] })
        assertEquals("20", table.rows.first()["Price", "Stock"])
        assertFalse(SeparatedText("").has("Part"))
    }

    @Test
    fun quotedCellsKeepMarksQuotesAndLines() {
        val row = SeparatedText("a;b;c\n\"1;2\"; \"say \"\"no\"\"\";\"two\nlines\"", mark = ';').rows.single()
        assertEquals(listOf("1;2", "say \"no\"", "two\nlines"), listOf(row["a"], row["b"], row["c"]))
    }
}
