package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.rotated
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.Transform
import dittotrace.geometry.angleTo
import dittotrace.geometry.lineDistance
import dittotrace.geometry.mirrored
import dittotrace.geometry.toReal
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What becomes of shapes when a constraint is put on them. */
class MeetingTest {
    private val bench = Bench()

    private val Figure.Segment.length get() = (end - start).toReal().length

    private fun meet(
        kind: Constraint.Kind,
        vararg members: Constraint.Member,
        value: Number? = null,
        withReferences: Boolean = false,
    ): Solution {
        val constraint = bench.must(kind, *members, value = value)
        return bench.meet(constraint, if (withReferences) bench.board.referencesOf(constraint) else emptySet())
    }

    @Test
    fun theSecondComesToTheFirst() {
        val a = bench.line(at(0, 0), at(10, 0))
        val b = bench.line(at(11, 1), at(20, 0))
        assertTrue(meet(Constraint.Kind.COINCIDENT, a.end, b.start).isSolved)
        assertEquals(at(10, 0), bench.lineOf(a).end)
        assertEquals(at(10, 0), bench.lineOf(b).start)
        val large = bench.circle(at(0, 0), 5)
        val small = bench.circle(at(3, 0), 2)
        assertTrue(meet(Constraint.Kind.CONCENTRIC, large.whole, small.whole).isSolved)
        assertEquals(at(0, 0), bench.circleOf(large).center)
        assertEquals(at(0, 0), bench.circleOf(small).center)
        val long = bench.line(at(0, 0), at(12, 0))
        val solution = meet(Constraint.Kind.FIXED_LENGTH, long.whole, value = 8)
        assertTrue(solution.isSolved && long in solution.changed)
        assertEquals(Figure.Segment(at(0, 0), at(8, 0)), bench.lineOf(long))
    }

    @Test
    fun aPointComesToWhatItIsPutOn() {
        val line = bench.line(at(0, 0), at(10, 0))
        val a = bench.line(at(5, 3), at(8, 7))
        val solution = meet(Constraint.Kind.POINT_ON_LINE, a.start, line.whole, withReferences = true)
        assertTrue(solution.isSolved && a in solution.changed && line !in solution.changed)
        assertNear(at(5, 0), bench.lineOf(a).start)
        assertNear(at(8, 4), bench.lineOf(a).end)
        val b = bench.line(at(2, 4), at(2, 9))
        assertFalse(line in meet(Constraint.Kind.MIDPOINT, b.start, line.whole, withReferences = true).changed)
        assertNear(at(5, 0), bench.lineOf(b).start)
        assertNear(at(5, 5), bench.lineOf(b).end)
        assertEquals(Figure.Segment(at(0, 0), at(10, 0)), bench.lineOf(line))
        val circle = bench.circle(at(0, 0), 5)
        val c = bench.line(at(8, 0), at(12, 0))
        assertTrue(meet(Constraint.Kind.POINT_ON_LINE, c.start, circle.whole, withReferences = true).isSolved)
        assertEquals(Figure.Circle(at(0, 0), 5 * MM), bench.circleOf(circle))
        assertNear(5 * MM, bench.lineOf(c).start.toReal().length)
        assertNear(4 * MM, bench.lineOf(c).length)
    }

    @Test
    fun aNewLineComesToThePointItPasses() {
        val there = bench.line(at(5, 0), at(5, 10))
        val drawn = bench.line(at(0, 1), at(10, 1))
        assertTrue(meet(Constraint.Kind.POINT_ON_LINE, there.start, drawn.whole).isSolved)
        assertNear(at(5, 0), bench.lineOf(there).start)
        assertNear(at(5, 10), bench.lineOf(there).end)
        assertNear(0, bench.lineOf(drawn).start.y)
        assertNear(0, bench.lineOf(drawn).end.y)
    }

    @Test
    fun aNeighbourTakesTheStretch() {
        val line = bench.line(at(0, 0), at(10, 0))
        val stub = bench.line(at(5, 3), at(5, 8))
        val next = bench.line(at(5, 8), at(9, 8))
        bench.must(Constraint.Kind.COINCIDENT, stub.end, next.start)
        assertTrue(meet(Constraint.Kind.POINT_ON_LINE, stub.start, line.whole, withReferences = true).isSolved)
        assertNear(at(5, 0), bench.lineOf(stub).start)
        assertNear(at(5, 5), bench.lineOf(stub).end)
        assertNear(bench.lineOf(stub).end, bench.lineOf(next).start)
    }

