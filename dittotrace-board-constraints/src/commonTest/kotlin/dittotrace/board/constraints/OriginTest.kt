package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.Constraint
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Constraints about the point that a board counts from, and distances along one axis. */
class OriginTest {
    private val origin = Constraint.ORIGIN.center

    private fun Bench.origin(x: Int, y: Int) {
        board = board.copy(setup = board.setup.copy(origin = at(x, y)))
    }

    @Test
    fun aPointIsHeldToTheOrigin() {
        val bench = Bench().apply { origin(10, 20) }
        val line = bench.line(at(11, 21), at(30, 21))
        val tie = bench.must(Constraint.Kind.COINCIDENT, line.start, origin)
        bench.board = bench.board.withMet(tie).board
        assertNear(at(10, 20), bench.lineOf(line).start)
        assertEquals(emptyList(), ConstraintDiagnoser().diagnose(bench.board).faulty)
        assertEquals(1, bench.board.motions(setOf(line)).points.size)
    }

    @Test
    fun distancesAlongEachAxisDefineAPoint() {
        val bench = Bench().apply { origin(10, 20) }
        val line = bench.line(at(4, 25), at(30, 25))
        val ties = listOf(Constraint.Kind.HORIZONTAL_DISTANCE to 7, Constraint.Kind.VERTICAL_DISTANCE to 3)
        for ((kind, value) in ties) {
            val tie = bench.must(kind, origin, line.start, value = value)
            bench.board = bench.board.withMet(tie).board
        }
        assertNear(at(3, 23), bench.lineOf(line).start)
        assertTrue(line.start !in bench.board.motions(setOf(line)).points)
        assertTrue(line.end in bench.board.motions(setOf(line)).points)
    }

    @Test
    fun whatIsHeldToTheOriginByItselfDoesNotHangTogether() {
        val bench = Bench()
        val lines = listOf(5, 10).map { bench.line(at(1, it), at(20, it)) }
        for (line in lines) bench.must(Constraint.Kind.VERTICAL_DISTANCE, origin, line.start, value = 4)
        val moved = bench.board.dragged(lines[0].end, at(25, 6))
        assertTrue(moved.isSolved)
        assertEquals(setOf(lines[0]), moved.changed)
    }

    @Test
    fun oneIsPutOnByCommand() {
        val bench = Bench()
        val circle = bench.circle(at(6, 2), 1)
        val tie = Constraint(Uuid(1, 1), Constraint.Kind.FIXED_LENGTH, listOf(circle.center, origin), 5.0 * MM)
        val made = assertIs<Outcome.Done<Board>>(AddConstraint(tie).applyTo(bench.board)).design
        assertNear(5 * MM, made.gapBetween(circle.center, origin)!!.let { (a, b) -> (b - a).length })
    }
}
