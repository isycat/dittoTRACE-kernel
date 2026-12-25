package dittotrace.board.constraints

import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.shape
import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.rotated
import dittotrace.geometry.toReal
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What each kind of constraint makes of the shapes that it names. */
class RelationsTest {
    private fun Bench.fixedLine(start: Point, end: Point) = line(start, end).also { fix(it.start, it.end) }

    private val Figure.Segment.length get() = (end - start).toReal().length

    @Test
    fun linesTurnToFixedOnes() {
        for (offset in listOf(Point.ZERO, at(500, 700))) {
            val bench = Bench()
            val fixed = bench.fixedLine(offset, offset + at(10, 0))
            val along = bench.line(offset + at(1, 5), offset + at(9, 7))
            val across = bench.line(offset + at(1, 5), offset + at(9, 7))
            bench.must(Constraint.Kind.PARALLEL, fixed.whole, along.whole)
            bench.must(Constraint.Kind.PERPENDICULAR, fixed.whole, across.whole)
            bench.settle()
            assertNear(bench.lineOf(along).start.y, bench.lineOf(along).end.y, 100)
            assertNear(bench.lineOf(across).start.x, bench.lineOf(across).end.x, 100)
            assertEquals(Figure.Segment(offset, offset + at(10, 0)), bench.lineOf(fixed))
        }
    }

    @Test
    fun linesGetTheirLengths() {
        val bench = Bench()
        val fixed = bench.fixedLine(at(0, 0), at(10, 0))
        val equal = bench.line(at(0, 20), at(4, 20))
        val whole = bench.line(at(0, 0), at(3, 0))
        val byEnds = bench.line(at(0, 0), at(3, 0))
        bench.fix(equal.start, whole.start, byEnds.start)
        bench.must(Constraint.Kind.EQUAL_LENGTH, fixed.whole, equal.whole)
        bench.must(Constraint.Kind.FIXED_LENGTH, whole.whole, value = 8)
        bench.must(Constraint.Kind.FIXED_LENGTH, byEnds.start, byEnds.end, value = 8)
        bench.settle()
        assertNear(10 * MM, bench.lineOf(equal).length)
        assertNear(8 * MM, bench.lineOf(whole).length)
        assertNear(at(8, 0), bench.lineOf(byEnds).end, 5000)
    }

    @Test
    fun pointsComeToLinesAndCurves() {
        val bench = Bench()
        val line = bench.fixedLine(at(0, 0), at(10, 0))
        val circle = bench.circle(at(10, 10), 5, isLocked = true)
        val ellipse = bench.ellipse(at(10, 10), 8, 4, 30, isLocked = true)
        val part = bench.ellipse(at(10, 10), 8, 4, 30, arc = 0 to 120, isLocked = true)
        val toLine = bench.line(at(5, 5), at(6, 6))
        val others = listOf(circle, ellipse, part).map { on ->
            bench.line(at(0, 0), at(2, 1)).also { bench.must(Constraint.Kind.POINT_ON_LINE, it.end, on.whole) }
        }
        bench.must(Constraint.Kind.POINT_ON_LINE, toLine.start, line.whole)
        val fixed = listOf(circle, ellipse, part).associateWith { bench.item<BoardShape>(it) }
        bench.settle()
        assertNear(0, bench.lineOf(toLine).start.y, 100)
        assertNear(5 * MM, (bench.lineOf(others[0]).end - at(10, 10)).toReal().length, 5000)
        for (i in 1..2) {
            val turned = bench.lineOf(others[i]).end.rotated(at(10, 10), Angle(30.0)) - at(10, 10)
            assertNear(1, (turned.x / 8e6).pow(2) + (turned.y / 4e6).pow(2), 1e-3)
        }
        for ((id, shape) in fixed) assertEquals(shape, bench.item<BoardShape>(id))
    }

    @Test
    fun middlesLinesAndMirrorsAreMet() {
        val bench = Bench()
        val slanted = bench.fixedLine(at(0, 0), at(10, 4))
        val middle = bench.line(at(1, 1), at(2, 2))
        val base = bench.fixedLine(at(0, 0), at(10, 0))
        val along = bench.line(at(2, 5), at(8, 6))
        val axis = bench.fixedLine(at(5, 0), at(5, 10))
        val left = bench.line(at(2, 3), at(2, 4))
        val right = bench.line(at(9, 3), at(9, 4))
        bench.fix(left.start)
        bench.must(Constraint.Kind.MIDPOINT, middle.start, slanted.whole)
        bench.must(Constraint.Kind.COLLINEAR, base.whole, along.whole)
        bench.must(Constraint.Kind.SYMMETRIC, left.start, right.start, axis.whole)
        bench.settle()
        assertNear(at(5, 2), bench.lineOf(middle).start)
        assertNear(0, bench.lineOf(along).start.y, 100)
        assertNear(0, bench.lineOf(along).end.y, 100)
        assertNear(at(8, 3), bench.lineOf(right).start)
    }

