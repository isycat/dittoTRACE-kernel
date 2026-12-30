package dittotrace.board.constraints

import dittotrace.board.Constraint
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A length between a place or a curve and a whole other one. */
class GapsTest {
    private fun Bench.apart(a: Constraint.Member, b: Constraint.Member) =
        assertNotNull(board.gapBetween(a, b)).let { (from, to) -> (to - from).length }

    private fun Bench.fixed(vararg ids: Uuid) = ids.forEach { fix(it.start, it.end) }

    @Test
    fun linesStayParallelAndApart() {
        for (side in listOf(5, -5)) {
            val bench = Bench()
            val still = bench.line(at(0, 0), at(20, 0)).also { bench.fixed(it) }
            val moved = bench.line(at(2, side), at(12, side))
            bench.must(Constraint.Kind.FIXED_LENGTH, still.whole, moved.whole, value = 8)
            bench.settle()
            assertNear(8 * MM, bench.apart(still.whole, moved.whole))
            val line = bench.lineOf(moved)
            assertNear(line.start.y, line.end.y, 100)
            assertEquals(side > 0, line.start.y > 0)
        }
    }

    @Test
    fun aPlaceStaysBesideALineAndWithinACircle() {
        val bench = Bench()
        val still = bench.line(at(0, 0), at(20, 0)).also { bench.fixed(it) }
        val beside = bench.line(at(30, 4), at(40, 4)).also { bench.fix(it.end) }
        bench.must(Constraint.Kind.FIXED_LENGTH, beside.start, still.whole, value = 6)
        val round = bench.circle(at(0, 50), 10).also { bench.fix(it.center) }
        bench.must(Constraint.Kind.FIXED_RADIUS, round.whole, value = 10)
        val inside = bench.line(at(7, 50), at(30, 50)).also { bench.fix(it.end) }
        bench.must(Constraint.Kind.FIXED_LENGTH, round.whole, inside.start, value = 2)
        bench.settle()
        assertNear(6 * MM, bench.apart(beside.start, still.whole))
        assertNear(2 * MM, bench.apart(round.whole, inside.start))
        assertTrue(bench.lineOf(inside).start.x < 10 * MM)
    }

    @Test
    fun circlesKeepClearOfLinesAndOfEachOther() {
        val bench = Bench()
        val still = bench.line(at(0, 0), at(20, 0)).also { bench.fixed(it) }
        val round = bench.circle(at(10, 9), 5).also { bench.must(Constraint.Kind.FIXED_RADIUS, it.whole, value = 5) }
        bench.must(Constraint.Kind.FIXED_LENGTH, round.whole, still.whole, value = 3)
        val inner = bench.circle(at(10, 9), 2)
        bench.must(Constraint.Kind.CONCENTRIC, round.whole, inner.whole)
        bench.must(Constraint.Kind.FIXED_LENGTH, inner.whole, round.whole, value = 1)
        val outer = bench.circle(at(30, 9), 4)
        bench.must(Constraint.Kind.FIXED_LENGTH, outer.whole, round.whole, value = 7)
        bench.settle()
        assertNear(3 * MM, bench.apart(round.whole, still.whole))
        assertNear(1 * MM, bench.apart(inner.whole, round.whole))
        assertNear(4 * MM, bench.circleOf(inner).radius)
        assertNear(7 * MM, bench.apart(outer.whole, round.whole))
    }
}
