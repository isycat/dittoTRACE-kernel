package dittotrace.routing

import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration

class ShoveTest {
    private val rules = MockRules()
    private val shoving = RoutingSettings(mode = RouteMode.SHOVE)

    private fun Shove.put(line: Line): Boolean {
        clearHeads()
        add(line)
        return run()
    }

    private fun assertClear(world: World) {
        for (item in world.all) assertNull(world.firstObstacle(item)?.let { "${it.head} hits ${it.item}" })
    }

    @Test
    fun aTrackMakesRoomForAnother() {
        val world = worldOf(rules, track(Point(0, 0), Point(10_000_000, 0), 1), pad(0, 0, 1), pad(10_000_000, 0, 1))
        val shove = Shove(world, shoving)
        val head = line(2, 5_000_000, -3_000_000, 5_000_000, 100_000)
        assertTrue(shove.put(head))
        assertFalse(shove.isAnyChanged)
        assertNull(shove.current.firstObstacle(head))
        assertClear(shove.current)
        assertEquals(1, world.all.count { it.isOf(Kinds.TRACK) })
        assertTrue(shove.current.all.count { it.isOf(Kinds.TRACK) } > 1)
    }

    @Test
    fun whatWasMovedGoesBack() {
        val world = worldOf(rules, track(Point(0, 0), Point(10_000_000, 0), 1), pad(0, 0, 1), pad(10_000_000, 0, 1))
        val shove = Shove(world, shoving)
        assertTrue(shove.put(line(2, 5_000_000, -3_000_000, 5_000_000, -2_000_000)))
        val before = shove.current
        assertTrue(shove.put(line(2, 5_000_000, -3_000_000, 5_000_000, 100_000)))
        assertTrue(shove.current.all.count { it.isOf(Kinds.TRACK) } > 1)
        assertTrue(shove.put(line(2, 5_000_000, -3_000_000, 5_000_000, -2_000_000)))
        assertSame(before, shove.current.parent)
        assertEquals(1, shove.current.all.count { it.isOf(Kinds.TRACK) })
    }

    @Test
    fun aViaMovesWithItsTracks() {
        val world = worldOf(
            rules,
            via(0, 0, 1, diameter = 600_000, drill = 300_000),
            track(Point(0, 0), Point(8_000_000, 0), 1),
            pad(8_000_000, 0, 1),
        )
        val shove = Shove(world, shoving)
        val head = line(2, -3_000_000, -100_000, 0, -100_000, 0, -3_000_000)
        assertTrue(shove.put(head))
        assertNull(shove.current.firstObstacle(head))
        assertClear(shove.current)
        val moved = shove.current.all.filterIsInstance<RoutedVia>().single()
        assertTrue(moved.at.y > 200_000)
        assertFalse(shove.current.joint(moved.at, moved)!!.links.none { it.isOf(Kinds.TRACK) })
    }

    @Test
    fun aDraggedViaPushesTracks() {
        val dragged = via(0, 0, 1, diameter = 600_000, drill = 300_000)
        val world = worldOf(rules, dragged, track(Point(-5_000_000, 1_000_000), Point(5_000_000, 1_000_000), 2))
        val shove = Shove(world, shoving)
        shove.add(dragged.handle, Point(0, 900_000))
        assertTrue(shove.run())
        assertTrue(shove.isChanged(0))
        assertEquals(Point(0, 900_000), shove.via(0)?.at)
        assertClear(shove.current)
    }

    @Test
    fun aLockedTrackStays() {
        val locked = track(Point(-5_000_000, 0), Point(5_000_000, 0), 1).also { it.marks = Marks.LOCKED }
        val world = worldOf(rules, locked)
        val shove = Shove(world, shoving)
        assertTrue(shove.put(line(2, 0, -3_000_000, 0, 3_000_000)))
        assertTrue(shove.isChanged(0))
        assertNull(shove.current.firstObstacle(shove.line(0)!!))
        assertTrue(locked in shove.current.all)

        shove.clearHeads()
        shove.add(line(2, 0, -3_000_000, 0, 0))
        assertFalse(shove.run())
        assertSame(world, shove.current.parent)
    }

    @Test
    fun anArcMakesRoomToo() {
        val arc = RoutedArc(Arc(Point(-2_000_000, 0), Point(0, 500_000), Point(2_000_000, 0), 250_000), FRONT, 1)
        val shove = Shove(worldOf(rules, arc), shoving)
        val head = line(2, 0, -3_000_000, 0, 200_000)
        assertTrue(shove.put(head))
        assertNull(shove.current.firstObstacle(head))
    }

    @Test
    fun aLockedWorldIsKept() {
        val world = worldOf(rules, track(Point(0, 0), Point(10_000_000, 0), 1), pad(0, 0, 1), pad(10_000_000, 0, 1))
        val shove = Shove(world, shoving)
        assertTrue(shove.put(line(2, 5_000_000, -3_000_000, 5_000_000, 100_000)))
        val kept = shove.current.branch()
        shove.lock(kept)
        assertTrue(shove.put(line(2, 5_000_000, -3_000_000, 5_000_000, 600_000)))
        assertTrue(shove.rewindToLock())
        assertSame(kept, shove.current)
        assertTrue(shove.rewindTo(kept))
    }

    @Test
    fun whenItsTimeIsOverNothingIsMoved() {
        val world = worldOf(rules, track(Point(0, 0), Point(10_000_000, 0), 1), pad(0, 0, 1), pad(10_000_000, 0, 1))
        val shove = Shove(world, shoving.copy(shoveTime = Duration.ZERO))
        assertFalse(shove.put(line(2, 5_000_000, -3_000_000, 5_000_000, 100_000)))
        assertSame(world, shove.current)
        assertEquals(1, shove.current.all.count { it.isOf(Kinds.TRACK) })
    }
}
