package dittotrace.routing

import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackDragTest {
    private val rules = MockRules()
    private val modes = listOf(RouteMode.MARK_OBSTACLES, RouteMode.WALK_AROUND, RouteMode.SHOVE)

    private fun p(x: Int, y: Int) = Point(x, y)

    private fun arc(angle: Double) = RoutedArc(Arc.about(p(0, 0), p(1_000_000, 0), Angle(angle), 250_000), FRONT, 1)

    private fun startsOn(arc: RoutedArc) = TrackDrag(worldOf(rules, arc), RoutingSettings()).start(arc.anchor(0), listOf(arc))

    @Test
    fun arcsOfHalfACircleAndMoreStay() {
        assertTrue(startsOn(arc(90.0)))
        assertFalse(startsOn(arc(270.0)))
        assertFalse(startsOn(arc(-270.0)))
    }

    @Test
    fun aTrackKeepsClearOfWhatIsInTheWay() {
        for (mode in modes) {
            val tracks = listOf(track(p(0, 0), p(10_000_000, 0), 1), track(p(3_000_000, 2_000_000), p(7_000_000, 2_000_000), 2))
            val world = worldOf(rules, tracks[0], tracks[1], pad(0, 0, 1), pad(10_000_000, 0, 1))
            val drag = TrackDrag(world, RoutingSettings(mode))
            assertTrue(drag.start(p(5_000_000, 0), listOf(tracks[0])))
            assertTrue(drag.move(p(5_000_000, 1_900_000)))
            if (mode == RouteMode.MARK_OBSTACLES) {
                assertNull(drag.result())
                continue
            }
            val after = assertNotNull(drag.result())
            for (item in after.all) assertNull(after.firstObstacle(item))
            assertTrue(after.isGone(tracks[0]))
            assertEquals(mode == RouteMode.SHOVE, after.isGone(tracks[1]))
        }
    }

    @Test
    fun aViaTakesItsTracksAlong() {
        for (mode in modes) {
            val via = via(5_000_000, 0, 1, diameter = 600_000, drill = 300_000)
            val world = worldOf(rules, via, track(p(0, 0), p(5_000_000, 0), 1), track(p(5_000_000, 0), p(10_000_000, 0), 1))
            val drag = TrackDrag(world, RoutingSettings(mode))
            assertTrue(drag.start(via.at, listOf(via)))
            assertTrue(drag.move(p(5_000_000, 3_000_000)))
            val after =
                assertNotNull(drag.result())
            val moved =
                assertNotNull(after.all.filterIsInstance<RoutedVia>().singleOrNull())
            assertEquals(p(5_000_000, 3_000_000), moved.at)
            assertEquals(3, after.joint(moved.at, moved)?.links?.size)
        }
    }

    @Test
    fun aTrackThatFindsNoWayGoesBackToWhereItDid() {
        val track = track(p(0, 0), p(10_000_000, 0), 1)
        val wall = pad(5_000_000, 4_000_000, 2, radius = 2_000_000)
        val world = worldOf(rules, track, wall, pad(0, 0, 1), pad(10_000_000, 0, 1))
        val drag = TrackDrag(world, RoutingSettings(RouteMode.SHOVE))
        assertTrue(drag.start(p(5_000_000, 0), listOf(track)))
        assertTrue(drag.move(p(5_000_000, 1_000_000)))
        drag.move(p(5_000_000, 4_000_000))
        val after = assertNotNull(drag.result())
        for (item in after.all) assertNull(after.firstObstacle(item))
    }
}
