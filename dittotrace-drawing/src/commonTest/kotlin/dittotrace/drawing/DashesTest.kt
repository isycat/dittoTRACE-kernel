package dittotrace.drawing

import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.toReal
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DashesTest {
    private val curve = Figure.Bezier(Point.ZERO, Point(5 * MM, -8 * MM), Point(15 * MM, 8 * MM), Point(20 * MM, 0))
    private val lengths = DashLengths()

    private fun dashes(figure: Figure, style: LineStyle) = Graphic(figure, Stroke(WIDTH, style)).dashes(lengths, 5_000)

    private val Segment.span: Double get() = (b - a).toReal().length

    /** How long each dash is, all its pieces together, and how far the next one is from it. */
    private fun runs(strokes: List<Segment>): Pair<List<Double>, List<Double>> {
        val drawn = ArrayList<Double>()
        val gaps = ArrayList<Double>()
        strokes.forEachIndexed { i, stroke ->
            val gap = if (i == 0) -1.0 else Segment(strokes[i - 1].b, stroke.a).span
            if (gap == 0.0) {
                drawn[drawn.lastIndex] += stroke.span
            } else {
                drawn += stroke.span
                if (i > 0) gaps += gap
            }
        }
        return drawn to gaps
    }

    @Test
    fun aDashedCurveHasGaps() {
        val (drawn, _) = runs(dashes(curve, LineStyle.DASH))
        val line = curve.toPolyline(5_000)
        val whole = (0 until line.segmentCount).sumOf { line.segment(it).span }
        assertTrue(drawn.size > 5)
        assertTrue(abs(drawn.sum() - whole * 11.0 / 15.0) < 0.02 * whole)
    }

    @Test
    fun theDotsOfACurveAreEvenlySpaced() {
        val (_, gaps) = runs(dashes(curve, LineStyle.DOT))
        assertTrue(gaps.size > 5)
        gaps.forEach { assertTrue(abs(it - 4.0 * WIDTH) < 0.03 * 4.0 * WIDTH) }
    }

    @Test
    fun theLastDashEndsWithTheLine() {
        val strokes = dashes(Figure.Segment(Point.ZERO, Point(2 * MM, 0)), LineStyle.DASH)
        assertEquals(listOf(Segment(Point.ZERO, Point(1_100_000, 0)), Segment(Point(1_500_000, 0), Point(2 * MM, 0))), strokes)
    }

    @Test
    fun dotsAndDashesTakeTurns() {
        val (drawn, _) = runs(dashes(Figure.Segment(Point.ZERO, Point(0, -5 * MM)), LineStyle.DASH_DOT_DOT))
        assertEquals(listOf(1_100_000.0, 20_000.0, 20_000.0, 1_100_000.0, 20_000.0, 20_000.0), drawn.take(6))
    }

    @Test
    fun eachSideOfARectangleBeginsWithADash() {
        val strokes = dashes(Figure.Rectangle(Point.ZERO, Point(3 * MM, 3 * MM)), LineStyle.DOT)
        val corners = listOf(Point.ZERO, Point(3 * MM, 0), Point(3 * MM, 3 * MM), Point(0, 3 * MM))
        assertTrue(strokes.map { it.a }.containsAll(corners))
    }

    @Test
    fun aDashedCircleGoesAllTheWayRound() {
        val strokes = dashes(Figure.Circle(Point.ZERO, 5 * MM), LineStyle.DASH)
        listOf(1, -1).forEach { side ->
            assertTrue(strokes.any { it.a.x * side > 4 * MM })
            assertTrue(strokes.any { it.a.y * side > 4 * MM })
        }
        val (drawn, gaps) = runs(strokes)
        assertTrue(drawn.dropLast(1).all { abs(it - 1_100_000.0) < 1_000.0 })
        assertTrue(gaps.all { abs(it - 400_000.0) < 1_000.0 })
    }

    @Test
    fun dashesAreAsLongAllAlongAnEllipse() {
        val (drawn, gaps) = runs(dashes(Figure.Ellipse(Point.ZERO, 20 * MM, 4 * MM), LineStyle.DASH))
        assertTrue(drawn.dropLast(1).all { abs(it - 1_100_000.0) < 11_000.0 })
        assertTrue(gaps.all { abs(it - 400_000.0) < 10_000.0 })
    }

    private companion object {
        const val MM = 1_000_000
        const val WIDTH = 100_000
    }
}