    @Test
    fun onlyWhatAPointIsPutOnStays() {
        val line = bench.line(at(0, 0), at(10, 0))
        val locked = bench.line(at(5, 3), at(5, 8), isLocked = true)
        val pinned = bench.line(at(2, 3), at(2, 8))
        bench.fix(pinned.start)
        fun references(kind: Constraint.Kind, vararg members: Constraint.Member) = bench.board.referencesOf(bench.must(kind, *members))
        assertEquals(emptySet(), references(Constraint.Kind.POINT_ON_LINE, locked.start, line.whole))
        assertEquals(emptySet(), references(Constraint.Kind.POINT_ON_LINE, pinned.start, line.whole))
        assertEquals(setOf(line), references(Constraint.Kind.POINT_ON_LINE, pinned.end, line.whole))
        assertEquals(emptySet(), references(Constraint.Kind.PARALLEL, line.whole, pinned.whole))
        assertEquals(emptySet(), references(Constraint.Kind.POINT_ON_LINE, line.start))
        assertEquals(emptySet(), references(Constraint.Kind.POINT_ON_LINE, line.start, line.whole))
    }

    @Test
    fun aConstraintAboutNothingChangesNothing() {
        val solution = meet(Constraint.Kind.COINCIDENT)
        assertFalse(solution.isSolved)
        assertEquals(emptySet(), solution.changed)
    }

    @Test
    fun padsMoveByThemselvesOrWithTheirFootprint() {
        fun pad(seed: Int, at: Point) =
            Pad(Uuid.random(Random(seed)), "1", Pad.Kind.SURFACE, at, PadStack(PadShape()), LayerSet.of(Layer.FRONT_COPPER))
        val first = pad(50, at(0, 0))
        val second = pad(51, at(10, 0))
        val alone = Bench(Board().edited { listOf(first, second).forEach(::add) })
        alone.meet(alone.must(Constraint.Kind.FIXED_LENGTH, first.id.center, second.id.center, value = 5))
        assertEquals(at(0, 0), alone.item<Pad>(first.id).at)
        assertEquals(at(5, 0), alone.item<Pad>(second.id).at)

        fun footprint(seed: Int, at: Point, pad: Pad) =
            Footprint(Uuid.random(Random(seed)), LibraryId("", "Part"), Layer.FRONT_COPPER, Transform(at), pads = listOf(pad))
        val moving = footprint(61, at(10, 0), second.copy(at = Point.ZERO))
        val placed = Bench(Board().edited { listOf(footprint(60, Point.ZERO, first), moving).forEach(::add) })
        placed.meet(placed.must(Constraint.Kind.FIXED_LENGTH, first.id.center, second.id.center, value = 5))
        assertEquals(at(5, 0), placed.item<Footprint>(moving.id).at)
        assertEquals(at(5, 0), placed.positionOf(second.id.center))
    }

    private fun quarter() = bench.arc(at(10, 0), Point(7071068, 7071068), at(0, 10))

    @Test
    fun anArcGetsItsAngle() {
        val measured = Constraint.Kind.ARC_ANGLE.on(listOf(bench.item<BoardItem>(quarter())))!!
        assertNear(90, measured.value!!, 0.1)
        assertTrue(measured.isDriving)
        val circle = bench.circle(at(0, 0), 5)
        assertNull(Constraint.Kind.ARC_ANGLE.on(listOf(bench.item<BoardItem>(circle))))
        for (angle in listOf(60, 270)) {
            val settled = quarter()
            bench.must(Constraint.Kind.ARC_ANGLE, settled.whole, value = angle)
            bench.settle()
            assertNear(angle, bench.arcOf(settled).sweep.degrees, 0.5)
        }
        val met = quarter()
        val radius = bench.arcOf(met).radius
        meet(Constraint.Kind.ARC_ANGLE, met.whole, value = 60)
        assertNear(60, bench.arcOf(met).sweep.degrees, 0.5)
        assertNear(radius, bench.arcOf(met).radius, 5000)
        val wrong = bench.must(Constraint.Kind.ARC_ANGLE, circle.whole, value = 90)
        assertEquals(listOf(wrong.id), bench.model().unmet)
    }

    private fun valueOf(constraint: Constraint) = bench.item<Constraint>(constraint.id).value!!

