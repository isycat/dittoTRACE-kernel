package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShapeJoiningTest {
    private fun joined(vararg figures: Figure): List<Figure> {
        val board = Board().edited {
            figures.forEachIndexed { i, figure -> add(BoardShape(Uuid(1, i.toLong()), Graphic(figure), Layer.EDGE_CUTS)) }
        }
        val now = board.withShapesJoined(figures.indices.toList(), 3_000_000)
        return figures.indices.map { (now.items[it] as BoardShape).figure }
    }

    private fun line(x1: Int, y1: Int, x2: Int, y2: Int) = Figure.Segment(Point(x1, y1), Point(x2, y2))

    @Test
    fun linesInLineAreJoinedOverSmallGaps() {
        val (a, b) = joined(line(0, 0, 1_000_000, 10_000), line(1_000_100, 10_100, 2_000_100, 20_100))
        assertEquals(line(0, 0, 1_000_050, 10_050), a)
        assertEquals(line(1_000_050, 10_050, 2_000_100, 20_100), b)
        val near = joined(line(0, 0, 1_000_000, 0), line(1_009_000, 0, 2_009_000, 0))
        assertEquals((near[0] as Figure.Segment).end, (near[1] as Figure.Segment).start)
        val far = listOf(line(0, 0, 1_000_000, 0), line(1_011_000, 0, 2_011_000, 0))
        assertEquals<List<Figure>>(far, joined(far[0], far[1]))
        val farther = listOf(line(0, 0, 1_000_000, 10_000), line(2_000_000, 20_000, 3_000_000, 30_000))
        assertEquals<List<Figure>>(farther, joined(farther[0], farther[1]))
    }

    @Test
    fun linesThatMakeACornerGoOnToIt() {
        val (a, b) = joined(line(0, 0, 999_000, 0), line(1_000_000, 1000, 1_000_000, 1_000_000))
        assertEquals(line(0, 0, 1_000_000, 0), a)
        assertEquals(line(1_000_000, 0, 1_000_000, 1_000_000), b)
    }

    @Test
    fun linesGoToArcsAndCurves() {
        val arc = Figure.Arc.through(Point(1_000_500, 0), Point(1_500_500, 500_000), Point(2_000_500, 0))
        val curve = Figure.Bezier(Point(2_000_900, 0), Point(2_000_900, -9000), Point(3_000_000, 9000), Point(3_000_000, 0))
        val end = line(3_000_100, 100, 9_000_000, 0)
        val (first, second, third, last) = joined(line(0, 0, 1_000_000, 0), arc, curve, end)
        assertEquals(line(0, 0, 1_000_500, 0), first)
        assertEquals(arc, second)
        assertEquals(curve.copy(start = Point(2_000_500, 0), startControl = Point(2_000_500, -9000)), third)
        assertEquals(line(3_000_000, 0, 9_000_000, 0), last)
    }

    @Test
    fun aRingIsClosedWhereverItBegins() {
        val ring = listOf(
            line(1000, 0, 9_000_000, 0),
            line(9_000_500, 8_999_000, 9_000_500, 200),
            line(9_000_000, 9_000_000, 500, 9_000_000),
            line(0, 300, 0, 8_999_500),
        )
        val corners = setOf(Point(0, 0), Point(9_000_500, 0), Point(9_000_500, 9_000_000), Point(0, 9_000_000))
        for (first in ring.indices) {
            val now = joined(ring[first], ring[(first + 1) % 4], ring[(first + 2) % 4], ring[(first + 3) % 4])
            val ends = now.flatMap { (it as Figure.Segment).run { listOf(start, end) } }
            assertEquals(corners, ends.toSet())
            assertTrue(ends.groupingBy { it }.eachCount().values.all { it == 2 })
        }
    }

    @Test
    fun closedShapesStayAsTheyAre() {
        val circle = Figure.Circle(Point.ZERO, Point(1_000_000, 0))
        val line = line(1_000_100, 0, 5_000_000, 0)
        assertEquals(listOf(circle, line), joined(circle, line))
    }
}
