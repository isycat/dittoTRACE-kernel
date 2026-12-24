package dittotrace.solver

import dittotrace.solver.RelationSystem.Companion.WISH
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RelationSystemTest {
    private class Drawing {
        val system = RelationSystem()
        private var tag = 1
        private val free = ArrayList<Int>()

        fun point(x: Double, y: Double) = system.addPoint(x, y).also { free += listOf(it.x, it.y) }

        fun line(x1: Double, y1: Double, x2: Double, y2: Double) = LineAt(point(x1, y1), point(x2, y2))

        fun number(value: Double) = system.add(value).also { free += it }

        fun must(vararg relations: Relation): Int {
            for (relation in relations) system.add(relation, tag)
            return tag++
        }

        fun wish(number: Int, weight: Double = 1.0) = system.add(Same(number, system.add(system[number])), WISH, weight)

        fun solve(): Outcome {
            system.free(free)
            return system.solve()
        }

        fun x(point: PointAt) = system[point.x]

        fun y(point: PointAt) = system[point.y]
    }

    private fun assertClose(expected: Double, actual: Double) = assertTrue(abs(expected - actual) < 1e-6, "$expected, but $actual")

    @Test
    fun aLineIsMadeParallelAndLongEnough() = with(Drawing()) {
        val fixed = LineAt(system.addPoint(0.0, 0.0), system.addPoint(10.0, 0.0))
        val line = line(1.0, 5.0, 9.0, 7.0)
        must(Parallel(line, fixed))
        must(Distance(line.start, line.end, system.add(8.0)))
        must(Same(line.start.x, system.add(2.0)))
        must(Same(line.start.y, system.add(5.0)))
        assertEquals(Outcome.SOLVED, solve())
        assertClose(2.0, x(line.start))
        assertClose(5.0, y(line.start))
        assertClose(5.0, y(line.end))
        assertClose(10.0, x(line.end))
        assertEquals(Diagnosis(0), system.diagnose())
    }

    @Test
    fun numbersComeBackToASnapshot() = with(Drawing()) {
        val first = number(1.0)
        val snapshot = system.snapshot()
        val later = number(2.0)
        system[first] = 3.0
        system[later] = 4.0
        system.restore(snapshot)
        assertEquals(listOf(1.0, 4.0), listOf(system[first], system[later]))
    }

    @Test
    fun relationsThatShareNothingAreSolvedByThemselves() = with(Drawing()) {
        val numbers = List(4096) { number(it.toDouble()) }
        numbers.chunked(2).forEach { (a, b) -> must(Same(a, b)) }
        assertEquals(Outcome.SOLVED, solve())
        assertEquals(numbers.indices.map { it / 2 * 2.0 }, numbers.map { system[it] })
        assertEquals(2048, system.diagnose().freedom)
    }

    /** Two lines that are to be upright to each other, with the order of their numbers shuffled. */
    private fun upright(order: List<Int>, weights: (Int) -> Double): List<Double> = with(Drawing()) {
        val start = listOf(0.0, 0.0, 10.0, 5.0, 20.0, 0.0, 20.0, 10.0)
        val numbers = IntArray(8)
        for (i in order) numbers[i] = number(start[i])
        val points = (0 until 4).map { PointAt(numbers[2 * it], numbers[2 * it + 1]) }
        must(Perpendicular(LineAt(points[0], points[1]), LineAt(points[2], points[3])))
        for (i in 0 until 8) wish(numbers[i], weights(i))
        assertEquals(Outcome.SOLVED, solve())
        numbers.map { system[it] }
    }

    @Test
    fun wishesAreMetByTheirWeightWhateverTheOrder() {
        val orders = listOf(List(8) { it }, listOf(4, 5, 6, 7, 0, 1, 2, 3), List(8) { 7 - it }, listOf(1, 0, 3, 2, 5, 4, 7, 6))
        for (weights in listOf<(Int) -> Double>({ 1.0 }, { if (it == 2 || it == 3) 1.0 else 1e-4 })) {
            val solutions = orders.map { upright(it, weights) }
            for (solution in solutions) for (i in 0 until 8) assertClose(solutions[0][i], solution[i])
        }
        val dragged = upright(orders[0]) { if (it == 2 || it == 3) 1.0 else 1e-4 }
        assertClose(10.0, dragged[2])
        assertClose(5.0, dragged[3])
    }

    @Test
    fun whatSaysTooMuchIsFound() = with(Drawing()) {
        val a = line(0.0, 0.0, 10.0, 0.1)
        val level = must(Same(a.start.y, a.end.y))
        val again = must(Same(a.start.y, a.end.y))
        solve()
        assertEquals(Diagnosis(3, redundant = setOf(again)), system.diagnose())
        val length = must(Distance(a.start, a.end, system.add(5.0)))
        val other = must(Distance(a.start, a.end, system.add(6.0)))
        solve()
        assertEquals(setOf(length, other), system.diagnose().conflicting - setOf(level, again))
        system.remove(other)
        assertEquals(Outcome.SOLVED, system.solve())
        assertClose(5.0, abs(x(a.end) - x(a.start)))
        assertEquals(2, system.diagnose().freedom)
    }

    @Test
    fun wishesThatCannotBeMetLeaveWhatMustBe() = with(Drawing()) {
        val line = line(0.0, 0.0, 10.0, 0.0)
        must(Distance(line.start, line.end, system.add(10.0)))
        system.add(Same(line.start.x, system.add(0.0)), WISH)
        system.add(Same(line.start.y, system.add(0.0)), WISH)
        system.add(Same(line.end.x, system.add(30.0)), WISH, weight = 1e-2)
        system.add(Same(line.end.y, system.add(30.0)), WISH, weight = 1e-2)
        assertEquals(Outcome.SOLVED, solve())
        assertClose(10.0, hypot(x(line.end) - x(line.start), y(line.end) - y(line.start)))
        assertTrue(abs(x(line.end) - y(line.end)) < 0.1)
    }

    @Test
    fun circlesTouchLinesAndEachOther() = with(Drawing()) {
        val line = line(0.0, 0.0, 10.0, 1.0)
        val center = point(4.0, 5.0)
        val radius = number(2.0)
        must(LineTouchesCircle(line, center, radius, isRight = true))
        val inner = point(4.5, 5.0)
        val innerRadius = number(1.0)
        must(CirclesTouch(center, radius, inner, innerRadius, isInside = true))
        val outer = point(12.0, 5.0)
        val outerRadius = number(3.0)
        must(CirclesTouch(center, radius, outer, outerRadius, isInside = false))
        assertEquals(Outcome.SOLVED, solve())
        fun apart(a: PointAt, b: PointAt) = hypot(x(a) - x(b), y(a) - y(b))
        assertClose(system[radius] - system[innerRadius], apart(center, inner))
        assertClose(system[radius] + system[outerRadius], apart(center, outer))
        assertEquals(10, system.diagnose().freedom)
    }

    @Test
    fun slopesAreHowErrorsGrow() {
        val random = Random(3)
        val values = DoubleArray(20) { random.nextDouble(-3.0, 3.0) }
        val (a, b, c, d) = List(4) { PointAt(2 * it) }
        val ab = LineAt(a, b)
        val cd = LineAt(c, d)
        val ellipse = EllipseAt(PointAt(8), PointAt(10), 12)
        values[12] = 1.5
        values[13] = 0.7
        val relations = listOf(
            Same(0, 1), Apart(0, 1, 2), Distance(a, b, 12), OnLine(a, cd), LineTouchesCircle(ab, c, 12, true),
            LineTouchesCircle(ab, c, 12, false), MiddleOnLine(a, b, cd), Between(a, c, d), Parallel(ab, cd), Perpendicular(ab, cd),
            EquallyLong(ab, cd), Turned(ab, cd, 13), CirclesTouch(a, 12, b, 13, true), CirclesTouch(a, 12, b, 13, false),
            OnEllipse(a, ellipse), LineTouchesEllipse(ab, ellipse), OnCircleAt(a, b, 12, 13, true), OnCircleAt(a, b, 12, 13, false),
            OnEllipseAt(a, ellipse, 13, true), OnEllipseAt(a, ellipse, 13, false),
        )
        for (relation in relations) {
            relation.prepare(values)
            val slopes = DoubleArray(relation.numbers.size)
            relation.slopes(values, slopes)
            relation.numbers.forEachIndexed { i, number ->
                fun errorAt(change: Double) = relation.error(values.copyOf().also { it[number] += change })
                val measured = (errorAt(1e-5) - errorAt(-1e-5)) / 2e-5
                assertTrue(abs(measured - slopes[i]) < 1e-6, "${relation::class.simpleName} $i: $measured, but ${slopes[i]}")
            }
        }
    }

    private operator fun <T> List<T>.component6() = this[5]

    @Test
    fun anglesAndEllipsesAreMet() = with(Drawing()) {
        val a = line(0.0, 0.0, 10.0, 0.0)
        val b = line(0.0, 0.0, 5.0, 4.0)
        must(Turned(a, b, system.add(PI / 3)))
        val ellipse = EllipseAt(point(20.0, 0.0), point(23.0, 0.0), number(4.0))
        val on = point(26.0, 1.0)
        must(OnEllipse(on, ellipse))
        val tangent = line(15.0, 6.0, 25.0, 5.0)
        must(LineTouchesEllipse(tangent, ellipse))
        assertEquals(Outcome.SOLVED, solve())
        for (tag in 1..3) assertTrue(checkNotNull(system.error(tag)) < 1e-9)
        assertEquals(null, system.error(9))
    }
}
