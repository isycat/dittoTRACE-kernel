package dittotrace.board.constraints

import dittotrace.board.BoardText
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.moved
import dittotrace.board.rotated
import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.corners
import dittotrace.geometry.lineDistance
import dittotrace.geometry.resized
import dittotrace.geometry.rotated
import dittotrace.geometry.toReal
import dittotrace.model.Document
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DimensionTest {
    private val bench = Bench()

    private fun aligned(start: Point, end: Point) = bench.dimension(Dimension.Aligned(), start, end)

    private fun dimension(id: Uuid): Dimension = bench.item(id)

    /** Where the line of a radius bends towards its text. */
    private fun Dimension.knee(): Point = end + (end - start).resized((kind as Dimension.Radial).leaderLength)

    private fun mustHave(id: Uuid, length: Number) = bench.must(Constraint.Kind.FIXED_LENGTH, id.start, id.end, value = length)

    private fun bind(place: Constraint.Member, target: Constraint.Member) = bench.must(Constraint.Kind.COINCIDENT, place, target)

    /** A dimension of the upper side of a square. */
    private fun squareWithWidth(): Pair<Uuid, Uuid> {
        val square = bench.rectangle(at(0, 0), at(10, 10))
        val width = aligned(at(0, 0), at(10, 0))
        bind(width.start, square.corner(0))
        bind(width.end, square.corner(1))
        return square to width
    }

    @Test
    fun constraintsHoldTheEndsOfWhatMeasures() {
        assertEquals(
            listOf(Constraint.Anchor.START, Constraint.Anchor.END),
            dimension(aligned(at(0, 0), at(10, 0))).anchorPoints().map {
                it.anchor
            },
        )
        val leader = bench.dimension(Dimension.Leader(), at(10, 0), at(15, 5))
        assertEquals(listOf(Constraint.Anchor.START), dimension(leader).anchorPoints().map { it.anchor })
        val line = bench.line(at(0, 0), at(10, 0))
        val constraint = bind(line.end, leader.end)
        assertEquals(listOf(constraint.id), bench.model().unmet)
    }

    @Test
    fun aBoundDimensionFollows() {
        val line = bench.line(at(0, 0), at(10, 0))
        val dimension = aligned(at(10, 0), at(10, 5))
        val binding = bind(line.end, dimension.start)
        val holds = ConstraintDiagnoser().diagnose(bench.board).holds
        assertEquals(setOf(line, dimension), holds.keys)
        assertEquals(holds[line], holds[dimension])
        val dragged = bench.board.dragged(line.end, at(12, 3))
        val after = Bench(dragged.board)
        assertNear(after.lineOf(line).end, after.item<Dimension>(dimension).start, 5000)
        assertNear(at(12, 3), after.lineOf(line).end)
        assertNear(at(10, 5), after.item<Dimension>(dimension).end, 5000)
        assertTrue(dimension in dragged.changed)
        val moved = Bench(bench.board).apply { move(line, at(0, 3)) }
        val met = Bench(moved.board.withShapesMet(listOf(line)).board)
        assertNear(met.lineOf(line).end, met.item<Dimension>(dimension).start, 5000)
        assertTrue(met.item<Dimension>(dimension).start.y > MM)
        val gone = bench.board.edited { remove(bench.board.handles.getValue(line)) }
        assertEquals(listOf(binding.id), ConstraintDiagnoser().diagnose(gone).faulty)
    }

    @Test
    fun aShapeComesToADimension() {
        val line = bench.line(at(0, 0), at(10, 0))
        val dimension = aligned(at(11, 0), at(11, 5))
        bench.meet(bind(dimension.start, line.end))
        assertNear(dimension(dimension).start, bench.lineOf(line).end, 5000)
        val far = bench.line(at(0, 20), at(30, 20))
        val upright = bench.dimension(Dimension.Orthogonal(isVertical = true), at(10, 20), at(10, 40))
        bench.must(Constraint.Kind.POINT_ON_LINE, upright.start, far.whole)
        assertNull(ShapesMove.of(bench.board, setOf(upright)))
        bench.move(upright, at(0, -6))
        val solution = bench.board.withOthersFollowing(setOf(upright))!!
        assertTrue(far in solution.changed)
        val after = Bench(solution.board)
        assertNear(at(10, 14), after.item<Dimension>(upright).start, 5000)
        val (start, end) = after.lineOf(far)
        assertTrue(Segment(start, end).lineDistance(at(10, 14)) <= 5000)
    }

    @Test
    fun aRadiusDrivesItsCircle() {
        val circle = bench.circle(at(0, 0), 5)
        val radius = bench.dimension(Dimension.Radial(), at(0, 0), at(5, 0))
        bind(radius.start, circle.center)
        bench.must(Constraint.Kind.POINT_ON_LINE, radius.end, circle.whole)
        bench.change(radius) { (it as Dimension).copy(text = it.text.moved(it.knee() + at(3, -2) - it.text.at) as BoardText) }
        bench.meet(mustHave(radius, 12))
        assertNear(12 * MM, bench.circleOf(circle).radius, 5000)
        assertNear(at(0, 0), bench.circleOf(circle).center, 5000)
        assertNear(12 * MM, dimension(radius).run { (end - start).toReal().length }, 5000)
        // The text stays where it was to the bend of the line.
        assertNear(at(3, -2), dimension(radius).run { text.at - knee() }, 5000)
    }

    @Test
    fun aDimensionAlongAnAxisDrivesOnlyThat() {
        val across = bench.dimension(Dimension.Orthogonal(), at(0, 0), at(4, 3))
        bench.meet(mustHave(across, 10))
        assertNear(10 * MM, dimension(across).run { end.x - start.x }, 5000)
        assertNear(3 * MM, dimension(across).end.y, 5000)
        val down = bench.dimension(Dimension.Orthogonal(isVertical = true), at(0, 0), at(3, 4))
        bench.meet(mustHave(down, 10))
        assertNear(10 * MM, dimension(down).run { end.y - start.y }, 5000)
        assertNear(3 * MM, dimension(down).end.x, 5000)
    }

    @Test
    fun aWidthDrivesARectangle() {
        val (square, width) = squareWithWidth()
        val board = bench.board.withLengthSet(dimension(width), 15 * MM)!!
        assertEquals(DimensionValue.SET, board.valueOf(dimension(width)))
        val solution = board.withMet(board.lengthConstraintOf(dimension(width))!!)
        assertTrue(solution.isSolved)
        val met = Bench(solution.board)
        val corners = met.cornersOf(square)
        assertNear(at(0, 0), corners[0], 5000)
        assertNear(at(15, 10), corners[2], 5000)
        assertNear(corners[0], met.item<Dimension>(width).start, 5000)
        assertNear(corners[1], met.item<Dimension>(width).end, 5000)
    }

    private val points = listOf(at(0, 0), at(20, 5), at(15, 20), at(5, 20), at(-5, 10))

    @Test
    fun aDimensionAlongAnAxisDrivesAPolygon() {
        val polygon = bench.polygon(points)
        val across = bench.dimension(Dimension.Orthogonal(), points[1], points[3])
        bind(across.start, polygon.corner(1))
        bind(across.end, polygon.corner(3))
        assertTrue(bench.meet(mustHave(across, 20)).isSolved)
        val corners = bench.cornersOf(polygon)
        assertNear(20 * MM, abs(corners[3].x - corners[1].x), 5000)
        for (i in listOf(1, 3)) assertNear(points[i].y, corners[i].y, 5000)
        for (i in listOf(0, 2, 4)) assertNear(points[i], corners[i], 5000)
        assertNear(corners[1], dimension(across).start, 5000)
        assertNear(corners[3], dimension(across).end, 5000)
    }

    @Test
    fun aMeasuringConstraintHasTheLengthThatIsThere() {
        val (square, width) = squareWithWidth()
        val measure = bench.must(Constraint.Kind.FIXED_LENGTH, width.start, width.end, value = 10, isDriving = false)
        val line = bench.line(at(10, 0), at(20, -5))
        bind(line.start, square.corner(1))
        bench.change(square, Figure.Rectangle(at(0, 0), at(15, 10)))
        for (solution in listOf(bench.board.withShapesMet(listOf(square)), bench.board.withOthersFollowing(setOf(square))!!)) {
            val met = Bench(solution.board)
            assertNear(at(0, 0), met.cornersOf(square)[0], 5000)
            assertNear(at(15, 10), met.cornersOf(square)[2], 5000)
            assertNear(at(0, 0), met.item<Dimension>(width).start, 5000)
            assertNear(at(15, 0), met.item<Dimension>(width).end, 5000)
            assertNear(at(15, 0), met.lineOf(line).start, 5000)
            assertTrue(line in solution.changed)
            assertNear(15 * MM, met.item<Constraint>(measure.id).value!!, 5000)
        }
    }

    @Test
    fun aLengthCanBeSetWhereBothEndsAreBound() {
        val polygon = bench.polygon(points)
        val length = aligned(points[1], points[4])
        assertFalse(bench.board.hasBoundEnds(dimension(length)))
        val first = bind(length.start, polygon.corner(1))
        val last = bind(length.end, polygon.corner(4))
        assertTrue(bench.board.hasBoundEnds(dimension(length)))
        val less = Bench(bench.board)
        less.change(polygon, Figure.Polygon(Polyline(points.take(3), closed = true)))
        assertEquals(listOf(last.id), less.model().unmet)
        assertFalse(first.id in less.model().unmet)
        less.settle(isSteady = true)
        assertEquals(points.take(3), less.cornersOf(polygon))
        assertFalse(less.board.hasBoundEnds(dimension(length)))
        assertFalse(bench.board.edited { remove(bench.board.handles.getValue(polygon)) }.hasBoundEnds(dimension(length)))
    }

    @Test
    fun aRadiusCanBeSetWhereOneCircleHasBothItsEnds() {
        val circle = bench.circle(at(0, 0), 5)
        val other = bench.circle(at(50, 0), 5)
        val line = bench.line(at(0, 30), at(10, 30))
        fun isBound(center: Uuid, rim: Uuid): Boolean {
            val radius = bench.dimension(Dimension.Radial(), at(0, 0), at(5, 0))
            bind(radius.start, center.center)
            bench.must(Constraint.Kind.POINT_ON_LINE, radius.end, rim.whole)
            return bench.board.hasBoundEnds(dimension(radius))
        }
        assertTrue(isBound(circle, circle))
        assertFalse(isBound(circle, other))
        assertFalse(isBound(line, line))
    }

    @Test
    fun theFirstCornerOfARectangleIsWhereItLooksSo() {
        val rectangle = bench.rectangle(at(10, 10), at(0, 0))
        val line = bench.line(at(20, 20), at(2, 1))
        assertTrue(bench.meet(bind(line.end, rectangle.corner(0))).isSolved)
        assertNear(at(2, 1), bench.lineOf(line).end, 5000)
        assertNear(at(2, 1), bench.cornersOf(rectangle)[0], 5000)
        assertNear(at(10, 10), bench.cornersOf(rectangle)[2], 5000)
    }

    @Test
    fun aRectangleThatIsTurnedKeepsItsCorners() {
        val upright = bench.rectangle(at(2, 1), at(12, 5))
        val before = bench.cornersOf(upright).map { it.rotated(Point.ZERO, Angle(90.0)) }
        bench.change(upright) { it.rotated(Point.ZERO, Angle(90.0)) }
        val box = Box.ofCorners(before[0], before[2])
        assertEquals(box.corners(), bench.cornersOf(upright))
        for ((start, end) in listOf(at(0, 0) to at(10, 4), at(40, 4) to at(30, 0))) {
            val rectangle = bench.rectangle(start, end)
            val corners = bench.cornersOf(rectangle)
            val width = aligned(corners[0], corners[1])
            bind(width.start, rectangle.corner(0))
            bind(width.end, rectangle.corner(1))
            val center = (start + end) / 2
            bench.change(rectangle) { it.rotated(center, Angle(30.0)) }
            val turned = bench.cornersOf(rectangle)
            for (i in 0..3) assertNear(corners[i].rotated(center, Angle(30.0)), turned[i], 2)
            assertTrue(bench.board.hasBoundEnds(dimension(width)))
        }
    }

    @Test
    fun aRoundedRectangleThatIsTurnedHasNoCorners() {
        val rectangle = bench.rectangle(at(0, 0), at(10, 6), cornerRadius = MM)
        val width = aligned(at(0, 0), at(10, 0))
        val bindings = listOf(bind(width.start, rectangle.corner(0)), bind(width.end, rectangle.corner(1))).map { it.id }
        assertTrue(bench.board.hasBoundEnds(dimension(width)))
        bench.change(rectangle) { it.rotated(Point.ZERO, Angle(30.0)) }
        assertEquals(emptyList(), bench.cornersOf(rectangle))
        assertFalse(bench.board.hasBoundEnds(dimension(width)))
        assertEquals(bindings.toSet(), bench.model().unmet.toSet())
    }

    @Test
    fun theValueComesFromWhereTheConstraintAndTheTextSay() {
        val length = aligned(at(0, 0), at(10, 0))
        fun value() = bench.board.valueOf(dimension(length))
        fun write(text: String?) = bench.change(length) { (it as Dimension).copy(value = it.value.copy(override = text)) }
        assertEquals(DimensionValue.MEASURED, value())
        write("custom")
        assertEquals(DimensionValue.WRITTEN, value())
        val measure = bench.must(Constraint.Kind.FIXED_LENGTH, length.start, length.end, value = 10, isDriving = false)
        assertEquals(measure, bench.board.lengthConstraintOf(dimension(length)))
        assertEquals(DimensionValue.WRITTEN, value())
        write(null)
        assertEquals(DimensionValue.MEASURED, value())
        bench.change(measure.id) { measure.copy(isDriving = true) }
        assertEquals(DimensionValue.SET, value())
        assertTrue(dimension(length).hasLength)
        assertFalse(dimension(bench.dimension(Dimension.Leader(), at(0, 0), at(5, 5))).hasLength)
    }

    @Test
    fun theValueIsSetWrittenAndMeasured() {
        val (_, width) = squareWithWidth()
        val constraints = bench.board.all<Constraint>().toList()
        assertTrue(bench.board.canSetLengthOf(dimension(width)))
        bench.board = bench.board.withLengthSet(dimension(width), 12 * MM)!!
        val length = bench.board.lengthConstraintOf(dimension(width))!!
        assertEquals(12.0 * MM, length.value)
        assertTrue(length.isDriving)
        bench.board = bench.board.withLengthSet(dimension(width), 13 * MM)!!
        assertEquals(length.copy(value = 13.0 * MM), bench.board.lengthConstraintOf(dimension(width)))
        bench.board = bench.board.withLengthWritten(dimension(width), "REF")
        assertNull(bench.board.lengthConstraintOf(dimension(width)))
        assertEquals("REF", dimension(width).value.override)
        assertEquals(DimensionValue.WRITTEN, bench.board.valueOf(dimension(width)))
        bench.board = bench.board.withLengthMeasured(dimension(width))
        assertEquals(DimensionValue.MEASURED, bench.board.valueOf(dimension(width)))
        assertEquals(constraints, bench.board.all<Constraint>().toList())
    }

    @Test
    fun aLengthIsNotSetWhereNothingWouldFollow() {
        assertNull(bench.board.withLengthSet(dimension(aligned(at(0, 0), at(10, 0))), 12 * MM))
        val (_, width) = squareWithWidth()
        for (length in listOf(0, -5 * MM)) assertNull(bench.board.withLengthSet(dimension(width), length))
        assertNull(bench.board.withLengthSet(dimension(bench.dimension(Dimension.Leader(), at(0, 0), at(5, 5))), 12 * MM))
    }

    @Test
    fun dimensionsAndConstraintsAreChangedByCommands() {
        val (square, width) = squareWithWidth()
        val document = Document(bench.board)
        val handle = document.current.handles.getValue(width)
        fun corner() = document.current.positionOf(square.corner(1))!!.x - document.current.positionOf(square.corner(0))!!.x
        document.run(ChangeDimension(handle, DimensionText.Length(25 * MM, Uuid(1, 2))))
        assertNear(25 * MM, corner())
        document.run(ChangeDimension(handle, DimensionText.Written("wide")))
        assertEquals(DimensionValue.WRITTEN, document.current.valueOf(Bench(document.current).item(width)))
        document.run(ChangeDimension(handle, DimensionText.Measured))
        assertEquals(DimensionValue.MEASURED, document.current.valueOf(Bench(document.current).item(width)))
        repeat(3) { document.undo() }
        assertNear(10 * MM, corner())
        assertTrue(document.run(ChangeDimension(handle, DimensionText.Length(-1, Uuid(1, 2)))) is Outcome.Refused)

        val held = Constraint(Uuid(1, 3), Constraint.Kind.FIXED_LENGTH, listOf(width.start, width.end), 12.0 * MM)
        document.run(AddConstraint(held))
        assertNear(12 * MM, corner())
        assertTrue(document.run(AddConstraint(held)) is Outcome.Refused)
        assertTrue(document.run(AddConstraint(held.copy(id = Uuid(1, 4), members = listOf(Uuid(9, 9).start)))) is Outcome.Refused)
    }
}
