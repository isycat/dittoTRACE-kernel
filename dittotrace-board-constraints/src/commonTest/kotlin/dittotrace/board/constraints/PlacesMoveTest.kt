package dittotrace.board.constraints

import dittotrace.board.Constraint
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertNull

class PlacesMoveTest {
    private val bench = Bench()

    private fun moved(ids: Set<Uuid>, places: Set<Constraint.Member>, x: Number, y: Number): Bench =
        Bench(PlacesMove.of(bench.board, ids, places)!!.moveBy(at(x, y))!!.board)

    @Test
    fun whatIsFreeGoesAllTheWayAndTheRestFollows() {
        val a = bench.line(at(0, 0), at(10, 0))
        val b = bench.line(at(10, 0), at(10, 10))
        bench.must(Constraint.Kind.COINCIDENT, a.end, b.start)
        val after = moved(setOf(a), emptySet(), 3, 4)
        assertNear(at(3, 4), after.lineOf(a).start)
        assertNear(at(13, 4), after.lineOf(a).end)
        assertNear(at(13, 4), after.lineOf(b).start)
        assertNear(at(10, 10), after.lineOf(b).end)
    }

    @Test
    fun whatIsHeldGoesAsFarAsItCan() {
        val line = bench.line(at(0, 0), at(10, 0))
        val rail = bench.line(at(0, 0), at(0, 30))
        bench.must(Constraint.Kind.HORIZONTAL, line.whole)
        bench.must(Constraint.Kind.VERTICAL, rail.whole)
        bench.must(Constraint.Kind.POINT_ON_LINE, line.start, rail.whole)
        bench.fix(rail.start)
        bench.fix(rail.end)
        bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 10)
        val after = moved(setOf(line), emptySet(), 5, 7)
        assertNear(at(0, 7), after.lineOf(line).start)
        assertNear(at(10, 7), after.lineOf(line).end)
    }

    @Test
    fun placesOnSeveralLinesGoTogether() {
        val a = bench.line(at(0, 0), at(10, 0))
        val b = bench.line(at(0, 20), at(10, 20))
        bench.must(Constraint.Kind.VERTICAL, a.end, b.end)
        val after = moved(emptySet(), setOf(a.end, b.end), 2, 5)
        assertNear(at(0, 0), after.lineOf(a).start)
        assertNear(at(12, 5), after.lineOf(a).end)
        assertNear(at(12, 25), after.lineOf(b).end)
    }

    @Test
    fun whatNothingHoldsIsNotItsOwn() {
        val line = bench.line(at(0, 0), at(10, 0))
        assertNull(PlacesMove.of(bench.board, setOf(line), emptySet()))
    }
}
