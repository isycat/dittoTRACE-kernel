package dittotrace.board.constraints

import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.shape
import dittotrace.drawing.Figure
import dittotrace.files.length
import dittotrace.files.with
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.toReal
import dittotrace.maths.hypot
import dittotrace.model.Uuid
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DragTest {
    private val bench = Bench()

    /** Two lines from (0, 0) and to (10, 10) that share the corner at (10, 0). */
    private fun corner(): Pair<Uuid, Uuid> {
        val a = bench.line(at(0, 0), at(10, 0))
        val b = bench.line(at(10, 0), at(10, 10))
        bench.must(Constraint.Kind.COINCIDENT, a.end, b.start)
        return a to b
    }

    private fun Solution.assertSolved() = apply { assertTrue(isSolved) }

    @Test
    fun whatIsBoundToADraggedEndFollows() {
        val (a, b) = corner()
        val solution = bench.drag(a.end, at(12, 3)).assertSolved()
        assertNear(at(12, 3), bench.lineOf(a).end)
        assertNear(bench.lineOf(a).end, bench.lineOf(b).start, 100)
        assertTrue(b in solution.changed)
        // Nothing moves that need not.
        assertNear(at(0, 0), bench.lineOf(a).start, 5000)
        assertNear(at(10, 10), bench.lineOf(b).end, 5000)

        val curve = bench.shape(Figure.Bezier(at(0, 0), at(3, 8), at(7, 8), at(10, 0)))
        val line = bench.line(at(10, 0), at(10, 10))
        bench.must(Constraint.Kind.COINCIDENT, curve.end, line.start)
        assertTrue(line in bench.drag(curve.end, at(13, 4)).assertSolved().changed)
        assertNear(at(13, 4), bench.figure<Figure.Bezier>(curve).end)
        assertNear(bench.figure<Figure.Bezier>(curve).end, bench.lineOf(line).start, 100)

        val small = bench.circle(at(0, 0), 5)
        val large = bench.circle(at(0, 0), 8)
        bench.must(Constraint.Kind.CONCENTRIC, small.whole, large.whole)
        assertTrue(large in bench.drag(small.center, at(4, 3)).assertSolved().changed)
        assertNear(at(4, 3), bench.circleOf(small).center)
        assertNear(bench.circleOf(small).center, bench.circleOf(large).center, 2000)
    }

    @Test
    fun aDragGoesOnFromStepToStep() {
        val (a, b) = corner()
        val drag = AnchorDrag.of(bench.board, a.end)!!
        for (to in listOf(at(12, 2), at(14, 4))) {
            val board = Bench(drag.dragTo(to).assertSolved().board)
            assertNear(to, board.lineOf(a).end, 100)
            assertNear(board.lineOf(a).end, board.lineOf(b).start, 100)
        }
        assertEquals(at(10, 0), bench.lineOf(a).end)
    }

    @Test
    fun onlyExactPlacesAreReached() {
        val line = bench.line(at(0, 0), at(10, 0))
        bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 10)
        val drag = AnchorDrag.of(bench.board, line.end)!!
        repeat(2) { assertTrue(drag.canReach(at(10, 0))) }
        assertFalse(drag.canReach(at(20, 0)))
        assertEquals(bench.board, drag.board)
    }

    @Test
    fun nothingIsDraggedWhereConstraintsDoNotHold() {
        val line = bench.line(at(0, 0), at(12, 0))
        bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 10)
        bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 11)
        val drag = AnchorDrag.of(bench.board, line.end)!!
        assertFalse(drag.dragTo(at(20, 0)).isSolved)
        assertEquals(at(12, 0), Bench(drag.board).lineOf(line).end)
        assertFalse(drag.canReach(at(12, 0)))
        val (a, b) = bench.line(at(0, 20), at(10, 20)) to bench.line(at(10, 20), at(10, 30))
        bench.must(Constraint.Kind.CONCENTRIC, a.whole, b.whole)
        assertFalse(b in bench.drag(a.end, at(12, 23)).changed)
        assertEquals(Figure.Segment(at(10, 20), at(10, 30)), bench.lineOf(b))
    }

    @Test
    fun shapesMoveTogether() {
        val (bottom, right) = corner()
        bench.must(Constraint.Kind.HORIZONTAL, bottom.whole)
        bench.must(Constraint.Kind.HORIZONTAL, right.whole)
        // That the right one is not horizontal does not matter where all move by the same.
        val moved = ShapesMove.of(bench.board, setOf(bottom, right))!!.moveBy(at(5, 5))!!.board
        assertEquals(at(5, 5), Bench(moved).lineOf(bottom).start)
        assertEquals(at(15, 15), Bench(moved).lineOf(right).end)
        assertNotNull(moved.withOthersFollowing(setOf(bottom, right), areMoved = true))
        assertNull(moved.withOthersFollowing(setOf(bottom, right)))
    }

    @Test
    fun fixedPlacesStay() {
        val (bottom, right) = corner()
        bench.fix(bottom.start)
        assertNull(ShapesMove.of(bench.board, setOf(bottom, right))!!.moveBy(at(5, 5)))
        val part = Bench(ShapesMove.of(bench.board, setOf(right))!!.moveBy(at(3, 4))!!.board)
        assertEquals(at(13, 4), part.lineOf(right).start)
        assertEquals(at(0, 0), part.lineOf(bottom).start)
        assertNear(part.lineOf(right).start, part.lineOf(bottom).end)
        val drag = AnchorDrag.of(bench.board, right.start)!!
        assertFalse(drag.isBroken)
        val solution = drag.dragTo(at(12, 3)).assertSolved()
        assertEquals(emptyList(), solution.state!!.conflicting)
        val dragged = Bench(solution.board)
        assertNear(at(12, 3), dragged.lineOf(right).start)
        assertNear(dragged.lineOf(right).start, dragged.lineOf(bottom).end)
        assertEquals(at(0, 0), dragged.lineOf(bottom).start)
    }

    @Test
    fun aMoveKeepsRadii() {
        val circle = bench.circle(at(0, 0), 4)
        val arc = bench.arc(at(20, 0), at(17, 3), at(14, 0))
        val ellipse = bench.ellipse(at(30, 0), 6, 3, 0)
        val ids = listOf(circle, arc, ellipse)
        val model = ConstraintModel(Cluster(ids.map { bench.board.constrainable(it)!! }, emptyList()))
        assertTrue(model.move(ids.toSet(), at(3, 2)))
        val moved = Bench(bench.board.with(model))
        assertEquals(bench.circleOf(circle).radius, moved.circleOf(circle).radius)
        assertEquals(bench.arcOf(arc).radius, moved.arcOf(arc).radius)
        assertEquals(3 * MM, moved.figure<Figure.Ellipse>(ellipse).minorRadius)
        assertEquals(at(33, 2), moved.figure<Figure.Ellipse>(ellipse).center)
    }

    @Test
    fun aConstraintStaysWhenItsShapeIsGone() {
        val (a, b) = corner()
        bench.board = bench.board.edited { remove(this@DragTest.bench.board.handles.getValue(a)) }
        val left = bench.board.all<Constraint>().single()
        assertEquals(listOf(a, b), left.members.map { it.id })
        assertEquals(listOf(left.id), ConstraintDiagnoser().diagnose(bench.board).faulty)
    }

    @Test
    fun movedShapesMeetTheirConstraintsAgain() {
        val line = bench.line(at(0, 0), at(20, 0))
        val stub = bench.line(at(2, 5), at(5, 0))
        bench.must(Constraint.Kind.POINT_ON_LINE, stub.end, line.whole)
        bench.fix(line.start, line.end)
        bench.move(stub, at(0, 3))
        val solution = bench.board.withShapesMet(listOf(stub))
        val met = Bench(solution.board)
        assertNear(0, met.lineOf(stub).end.y, 5000)
        assertNear(at(2, 8), met.lineOf(stub).start, 5000)
        assertEquals(Figure.Segment(at(0, 0), at(20, 0)), met.lineOf(line))
        assertEquals(setOf(stub), solution.changed)
    }

    @Test
    fun aNeighbourFollowsAMovedShape() {
        val (a, b) = corner()
        bench.move(a, at(0, 4))
        val solution = bench.board.withShapesMet(listOf(a))
        val met = Bench(solution.board)
        assertNear(met.lineOf(a).end, met.lineOf(b).start, 100)
        assertNotEquals(at(10, 0), met.lineOf(b).start)
        val nothing = bench.board.withShapesMet(emptyList())
        assertEquals(emptySet(), nothing.changed)
        assertEquals(bench.board, nothing.board)
    }

    @Test
    fun aLineKeepsItsLengthAndItsOtherEnd() {
        val line = bench.line(at(0, 0), at(10, 0))
        bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 10)
        for ((to, end) in listOf(at(6, 8) to at(6, 8), at(20, 0) to at(10, 0))) {
            val dragged = Bench(bench.board.dragged(line.end, to).assertSolved().board).lineOf(line)
            assertNear(at(0, 0), dragged.start, 5000)
            assertNear(10 * MM, (dragged.end - dragged.start).toReal().length, 5000)
            assertNear(end, dragged.end, 20_000)
        }
    }

    @Test
    fun anArcKeepsWhatIsNotDragged() {
        fun quarter() = bench.arc(at(10, 0), Point(7071068, 7071068), at(0, 10))
        val arc = quarter()
        val line = bench.line(at(0, 10), at(5, 15))
        bench.must(Constraint.Kind.COINCIDENT, arc.end, line.start)
        val before = bench.arcOf(arc)
        val byEnd = Bench(bench.board.dragged(arc.start, at(12, 3)).assertSolved().board).arcOf(arc)
        assertNear(before.center, byEnd.center, 20_000)
        assertNear(before.radius, byEnd.radius, 20_000)
        assertNear(before.end, byEnd.end, 20_000)
        assertTrue((byEnd.start - at(10, 0)).toReal().length > 20_000)
        val byCenter = Bench(bench.board.dragged(arc.center, at(1, 1)).assertSolved().board).arcOf(arc)
        assertNear(before.start, byCenter.start, 20_000)
        assertNear(before.end, byCenter.end, 20_000)
        assertTrue(byCenter.center.toReal().length > 100_000)
        assertTrue(abs(byCenter.radius - before.radius) > 100_000)
        val held = quarter()
        bench.must(Constraint.Kind.FIXED_RADIUS, held.whole, value = 12)
        bench.drag(held.start, at(12, 0))
        assertNear(12 * MM, bench.arcOf(held).radius, 20_000)
    }

    @Test
    fun aRectangleKeepsItsOtherCorner() {
        for ((start, end) in listOf(at(10, 10) to at(0, 0), at(0, 0) to at(10, 10))) {
            val bench = Bench()
            val rectangle = bench.rectangle(start, end)
            val line = bench.line(at(10, 0), at(15, -5))
            bench.must(Constraint.Kind.COINCIDENT, rectangle.corner(1), line.start)
            bench.drag(rectangle.corner(1), at(12, -2)).assertSolved()
            assertNear(at(12, -2), bench.positionOf(rectangle.corner(1)), 5000)
            assertNear(at(12, -2), bench.lineOf(line).start, 5000)
            assertNear(at(0, 10), bench.positionOf(rectangle.corner(3)), 5000)
            // As narrow as an editor lets it get.
            bench.change(rectangle, Figure.Rectangle(at(0, -2), Point(25_400, 10 * MM)))
            bench.drag(rectangle.corner(1), Point(25_400, -2 * MM)).assertSolved()
            assertNear(Point(25_400, -2 * MM), bench.lineOf(line).start, 5000)
        }
    }

    @Test
    fun aSideOfARectangleIsDragged() {
        val rectangle = bench.rectangle(at(0, 0), at(10, 10))
        val line = bench.line(at(0, 0), at(-5, -5))
        bench.must(Constraint.Kind.COINCIDENT, rectangle.corner(0), line.start)
        bench.change(rectangle, Figure.Rectangle(at(0, 0), at(15, 10)))
        bench.drag(rectangle.corner(1), at(15, 0)).assertSolved()
        assertNear(at(0, 0), bench.positionOf(rectangle.corner(0)), 5000)
        assertNear(at(15, 10), bench.positionOf(rectangle.corner(2)), 5000)
        assertNear(at(0, 0), bench.lineOf(line).start, 5000)

        val held = bench.rectangle(at(0, 0), at(10, 10))
        bench.must(Constraint.Kind.FIXED_LENGTH, held.corner(0), held.corner(1), value = 10)
        val free = Bench(bench.board).apply { change(held, Figure.Rectangle(at(0, 0), at(10, 15))) }
        free.drag(held.corner(2), at(10, 15)).assertSolved()
        assertNear(at(0, 0), free.positionOf(held.corner(0)), 5000)
        assertNear(at(10, 15), free.positionOf(held.corner(2)), 5000)
        bench.change(held, Figure.Rectangle(at(0, 0), at(15, 10)))
        bench.drag(held.corner(1), at(15, 0)).assertSolved()
        val corners = bench.cornersOf(held)
        val size = corners[2] - corners[0]
        assertNear(at(10, 10), size, 20_000)
        assertTrue(corners[0].x > MM && corners[2].x < 14 * MM)
    }

    private val points = listOf(at(0, 0), at(10, 0), at(13, 8), at(5, 14), at(-3, 8))

    @Test
    fun aPolygonKeepsItsOtherCorners() {
        val polygon = bench.polygon(points)
        val line = bench.line(at(0, 0), at(-5, -5))
        bench.must(Constraint.Kind.COINCIDENT, polygon.corner(0), line.start)
        bench.drag(polygon.corner(2), at(16, 9)).assertSolved()
        val corners = bench.cornersOf(polygon)
        assertNear(at(16, 9), corners[2], 5000)
        for (i in listOf(0, 1, 3, 4)) assertNear(points[i], corners[i], 5000)
    }

    @Test
    fun aSideOfAPolygonIsDragged() {
        val length = hypot(3.0, 8.0) * MM
        fun dragged(first: Point, second: Point, prepare: Bench.(Uuid) -> Unit): Pair<Bench, Uuid> {
            val bench = Bench()
            val polygon = bench.polygon(points)
            bench.prepare(polygon)
            val changed = listOf(points[0], first, second) + points.drop(3)
            bench.change(polygon, Figure.Polygon(Polyline(changed, closed = true)))
            bench.drag(polygon.corner(1), first, DragOptions(together = polygon.corner(2) to second)).assertSolved()
            for (i in listOf(0, 3, 4)) assertNear(points[i], bench.cornersOf(polygon)[i], 5000)
            return bench to polygon
        }
        val (held, side) = dragged(at(8, -2), at(16, 9)) {
            must(Constraint.Kind.FIXED_LENGTH, it.corner(1), it.corner(2), value = length / MM)
        }
        val corners = held.cornersOf(side)
        assertNear(length, (corners[2] - corners[1]).toReal().length, 20_000)
        fun middle(a: Point, b: Point) = ((a + b).toReal()) * 0.5
        val before = middle(points[1], points[2])
        val wanted = middle(at(8, -2), at(16, 9))
        val found = middle(corners[1], corners[2])
        assertTrue((found - wanted).length < (before - wanted).length)
        assertTrue((found - before).length > 250_000)

        var line: Uuid? = null
        val (free, moved) = dragged(at(13, 0), at(16, 8)) {
            line = line(points[1], at(25, -5)).also { other -> must(Constraint.Kind.COINCIDENT, it.corner(1), other.start) }
        }
        assertNear(at(13, 0), free.cornersOf(moved)[1], 5000)
        assertNear(at(16, 8), free.cornersOf(moved)[2], 5000)
        assertNear(at(13, 0), free.lineOf(line!!).start, 5000)
    }

    @Test
    fun newConstraintsMoveAsLittleAsTheyCan() {
        val slanted = bench.line(at(0, 0), at(10, 2))
        val up = bench.line(at(10, 2), at(10, 12))
        bench.must(Constraint.Kind.COINCIDENT, slanted.end, up.start)
        bench.meet(bench.must(Constraint.Kind.HORIZONTAL, slanted.whole)).assertSolved()
        assertNear(bench.lineOf(slanted).start.y, bench.lineOf(slanted).end.y, 100)
        assertNear(bench.lineOf(slanted).end, bench.lineOf(up).start, 5000)
        assertNotEquals(at(10, 2), bench.lineOf(slanted).end)
        assertNear(at(10, 12), bench.lineOf(up).end, 5000)

        val short = bench.line(at(0, 0), at(4, 0))
        val side = bench.line(at(4, 0), at(4, 10))
        bench.fix(short.start)
        bench.must(Constraint.Kind.COINCIDENT, short.end, side.start)
        bench.meet(bench.must(Constraint.Kind.FIXED_LENGTH, short.whole, value = 10)).assertSolved()
        assertNear(at(10, 0), bench.lineOf(short).end, 5000)
        assertNear(bench.lineOf(short).end, bench.lineOf(side).start, 5000)
        assertNear(at(4, 10), bench.lineOf(side).end, 5000)
    }

    @Test
    fun aNeighbourThatHasSlackStays() {
        val a = bench.line(at(0, 0), at(10, 0))
        val b = bench.line(at(10, 0), at(20, 0))
        val next = bench.line(at(20, 0), at(30, 0))
        bench.must(Constraint.Kind.COINCIDENT, a.end, b.start)
        bench.must(Constraint.Kind.COINCIDENT, b.end, next.start)
        bench.move(a, at(0, 5))
        bench.move(b, at(0, 5))
        val solution = bench.board.withShapesMet(listOf(a, b))
        assertFalse(next in solution.changed)
        val met = Bench(solution.board)
        assertNear(at(0, 5), met.lineOf(a).start, 5000)
        assertNear(at(10, 5), met.lineOf(a).end, 5000)
        assertNear(at(10, 5), met.lineOf(b).start, 5000)
    }

    @Test
    fun othersFollowAResizedCircle() {
        fun circles(second: Number, kind: Constraint.Kind, isLocked: Boolean = false, radius: Number = 5): Triple<Bench, Uuid, Uuid> {
            val bench = Bench()
            val resized = bench.circle(at(0, 0), 5)
            val other = bench.circle(at(second, 0), radius, isLocked)
            bench.must(kind, resized.whole, other.whole)
            return Triple(bench, resized, other)
        }
        val (touching, a, b) = circles(8, Constraint.Kind.TANGENT, radius = 3)
        touching.change(a, Figure.Circle(at(0, 0), 7 * MM))
        val solution = touching.board.withRadiusFollowed(a)
        assertTrue(b in solution.changed)
        val followed = Bench(solution.board)
        assertEquals(7 * MM, followed.circleOf(a).radius)
        assertEquals(at(0, 0), followed.circleOf(a).center)
        assertNear(7 * MM + followed.circleOf(b).radius, (followed.circleOf(b).center - at(0, 0)).toReal().length, 5000)

        // The one that was resized moves where the other can not.
        val (locked, c, d) = circles(-8, Constraint.Kind.TANGENT, isLocked = true, radius = 3)
        locked.change(c, Figure.Circle(at(0, 0), 6 * MM))
        val away = Bench(locked.board.withRadiusFollowed(c).board)
        assertNear(9 * MM, (away.circleOf(c).center - away.circleOf(d).center).toReal().length, 5000)
        assertEquals(6 * MM, away.circleOf(c).radius)
        assertEquals(locked.circleOf(d), away.circleOf(d))

        val (equal, e, f) = circles(20, Constraint.Kind.EQUAL_RADIUS)
        equal.change(e, Figure.Circle(at(0, 0), 8 * MM))
        assertNear(8 * MM, Bench(equal.board.withRadiusFollowed(e).board).circleOf(f).radius, 5000)
        val held = Bench(equal.board.withOthersFollowing(setOf(e))!!.board)
        assertEquals(8 * MM, held.circleOf(e).radius)
        assertNear(8 * MM, held.circleOf(f).radius, 5000)
    }

    @Test
    fun aResizedEllipseKeepsItsShape() {
        val ellipse = bench.ellipse(at(0, 0), 6, 3, 30)
        val circle = bench.circle(at(20, 0), 2)
        bench.must(Constraint.Kind.CONCENTRIC, ellipse.whole, circle.whole)
        bench.change(ellipse, bench.figure<Figure.Ellipse>(ellipse).copy(minorRadius = 2 * MM))
        val followed = Bench(bench.board.withRadiusFollowed(ellipse).board)
        val figure = followed.figure<Figure.Ellipse>(ellipse)
        assertNear(6 * MM, figure.majorRadius, 5000)
        assertNear(2 * MM, figure.minorRadius, 5000)
        assertNear(30, figure.rotation.degrees, 0.01)
        assertNear(at(0, 0), figure.center, 5000)
        assertNear(figure.center, followed.circleOf(circle).center, 5000)
    }

    @Test
    fun whatWasEditedStaysWhileOthersFollow() {
        val corners = listOf(at(0, 0), at(20, 5), at(15, 20), at(5, 20), at(-5, 10))
        val polygon = bench.polygon(corners)
        val line = bench.line(corners[1], at(40, 0))
        bench.must(Constraint.Kind.COINCIDENT, line.start, polygon.corner(1))
        val wider = corners.mapIndexed { i, corner -> if (i == 1 || i == 2) corner + at(3, 0) else corner }
        bench.change(polygon, Figure.Polygon(Polyline(wider, closed = true)))
        val solution = bench.board.withOthersFollowing(setOf(polygon))!!
        assertEquals(setOf(line), solution.changed)
        assertEquals(wider, Bench(solution.board).cornersOf(polygon))
        assertNear(wider[1], Bench(solution.board).lineOf(line).start, 5000)

        val a = bench.line(at(0, 0), at(10, 0))
        val locked = bench.line(at(10, 0), at(20, 0), isLocked = true)
        bench.must(Constraint.Kind.COINCIDENT, a.end, locked.start)
        bench.move(a, at(5, 0))
        assertNull(bench.board.withOthersFollowing(setOf(a)))
    }

    @Test
    fun constraintsAreDiagnosed() {
        val line = bench.line(at(0, 0), at(10, 2))
        bench.must(Constraint.Kind.HORIZONTAL, line.whole)
        val loose = ConstraintDiagnoser().diagnose(bench.board)
        assertTrue(loose.freedom > 0)
        assertEquals(mapOf(line to Hold.LOOSE), loose.holds)
        bench.must(Constraint.Kind.HORIZONTAL, line.whole)
        val twice = ConstraintDiagnoser().diagnose(bench.board).redundant
        assertTrue(twice.isNotEmpty() && bench.board.all<Constraint>().map { it.id }.containsAll(twice))
    }

    /** A real board, on which two dimensions are bound to a corner of the outline but were left behind. */
    @Test
    fun dimensionsComeToWhatTheyAreBoundTo() {
        val board = kicadBoard("issue25680")
        val outline = board.all<BoardShape>().single { it.figure is Figure.Polygon }.id
        val bound = Uuid.parse("37334b8d-f6c9-422f-b150-7d2c7641e1a9")!!
        val behind = Uuid.parse("d8437a11-edee-4a26-a3a5-35014325f241")!!
        val measured = Uuid.parse("8bf6df9a-61c8-4942-b606-8c13ea6560a4")!!
        val before = Bench(board).cornersOf(outline)
        val dragged = Bench(AnchorDrag.of(board, outline.corner(3))!!.dragTo(at(165, 20)).assertSolved().board)
        val after = dragged.cornersOf(outline)
        assertNear(at(165, 20), after[3], 5000)
        assertNear(at(165, 20), dragged.item<Dimension>(bound).start, 5000)
        for (i in before.indices) if (i != 3) assertNear(before[i], after[i], 5000)

        val fixed = Bench(board)
        fixed.fix(behind.end)
        val drag = AnchorDrag.of(fixed.board, outline.corner(3))!!
        assertEquals(fixed.item<Dimension>(behind).end, Bench(drag.dragTo(at(165, 20)).board).item<Dimension>(behind).end)

        val against = Bench(board)
        against.must(Constraint.Kind.FIXED_LENGTH, measured.start, measured.end, value = 100)
        val refused = AnchorDrag.of(against.board, outline.corner(3))!!
        assertTrue(refused.isBroken)
        val left = refused.dragTo(at(165, 20))
        assertFalse(left.isSolved)
        assertEquals(before, Bench(left.board).cornersOf(outline))
        assertEquals(against.item<Dimension>(behind).run { start to end }, Bench(left.board).item<Dimension>(behind).run { start to end })
    }
}
