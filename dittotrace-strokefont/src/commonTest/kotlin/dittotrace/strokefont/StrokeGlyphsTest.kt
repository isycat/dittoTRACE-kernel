package dittotrace.strokefont

import kotlin.test.Test
import kotlin.test.assertEquals

class StrokeGlyphsTest {
    @Test
    fun everyCharacterHasAGlyph() {
        assertEquals(65_487, StrokeGlyphs.count)
        assertEquals("JZ", glyph(' '))
        assertEquals("I[MUWU RK[RFY[", glyph('A'))
        for (index in 0 until StrokeGlyphs.count) {
            val page = StrokeGlyphs.page(index)
            assertEquals(0, (page.end(index) - page.start(index)) % 2, "glyph $index")
        }
    }

    private fun glyph(character: Char): String {
        val index = character.code - ' '.code
        val page = StrokeGlyphs.page(index)
        return page.data.decodeToString(page.start(index), page.end(index))
    }
}
