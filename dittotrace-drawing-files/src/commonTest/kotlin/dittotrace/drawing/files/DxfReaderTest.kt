package dittotrace.drawing.files

import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DxfReaderTest {
    /** A file with [entities], each of its codes and values parted by spaces. */
    private fun dxf(entities: String, blocks: String = "", units: Int = 4): String {
        fun lines(text: String) = text.trim().split(Regex("\\s+")).joinToString("\n")
        return lines(
            "0 SECTION 2 HEADER 9 \$INSUNITS 70 $units 0 ENDSEC 0 SECTION 2 BLOCKS $blocks 0 ENDSEC 0 SECTION 2 ENTITIES $entities 0 ENDSEC 0 EOF",
        )
    }

    private fun figures(text: String): List<Figure> = readDxf(text).shapes.map { it.graphic.figure }

    private fun mm(x: Double, y: Double) = Point((x * 1_000_000).toInt(), (y * 1_000_000).toInt())

    private fun assertNear(expected: Point, actual: Point, by: Int = 2) =
        assertTrue(abs(expected.x - actual.x) <= by && abs(expected.y - actual.y) <= by, "$actual is not at $expected")

    @Test
    fun linesAndCirclesHaveTheirSizeAndYDown() {
        val figures = figures(dxf("0 LINE 8 Edge 10 0 20 0 11 1 21 2 0 CIRCLE 8 Edge 10 5 20 5 40 1.5", units = 1))
        assertEquals(Figure.Segment(Point(0, 0), mm(25.4, -50.8)), figures[0])
        val circle = assertIs<Figure.Circle>(figures[1])
        assertEquals(mm(127.0, -127.0) to 38_100_000, circle.center to circle.radius)
        assertEquals(listOf("Edge"), readDxf(dxf("0 LINE 8 Edge 10 0 20 0 11 1 21 2")).layers)
    }

    @Test
    fun aPolylineWithBulgesIsClosedAndRound() {
        // A slot 10 long and 4 wide.
        val slot = "0 LWPOLYLINE 90 4 70 1 10 0 20 0 10 10 20 0 42 1 10 10 20 4 10 0 20 4 42 1"
        val figures = figures(dxf(slot))
        assertEquals(listOf(Figure.Segment::class, Figure.Arc::class, Figure.Segment::class, Figure.Arc::class), figures.map { it::class })
        val arc = figures[1] as Figure.Arc
        assertNear(mm(10.0, -2.0), arc.center)
        assertNear(mm(12.0, -2.0), arc.mid)
        assertEquals(setOf(mm(10.0, 0.0), mm(10.0, -4.0)), setOf(arc.start, arc.end))
        assertNear(mm(-2.0, -2.0), (figures[3] as Figure.Arc).mid)
    }

    @Test
    fun straightPolylinesAreOneShape() {
        val old = "0 POLYLINE 70 1 0 VERTEX 10 0 20 0 0 VERTEX 10 3 20 0 0 VERTEX 10 3 20 3 0 SEQEND"
        val polygon = assertIs<Figure.Polygon>(figures(dxf(old)).single())
        assertTrue(polygon.line.isClosed)
        assertEquals(3, polygon.line.points.size)
    }

    @Test
    fun arcsGoTheRightWayAlsoWhereTheyAreTurnedOver() {
        val arc = assertIs<Figure.Arc>(figures(dxf("0 ARC 10 0 20 0 40 2 50 0 51 90")).single())
        assertNear(mm(1.414213, -1.414213), arc.mid)
        val over = assertIs<Figure.Arc>(figures(dxf("0 ARC 10 0 20 0 40 2 50 0 51 90 230 -1")).single())
        assertNear(mm(-1.414213, -1.414213), over.mid)
    }

    @Test
    fun blocksArePlacedTurnedAndScaled() {
        val block = "0 BLOCK 2 HOLE 10 1 20 0 0 CIRCLE 8 0 10 2 20 0 40 0.5 0 ENDBLK"
        val insert = "0 INSERT 8 Holes 2 HOLE 10 10 20 0 41 2 42 2 50 90 70 2 44 5"
        val drawing = readDxf(dxf(insert, block))
        val circles = drawing.shapes.map { it.graphic.figure as Figure.Circle }
        assertNear(mm(10.0, -2.0), circles[0].center)
        assertNear(mm(10.0, -7.0), circles[1].center)
        assertEquals(listOf("Holes"), drawing.layers)
        assertEquals(1_000_000, circles[0].radius)
    }

    @Test
    fun splinesAndEllipsesBecomeCurves() {
        val spline = "0 SPLINE 70 8 71 3 40 0 40 0 40 0 40 0 40 1 40 1 40 1 40 1 10 0 20 0 10 1 20 2 10 3 20 2 10 4 20 0"
        assertEquals(Figure.Bezier(mm(0.0, 0.0), mm(1.0, -2.0), mm(3.0, -2.0), mm(4.0, 0.0)), figures(dxf(spline)).single())
        // A quarter of a circle as a spline of the second degree with weights.
        val round = "0 SPLINE 71 2 40 0 40 0 40 0 40 1 40 1 40 1 41 1 41 0.7071067811865476 41 1 10 1 20 0 10 1 20 1 10 0 20 1"
        for (part in figures(dxf(round))) {
            assertEquals(
                1e6,
                (part as Figure.Bezier).end.let {
                    kotlin.math.hypot(it.x.toDouble(), it.y.toDouble())
                },
                2.0,
            )
        }
        val ellipse = figures(dxf("0 ELLIPSE 10 0 20 0 11 4 21 0 40 0.5 41 0 42 1.5707963267948966"))
        assertNear(mm(0.0, -2.0), (ellipse.last() as Figure.Bezier).end)
    }

    @Test
    fun whatCannotBeReadIsSaid() {
        val drawing = readDxf(dxf("0 TEXT 10 0 20 0 1 Hi 0 TEXT 10 0 20 0 1 Ho 0 LINE 10 0 20 0 11 1 21 0", units = 0))
        assertEquals(2, drawing.notices.size)
        assertTrue("TEXT (2)" in drawing.notices[1])
        assertEquals(1, drawing.shapes.size)
        assertFailsWith<IllegalArgumentException> { readDxf("hello\nworld") }
    }
}
