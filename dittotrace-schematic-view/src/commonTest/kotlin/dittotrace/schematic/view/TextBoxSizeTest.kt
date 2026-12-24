package dittotrace.schematic.view

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.schematic.Margins
import dittotrace.schematic.TextBoxContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextBoxSizeTest {
    private fun box(text: String, margin: Int = 0, width: Int = 508_000, isUpright: Boolean = false): TextBoxContent {
        val format = TextFormat(Point(12700, 12700), angle = if (isUpright) Angle.QUARTER else Angle.ZERO)
        return TextBoxContent(StyledText(text, format), Point.ZERO, Point(width, 127_000), Margins(margin))
    }

    private fun size(box: TextBoxContent) = box.leastSize(box.content.text)

    @Test
    fun boxNeedsTheHeightOfItsLines() {
        val short = size(box("A"))
        assertEquals(0, short.x)
        assertTrue(short.y > 0)
        assertTrue(size(box("A\nB\nC")).y > short.y)
        assertEquals(short.y + 50_800, size(box("A", margin = 25_400)).y)
        assertEquals(Point.ZERO, size(box("", margin = 25_400)))
    }

    @Test
    fun narrowBoxNeedsMoreLines() {
        val text = "This is a very long line of text that goes past the side of the box"
        assertEquals(0, size(box(text)).x)
        assertTrue(size(box(text, width = 254_000)).y > size(box(text)).y)
    }

    @Test
    fun uprightTextNeedsWidth() {
        val upright = size(box("Test", isUpright = true))
        assertEquals(Point(size(box("Test")).y, 0), upright)
    }
}
