package dittotrace.routing

import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PairPlacerTest {
    private val rules = PairRules()
    private val sizes = RouteSizes(pairWidth = 200_000, pairGap = 250_000, via = ViaForm(listOf(600_000), 300_000, BOTH))
    private val far = 20_000_000

    private fun p(x: Int, y: Int) = Point(x, y)

    private fun ends(): Array<RoutedItem> = arrayOf(
        pad(0, 0, 1, radius = 300_000),
        pad(0, 1_000_000, 2, radius = 300_000),
        pad(far, 0, 1, radius = 300_000),
        pad(far, 1_000_000, 2, radius = 300_000),
    )

    private fun assertClear(world: World) {
        for (item in world.all) assertNull(world.firstObstacle(item)?.let { "${it.head} hits ${it.item}" })
    }

    private fun start(world: World, mode: RouteMode): PairPlacer {
        val placer = PairPlacer(world, RoutingSettings(mode), sizes)
        assertTrue(placer.start(p(0, 0), world.at(p(0, 0)).first()))
        return placer
    }

    @Test
    fun aPairJoinsItsPads() {
        for (mode in RouteMode.entries) {
            val world = worldOf(rules, *ends())
            val placer = start(world, mode)
            assertTrue(placer.move(p(10_000_000, 500_000), null))
            assertTrue(placer.traces.all { it.width == 200_000 })
            assertTrue(placer.move(p(far, 0), world.at(p(far, 0)).first()))
            assertTrue(placer.fix(p(far, 0), world.at(p(far, 0)).first()))
            val after = assertNotNull(placer.result())
            assertClear(after)
            for (pad in ends()) assertEquals(2, after.joint(pad.anchor(0), pad)?.links?.size)
        }
    }

    @Test
    fun aPairGetsPastWhatIsInItsWay() {
        for (mode in listOf(RouteMode.WALK_AROUND, RouteMode.SHOVE)) {
            val wall = pad(10_000_000, 1_000_000, 5, radius = 1_000_000)
            val world = worldOf(rules, wall, *ends())
            val placer = start(world, mode)
            placer.move(p(5_000_000, 500_000), null)
            assertTrue(placer.move(p(far, 0), world.at(p(far, 0)).first()), "$mode")
            assertTrue(placer.fix(p(far, 0), world.at(p(far, 0)).first()))
            assertClear(assertNotNull(placer.result()))
        }
    }

    @Test
    fun aPairGoesOnFromItsVias() {
        val world = worldOf(rules, *ends())
        val placer = start(world, RouteMode.WALK_AROUND)
        placer.placesVia = true
        assertTrue(placer.move(p(8_000_000, 500_000), null))
        assertFalse(placer.fix(p(8_000_000, 500_000), null))
        assertTrue(placer.switchLayer(1))
        assertTrue(placer.move(p(16_000_000, 500_000), null))
        assertTrue(placer.fix(p(16_000_000, 500_000), null, isLast = true))
        val after = assertNotNull(placer.result())
        assertClear(after)
        assertEquals(2, after.all.count { it is RoutedVia })
        assertTrue(after.all.any { it is RoutedSegment && it.layers == LayerRange.of(1) })
    }

    @Test
    fun aFixIsTakenBack() {
        val placer = start(worldOf(rules, *ends()), RouteMode.WALK_AROUND)
        assertTrue(placer.move(p(5_000_000, 500_000), null))
        assertFalse(placer.fix(p(5_000_000, 500_000), null))
        val once = assertNotNull(placer.result()).all.size
        assertTrue(placer.move(p(9_000_000, 3_000_000), null))
        assertFalse(placer.fix(p(9_000_000, 3_000_000), null))
        assertTrue(assertNotNull(placer.result()).all.size > once)
        assertNotNull(placer.undo())
        assertEquals(once, assertNotNull(placer.result()).all.size)
        assertNotNull(placer.undo())
        assertNull(placer.result())
        assertNull(placer.undo())
    }

    @Test
    fun aPairNeedsAPartner() {
        val lone = pad(0, 0, 7)
        val placer = PairPlacer(worldOf(rules, lone), RoutingSettings(), sizes)
        assertFalse(placer.start(p(0, 0), lone))
        assertFalse(placer.start(p(0, 0), null))
    }
}
