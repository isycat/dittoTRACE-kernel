package dittotrace.board.constraints

import dittotrace.board.Constraint
import dittotrace.board.Constraint.Kind
import dittotrace.drawing.Figure
import dittotrace.geometry.toReal
import dittotrace.model.Uuid
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Copies of curves that are held off them. */
class OffsetTest {
    /** A slot from the left to the right, [half] as wide as that twice: its lower and upper line, its left and right end. */
    private fun Bench.slot(half: Int): List<Uuid> {
        val lines = listOf(line(at(0, half), at(20, half)), line(at(0, -half), at(20, -half)))
        val rounds = listOf(
            shape(Figure.Arc.about(at(0, 0), at(0, half), at(0, -half))),
            shape(Figure.Arc.about(at(20, 0), at(20, -half), at(20, half))),
        )
        for (line in lines) {
            for (round in rounds) {
                val ends = listOf(line.start, line.end).flatMap { a -> listOf(round.start, round.end).map { a to it } }
                val (a, b) = ends.minBy { (a, b) -> (positionOf(a) - positionOf(b)).toReal().length }
                must(Kind.COINCIDENT, a, b)
            }
        }
        return lines + rounds
    }

    @Test
    fun aSlotsCopyFollowsItsDistance() {
        for ((half, far) in listOf(7 to 4, 3 to 1)) {
            val bench = Bench()
            val source = bench.slot(5)
            for (line in source.take(2)) for (round in source.drop(2)) bench.must(Kind.TANGENT, line.whole, round.whole)
            val copy = bench.slot(half)
            source.take(2).forEach { bench.fix(it.start, it.end) }
            for ((a, b) in copy.zip(source)) bench.must(Kind.OFFSET, a.whole, b.whole, value = far)
            bench.settle()
            val wanted = if (half > 5) 5 + far else 5 - far
            assertNear(wanted * MM, abs(bench.lineOf(copy[0]).start.y))
            for (round in copy.drop(2)) assertNear(wanted * MM, bench.arcOf(round).radius)
            assertNear(at(20, wanted), bench.positionOf(copy[3].end))
            assertEquals(0, bench.board.motions(copy.toSet()).freedom)
        }
    }

    /** A wave that rises from the left, half a circle of the radius 5 and one that sinks beside it, both drawn so [far] off that. */
    private fun Bench.wave(far: Int): List<Uuid> {
        val up = shape(Figure.Arc.about(at(0, 0), at(-5 - far, 0), at(5 + far, 0)))
        val down = shape(Figure.Arc.about(at(10, 0), at(15 - far, 0), at(5 + far, 0)))
        must(Kind.COINCIDENT, up.end, down.end)
        return listOf(up, down)
    }

    @Test
    fun aWavesCopyFollowsItsDistance() {
        val bench = Bench()
        val source = bench.wave(0)
        bench.must(Kind.TANGENT, source[0].whole, source[1].whole)
        bench.fix(source[0].start, source[0].center, source[1].center)
        val copy = bench.wave(1)
        for ((a, b) in copy.zip(source)) bench.must(Kind.OFFSET, a.whole, b.whole, value = 3)
        bench.settle()
        assertNear(8 * MM, bench.arcOf(copy[0]).radius)
        assertNear(2 * MM, bench.arcOf(copy[1]).radius)
        assertNear(at(8, 0), bench.positionOf(copy[0].end))
    }

    @Test
    fun aCircleStaysRoundTheOther() {
        val bench = Bench()
        val source = bench.circle(at(5, 5), 4).also { bench.fix(it.center) }
        bench.must(Kind.FIXED_RADIUS, source.whole, value = 6)
        val copy = bench.circle(at(5, 6), 3)
        val tie = Constraint(Uuid.random(), Kind.OFFSET, listOf(copy.whole, source.whole), 2.0 * MM)
        bench.add(tie)
        bench.settle()
        assertNear(4 * MM, bench.circleOf(copy).radius)
        assertNear(at(5, 5), bench.circleOf(copy).center)
        assertTrue(!tie.isInKicad)
    }
}