    @Test
    fun measuringConstraintsFollowTheShapes() {
        fun measuring(kind: Constraint.Kind, vararg members: Constraint.Member, value: Number) =
            bench.must(kind, *members, value = value, isDriving = false)
        val line = bench.line(at(0, 0), at(10, 0))
        val whole = measuring(Constraint.Kind.FIXED_LENGTH, line.whole, value = 10)
        val ends = measuring(Constraint.Kind.FIXED_LENGTH, line.start, line.end, value = 10)
        bench.drag(line.end, at(10, 0))
        assertEquals(10.0 * MM, valueOf(whole))
        bench.drag(line.end, at(0, 6))
        for (constraint in listOf(whole, ends)) assertNear(6 * MM, valueOf(constraint), 5000)

        val circle = bench.circle(at(0, 0), 5)
        val radius = measuring(Constraint.Kind.FIXED_RADIUS, circle.whole, value = 5)
        bench.change(circle, Figure.Circle(at(0, 0), 8 * MM))
        bench.board = bench.board.withRadiusFollowed(circle).board
        assertNear(8 * MM, valueOf(radius), 5000)

        val a = bench.line(at(0, 0), at(10, 0))
        val b = bench.line(at(0, 0), at(0, 10))
        val corner = measuring(Constraint.Kind.ANGULAR_DIMENSION, a.whole, b.whole, value = 90)
        bench.change(b, Figure.Segment(at(0, 0), Point(-5 * MM, 8660254)))
        bench.board = bench.board.withShapesMet(listOf(b)).board
        assertNear(120, valueOf(corner), 0.5)

        val arc = quarter()
        val angle = measuring(Constraint.Kind.ARC_ANGLE, arc.whole, value = 90)
        bench.change(arc, Figure.Arc.through(at(10, 0), at(0, 10), at(-10, 0)))
        bench.board = bench.board.withShapesMet(listOf(arc)).board
        assertNear(180, valueOf(angle), 0.5)
    }

