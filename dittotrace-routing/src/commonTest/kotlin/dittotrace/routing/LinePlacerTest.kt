package dittotrace.routing

import dittotrace.geometry.Corner
import dittotrace.geometry.Point
import dittotrace.geometry.last
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LinePlacerTest {
    private val rules = MockRules()
    private val sizes = RouteSizes(trackWidth = 250_000, via = ViaForm(listOf(600_000), 300_000, BOTH))

    private fun placer(world: World, mode: RouteMode = RouteMode.WALK_AROUND) = LinePlacer(world, RoutingSettings(mode), sizes)

    private fun LinePlacer.moveAlong(vararg numbers: Int) {
        for (i in numbers.indices step 2) move(Point(numbers[i], numbers[i + 1]), null)
    }

    @Test
    fun joinsTwoPads() {
        val from = pad(0, 0, 1)
        val to = pad(10_000_000, 3_000_000, 1)
        val world = worldOf(rules, from, to)
        val placer = placer(world)
        assertTrue(placer.start(from.at, from))
        placer.moveAlong(2_000_000, 0, 5_000_000, 500_000)
        placer.move(to.at, to)
        assertEquals(to.at, placer.end)
        assertEquals(0, placer.traces[0].cornerCount(setOf(Corner.RIGHT, Corner.ACUTE, Corner.BACK)))
        assertTrue(placer.fix(to.at, to))
        val result = assertNotNull(placer.result())
        val joint = assertNotNull(result.joint(from.at, from))
        assertTrue(result.jointsJoinedTo(joint).any { it.at == to.at })
        world.commit(result)
        assertTrue(world.all.count { it.isOf(Kinds.TRACK) } in 1..3)
    }

    @Test
    fun goesAroundWhatIsInTheWay() {
        for (mode in listOf(RouteMode.WALK_AROUND, RouteMode.SHOVE)) {
            val from = pad(0, 0, 1)
            val world = worldOf(rules, from, pad(5_000_000, 0, 2))
            val placer = placer(world, mode)
            placer.start(from.at, from)
            placer.moveAlong(2_000_000, 0, 4_000_000, 0, 10_000_000, 0)
            val track = placer.traces[0]
            assertEquals(Point(10_000_000, 0), track.path.last())
            assertNull(placer.world.firstObstacle(track))
            assertTrue(track.path.length < 12_000_000)
        }
    }

    @Test
    fun shovesTracksAway() {
        val from = pad(0, 0, 1)
        val other = track(Point(5_000_000, -4_000_000), Point(5_000_000, 4_000_000), 2)
        val world = worldOf(rules, from, other, pad(5_000_000, -4_000_000, 2), pad(5_000_000, 4_000_000, 2))
        val placer = placer(world, RouteMode.SHOVE)
        placer.start(from.at, from)
        placer.moveAlong(2_000_000, 0, 4_900_000, 0)
        assertEquals(Point(4_900_000, 0), placer.end)
        assertFalse(other in placer.world.all)
        assertFalse(placer.fix(placer.end, null))
        val result = assertNotNull(placer.result())
        for (item in result.all) assertNull(result.firstObstacle(item))
    }

    @Test
    fun endsWithAVia() {
        val from = pad(0, 0, 1)
        val placer = placer(worldOf(rules, from, pad(5_000_000, 0, 2)))
        placer.start(from.at, from)
        placer.placesVia = true
        placer.moveAlong(2_000_000, 0, 3_900_000, 0)
        val track = placer.traces[0]
        val via = assertNotNull(track.via)
        assertNull(placer.world.firstObstacle(track))
        assertFalse(placer.fix(via.at, null))
        assertTrue(placer.switchLayer(1))
        placer.moveAlong(8_000_000, 0)
        assertEquals(Point(8_000_000, 0), placer.end)
        placer.fix(placer.end, null)
        val result = assertNotNull(placer.result())
        assertEquals(setOf(0, 1), result.all.filterIsInstance<RoutedSegment>().map { it.layers.start }.toSet())
        assertEquals(1, result.all.count { it is RoutedVia })
    }

    @Test
    fun takesAFixBack() {
        val from = pad(0, 0, 1)
        val placer = placer(worldOf(rules, from))
        placer.start(from.at, from)
        placer.moveAlong(2_000_000, 0)
        placer.fix(placer.end, null)
        placer.moveAlong(4_000_000, 2_000_000)
        placer.fix(placer.end, null)
        assertEquals(Point(4_000_000, 2_000_000), placer.start)
        placer.undo()
        assertEquals(Point(2_000_000, 0), placer.start)
        placer.undo()
        assertEquals(from.at, placer.start)
        assertTrue(placer.world.all.none { it.isOf(Kinds.TRACK) })
    }

    @Test
    fun aNewTrackReplacesALoop() {
        val from = pad(0, 0, 1)
        val to = pad(10_000_000, 0, 1)
        val a = Point(0, 3_000_000)
        val b = Point(10_000_000, 3_000_000)
        val old = listOf(track(from.at, a, 1), track(a, b, 1), track(b, to.at, 1))
        val world = worldOf(rules, from, to, *old.toTypedArray())
        val placer = placer(world)
        placer.start(from.at, from)
        placer.moveAlong(5_000_000, 0)
        placer.move(to.at, to)
        assertTrue(placer.fix(to.at, to))
        val result = assertNotNull(placer.result())
        assertTrue(old.none { it in result.all })
        assertEquals(1, result.all.count { it.isOf(Kinds.TRACK) })
    }

    @Test
    fun violationsAreKeptOnlyWhereAllowed() {
        val from = pad(0, 0, 1)
        val world = worldOf(rules, from, pad(5_000_000, 0, 2))
        for (isKept in listOf(false, true)) {
            val settings = RoutingSettings(RouteMode.MARK_OBSTACLES, keepsViolations = isKept)
            val placer = LinePlacer(world, settings, sizes)
            placer.start(from.at, from)
            placer.moveAlong(10_000_000, 0)
            placer.fix(placer.end, null)
            assertEquals(isKept, placer.hasFixed)
        }
    }

    @Test
    fun nothingFixedIsNoResult() {
        val from = pad(0, 0, 1)
        val world = worldOf(rules, from)
        val placer = placer(world)
        placer.start(from.at, from)
        placer.moveAlong(3_000_000, 0)
        assertNull(placer.result())
        assertSame(world, placer.world.parent?.parent)
    }
}
