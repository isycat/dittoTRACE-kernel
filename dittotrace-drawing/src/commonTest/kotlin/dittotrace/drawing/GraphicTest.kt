package dittotrace.drawing

import dittotrace.drawing.LineEnding.Style
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.Ellipse
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.distanceTo
import dittotrace.geometry.first
import dittotrace.geometry.last
import dittotrace.geometry.normalized
import dittotrace.geometry.normalized180
import dittotrace.geometry.toList
import dittotrace.geometry.toReal
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GraphicTest {
    private val straight = Figure.Segment(Point(0, 0), Point(1000, 0))
    private val straightCurve = Figure.Bezier(Point(0, 0), Point(300, 0), Point(700, 0), Point(1000, 0))
    private val quarter = Figure.Arc.about(Point.ZERO, Point(LARGE, 0), Point(0, LARGE))
    private val bow = Figure.Bezier(Point.ZERO, Point(200 * MIL, 400 * MIL), Point(600 * MIL, 400 * MIL), Point(800 * MIL, 0))

    private fun ending(style: Style, length: Int, width: Int = length, stroke: Int = 0) = LineEnding(style, length, width, Stroke(stroke))

    private fun drawn(figure: Figure, width: Int, start: LineEnding = LineEnding.NONE, end: LineEnding = LineEnding.NONE) =
        Graphic(figure, Stroke(width), startEnding = start, endEnding = end)

    private fun hatched(figure: Figure, kind: Fill.Kind = Fill.Kind.HATCH) = Graphic(figure, Stroke(4 * MIL), Fill(kind))

    private fun Graphic.hatching() = hatching(stroke.width, stroke.width * 10, ERROR)

    private fun assertClose(expected: RealPoint, actual: RealPoint) =
        assertTrue(expected.distanceTo(actual) < 1e-3, "$expected, not $actual")

    private fun assertClose(expected: Angle, actual: Angle, by: Double = 1e-6) =
        assertTrue(abs((expected - actual).normalized180().degrees) <= by, "$expected, not $actual")

    @Test
    fun ellipseBasicAccessors() {
        assertTrue(Figure.Ellipse(Point(100, 200), 500, 300, Angle(30.0)).isClosed)
    }

    @Test
    fun ellipseArcIsOpenCurve() {
        assertFalse(Figure.Ellipse(Point.ZERO, 500, 300, Angle.ZERO, Angle.ZERO, Angle.HALF).isClosed)
    }

    @Test
    fun ellipseArcEndingTangentsFollowBody() {
        fun check(major: Int, minor: Int, rotation: Double, from: Double, to: Double) {
            val figure = Figure.Ellipse(Point.ZERO, major, minor, Angle(rotation), Angle(from), Angle(to))
            val body = figure.toPolyline(1)
            val (start, end) = figure.outwardAngles(LineEnding.NONE, LineEnding.NONE, 0)
            assertClose(Angle.between(body[1], body[0]), start, 0.5)
            assertClose(Angle.between(body[body.size - 2], body.last()), end, 0.5)
        }
        check(20_000_000, 5_000_000, 0.0, 0.0, 90.0)
        check(20_000_000, 5_000_000, 0.0, 45.0, 135.0)
        check(10_000_000, 5_000_000, 30.0, 20.0, 100.0)
        check(10_000_000, 10_000_000, 0.0, 90.0, 0.0)
    }

    @Test
    fun ellipsePerimeterForCircleCase() {
        assertEquals(2.0 * PI * 1000.0, Figure.Ellipse(Point.ZERO, 1000, 1000).curve().length, 1e-5)
    }

    @Test
    fun ellipseMakeEffectiveShapesNonEmpty() {
        assertTrue(Graphic(Figure.Ellipse(Point.ZERO, 500, 300)).shapes(ERROR).isNotEmpty())
    }

    private fun body(figure: Figure, width: Int, start: LineEnding, end: LineEnding = LineEnding.NONE): Segment? =
        drawn(figure, width, start, end).lines(ERROR).singleOrNull()?.let {
            if (it is Polyline) Segment(it.first(), it.last()) else (it as ThickSegment).segment
        }

    @Test
    fun shortenSegmentForEndingsTrimsStartAndEnd() {
        assertEquals(Segment(Point(100, 0), Point(900, 0)), body(straight, 20, ending(Style.ARROW, 100), ending(Style.CIRCLE, 200)))
    }

    @Test
    fun segmentOpenArrowLeavesBody() {
        assertEquals(Segment(Point(0, 0), Point(1000, 0)), body(straight, 20, ending(Style.ARROW_OPEN, 500)))
    }

    @Test
    fun segmentShorteningRejectsOverrun() {
        assertNull(body(straight, 20, ending(Style.ARROW, 600, 100), ending(Style.ARROW, 500, 100)))
        assertTrue(drawn(straight, 20, ending(Style.ARROW, 600, 200), ending(Style.ARROW, 500, 200)).lines(ERROR).isEmpty())
    }

    @Test
    fun segmentEndingTangentsPointOutward() {
        val (start, end) = straight.outwardAngles(LineEnding.NONE, LineEnding.NONE, 20)
        assertClose(Angle.HALF, start)
        assertClose(Angle.ZERO, end)
    }

    @Test
    fun openArrowBezierTangentsUseDepth() {
        val open = ending(Style.ARROW_OPEN, 300)
        val curve = Figure.Bezier(Point(0, 0), Point(1000, 0), Point(0, 1000), Point(1000, 1000))
        val (start, end) = curve.outwardAngles(open, open, 20)
        assertTrue(start.normalized().degrees in 180.0001..269.9999, "$start")
        assertTrue(end.normalized().degrees in 0.0001..89.9999, "$end")
    }

    @Test
    fun mirroredArcKeepsLineEndingOnSamePoint() {
        val arc = drawn(Figure.Arc.through(Point(1000, 0), Point(707, 707), Point(0, 1000)), 0, start = ending(Style.ARROW, 0))

        fun Graphic.endingPoint(): Point {
            assertTrue((startEnding.style == Style.NONE) != (endEnding.style == Style.NONE))
            return assertNotNull(figure.ends).let { if (startEnding.style != Style.NONE) it.a else it.b }
        }
        assertEquals(Point(-1000, 0), arc.mirrored(Point.ZERO, Flip.LEFT_RIGHT).endingPoint())
        assertEquals(Point(1000, 0), arc.mirrored(Point.ZERO, Flip.TOP_BOTTOM).endingPoint())
    }

    @Test
    fun lineEndingEndpointsUseShapeOwnedSources() {
        val a = Point(5, 5)
        val b = Point(100, 20)
        assertEquals(Segment(a, b), Figure.Segment(a, b).ends)
        assertEquals(Segment(a, b), Figure.Arc.through(a, Point(50, 0), b).ends)
        assertEquals(Segment(a, b), Figure.Bezier(a, Point(20, 0), Point(80, 100), b).ends)
        assertEquals(Segment(a, b), Figure.Polygon(Polyline(listOf(a, Point(50, 10), b))).ends)
    }

    @Test
    fun lineEndingEndpointsRejectInvalidPolys() {
        assertNull(Figure.Polygon(Polyline()).ends)
        assertNull(Figure.Polygon(Polyline(listOf(Point(5, 5)))).ends)
    }

    private fun assertCovers(box: Box, left: Int, top: Int, right: Int, bottom: Int) =
        assertTrue(box.left <= left && box.top <= top && box.right >= right && box.bottom >= bottom, "$box")

    private fun assertNear(expected: Point, actual: Point) =
        assertTrue((expected - actual).toReal().length <= 5000, "$expected, not $actual")

    @Test
    fun setAngleAndEnd() {
        val clockwise = Figure.Arc.turning(Point(-430_060_565, 113_472_820), Point(-428_880_000, 117_229_160), Angle(180.0))
        assertEquals(Point(-428_880_000, 117_229_160), clockwise.start)
        assertNear(Point(-431_241_130, 109_716_480), clockwise.end)
        val back = Figure.Arc.turning(Point(-434_923_630, 112_954_230), Point(-431_241_130, 109_716_480), Angle(-138.46654568595355))
        assertEquals(Point(-431_241_130, 109_716_480), back.end)
        assertNear(Point(-439_827_050, 112_936_200), back.start)
    }

    @Test
    fun setArcGeometry() {
        val right = Point(10_000_000, 0)
        val left = Point(-10_000_000, 0)
        for ((start, end) in listOf(right to left, left to right)) {
            val arc = Figure.Arc.through(start, Point(0, 10_000_000), end)
            assertEquals(Segment(right, left), Segment(arc.start, arc.end))
            assertNear(Point.ZERO, arc.center)
            assertEquals(10_000_000.0, arc.radius.toDouble(), 5000.0)
            assertEquals(180.0, arc.sweep.degrees, 0.1)
        }
    }

    @Test
    fun setArcGeometryKeepsMidWhenEndsSwap() {
        val mid = Point(6_000_000, 8_000_000)
        assertEquals(mid, Figure.Arc.through(Point(10_000_000, 0), mid, Point(-10_000_000, 0)).mid)
        assertEquals(mid, Figure.Arc.through(Point(-10_000_000, 0), mid, Point(10_000_000, 0)).mid)
    }

    @Test
    fun effectiveShapesIncludeClosedEnding() {
        assertCovers(drawn(straight, 20, end = ending(Style.CIRCLE, 400)).endingShapes().single().box, 800, -200, 1200, 200)
    }

    @Test
    fun effectiveShapesIncludeOpenArrowLegs() {
        val legs = drawn(straight, 20, end = ending(Style.ARROW_OPEN, 300, 200, 70)).endingShapes()
        assertEquals(listOf(70, 70), legs.map { (it as ThickSegment).width })
    }

    @Test
    fun bboxIncludesCenteredEnding() {
        assertCovers(drawn(straight, 20, end = ending(Style.SQUARE, 400)).box, 0, -200, 1200, 200)
    }

    @Test
    fun bboxUsesRotatedEndingGeometry() {
        val graphic = drawn(Figure.Segment(Point(0, 0), Point(1000, 1000)), 20, end = ending(Style.SQUARE, 400))
        assertCovers(graphic.endingShapes().single().box, 718, 718, 1282, 1282)
    }

    private fun Graphic.polygons() = PolygonSet().also { addTo(it, 0, 1, ErrorSide.OUTSIDE) }

    @Test
    fun polygonConversionAppendsEndings() {
        val body = drawn(straight, 20).polygons().box
        val whole = drawn(straight, 20, end = ending(Style.SQUARE, 400)).polygons().box
        assertTrue(whole.right > body.right && whole.top < body.top && whole.bottom > body.bottom)
    }

    @Test
    fun effectiveShapesShortenArrowBody() {
        val shapes = drawn(straight, 20, end = ending(Style.ARROW, 200)).shapes(ERROR)
        assertEquals(Segment(Point(0, 0), Point(800, 0)), shapes.firstNotNullOf { it as? ThickSegment }.segment)
        assertEquals(Segment(Point(0, 0), Point(800, 0)), body(straight, 20, LineEnding.NONE, ending(Style.ARROW, 200)))
    }

    @Test
    fun effectiveShapesHitEndpointSquare() {
        val shapes = drawn(straight, 100, start = ending(Style.SQUARE, 400)).shapes(ERROR)
        assertTrue(CompoundShape(shapes).collides(Segment(Point(0, -150), Point(0, 150))))
    }

    @Test
    fun polygonConversionShortensArrowBody() {
        assertTrue(drawn(straight, 100).polygons().box.right > 1000)
        assertTrue(drawn(straight, 100, end = ending(Style.ARROW, 200)).polygons().box.right <= 1001)
    }

    @Test
    fun shortenArcForEndingsKeepsPositiveSweep() {
        val arc = Figure.Arc.about(Point.ZERO, Point(1_000_000, 0), Point(0, 1_000_000))
        val rest = assertNotNull(arc.trimmed(100_000, 200_000, 0))
        assertClose(Angle.ofRadians(0.1), rest.startAngle, 1e-4)
        assertClose(Angle(90.0) - Angle.ofRadians(0.3), rest.sweep, 1e-4)
    }

    @Test
    fun arcShorteningRejectsOverrun() {
        assertNull(Figure.Arc.about(Point.ZERO, Point(1000, 0), Point(985, 174)).trimmed(100, 100, 0))
    }

    @Test
    fun bezierNoEndingsReturnsSource() {
        assertEquals(straightCurve.curve(), straightCurve.curve().trimmed(0, 0))
    }

    @Test
    fun bezierCurveTrimsBothEnds() {
        val curve = assertNotNull(straightCurve.curve().trimmed(100, 200))
        assertClose(RealPoint(100.0, 0.0), curve.start)
        assertClose(RealPoint(800.0, 0.0), curve.end)
    }

    @Test
    fun bezierCurveRejectsOverrun() {
        assertNull(straightCurve.curve().trimmed(600, 500))
        assertTrue(drawn(straightCurve, 20, ending(Style.ARROW, 600, 100), ending(Style.ARROW, 500, 100)).lines(ERROR).isEmpty())
    }

    @Test
    fun shortenedBezierPolylineUsesShortenedCurve() {
        val expected = Segment(Point(100, 0), Point(800, 0))
        assertEquals(expected, body(straightCurve, 20, ending(Style.ARROW, 100), ending(Style.ARROW, 200, 100)))
    }

    @Test
    fun polyShorteningTrimsEnds() {
        val line = Figure.Polygon(Polyline(listOf(Point(0, 0), Point(1000, 0), Point(1000, 1000), Point(1000, 2000))))
        assertEquals(Segment(Point(100, 0), Point(1000, 1900)), body(line, 20, ending(Style.ARROW, 100), ending(Style.CIRCLE, 200)))
        assertEquals(Segment(Point(0, 0), Point(1000, 2000)), body(line, 20, ending(Style.ARROW_OPEN, 500)))
    }

    @Test
    fun trimmingGoesPastShortSides() {
        val line = PointList.of(listOf(Point(0, 0), Point(10, 0), Point(20, 0), Point(100, 0), Point(105, 0)))
        assertEquals(listOf(Point(15, 0), Point(20, 0), Point(90, 0)), line.trimmed(15, 15)?.toList())
        assertEquals(listOf(Point(10, 0), Point(20, 0), Point(100, 0)), line.trimmed(10, 5)?.toList())
        assertNull(line.trimmed(100, 5))
    }

    @Test
    fun bodyPolyPointsShortenFirstOpenOutline() {
        val corners = listOf(Point(0, 0), Point(1000, 0), Point(1000, 1000))

        fun points(isClosed: Boolean) = (
            drawn(
                Figure.Polygon(Polyline(corners, isClosed)),
                20,
                ending(Style.ARROW, 100),
            ).lines(ERROR).single() as Polyline
            ).points.toList()
        assertEquals(corners, points(isClosed = true))
        assertEquals(listOf(Point(100, 0)) + corners.drop(1), points(isClosed = false))
    }

    @Test
    fun hatchedArcFillsItsWedge() {
        val hatching = assertNotNull(hatched(quarter).hatching())
        assertTrue(hatching.area.isNotEmpty())
        val ends = hatching.lines.flatMap { listOf(it.a, it.b) }
        for (p in ends) {
            assertTrue(p.x >= -2 * MIL && p.y >= -2 * MIL && p.toReal().length <= LARGE + 2 * MIL, "$p")
        }
        assertTrue(ends.minOf { it.toReal().length } < LARGE / 2.0)
    }

    @Test
    fun hatchedArcHitTestsInsideItsWedge() = assertHit(quarter, Point(40 * MIL, 40 * MIL), Point(-40 * MIL, -40 * MIL))

    @Test
    fun hatchedBezierHitTestsInsideItsChordedArea() = assertHit(bow, Point(400 * MIL, 150 * MIL), Point(400 * MIL, -200 * MIL))

    private fun assertHit(figure: Figure, inside: Point, outside: Point) {
        val area = assertNotNull(hatched(figure).hatching()).area
        assertTrue(area.collides(inside, 40 * MIL))
        assertFalse(area.collides(outside, 40 * MIL))
        assertFalse(hatched(figure).covers(outside, 40 * MIL, ERROR))
    }

    @Test
    fun hatchedBezierFillsItsChordedArea() {
        val lines = assertNotNull(hatched(bow).hatching()).lines
        assertTrue(lines.isNotEmpty() && lines.all { it.a.y >= 0 && it.b.y >= 0 })
    }

    @Test
    fun hatchedEllipticalArcFillsItsChordedArea() {
        val arc = Figure.Ellipse(Point.ZERO, LARGE, LARGE / 2, Angle.ZERO, Angle.ZERO, Angle.QUARTER)
        assertTrue(assertNotNull(hatched(arc).hatching()).lines.isNotEmpty())
    }

    @Test
    fun crossedHatchingLeavesSquaresOpen() {
        val square = Figure.Rectangle(Point.ZERO, Point(LARGE, LARGE))
        val area = assertNotNull(hatched(square, Fill.Kind.CROSS_HATCH).hatching()).area.area
        val expected = LARGE.toDouble() * LARGE * (1.0 - 0.9 * 0.9)
        assertEquals(expected, area, expected * 0.05)
        assertNull(hatched(Figure.Segment(Point.ZERO, Point(LARGE, 0))).hatching())
    }

    @Test
    fun graphicLineBoundingBoxIncludesLineEndings() {
        val box = drawn(straight, 20, end = ending(Style.SQUARE, 400)).box
        assertTrue(box.right >= 1200 && box.top <= -200 && box.bottom >= 200)
    }

    @Test
    fun graphicLineHitTestIncludesLineEnding() {
        val line = drawn(straight, 20, end = ending(Style.SQUARE, 400))
        assertTrue(line.covers(Point(1100, 150), 0, ERROR))
        assertTrue(line.isIn(Box(1100, 100, 1150, 150), whole = false, accuracy = 0, error = ERROR))
        assertFalse(drawn(straight, 20).covers(Point(1100, 150), 0, ERROR))
    }

    @Test
    fun shortGraphicLineHitTestIncludesConsumedBodyEnding() {
        val line = drawn(Figure.Segment(Point.ZERO, Point(100, 0)), 20, end = ending(Style.ARROW, 400))
        assertTrue(line.covers(Point(-200, 100), 0, ERROR))
    }

    /** Shapes, polygons, boxes and hit tests are worked out apart from each other, so they must agree. */
    @Test
    fun waysToAskWhatIsCoveredAgree() {
        val figures = listOf(
            straight,
            Figure.Rectangle(Point(0, 0), Point(3000, 2000)),
            Figure.Rectangle(Point(3000, 2000), Point(0, 0), 400),
            Figure.Circle(Point(1500, 1000), 900),
            Figure.Arc.through(Point(0, 0), Point(900, 1100), Point(3000, 0)),
            Figure.Bezier(Point(0, 0), Point(3000, 3000), Point(-500, 3000), Point(2500, 0)),
            Figure.Ellipse(Point(1500, 1000), 1500, 700, Angle(20.0)),
            Figure.Ellipse(Point(1500, 1000), 1500, 700, Angle(20.0), Angle(30.0), Angle(200.0)),
            Figure.Polygon(Polyline(listOf(Point(0, 0), Point(2000, 0), Point(500, 1500)), closed = true)),
        )
        for (figure in figures) {
            for (kind in listOf(Fill.Kind.NONE, Fill.Kind.OUTLINE)) {
                val isSolid = kind == Fill.Kind.OUTLINE && figure.isClosed
                val graphic = Graphic(figure, Stroke(100), Fill(kind))
                val shapes = CompoundShape(graphic.shapes(1))
                val polygons = graphic.polygons()
                for (x in -300..3300 step 117) {
                    for (y in -300..3300 step 131) {
                        val p = Point(x, y)
                        val name = "$figure $kind $p"
                        val covered = graphic.covers(p, 0, 1, isSolid)
                        if (covered != graphic.covers(p, 6, 1, isSolid) || covered != graphic.covers(p, -6, 1, isSolid)) continue
                        assertEquals(covered, shapes.collides(p), name)
                        assertEquals(covered, polygons.collides(p), name)
                        if (covered) assertTrue(p in graphic.box, name)
                    }
                }
            }
        }
    }

    @Test
    fun boxOfABezierFollowsTheCurve() {
        val box = bow.box()
        assertEquals(Box(0, 0, 800 * MIL, 300 * MIL), box)
        assertEquals(sqrt(2.0), Figure.Bezier(Point(0, 0), Point(1, 1), Point(2, 2), Point(3, 3)).curve().length() / 3.0, 1e-9)
        assertTrue(Graphic(quarter).shapes(ERROR).single() is Arc)
        assertTrue(Graphic(Figure.Ellipse(Point.ZERO, 5, 3)).lines(ERROR).single() is Ellipse)
    }

    private companion object {
        const val MIL = 254
        const val LARGE = 400 * MIL
        const val ERROR = 100
    }
}
