package dittotrace.routing

import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NeckPlacerTest {
    private val rules = MockRules()
    private val sizes = RouteSizes(trackWidth = 800_000, leastTrackWidth = 150_000, via = ViaForm(listOf(600_000), 300_000, BOTH))

    /** Pads with a pitch of half a millimetre. Only narrow tracks get between them. */
    private fun row(x: Int, firstNet: Int) = List(5) { pad(x, it * 500_000, firstNet + it, radius = 125_000) }

    private fun placer(world: World, start: Solid, mode: RouteMode = RouteMode.WALK_AROUND) =
        NeckPlacer(world, RoutingSettings(mode), sizes).also { assertTrue(it.start(start.at, start)) }

    @Test
    fun aWideTrackIsNarrowAtSmallPads() {
        for (mode in listOf(RouteMode.WALK_AROUND, RouteMode.SHOVE)) {
            val from = row(0, 1)
            val to = row(20_000_000, 1)
            val placer = placer(worldOf(rules, *(from + to).toTypedArray()), from[2], mode)
            assertTrue(placer.move(Point(10_000_000, 1_000_000), null))
            assertEquals(800_000, placer.traces.single().width)
            assertTrue(placer.move(to[2].at, to[2]))
            assertEquals(to[2].at, placer.end)
            assertTrue(placer.fix(to[2].at, to[2]))
            val result = assertNotNull(placer.result())
            val tracks = result.all.filterIsInstance<RoutedSegment>()
            assertEquals(setOf(250_000, 800_000), tracks.map { it.width }.toSet())
            for (track in tracks) assertNull(result.firstObstacle(track))
            val wide = tracks.filter { it.width == 800_000 }.sumOf { it.segment.length }
            assertTrue(wide > 17_000_000, "$wide")
            assertTrue(result.jointsJoinedTo(assertNotNull(result.joint(from[2].at, from[2]))).any { it.at == to[2].at })
        }
    }

    @Test
    fun theTrackLeavesToTheSideOfThePointer() {
        val from = row(0, 1)
        val placer = placer(worldOf(rules, *from.toTypedArray()), from[2])
        for (x in listOf(-9_000_000, 9_000_000)) {
            placer.move(Point(x, 1_000_000), null)
            val neck = placer.world.added.filterIsInstance<RoutedSegment>().single { it.width == 250_000 }
            assertEquals(x > 0, neck.segment.b.x + neck.segment.a.x > 0)
        }
        assertFalse(placer.hasFixed)
        assertNull(placer.result())
    }

    @Test
    fun largePadsNeedNoNeck() {
        val from = pad(0, 0, 1)
        val placer = placer(worldOf(rules, from), from)
        placer.move(Point(9_000_000, 0), null)
        assertTrue(placer.world.added.isEmpty())
        placer.fix(Point(9_000_000, 0), null, isLast = true)
        assertEquals(setOf(800_000), assertNotNull(placer.result()).added.map { (it as RoutedSegment).width }.toSet())
    }
}
