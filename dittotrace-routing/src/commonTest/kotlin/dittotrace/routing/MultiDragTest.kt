package dittotrace.routing

import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MultiDragTest {
    private val pairRules = object : MockRules() {
        override fun coupledNet(net: Int): Int? = if (net in 1..2) 3 - net else null
        override fun polarity(net: Int): Int = if (net == 1) {
            1
        } else if (net == 2) {
            -1
        } else {
            0
        }
        override fun pairOf(item: RoutedItem): NetPair? = if (item.net in 1..2) NetPair(1, 2) else null
    }

    private fun p(x: Int, y: Int) = Point(x, y)

    /** Tracks [pitch] apart, each between two pads. */
    private fun bus(count: Int, pitch: Int = 800_000, hasLastPads: Boolean = true): List<RoutedItem> = (0 until count).flatMap { i ->
        val y = i * pitch
        listOfNotNull(
            pad(0, y, i + 1, radius = 100_000),
            if (hasLastPads) pad(10_000_000, y, i + 1, radius = 100_000) else null,
            track(p(0, y), p(10_000_000, y), i + 1),
        )
    }

    private fun assertClear(world: World) {
        for (item in world.all) assertNull(world.firstObstacle(item)?.let { "${it.head} hits ${it.item}" })
    }

    private fun lines(drag: Drag) = drag.dragged.map { it as Line }.sortedBy { it.net }

    @Test
    fun tracksKeepTheirDistances() {
        for (mode in RouteMode.entries) {
            val bus = bus(3)
            val drag = MultiDrag(worldOf(MockRules(), *bus.toTypedArray()), RoutingSettings(mode))
            assertTrue(drag.start(p(5_000_000, 0), bus.filterIsInstance<RoutedSegment>()))
            assertTrue(drag.move(p(5_000_000, 2_000_000)))
            assertClear(assertNotNull(drag.result(), "$mode"))
            val heights = lines(drag).map { it.path.nearestPoint(p(5_000_000, 5_000_000)).y }
            assertEquals(listOf(2_000_000, 2_800_000, 3_600_000), heights, "$mode")
        }
    }

    @Test
    fun looseEndsAreDraggedTogether() {
        for (mode in RouteMode.entries) {
            val bus = bus(3, hasLastPads = false)
            val drag = MultiDrag(worldOf(MockRules(), *bus.toTypedArray()), RoutingSettings(mode))
            assertTrue(drag.start(p(10_000_000, 0), bus.filterIsInstance<RoutedSegment>()))
            assertTrue(drag.move(p(12_000_000, 2_000_000)))
            assertClear(assertNotNull(drag.result(), "$mode"))
            val ends = lines(drag).map { it.path.last() }
            assertEquals(p(12_000_000, 2_000_000), ends[0])
            val sides = lines(drag).map { line -> line.path.segment(line.path.segmentCount - 1) }
            for ((first, second) in sides.zipWithNext()) assertEquals(800_000.0, first.lineDistance(second.a).toDouble(), 2.0)
        }
    }

    @Test
    fun aPairStaysAPair() {
        for (mode in RouteMode.entries) {
            val pair = bus(2)
            val drag = MultiDrag(worldOf(pairRules, *pair.toTypedArray()), RoutingSettings(mode))
            assertTrue(drag.start(p(5_000_000, 0), listOf(pair.first { it is RoutedSegment })))
            assertEquals(listOf(1, 2), drag.nets.sorted())
            assertTrue(drag.move(p(5_000_000, -2_000_000)))
            val heights = lines(drag).map { it.path.nearestPoint(p(5_000_000, -5_000_000)).y }
            assertEquals(listOf(-2_000_000, -1_200_000), heights, "$mode")
        }
    }

    @Test
    fun aPairGoesAroundWhatIsInItsWay() {
        for (mode in listOf(RouteMode.WALK_AROUND, RouteMode.SHOVE)) {
            val pair = bus(2)
            val wall = pad(5_000_000, 3_000_000, 5)
            val drag = MultiDrag(worldOf(pairRules, wall, *pair.toTypedArray()), RoutingSettings(mode))
            assertTrue(drag.start(p(5_000_000, 0), listOf(pair.first { it is RoutedSegment })))
            for (y in 1..5) drag.move(p(5_000_000, y * 1_000_000))
            assertClear(assertNotNull(drag.result(), "$mode"))
        }
    }

    @Test
    fun tracksThatWouldBreakRulesAreNotKept() {
        val bus = bus(2)
        val drag =
            MultiDrag(worldOf(MockRules(), pad(5_000_000, 3_000_000, 5), *bus.toTypedArray()), RoutingSettings(RouteMode.MARK_OBSTACLES))
        assertTrue(drag.start(p(5_000_000, 0), bus.filterIsInstance<RoutedSegment>()))
        assertTrue(drag.move(p(5_000_000, 3_000_000)))
        assertNull(drag.result())
        assertNotNull(drag.result(isForced = true))
    }
}
