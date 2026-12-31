package dittotrace.board.constraints

import dittotrace.board.Constraint
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PointMotionsTest {
    private val bench = Bench()

    @Test
    fun theFarEndOfAHeldLineSlidesAlongIt() {
        val line = bench.line(at(0, 0), at(10, 0))
        bench.fix(line.start)
        bench.must(Constraint.Kind.HORIZONTAL, line.whole)
        val found = bench.board.motions(setOf(line))
        assertEquals(setOf(line.end), found.points.keys)
        val way = found.points.getValue(line.end).single()
        assertEquals(1.0, abs(way.x), 1e-9)
        assertEquals(0.0, way.y, 1e-9)
    }

    @Test
    fun nothingHoldsWhatNoConstraintIsAbout() {
        val line = bench.line(at(0, 0), at(10, 3))
        val circle = bench.circle(at(20, 0), 5)
        val found = bench.board.motions(setOf(line, circle))
        assertEquals(setOf(line.start, line.end, circle.center), found.points.keys)
        assertTrue(found.points.values.all { it.size == 2 })
        assertEquals(setOf(circle), found.rounds)
        assertEquals(7, found.freedom)
    }

    @Test
    fun aSquareCornerGoesOnlyWhereItsHeldSizesLetIt() {
        val (top, right) = bench.line(at(0, 0), at(10, 0)) to bench.line(at(10, 0), at(10, 5))
        bench.fix(top.start)
        bench.must(Constraint.Kind.COINCIDENT, top.end, right.start)
        bench.must(Constraint.Kind.HORIZONTAL, top.whole)
        bench.must(Constraint.Kind.VERTICAL, right.whole)
        bench.must(Constraint.Kind.FIXED_LENGTH, top.whole, value = 10)
        val found = bench.board.motions(setOf(top, right))
        assertEquals(setOf(right.end), found.points.keys)
        assertEquals(1.0, abs(found.points.getValue(right.end).single().y), 1e-9)
    }

    @Test
    fun aRadiusThatIsGivenStays() {
        val circle = bench.circle(at(0, 0), 5)
        bench.must(Constraint.Kind.FIXED_RADIUS, circle.whole, value = 5)
        val found = bench.board.motions(setOf(circle))
        assertEquals(emptySet(), found.rounds)
        assertEquals(2, found.points.getValue(circle.center).size)
    }
}
