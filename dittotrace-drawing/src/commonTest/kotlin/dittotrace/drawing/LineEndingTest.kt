package dittotrace.drawing

import dittotrace.drawing.LineEnding.Style
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.toList
import kotlin.test.Test
import kotlin.test.assertEquals

class LineEndingTest {
    private fun shape(style: Style, length: Int, width: Int): List<Point> =
        LineEnding(style, length, width).outline(Point(1000, 2000), Angle.ZERO, LINE_WIDTH).toList()

    private fun ending(style: Style, length: Int, width: Int, stroke: Int = 0) = LineEnding(style, length, width, Stroke(stroke))

    @Test
    fun getEffectiveSizeUsesConfiguredAndAutoAxes() {
        assertEquals(Point(700, 300), ending(Style.ARROW, 700, 300).size(LINE_WIDTH))
        assertEquals(Point(700, 700), ending(Style.ARROW, 700, 0).size(LINE_WIDTH))
        assertEquals(Point(300, 300), ending(Style.ARROW, 0, 300).size(LINE_WIDTH))
        assertEquals(Point(500, 500), ending(Style.ARROW, 0, 0).size(LINE_WIDTH))
    }

    @Test
    fun getShapesProducesStyleGeometry() {
        assertEquals(emptyList(), shape(Style.NONE, 300, 200))
        assertEquals(listOf(Point(1000, 2000), Point(700, 2100), Point(700, 1900), Point(1000, 2000)), shape(Style.ARROW, 300, 200))
        assertEquals(listOf(Point(700, 1900), Point(1000, 2000), Point(700, 2100)), shape(Style.ARROW_OPEN, 300, 200))
        assertEquals(
            listOf(Point(1200, 2100), Point(1200, 1900), Point(800, 1900), Point(800, 2100), Point(1200, 2100)),
            shape(Style.SQUARE, 400, 200),
        )
        val circle = shape(Style.CIRCLE, 400, 200)
        assertEquals(33, circle.size)
        assertEquals(Point(1200, 2000), circle.first())
        assertEquals(Point(1200, 2000), circle.last())
    }

    @Test
    fun openArrowOrientationUsesVisualLength() {
        assertEquals(0, ending(Style.NONE, 800, 300).aimLength(LINE_WIDTH))
        assertEquals(800, ending(Style.ARROW, 800, 300).aimLength(LINE_WIDTH))
        assertEquals(400, ending(Style.CIRCLE, 800, 300).aimLength(LINE_WIDTH))
        assertEquals(400, ending(Style.SQUARE, 800, 300).aimLength(LINE_WIDTH))
        assertEquals(800, ending(Style.ARROW_OPEN, 800, 300).aimLength(LINE_WIDTH))
        assertEquals(500, ending(Style.ARROW_OPEN, 0, 0).aimLength(LINE_WIDTH))
    }

    @Test
    fun getShortenDepthUsesEndpointPolicy() {
        assertEquals(0, ending(Style.NONE, 800, 300).shortening(LINE_WIDTH))
        assertEquals(800, ending(Style.ARROW, 800, 300).shortening(LINE_WIDTH))
        assertEquals(0, ending(Style.ARROW_OPEN, 800, 300).shortening(LINE_WIDTH))
        assertEquals(400, ending(Style.CIRCLE, 800, 300).shortening(LINE_WIDTH))
        assertEquals(400, ending(Style.SQUARE, 800, 300).shortening(LINE_WIDTH))
        assertEquals(500, ending(Style.ARROW, 0, 0).shortening(LINE_WIDTH))
        assertEquals(250, ending(Style.CIRCLE, 0, 0).shortening(LINE_WIDTH))
        assertEquals(250, ending(Style.SQUARE, 0, 0).shortening(LINE_WIDTH))
        assertEquals(750, ending(Style.ARROW, 800, 300, 100).shortening(LINE_WIDTH))
        assertEquals(350, ending(Style.CIRCLE, 800, 300, 100).shortening(LINE_WIDTH))
        assertEquals(0, ending(Style.SQUARE, 100, 300, 300).shortening(LINE_WIDTH))
    }

    private companion object {
        const val LINE_WIDTH = 100
    }
}
