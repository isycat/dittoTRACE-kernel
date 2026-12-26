package dittotrace.routing

import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FanOutTest {
    private val rules = MockRules()
    private val sizes = RouteSizes(trackWidth = 150_000, via = ViaForm(listOf(450_000), 200_000, BOTH))

    private fun fanOut(pads: List<Solid>, center: Point): World {
        val (world, failed) = FanOut(worldOf(rules, *pads.toTypedArray()), pads.map { Stub(it, center, 0, sizes) }).run()
        assertEquals(0, failed.size)
        for (item in world.all) assertNull(world.firstObstacle(item))
        for (pad in pads) {
            val joints = world.jointsJoinedTo(checkNotNull(world.joint(pad.at, pad)))
            assertTrue(joints.any { joint -> joint.links.any { it is RoutedVia } }, "${pad.net}")
        }
        return world
    }

    @Test
    fun theBallsOfAGridGetViasBetweenThem() {
        val pads = List(49) { pad(it % 7 * 1_000_000, it / 7 * 1_000_000, it + 1, radius = 200_000) }
        val vias = fanOut(pads, Point(3_000_000, 3_000_000)).all.filterIsInstance<RoutedVia>()
        assertEquals(49, vias.size)
    }

    @Test
    fun closePinsGetViasInSeveralRows() {
        val pads = List(16) { pad(it * 500_000, 0, it + 1, radius = 140_000) }
        val vias = fanOut(pads, Point(3_750_000, 4_000_000)).all.filterIsInstance<RoutedVia>()
        assertTrue(vias.map { it.at.y }.distinct().size > 1)
        // They lead away from the part.
        assertTrue(vias.count { it.at.y < 0 } >= 12)
    }

    @Test
    fun padsWithoutRoomAreNamed() {
        val pads = listOf(pad(0, 0, 1, radius = 200_000))
        val wall = pad(0, 0, 9, radius = 9_000_000).let { Solid(it.at, checkNotNull(it.shape(0)), LayerRange.of(1), 9) }
        val (world, failed) = FanOut(worldOf(rules, wall, *pads.toTypedArray()), pads.map { Stub(it, Point.ZERO, 0, sizes) }).run()
        assertEquals(pads, failed.map { it.pad })
        assertTrue(world.added.isEmpty())
    }
}