    @Test
    fun twoPointsGetLevel() {
        val bench = Bench()
        val a = bench.line(at(0, 0), at(5, 2))
        val b = bench.line(at(10, 0), at(15, 8))
        val c = bench.line(at(0, 0), at(2, 5))
        val d = bench.line(at(0, 10), at(8, 15))
        bench.must(Constraint.Kind.HORIZONTAL, a.end, b.end)
        bench.must(Constraint.Kind.VERTICAL, c.end, d.end)
        bench.settle()
        assertNear(bench.lineOf(a).end.y, bench.lineOf(b).end.y)
        assertNear(bench.lineOf(c).end.x, bench.lineOf(d).end.x)
    }

    @Test
    fun curvesTouch() {
        val bench = Bench()
        val circle = bench.circle(at(10, 10), 5, isLocked = true)
        val line = bench.line(at(0, 0), at(20, 0))
        val first = bench.circle(at(0, 0), 5, isLocked = true)
        val second = bench.circle(at(20, 0), 3)
        bench.must(Constraint.Kind.TANGENT, line.whole, circle.whole)
        bench.must(Constraint.Kind.TANGENT, first.whole, second.whole)
        bench.settle()
        val (start, end) = bench.lineOf(line)
        val way = (end - start).toReal()
        val across = (at(10, 10) - start).toReal()
        assertNear(5 * MM, abs(way.x * across.y - way.y * across.x) / way.length, 5000)
        val moved = bench.circleOf(second)
        assertNear(5 * MM + moved.radius, moved.center.toReal().length, 5000)
        assertTrue(moved.radius > 0)
        assertEquals(at(0, 0), bench.circleOf(first).center)
    }

    @Test
    fun radiiAndCentersAreShared() {
        val bench = Bench()
        val circle = bench.circle(at(0, 0), 3)
        val equal = bench.circle(at(30, 0), 1)
        val around = bench.circle(at(30, 0), 2)
        bench.fix(circle.center)
        bench.must(Constraint.Kind.FIXED_RADIUS, circle.whole, value = 5)
        bench.must(Constraint.Kind.EQUAL_RADIUS, circle.whole, equal.whole)
        bench.must(Constraint.Kind.CONCENTRIC, circle.whole, around.whole)
        val arc = bench.arc(at(5, 0), Point(3535533, 3535533), at(0, 5))
        val other = bench.arc(at(34, 0), Point(32828427, 2828427), at(30, 4))
        bench.must(Constraint.Kind.FIXED_RADIUS, arc.whole, value = 6)
        bench.must(Constraint.Kind.EQUAL_RADIUS, arc.whole, other.whole)
        bench.settle()
        assertNear(5 * MM, bench.circleOf(circle).radius)
        assertNear(5 * MM, bench.circleOf(equal).radius)
        assertNear(at(0, 0), bench.circleOf(around).center)
        assertNear(6 * MM, bench.arcOf(arc).radius, 2000)
        assertNear(6 * MM, bench.arcOf(other).radius, 3000)
    }

    @Test
    fun anEllipseKeepsItsShapeAsItMoves() {
        val bench = Bench()
        val circle = bench.circle(at(20, 15), 3, isLocked = true)
        val ellipse = bench.ellipse(at(0, 0), 8, 4, 30)
        bench.must(Constraint.Kind.CONCENTRIC, ellipse.whole, circle.whole)
        bench.settle()
        val moved = bench.figure<Figure.Ellipse>(ellipse)
        assertNear(at(20, 15), moved.center, 5000)
        assertNear(8 * MM, moved.majorRadius, 5000)
        assertNear(4 * MM, moved.minorRadius, 5000)
        assertNear(30, moved.rotation.degrees, 0.01)
    }

    @Test
    fun linesMakeTheirAngle() {
        val bench = Bench()
        val fixed = bench.fixedLine(at(0, 0), at(10, 0))
        val arm = bench.line(at(0, 0), at(8, 1))
        bench.fix(arm.start)
        bench.must(Constraint.Kind.ANGULAR_DIMENSION, fixed.whole, arm.whole, value = 90)
        bench.settle()
        assertNear(0, bench.lineOf(arm).end.x, 100)
    }

    @Test
    fun theControlPointsOfACurveGoWithItsEnds() {
        val bench = Bench()
        val fixed = bench.line(at(20, 5), at(25, 5))
        val old = Figure.Bezier(at(0, 0), at(3, 8), at(7, 8), at(10, 0))
        val curve = bench.shape(old)
        bench.fix(fixed.start)
        bench.must(Constraint.Kind.COINCIDENT, curve.end, fixed.start)
        bench.settle()
        val new = bench.figure<Figure.Bezier>(curve)
        assertNear(at(20, 5), new.end)
        assertEquals(old.start, new.start)
        assertEquals(old.startControl, new.startControl)
        assertEquals(new.end - old.end, new.endControl - old.endControl)
    }

