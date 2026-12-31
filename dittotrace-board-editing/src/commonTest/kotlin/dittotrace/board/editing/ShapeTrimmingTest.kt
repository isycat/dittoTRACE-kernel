package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.editing.ShapeChange.Fault
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.contains
import dittotrace.geometry.distanceTo
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShapeTrimmingTest {
    private fun shape(figure: Figure, layer: Layer = Layer.DRAWINGS) = BoardShape(Uuid.random(), Graphic(figure, Stroke(10)), layer)

    private fun segment(x1: Int, y1: Int, x2: Int, y2: Int) = Figure.Segment(Point(x1, y1), Point(x2, y2))

    private fun line(x1: Int, y1: Int, x2: Int, y2: Int, layer: Layer = Layer.DRAWINGS) = shape(segment(x1, y1, x2, y2), layer)

    private fun upright(x: Int, reach: Int = 10) = line(x, -reach, x, reach)

    private fun arc(center: Point, start: Point, degrees: Double) = shape(Arc.about(center, start, Angle(degrees)).figure())

    private fun circle(radius: Int) = shape(Figure.Circle(Point.ZERO, radius))

    private fun square(from: Int, to: Int) = shape(Figure.Rectangle(Point(from, from), Point(to, to)))

    private fun done(change: ShapeChange): ShapeChange.Done = assertIs<ShapeChange.Done>(change)

    private fun fault(change: ShapeChange): Fault = assertIs<ShapeChange.Refused>(change).fault

    private fun BoardShape.cut(x: Int, y: Int, vararg boundaries: BoardShape) = trimmed(Point(x, y), boundaries.toList())

    private fun BoardShape.toEnd(vararg boundaries: BoardShape) = extended(fromStart = false, boundaries.toList())

    private fun BoardShape.fromStart(vararg boundaries: BoardShape) = extended(fromStart = true, boundaries.toList())

    private fun figure(change: ShapeChange): Figure = done(change).figures.single()

    private fun assertNear(expected: Point, actual: Point) = assertTrue(expected.distanceTo(actual) <= 2, "$expected, $actual")

    private val source = line(0, 0, 100, 0)

    @Test
    fun thePartPointedAtGoes() {
        assertEquals(segment(0, 0, 70, 0), figure(source.cut(90, 2, upright(70))))
        assertEquals(segment(70, 0, 100, 0), figure(source.cut(10, -2, upright(70))))
        val middle = done(source.cut(50, 3, upright(70), upright(30)))
        assertEquals(listOf(segment(0, 0, 30, 0), segment(70, 0, 100, 0)), middle.figures)
        assertEquals(segment(30, 0, 70, 0), middle.removed)
        assertEquals(middle.figures, done(source.cut(50, 0, upright(90), upright(10), upright(70), upright(30))).figures)
        val reach = 1_000_000_000
        val long = figure(line(-reach, -100, reach, 100).cut(reach / 2, 50, upright(0, 1000)))
        assertTrue(abs((long as Figure.Segment).end.x) <= 2)
    }

    @Test
    fun arcsCutLines() {
        assertEquals(segment(0, 0, 80, 0), figure(source.cut(95, 0, arc(Point(70, 0), Point(60, 0), 180.0))))
        val touched = figure(line(0, 0, 100_000, 0).cut(90_000, 0, arc(Point(50_000, 10_000), Point(50_000, 0), 180.0)))
        assertNear(Point(50_000, 0), (touched as Figure.Segment).end)
    }

    @Test
    fun arcsAreCutAndStayOnTheirCircle() {
        val source = arc(Point.ZERO, Point(100_000, 0), 180.0)
        val own = source.figure as Figure.Arc
        val cuts = listOf(45.0, 135.0).map { (arc(Point.ZERO, Point(100_000, 0), it).figure as Figure.Arc).end }
        val rays = cuts.map { line(0, 0, 2 * it.x, 2 * it.y) }
        val (first, second) = done(source.cut(own.mid.x, own.mid.y, rays[1], rays[0])).figures.map { it as Figure.Arc }
        assertEquals(own.start, first.start)
        assertNear(cuts[0], first.end)
        assertNear(cuts[1], second.start)
        assertEquals(own.end, second.end)

        val back = arc(Point.ZERO, Point(100_000, 0), -180.0)
        val whole = back.figure as Figure.Arc
        val radial = whole.mid - whole.center
        val boundary = arc(whole.mid + Point(-radial.y / 5, radial.x / 5), whole.mid, 270.0)
        val kept = figure(back.cut(whole.end.x, whole.end.y, boundary)) as Figure.Arc
        assertEquals(whole.start, kept.start)
        assertTrue(kept.end != whole.end)
        assertEquals(whole.radius.toDouble(), kept.radius.toDouble(), 10.0)
        assertTrue(kept.sweep < whole.sweep)
    }

    @Test
    fun onlyShapesOnTheSameLayerCut() {
        assertEquals(Fault.NOTHING_MET, fault(source.cut(90, 0, line(70, -10, 70, 10, Layer.COMMENTS))))
        assertEquals(Fault.NOTHING_MET, fault(line(0, 0, 10, 0).toEnd(line(20, -10, 20, 10, Layer.COMMENTS))))
        assertEquals(Fault.NOT_EDITABLE, fault(shape(Figure.Ellipse(Point.ZERO, 10, 5)).cut(0, 0, source)))
        assertEquals(Fault.NOT_EDITABLE, fault(circle(10).toEnd(source)))
    }

    @Test
    fun lockedShapesCutButAreNotCut() {
        assertEquals(1, done(source.cut(90, 0, upright(70).copy(isLocked = true))).figures.size)
        assertEquals(Fault.LOCKED, fault(source.copy(isLocked = true).cut(90, 0, upright(70))))
        assertEquals(1, done(source.toEnd(upright(170).copy(isLocked = true))).figures.size)
        assertEquals(Fault.LOCKED, fault(source.copy(isLocked = true).toEnd(upright(170))))
    }

    @Test
    fun whatIsNotClearIsLeftAlone() {
        assertEquals(Fault.UNCLEAR, fault(source.cut(50, 0, line(20, 0, 80, 0))))
        assertEquals(Fault.UNCLEAR, fault(source.cut(50, 0, upright(50))))
        assertEquals(segment(0, 0, 70, 0), figure(source.cut(90, 0, line(20, 0, 80, 0), upright(70))))
        val farAway = arrayOf(line(200, 0, 300, 0), arc(Point(200, 10), Point(200, 0), 180.0))
        assertEquals(segment(0, 0, 70, 0), figure(source.cut(90, 0, *farAway, upright(70))))
        assertEquals(Fault.DEGENERATE, fault(line(1000, 1000, 1000, 1000).cut(1000, 1000, line(1000, 0, 1000, 2000))))
    }

    @Test
    fun aLineThatIsOnlyMetAtItsEndGoesAsAWhole() {
        val stem = line(50_000, 0, 50_000, 100_000)
        val bar = line(0, 0, 100_000, 0)
        val gone = done(stem.cut(50_000, 50_000, bar))
        assertEquals(emptyList(), gone.figures)
        assertEquals(stem.figure, gone.removed)
        assertEquals(segment(50_000, 0, 100_000, 0), figure(bar.cut(10_000, 0, stem)))
        assertEquals(segment(0, 0, 50_000, 0), figure(bar.cut(90_000, 0, stem)))
    }

    @Test
    fun shapesThatCrossAtOnePlaceCutOnce() {
        val change = done(line(0, 0, 100_000, 0).cut(90_000, 0, upright(50_000, 10_000), line(40_000, -10_000, 60_000, 10_000)))
        assertEquals(listOf(segment(0, 0, 50_000, 0)), change.figures)
        assertEquals(1, change.boundaries.size)
    }

    @Test
    fun aCircleBecomesAnArc() {
        val kept = figure(circle(100_000).cut(100_000, 0, line(0, -200_000, 0, 200_000))) as Figure.Arc
        assertEquals(100_000.0, kept.radius.toDouble(), 2.0)
        assertNear(Point(-100_000, 0), kept.mid)
        assertEquals(Fault.NOTHING_MET, fault(circle(100_000).cut(0, 100_000, line(100_000, 0, 300_000, 0))))
    }

    @Test
    fun aRectangleBecomesLines() {
        val boundary = line(50_000, -10_000, 50_000, 10_000)
        val change = done(square(0, 100_000).cut(90_000, 0, boundary))
        assertEquals(4, change.figures.size)
        assertEquals(segment(0, 0, 50_000, 0), change.figures[0])
        assertEquals(segment(50_000, 0, 100_000, 0), change.removed)
        assertEquals(Fault.NOTHING_MET, fault(square(0, 100_000).cut(90_000, 100_000, boundary)))
        val flat = shape(Figure.Rectangle(Point.ZERO, Point(0, 100_000)))
        assertEquals(Fault.DEGENERATE, fault(flat.cut(0, 40_000, line(-10_000, 50_000, 10_000, 50_000))))
    }

    @Test
    fun circlesRectanglesAndEllipsesCut() {
        val source = line(-200_000, 0, 200_000, 0)
        val boundaries = listOf(circle(100_000), square(-50_000, 50_000), shape(Figure.Ellipse(Point.ZERO, 70_000, 20_000)))
        for ((boundary, x) in boundaries.zip(listOf(100_000, 50_000, 70_000))) {
            assertNear(Point(x, 0), (figure(source.cut(150_000, 0, boundary)) as Figure.Segment).end)
        }
    }

    @Test
    fun linesAreDrawnOutToWhatIsNearestAhead() {
        val short = line(0, 0, 10, 0)
        assertEquals(segment(0, 0, 20, 0), figure(short.toEnd(upright(20))))
        assertEquals(segment(-20, 0, 10, 0), figure(short.fromStart(upright(-20))))
        assertEquals(segment(0, 0, 20, 0), figure(short.toEnd(upright(30), upright(20))))
        assertEquals(segment(0, 0, 15, 0), figure(short.toEnd(arc(Point(20, 0), Point(15, 0), 180.0))))
        assertEquals(segment(0, 0, 20, 0), figure(short.toEnd(upright(5), upright(20))))
        assertEquals(Fault.NOTHING_MET, fault(short.toEnd(upright(5))))
        assertEquals(Fault.NOTHING_MET, fault(short.toEnd()))
        assertEquals(Fault.NOTHING_MET, fault(short.toEnd(line(20, 0, 30, 0))))
        assertEquals(Fault.NOTHING_MET, fault(short.toEnd(line(30, 0, 20, 0))))
        assertEquals(Fault.DEGENERATE, fault(line(1000, 1000, 1000, 1000).toEnd()))
        val far = figure(line(-1_000_000_000, 0, 800_000_000, 0).toEnd(upright(900_000_000)))
        assertEquals(Point(900_000_000, 0), (far as Figure.Segment).end)
        val high = line(0, 10_000_000, 10_000_000, 10_000_000).toEnd(arc(Point(20_000_000, 0), Point(20_000_000, 10_000_000), 180.0))
        assertNear(Point(20_000_000, 10_000_000), (figure(high) as Figure.Segment).end)
    }

    @Test
    fun arcsAreDrawnOutAlongTheirCircle() {
        val axis = line(-20, 0, 20, 0)
        val half = Arc.about(Point.ZERO, Point(10, 0), Angle.HALF)
        val fromFirst = figure(arc(Point.ZERO, Point(10, 0), 90.0).toEnd(axis)) as Figure.Arc
        assertEquals(listOf(half.start, half.end), listOf(fromFirst.start, fromFirst.end))
        assertEquals(180.0, fromFirst.sweep.degrees, 0.02)
        val fromSecond = figure(arc(half.center, half.mid, 90.0).fromStart(axis)) as Figure.Arc
        assertEquals(half.start, fromSecond.start)

        val back = Arc.about(Point.ZERO, Point(10, 0), Angle(-180.0))
        val source = arc(Point.ZERO, Point(10, 0), -90.0)
        val changed = figure(source.fromStart(line(back.end.x - 10, back.end.y, back.end.x + 10, back.end.y))) as Figure.Arc
        assertEquals(listOf(back.end, (source.figure as Figure.Arc).end), listOf(changed.start, changed.end))
        assertEquals(180.0, changed.sweep.degrees, 0.02)
    }

    @Test
    fun arcsAreDrawnOutToArcsAndFarLines() {
        val radius = 10_000_000
        val end = Arc.about(Point.ZERO, Point(radius, 0), Angle.HALF).end
        val boundary = arc(end + Point(0, radius / 2), end, 180.0)
        val met = figure(arc(Point.ZERO, Point(radius, 0), 90.0).toEnd(boundary)) as Figure.Arc
        val other = boundary.figure as Figure.Arc
        assertTrue(Arc(other.start, other.mid, other.end, 0).collides(met.end, 0, null))
        assertTrue(met.sweep.degrees > 90 && met.sweep.degrees < 180)

        val slope = Segment(Point(60_000_000, 60_000_000), Point(120_000_000, 10_000_000))
        val large = arc(Point.ZERO, Point(100_000_000, 0), 10.0)
        val ends = listOf(large.toEnd(), large.fromStart()).map { figure(it) }
        assertTrue(ends.all { it is Figure.Circle })
        val drawn = listOf(false, true).map { large.extended(it, listOf(line(slope.a.x, slope.a.y, slope.b.x, slope.b.y))) }
        val met2 = drawn.map { figure(it) as Figure.Arc }
        assertTrue(met2.any { slope.contains(it.end) || slope.contains(it.start) })
    }

    @Test
    fun anArcThatMeetsNothingCloses() {
        val radius = 10_000_000
        fun closes(change: ShapeChange): Figure.Circle = done(change).let {
            assertEquals(emptyList(), it.boundaries)
            assertIs<Figure.Circle>(it.figures.single())
        }
        val diagonal = line(-15_000_000, -15_000_000, 15_000_000, 15_000_000)
        val quarter = arc(Point.ZERO, Point(radius, 0), 90.0)
        val closed = listOf(arc(Point.ZERO, Point(radius, 0), 300.0).toEnd(diagonal), quarter.toEnd(), quarter.fromStart()).map(::closes)
        for (circle in closed) {
            assertEquals(Point.ZERO, circle.center)
            assertTrue(abs(circle.radius - radius) <= 2)
        }
        assertEquals(1, done(quarter.toEnd(line(-15_000_000, 5_000_000, 15_000_000, 5_000_000))).boundaries.size)
        val wide = shape(Figure.Arc.through(Point(25_000_000, 87_000_000), Point(35_000_000, 70_000_000), Point(45_000_000, 87_000_000)))
        assertNear(Point(35_000_000, 81_441_176), closes(wide.toEnd(line(20_000_000, 80_000_000, 50_000_000, 80_000_000))).center)
    }

    @Test
    fun theNearerEndIsTheOnePointedAt() {
        assertTrue(source.isNearerToStart(Point(10, 5)))
        assertTrue(!source.isNearerToStart(Point(90, -5)))
        assertTrue(!line(-1_500_000_000, 0, 0, 0).isNearerToStart(Point(1_500_000_000, 0)))
    }

    @Test
    fun theBoxOfAnExtensionFollowsTheLine() {
        val world = Box(-100, -100, 100, 100)
        val slanted = line(0, 0, 10, 10)
        assertEquals(Box(10, 10, 100, 100), slanted.extensionBox(fromStart = false, world))
        assertEquals(Box(-100, -100, 0, 0), slanted.extensionBox(fromStart = true, world))
        val wide = line(-1_000_000_000, 0, 800_000_000, 0).extensionBox(fromStart = false, Box(0, -100, 1_000_000_000, 100))
        assertEquals(Box(800_000_000, 0, 1_000_000_000, 0), wide)
        assertEquals(Box(-50, -50, 50, 50), arc(Point.ZERO, Point(50, 0), 90.0).extensionBox(fromStart = false, world))
        val radius = Int.MAX_VALUE / 2 + 100
        val huge = arc(Point.ZERO, Point(radius, 0), 90.0)
        val all = Box(Int.MIN_VALUE / 2, Int.MIN_VALUE / 2, Int.MAX_VALUE / 2, Int.MAX_VALUE / 2)
        assertNull(huge.extensionBox(fromStart = false, all))
        assertEquals(Fault.DEGENERATE, fault(huge.toEnd()))
    }

    @Test
    fun thePiecesAreOnTheBoard() {
        val board = Board().edited { add(source) }
        val handle = board.handles.getValue(source.id)
        val change = done(source.cut(50, 0, upright(30), upright(70)))
        val changed = board.withShapeChanged(handle, change, Random(1))
        assertEquals(change.figures, changed.all<BoardShape>().map { it.figure })
        assertEquals(source.id, changed.all<BoardShape>().first().id)
        assertEquals(0, board.withShapeChanged(handle, change.copy(figures = emptyList())).all<BoardShape>().size)
    }
}
