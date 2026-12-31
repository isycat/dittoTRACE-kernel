package dittotrace.board.constraints

import dittotrace.board.Constraint
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Which constraints go together: each is put on its shapes and met, one after the other. */
class CombinationTest {
    private fun conflicts(build: Bench.() -> Unit): Int =
        Bench().apply(build).run { ConstraintDiagnoser().diagnose(board).conflicting.size }

    private fun Bench.meet(kind: Constraint.Kind, a: Uuid, b: Uuid? = null, value: Number? = null) {
        meet(if (b == null) must(kind, a.whole, value = value) else must(kind, a.whole, b.whole, value = value))
    }

    private fun assertFit(build: Bench.() -> Unit) = assertEquals(0, conflicts(build))

    private fun assertClash(build: Bench.() -> Unit) = assertTrue(conflicts(build) > 0)

    private val lines: List<Pair<Constraint.Kind, Pair<Figure.Segment, Figure.Segment>>> = listOf(
        Constraint.Kind.PARALLEL to (Figure.Segment(at(0, 0), at(10, 0)) to Figure.Segment(at(0, 5), at(8, 3))),
        Constraint.Kind.PERPENDICULAR to (Figure.Segment(at(0, 0), at(10, 0)) to Figure.Segment(at(0, 5), at(8, 3))),
        Constraint.Kind.COLLINEAR to (Figure.Segment(at(0, 0), at(10, 0)) to Figure.Segment(at(12, 1), at(20, 2))),
        Constraint.Kind.EQUAL_LENGTH to (Figure.Segment(at(0, 0), at(10, 0)) to Figure.Segment(at(0, 5), at(4, 5))),
    )

    @Test
    fun oneConstraintNeverContradictsItself() {
        for ((kind, pair) in lines) assertFit { meet(kind, shape(pair.first), shape(pair.second)) }
        assertFit { meet(Constraint.Kind.HORIZONTAL, line(at(0, 0), at(10, 2))) }
        assertFit { meet(Constraint.Kind.VERTICAL, line(at(0, 0), at(2, 10))) }
        assertFit { meet(Constraint.Kind.FIXED_LENGTH, line(at(0, 0), at(4, 0)), value = 10) }
        assertFit { meet(Constraint.Kind.ANGULAR_DIMENSION, line(at(0, 0), at(10, 0)), line(at(0, 0), at(0, 10)), value = 90) }
        assertFit { meet(Constraint.Kind.CONCENTRIC, circle(at(0, 0), 5), circle(at(2, 1), 3)) }
        assertFit { meet(Constraint.Kind.EQUAL_RADIUS, circle(at(0, 0), 5), circle(at(20, 0), 3)) }
        assertFit { meet(Constraint.Kind.FIXED_RADIUS, circle(at(0, 0), 5), value = 8) }
        assertFit { meet(Constraint.Kind.TANGENT, line(at(0, 0), at(20, 0)), circle(at(10, 8), 3)) }
        assertFit { meet(Constraint.Kind.TANGENT, circle(at(0, 0), 5), circle(at(15, 0), 4)) }
    }

    private fun Bench.meetAll(a: Uuid, b: Uuid, vararg kinds: Constraint.Kind) = kinds.forEach { meet(it, a, b) }

    @Test
    fun contradictionsAreSeen() {
        for (isLocked in listOf(false, true)) {
            assertClash {
                val first = line(at(0, 0), at(10, 0), isLocked)
                meetAll(first, line(at(0, 5), at(8, 3)), Constraint.Kind.PARALLEL, Constraint.Kind.PERPENDICULAR)
            }
        }
        assertClash {
            meetAll(line(at(0, 0), at(10, 0)), line(at(12, 1), at(20, 2)), Constraint.Kind.COLLINEAR, Constraint.Kind.PERPENDICULAR)
        }
        assertClash {
            val line = line(at(0, 0), at(10, 2))
            meet(Constraint.Kind.HORIZONTAL, line)
            meet(Constraint.Kind.VERTICAL, line)
        }
        assertClash {
            val a = circle(at(0, 0), 5)
            val b = circle(at(20, 0), 3)
            meet(Constraint.Kind.EQUAL_RADIUS, a, b)
            meet(Constraint.Kind.FIXED_RADIUS, a, value = 5)
            meet(Constraint.Kind.FIXED_RADIUS, b, value = 9)
        }
    }

    @Test
    fun repeatedConstraintsAreNoContradiction() {
        assertFit {
            val a = line(at(0, 0), at(10, 0))
            val b = line(at(0, 5), at(10, 5))
            meet(Constraint.Kind.HORIZONTAL, a)
            meet(Constraint.Kind.HORIZONTAL, b)
            meet(Constraint.Kind.PARALLEL, a, b)
        }
        assertFit { meet(Constraint.Kind.PERPENDICULAR, line(at(0, 0), at(10, 0), isLocked = true), line(at(0, 5), at(8, 3))) }
        assertFit { meet(Constraint.Kind.EQUAL_LENGTH, line(at(0, 0), at(10, 0)), line(at(0, 5), at(4, 5))) }
    }

    @Test
    fun linesThatAreParallelAlreadyCanNotBePerpendicularToo() {
        val bench = Bench()
        val a = bench.line(Point(190_120_000, 74_420_000), Point(163_850_000, 100_690_000))
        val b = bench.line(Point(202_080_000, 74_420_000), Point(175_810_000, 100_690_000))
        val slanted = bench.line(at(0, 5), at(4, 9))
        val level = bench.line(at(0, 0), at(10, 0))
        bench.must(Constraint.Kind.PERPENDICULAR, a.whole, b.whole)
        bench.must(Constraint.Kind.PARALLEL, a.whole, b.whole)
        assertTrue(ConstraintDiagnoser().diagnose(bench.board).conflicting.isNotEmpty())
        val clash = listOf(Constraint.Kind.PARALLEL, Constraint.Kind.PERPENDICULAR).map { bench.must(it, level.whole, slanted.whole).id }
        assertTrue(ConstraintDiagnoser().diagnose(bench.board).conflicting.containsAll(clash))
    }
}
