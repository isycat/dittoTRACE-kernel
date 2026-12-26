package dittotrace.routing

import dittotrace.geometry.Point
import dittotrace.geometry.last
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Whether tracks push each other aside can change while a route is under way. */
class PushSwitchTest {
    private val rules = MockRules()
    private val push = RoutingSettings(RouteMode.SHOVE)
    private val goRound = push.withPush(false)
    private val from = pad(0, 0, 1)
    private val other = track(Point(4_000_000, -6_000_000), Point(4_000_000, 6_000_000), 2)
    private val far = track(Point(8_000_000, -6_000_000), Point(8_000_000, 6_000_000), 3)
    private val sizes = RouteSizes(trackWidth = 250_000, via = ViaForm(listOf(600_000), 300_000, BOTH))

    private fun placer(world: World, settings: RoutingSettings) =
        LinePlacer(world, settings, sizes).also { assertTrue(it.start(from.at, from)) }

    private fun assertClear(placer: Placement) {
        for (line in placer.traces) assertNull(placer.world.firstObstacle(line))
    }

    @Test
    fun thePushIsOneSettingOfMany() {
        assertTrue(push.pushes)
        assertEquals(RouteMode.WALK_AROUND, goRound.mode)
        assertEquals(RouteMode.MARK_OBSTACLES, push.withPush(false, RouteMode.MARK_OBSTACLES).mode)
        assertEquals(RouteMode.MARK_OBSTACLES, RoutingSettings(RouteMode.MARK_OBSTACLES).withPush(false).mode)
        assertEquals(push, goRound.withPush(true))
    }

    @Test
    fun whatWasPushedGoesBackWhenPushingEnds() {
        val placer = placer(worldOf(rules, from, other), push)
        val to = Point(3_900_000, 0)
        placer.move(to, null)
        assertFalse(other in placer.world.all)
        assertEquals(to, placer.traces[0].path.last())
        placer.change(goRound)
        assertTrue(other in placer.world.all)
        assertClear(placer)
        placer.change(push)
        assertFalse(other in placer.world.all)
        assertEquals(to, placer.traces[0].path.last())
        assertClear(placer)
    }

    @Test
    fun whatWasPushedForAFixedPartStays() {
        val placer = placer(worldOf(rules, from, other, far), push)
        val first = Point(3_900_000, 0)
        placer.move(first, null)
        placer.fix(first, null)
        placer.change(goRound)
        assertFalse(other in placer.world.all)
        placer.move(Point(3_900_000, 3_000_000), null)
        assertClear(placer)
        placer.fix(Point(3_900_000, 3_000_000), null)
        placer.change(push)
        placer.move(Point(3_900_000, 5_000_000), null)
        assertClear(placer)
        placer.fix(Point(3_900_000, 5_000_000), null)
        placer.undo()
        assertFalse(other in placer.world.all)
        placer.undo()
        assertFalse(other in placer.world.all)
        placer.undo()
        assertTrue(other in placer.world.all)
        placer.move(first, null)
        assertClear(placer)
        assertFalse(other in placer.world.all)
    }

    @Test
    fun lockedTracksAreNeverPushed() {
        val locked = track(Point(4_000_000, -6_000_000), Point(4_000_000, 6_000_000), 2).also { it.mark(Marks.LOCKED) }
        val placer = placer(worldOf(rules, from, locked), push)
        placer.move(Point(3_900_000, 0), null)
        assertTrue(locked in placer.world.all)
        assertClear(placer)
    }

    @Test
    fun aPairChangesToo() {
        val sizes = RouteSizes(pairWidth = 200_000, pairGap = 250_000, via = sizes.via)
        val ends = arrayOf(pad(0, 0, 1, radius = 300_000), pad(0, 1_000_000, 2, radius = 300_000))
        val other = track(Point(6_000_000, -9_000_000), Point(6_000_000, 9_000_000), 5)
        val placer = PairPlacer(worldOf(PairRules(), *ends, other), push, sizes)
        assertTrue(placer.start(Point(0, 0), ends[0]))
        val to = Point(5_900_000, 500_000)
        placer.move(to, null)
        assertFalse(other in placer.world.all)
        placer.change(goRound)
        assertTrue(other in placer.world.all)
        placer.change(push)
        assertFalse(other in placer.world.all)
        assertClear(placer)
    }
}