    @Test
    fun theCornersOfARectangleAreCountedFromTheTopLeft() {
        for ((start, end) in listOf(at(10, 10) to at(50, 40), at(50, 40) to at(10, 10))) {
            val wide = Bench()
            val rectangle = wide.rectangle(start, end)
            wide.must(Constraint.Kind.FIXED_LENGTH, rectangle.corner(0), rectangle.corner(1), value = 30)
            wide.settle(isSteady = true)
            val box = wide.figure<Figure.Rectangle>(rectangle).box
            assertNear(30 * MM, box.width, 5000)
            assertNear(30 * MM, box.height, 5000)
            val high = Bench()
            val other = high.rectangle(start, end)
            high.must(Constraint.Kind.FIXED_LENGTH, other.corner(0), other.corner(3), value = 20)
            high.settle(isSteady = true)
            assertNear(20 * MM, high.figure<Figure.Rectangle>(other).box.height, 5000)
            assertNear(40 * MM, high.figure<Figure.Rectangle>(other).box.width, 5000)
        }
    }

    @Test
    fun aRectangleNeverGetsFlatOrRounderThanItIs() {
        val bench = Bench()
        val round = bench.rectangle(at(10, 10), at(50, 40), cornerRadius = 10 * MM)
        bench.must(Constraint.Kind.FIXED_LENGTH, round.corner(0), round.corner(1), value = 8)
        bench.settle(isSteady = true)
        val figure = bench.figure<Figure.Rectangle>(round)
        assertNear(8 * MM, figure.box.width, 5000)
        assertNear(4 * MM, figure.cornerRadius, 5000)
        assertTrue(2 * figure.cornerRadius <= figure.box.width)
        val flat = Bench()
        val rectangle = flat.rectangle(at(10, 10), at(50, 40))
        flat.must(Constraint.Kind.FIXED_LENGTH, rectangle.corner(0), rectangle.corner(1), value = 0.0005)
        val model = flat.model()
        model.settle(isSteady = true)
        assertEquals(flat.item<BoardShape>(rectangle), model.appliedTo(flat.board).run { items[handles.getValue(rectangle)] })
    }

    @Test
    fun aPolygonMovesOnlyTheCornersThatAreHeld() {
        val points = listOf(at(30, 20), at(39, 27), at(36, 38), at(24, 38), at(21, 27))
        val bench = Bench()
        val polygon = bench.polygon(points)
        bench.must(Constraint.Kind.FIXED_LENGTH, polygon.corner(1), polygon.corner(3), value = 24)
        bench.settle(isSteady = true)
        val corners = bench.cornersOf(polygon)
        assertNear(24 * MM, (corners[3] - corners[1]).toReal().length, 5000)
        for (i in listOf(0, 2, 4)) assertNear(points[i], corners[i])
    }

    @Test
    fun whatDoesNotFitItsItemsIsLeftOut() {
        val points = listOf(at(30, 20), at(39, 27), at(36, 38), at(24, 38), at(21, 27))
        val withArc = Polyline(listOf(at(10, 10), at(50, 10)))
        withArc.add(Arc(at(50, 10), at(55, 25), at(50, 40), 0))
        withArc.add(at(10, 40))
        withArc.isClosed = true
        val bench = Bench()
        val rectangle = bench.rectangle(at(10, 10), at(50, 40))
        val polygon = bench.polygon(points)
        val rounded = bench.shape(Figure.Polygon(withArc))
        val nothing = bench.polygon(emptyList())
        val line = bench.line(at(0, 0), at(3, 0))
        val wrong = listOf(
            bench.must(Constraint.Kind.FIXED_LENGTH, rectangle.corner(7), rectangle.corner(0), value = 30),
            bench.must(Constraint.Kind.FIXED_LENGTH, polygon.corner(9), polygon.corner(0), value = 30),
            bench.must(Constraint.Kind.FIXED_LENGTH, rounded.corner(0), rounded.corner(1), value = 30),
            bench.must(Constraint.Kind.FIXED_LENGTH, nothing.corner(0), line.start, value = 30),
        )
        assertEquals(emptyList(), wrong.indices.filter { wrong[it].id !in bench.model().unmet })
        assertEquals(emptySet(), bench.settle(isSteady = true))
        assertEquals(wrong.map { it.id }.sorted(), ConstraintDiagnoser().diagnose(bench.board).faulty)
    }

    @Test
    fun cornersAreFoundByTheirNumber() {
        val bench = Bench()
        val corners = listOf(at(0, 0), at(10, 0), at(10, 10), at(0, 10))
        for (rectangle in listOf(bench.rectangle(at(0, 0), at(10, 10)), bench.rectangle(at(10, 10), at(0, 0)))) {
            assertEquals(corners, List(4) { bench.positionOf(rectangle.corner(it)) })
            assertNull(bench.board.positionOf(rectangle.corner(4)))
            assertNull(bench.board.positionOf(rectangle.corner(-1)))
        }
        val points = listOf(at(0, 0), at(10, 0), at(13, 8), at(5, 14), at(-3, 8))
        val polygon = bench.polygon(points)
        assertEquals(points, List(5) { bench.positionOf(polygon.corner(it)) })
        assertNull(bench.board.positionOf(polygon.corner(5)))
        assertNull(bench.board.positionOf(bench.line(at(0, 0), at(10, 0)).corner(0)))
    }
}
