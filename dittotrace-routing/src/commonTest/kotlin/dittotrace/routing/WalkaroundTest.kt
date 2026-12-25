package dittotrace.routing

import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.first
import dittotrace.geometry.last
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WalkaroundTest {
    private val rules = MockRules()

    @Test
    fun linesGoRoundAPadOnBothSides() {
        val world = worldOf(rules, pad(5_000_000, 100_000, 2))
        val walks = Walkaround(world, 40).route(line(1, 0, 0, 10_000_000, 0), Walkaround.Way.entries)
        for ((way, walk) in walks) {
            assertEquals(Walkaround.State.DONE, walk.state, "$way")
            assertNull(world.firstObstacle(walk.line), "$way")
        }
        val short = walks.getValue(Walkaround.Way.SHORTEST).line.path.length
        assertEquals(minOf(lengthOf(walks, Walkaround.Way.CLOCKWISE), lengthOf(walks, Walkaround.Way.COUNTER_CLOCKWISE)), short)
    }

    private fun lengthOf(walks: Map<Walkaround.Way, Walkaround.Walk>, way: Walkaround.Way) = walks.getValue(way).line.path.length

    @Test
    fun padsTooCloseToEachOtherAreOneCluster() {
        val row = Array<RoutedItem>(5) { pad(5_000_000, (it - 2) * 1_300_000, 2 + it) }
        val world = worldOf(rules, *row)
        assertEquals(5, world.clusterAround(row[2], 0, clearance = 650_000).items.size)
        assertEquals(1, world.clusterAround(row[2], 0, clearance = 200_000).items.size)
        val walk = Walkaround(world, 40).route(line(1, 0, 0, 10_000_000, 0), listOf(Walkaround.Way.SHORTEST)).values.single()
        assertEquals(Walkaround.State.DONE, walk.state)
        assertTrue(walk.line.path.box.height > 3_000_000)
    }

    @Test
    fun aLineThatEndsInAnObstacleIsNotDone() {
        val world = worldOf(rules, pad(5_000_000, 0, 2))
        val walk = Walkaround(world, 40).route(line(1, 0, 0, 5_000_000, 0), listOf(Walkaround.Way.CLOCKWISE)).values.single()
        assertTrue(walk.state != Walkaround.State.DONE)
    }

    @Test
    fun optimizerTakesTheShortWay() {
        val world = worldOf(rules)
        val line = line(1, 0, 0, 0, 1_000_000, 1_000_000, 1_000_000, 1_000_000, 0, 5_000_000, 0, 5_000_000, 3_000_000)
        assertTrue(Optimizer(world, Effort.MERGE_SEGMENTS).optimize(line))
        assertEquals(2, line.path.segmentCount)
        assertEquals(Point.ZERO to Point(5_000_000, 3_000_000), line.path.first() to line.path.last())
    }

    @Test
    fun optimizerKeepsClearOfObstacles() {
        val world = worldOf(rules, pad(2_500_000, 600_000, 2))
        val line = line(1, 0, 0, 0, 2_500_000, 5_000_000, 2_500_000, 5_000_000, 0)
        Optimizer(world, Effort.MERGE_SEGMENTS or Effort.MERGE_OBTUSE).optimize(line)
        assertNull(world.firstObstacle(line))
        assertTrue(line.path.length < 10_000_000)
    }

    @Test
    fun pairsAreFoundAndFitted() {
        val rules = object : MockRules() {
            override fun coupledNet(net: Int): Int = 3 - net
            override fun polarity(net: Int): Int = if (net == 1) 1 else -1
        }
        val first = track(Point.ZERO, Point(5_000_000, 0), 1, 200_000)
        val second = track(Point(0, 400_000), Point(5_000_000, 400_000), 2, 200_000)
        val pair = assertNotNull(worldOf(rules, first, second).pairOf(second))
        assertEquals(1 to 2, pair.positiveNet to pair.negativeNet)
        assertEquals(200_000, pair.form.gap)
        assertEquals(5_000_000.0, pair.coupledLength())
        assertEquals(200_000, pair.usualGap())

        val from = PairGates(pair.form).also { it.addFrom(pair.ends(), prefersDiagonal = false) }
        val to = PairGates(pair.form).also { it.addAround(Point(10_000_000, 3_000_000)) }
        val fits = PairGates.fits(from, to, fitsVias = false, form = pair.form)
        assertTrue(fits.isNotEmpty())
        for (fit in fits) assertNotNull(coupledLength(fit.positive, fit.negative, pair.form))
    }

    @Test
    fun commonPartsOfParallelSides() {
        fun side(a: Point, b: Point) = Polyline().also {
            it.add(a)
            it.add(b)
        }.segment(0)
        val (mine, its) = assertNotNull(side(Point.ZERO, Point(100, 0)).commonWith(side(Point(150, 10), Point(50, 10))))
        assertEquals(Point(50, 0) to Point(100, 0), mine.a to mine.b)
        assertEquals(Point(50, 10) to Point(100, 10), its.a to its.b)
        assertNull(side(Point.ZERO, Point(100, 0)).commonWith(side(Point(150, 10), Point(120, 10))))
    }
}
