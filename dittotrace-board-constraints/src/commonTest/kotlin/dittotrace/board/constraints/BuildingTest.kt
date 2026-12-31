package dittotrace.board.constraints

import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.shape
import dittotrace.drawing.Figure
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BuildingTest {
    private val bench = Bench()

    private fun made(kind: Constraint.Kind, vararg ids: Uuid) = kind.on(ids.map { bench.item<BoardItem>(it) })

    @Test
    fun aConstraintIsMadeOfPickedItems() {
        val a = bench.line(at(0, 0), at(7, 0))
        val b = bench.line(at(0, 5), at(10, 6))
        assertEquals(listOf(a.whole, b.whole), made(Constraint.Kind.PARALLEL, a, b)!!.members)
        assertNear(7 * MM, made(Constraint.Kind.FIXED_LENGTH, a)!!.value!!, 1e-6)
        val circle = bench.circle(at(0, 0), 5)
        val arc = bench.arc(at(10, 0), at(12, 2), at(14, 0))
        val ellipse = bench.ellipse(at(30, 0), 8, 4, 0)
        assertNotNull(made(Constraint.Kind.FIXED_RADIUS, arc))
        assertNotNull(made(Constraint.Kind.EQUAL_RADIUS, circle, arc))
        assertNotNull(made(Constraint.Kind.CONCENTRIC, circle, ellipse))
        assertNotNull(made(Constraint.Kind.CONCENTRIC, arc, ellipse))
        assertNull(made(Constraint.Kind.EQUAL_RADIUS, circle, ellipse))
        assertNull(made(Constraint.Kind.PARALLEL, a))
        assertNull(made(Constraint.Kind.CONCENTRIC, a, a))
        assertNull(made(Constraint.Kind.COINCIDENT, a, a))
        assertNull(made(Constraint.Kind.ANGULAR_DIMENSION, a, bench.line(at(5, 5), at(5, 5))))
    }

    @Test
    fun anAngleIsThatOfTheCorner() {
        fun angle(a: Figure.Segment, b: Figure.Segment): Double =
            made(Constraint.Kind.ANGULAR_DIMENSION, bench.line(a.start, a.end), bench.line(b.start, b.end))!!.value!!
        val corner = at(0, 0)
        val along = Figure.Segment(corner, at(10, 0))
        assertNear(90, angle(along, Figure.Segment(corner, at(0, 10))), 1e-6)
        assertNear(90, angle(along, Figure.Segment(corner, at(0, -10))), 1e-3)
        assertNear(90, angle(along, Figure.Segment(at(0, 2), at(0, 12))), 1e-3)
        assertNear(0, angle(along, Figure.Segment(corner, at(20, 0))), 1e-3)
        assertNear(180, angle(Figure.Segment(corner, at(-10, 0)), along), 1e-3)
        val slanted = Figure.Segment(corner, Point(-5 * MM, 8660254))
        fun Figure.Segment.turned() = Figure.Segment(end, start)
        for (a in listOf(along, along.turned())) {
            for (b in listOf(slanted, slanted.turned())) {
                assertNear(120, angle(a, b), 0.05)
                assertNear(120, angle(b, a), 0.05)
            }
        }
    }

    @Test
    fun theNearestPlaceIsPicked() {
        val a = bench.line(at(0, 0), at(10, 0))
        val alone = ConstraintPlaces(bench.board)
        assertEquals(a.end, alone.nearestAnchor(Point(10 * MM + 100, 200), 1.0 * MM))
        assertNull(alone.nearestAnchor(at(5, 5), 1.0 * MM))
        val b = bench.line(at(10, 0), at(20, 0))
        val places = ConstraintPlaces(bench.board)
        val first = places.nearestAnchor(at(10, 0), 1.0 * MM)!!
        val second = places.nearestAnchor(at(10, 0), 1.0 * MM, listOf(first))!!
        assertEquals(setOf(a.end, b.start), setOf(first, second))
        assertNull(places.nearestAnchor(at(10, 0), 1.0 * MM, listOf(first, second)))
        val dimension = bench.dimension(Dimension.Aligned(), at(10, 50), at(10, 55))
        assertEquals(dimension.start, ConstraintPlaces(bench.board).nearestAnchor(at(10, 50) + Point(0, 100), 1.0 * MM))
    }

    @Test
    fun hiddenLayersArePassedOver() {
        val shown = bench.line(at(0, 0), at(10, 0))
        val hidden = bench.line(at(0, 3), at(10, 3))
        bench.change(hidden) { (it as BoardShape).copy(layer = Layer.BACK_SILK) }
        val all = ConstraintPlaces(bench.board)
        assertEquals(hidden, all.nearestOutline(at(5, 2), 3.0 * MM, withCurves = false)?.id)
        assertEquals(hidden.start, all.nearestAnchor(at(0, 2), 3.0 * MM))
        for (places in listOf(
            ConstraintPlaces(bench.board, visible = LayerSet.of(Layer.EDGE_CUTS)),
            ConstraintPlaces(bench.board, layer = Layer.EDGE_CUTS),
        )) {
            assertEquals(shown, places.nearestOutline(at(5, 2), 3.0 * MM, withCurves = false)?.id)
            assertEquals(shown.start, places.nearestAnchor(at(0, 2), 3.0 * MM))
        }
    }

    private fun targets(start: Point, end: Point, distance: Double = 1000.0): Map<Constraint.Anchor, Constraint.Member> =
        ConstraintPlaces(bench.board).bindings(Uuid.random(Random(99)), start, end, distance).associate { it.end to it.target }

    private fun ends(start: Constraint.Member, end: Constraint.Member) =
        mapOf(Constraint.Anchor.START to start, Constraint.Anchor.END to end)

    @Test
    fun bothEndsAreBoundToOneItemWhereTheyCan() {
        val a = bench.line(at(0, 0), at(10, 0))
        assertEquals(ends(a.start, a.end), targets(at(0, 0), at(10, 0)))
        assertEquals(mapOf(Constraint.Anchor.START to a.start), targets(at(0, 0), at(50, 50)))
        val b = bench.line(at(20, 0), at(25, 5))
        assertEquals(ends(a.start, b.start), targets(at(0, 0), at(20, 0)))
        bench.line(at(2, 1), at(2, 20))
        assertEquals(ends(a.start, a.end), targets(at(0, 0), at(2, 0), 12.0 * MM))
    }

    @Test
    fun aNewLineIsBoundOnlyToWhatItTouches() {
        val first = bench.line(at(0, 0), at(10, 0))
        assertEquals(mapOf(Constraint.Anchor.START to first.end), targets(at(10, 0), at(10, 20), 10_000.0))
        assertEquals(emptyMap(), targets(at(10.1, 0), at(30, 20), 10_000.0))
    }

    @Test
    fun cornersAreBound() {
        val rectangle = bench.rectangle(at(0, 0), at(10, 10))
        assertEquals(ends(rectangle.corner(0), rectangle.corner(2)), targets(at(0, 0), at(10, 10)))
        val points = listOf(at(100, 0), at(120, 5), at(115, 20), at(105, 20), at(95, 10))
        val polygon = bench.polygon(points)
        assertEquals(ends(polygon.corner(1), polygon.corner(3)), targets(points[1], points[3]))
        assertEquals(points[2], bench.positionOf(polygon.corner(2)))
        val square = bench.polygon(listOf(at(200, 0), at(210, 0), at(210, 10), at(200, 10)))
        bench.line(at(202, 1), at(202, 20))
        assertEquals(ends(square.corner(0), square.corner(1)), targets(at(200, 0), at(202, 0), 12.0 * MM))
        val round = Polyline(listOf(at(310, 10), at(350, 10)))
        round.add(Arc(at(350, 10), at(355, 25), at(350, 40), 0))
        round.add(at(310, 40))
        round.isClosed = true
        assertEquals(emptyList(), bench.cornersOf(bench.shape(Figure.Polygon(round))))
        assertNull(ConstraintPlaces(bench.board).nearestAnchor(at(310, 10), 1.0 * MM))
    }

    @Test
    fun aRadiusIsBoundToOneCircle() {
        val circle = bench.circle(at(0, 0), 5)
        bench.circle(at(50, 0), 5)
        val arc = bench.arc(at(105, 0), at(100, 5), at(95, 0))
        val places = ConstraintPlaces(bench.board)
        fun target(center: Point, rim: Point) = places.measuredByRadius(center, rim, 10_000.0)?.id
        assertEquals(circle, target(at(0, 0), at(5, 0)))
        assertNull(target(at(0, 0), at(3, 0)))
        assertNull(target(at(2, 0), at(7, 0)))
        assertNull(target(at(0, 0), at(55, 0)))
        assertEquals(arc, target(at(100, 0), at(100, 5)))
        assertNull(target(at(100, 0), at(100, -5)))
    }

    @Test
    fun theSameConstraintIsRecognizedInAnyOrder() {
        val a = bench.line(at(0, 0), at(7, 0))
        val b = bench.line(at(0, 5), at(10, 6))
        val parallel = bench.must(Constraint.Kind.PARALLEL, a.whole, b.whole)
        assertTrue(parallel.repeats(bench.must(Constraint.Kind.PARALLEL, b.whole, a.whole)))
        assertFalse(parallel.repeats(bench.must(Constraint.Kind.EQUAL_LENGTH, a.whole, b.whole)))
        assertFalse(parallel.repeats(bench.must(Constraint.Kind.PARALLEL, a.whole, a.whole)))
        val end = bench.must(Constraint.Kind.POINT_ON_LINE, a.end, b.whole)
        assertFalse(end.repeats(bench.must(Constraint.Kind.POINT_ON_LINE, a.start, b.whole)))
        // Another length can only contradict the first.
        val length = bench.must(Constraint.Kind.FIXED_LENGTH, a.whole, value = 5)
        assertTrue(length.repeats(bench.must(Constraint.Kind.FIXED_LENGTH, a.whole, value = 9, isDriving = false)))
        val nothing = bench.must(Constraint.Kind.PARALLEL)
        assertFalse(nothing.repeats(nothing))
    }

    private val points = listOf(at(0, 0), at(20, 5), at(15, 20), at(5, 20), at(-5, 10))

    private fun constraint(id: Uuid) = bench.board.all<Constraint>().find { it.id == id }

    @Test
    fun constraintsFollowTheCornersOfAPolygon() {
        val polygon = bench.polygon(points)
        val other = bench.polygon(points.map { it + at(40, 0) })
        val line = bench.line(points[3], at(30, 0))
        val held = bench.must(Constraint.Kind.COINCIDENT, line.start, polygon.corner(3))
        val last = bench.must(Constraint.Kind.FIXED_POSITION, polygon.corner(4))
        val below = bench.must(Constraint.Kind.COINCIDENT, line.end, polygon.corner(1))
        val apart = bench.must(Constraint.Kind.FIXED_POSITION, other.corner(3))
        fun edit(corners: List<Point>, index: Int, by: Int) {
            bench.change(polygon, Figure.Polygon(Polyline(corners, closed = true)))
            bench.board = bench.board.withCornersShifted(polygon, index, by)
        }
        edit(points.take(2) + at(17, 12) + points.drop(2), 2, 1)
        assertEquals(listOf(line.start, polygon.corner(4)), constraint(held.id)!!.members)
        assertEquals(points[3], bench.positionOf(constraint(held.id)!!.members[1]))
        assertEquals(points[4], bench.positionOf(constraint(last.id)!!.members[0]))
        assertEquals(listOf(below, apart), listOf(constraint(below.id), constraint(apart.id)))
        edit(points, 2, -1)
        assertEquals(held, constraint(held.id))
        edit(points - points[1], 1, -1)
        assertNull(constraint(below.id))
        assertEquals(points[3], bench.positionOf(constraint(held.id)!!.members[1]))
    }

    @Test
    fun constraintsAreAsIfNewWhereACornerIsCutOff() {
        val polygon = bench.polygon(points)
        val below = bench.must(Constraint.Kind.FIXED_POSITION, polygon.corner(1))
        val gone = bench.must(Constraint.Kind.FIXED_POSITION, polygon.corner(2))
        val above = bench.must(Constraint.Kind.FIXED_POSITION, polygon.corner(3))
        val both = bench.must(Constraint.Kind.COINCIDENT, polygon.corner(2), polygon.corner(4))
        val a = points[2] + (points[1] - points[2]) / 4
        val b = points[2] + (points[3] - points[2]) / 4
        bench.change(polygon, Figure.Polygon(Polyline(points.take(2) + a + b + points.drop(3), closed = true)))
        bench.board = bench.board.withCornersShifted(polygon, 3, 2).withCornersShifted(polygon, 2, -1)
        assertEquals(below, constraint(below.id))
        assertEquals(points[3], bench.positionOf(constraint(above.id)!!.members[0]))
        assertNull(constraint(gone.id))
        assertNull(constraint(both.id))
    }
}