    @Test
    fun drivingConstraintsKeepTheirValue() {
        val line = bench.line(at(0, 0), at(10, 0))
        val length = bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 10)
        bench.drag(line.end, at(0, 6))
        assertEquals(10.0 * MM, valueOf(length))
        assertNear(10 * MM, bench.lineOf(line).length, 5000)
        fun assertCorner(a: Uuid, b: Uuid, first: Constraint.Member, second: Constraint.Member, angle: Int) {
            bench.must(Constraint.Kind.COINCIDENT, first, second)
            bench.must(Constraint.Kind.ANGULAR_DIMENSION, a.whole, b.whole, value = angle)
            bench.settle()
            val (one, other) = listOf(a, b).map { id -> bench.lineOf(id).run { Segment(start, end) } }
            assertNear(angle, cornerAngle(one, other), 0.5)
        }
        val a = bench.line(at(0, 0), at(10, 0))
        val open = bench.line(at(0, 0), Point(-1736482, 9848078))
        assertCorner(a, open, a.start, open.start, 120)
        val c = bench.line(at(0, 0), at(10, 0))
        val next = bench.line(at(10, 0), at(10, 10))
        assertCorner(c, next, c.end, next.start, 60)
    }

    @Test
    fun lockedShapesStay() {
        val locked = bench.line(at(0, 0), at(10, 0), isLocked = true)
        for (isMet in listOf(false, true)) {
            val free = bench.line(at(0, 5), at(4, 5))
            val constraint = bench.must(Constraint.Kind.EQUAL_LENGTH, free.whole, locked.whole)
            assertFalse(locked in if (isMet) bench.meet(constraint).changed else bench.settle())
            assertNear(10 * MM, bench.lineOf(free).length, 5000)
        }
        assertEquals(Figure.Segment(at(0, 0), at(10, 0)), bench.lineOf(locked))
        val free = bench.circle(at(20, 0), 2)
        val circle = bench.circle(at(0, 0), 5, isLocked = true)
        bench.must(Constraint.Kind.EQUAL_RADIUS, free.whole, circle.whole)
        bench.settle()
        assertEquals(Figure.Circle(at(0, 0), 5 * MM), bench.circleOf(circle))
        assertNear(5 * MM, bench.circleOf(free).radius, 5000)
        val slanted = bench.line(at(0, 5), at(4, 6))
        meet(Constraint.Kind.PERPENDICULAR, locked.whole, slanted.whole)
        assertTrue(bench.lineOf(slanted).length > MM)
        assertNear(bench.lineOf(slanted).start.x, bench.lineOf(slanted).end.x)
    }

    @Test
    fun whatIsInALockedFootprintStays() {
        val child = BoardShape(Uuid.random(Random(70)), Graphic(Figure.Segment(at(0, 0), at(10, 0)), Stroke(100_000)), Layer.FRONT_SILK)
        val footprint = Footprint(
            Uuid.random(Random(71)),
            LibraryId("", "Part"),
            Layer.FRONT_COPPER,
            drawings = listOf(child),
            isLocked = true,
        )
        bench.add(footprint)
        assertTrue(bench.board.constrainable(child.id)!!.isLocked)
        val free = bench.line(at(0, 5), at(4, 5))
        bench.must(Constraint.Kind.EQUAL_LENGTH, child.id.whole, free.whole)
        bench.settle()
        assertEquals(footprint, bench.item<Footprint>(footprint.id))
        assertNear(10 * MM, bench.lineOf(free).length, 5000)
        // Where the footprint itself is edited, that it is locked on its board does not count.
        assertFalse(footprint.asBoard().constrainable(child.id)!!.isLocked)
    }

    @Test
    fun aRoundedCornerTakesAnotherRadius() {
        val (along, up) = bench.line(at(0, 0), at(35, 0)) to bench.line(at(40, 5), at(40, 20))
        val arc = bench.shape(Figure.Arc.about(at(35, 5), at(35, 0), at(40, 5)))
        bench.must(Constraint.Kind.COINCIDENT, along.end, arc.start)
        bench.must(Constraint.Kind.COINCIDENT, up.start, arc.end)
        for (line in listOf(along, up)) bench.must(Constraint.Kind.TANGENT, line.whole, arc.whole)
        meet(Constraint.Kind.FIXED_RADIUS, arc.whole, value = 8)
        val round = bench.arcOf(arc)
        assertNear(8.0 * MM, round.radius, 5000)
        assertNear(8.0 * MM, Segment(bench.lineOf(along).start, bench.lineOf(along).end).lineDistance(round.center), 5000)
    }

    @Test
    fun aFlippedOrTurnedShapeIsBroughtBack() {
        val line = bench.line(at(0, 0), at(20, 0))
        val circle = bench.circle(at(10, 5), 5)
        meet(Constraint.Kind.TANGENT, line.whole, circle.whole)
        fun error() = bench.lineOf(line).run {
            abs(Segment(start, end).lineDistance(bench.circleOf(circle).center) - bench.circleOf(circle).radius)
        }
        assertTrue(error() <= 5000)
        bench.change(circle, bench.circleOf(circle).copy(center = bench.circleOf(circle).center.mirrored(at(10, 30), Flip.TOP_BOTTOM)))
        assertTrue(error() > MM)
        bench.board = bench.board.withShapesMet(listOf(circle)).board
        assertTrue(error() <= 5000)

        val a = bench.line(at(0, 40), at(10, 40))
        val b = bench.line(at(0, 45), at(10, 45))
        meet(Constraint.Kind.PARALLEL, a.whole, b.whole)
        fun apart() =
            Segment(bench.lineOf(a).start, bench.lineOf(a).end).angleTo(Segment(bench.lineOf(b).start, bench.lineOf(b).end)).degrees
        bench.change(b) { it.rotated(at(0, 45), Angle(30.0)) }
        assertTrue(apart() > 10)
        bench.board = bench.board.withShapesMet(listOf(b)).board
        assertTrue(apart() <= 3)
        assertEquals(emptyList(), ConstraintDiagnoser().diagnose(bench.board).conflicting)
    }

    @Test
    fun contradictionsLeaveTheBoardAsItIs() {
        val a = bench.line(at(0, 0), at(10, 0))
        val b = bench.line(at(0, 5), at(8, 3))
        meet(Constraint.Kind.PARALLEL, a.whole, b.whole)
        val before = bench.lineOf(a) to bench.lineOf(b)
        meet(Constraint.Kind.PERPENDICULAR, a.whole, b.whole)
        assertEquals(before, bench.lineOf(a) to bench.lineOf(b))

        val held = Bench()
        val locked = held.line(at(0, 0), at(10, 0), isLocked = true)
        val free = held.line(at(0, 5), at(8, 3))
        held.meet(held.must(Constraint.Kind.PARALLEL, locked.whole, free.whole))
        held.must(Constraint.Kind.PERPENDICULAR, locked.whole, free.whole)
        val model = held.model()
        model.drag(locked.start, at(0, 0), isSteady = true)
        assertTrue(model.snapshot().all { it.isFinite() })
        model.restore(DoubleArray(model.snapshot().size) { Double.NaN })
        assertFalse(model.isMet())
    }
}
