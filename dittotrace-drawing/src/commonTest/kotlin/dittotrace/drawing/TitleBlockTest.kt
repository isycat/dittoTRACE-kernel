package dittotrace.drawing

import kotlin.test.Test
import kotlin.test.assertEquals

class TitleBlockTest {
    private val block = (1..4).fold(TitleBlock(title = "title", date = "date", company = "company")) { block, number ->
        block.withComment(number, "comment$number")
    }

    @Test
    fun simpleAccess() {
        assertEquals("title", block.title)
        assertEquals("date", block.date)
        assertEquals("company", block.company)
        assertEquals("", block.revision)
        assertEquals(listOf("comment1", "comment2", "comment3", "comment4"), (1..4).map(block::comment))
    }
}
