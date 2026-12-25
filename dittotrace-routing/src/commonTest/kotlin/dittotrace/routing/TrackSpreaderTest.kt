package dittotrace.routing

import dittotrace.geometry.CornerMode
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.first
import dittotrace.geometry.last
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TrackSpreaderTest {
    private val wide = 1_000_000
    private val settings = RoutingSettings(spreadDistance = wide)

    /** Tracks next to each other, 500 µm from middle to middle, 200 µm wide, on nets 1, 2 and so on. */
    private fun tracks(count: Int): Pair<World, List<Line>> {
        val world = World(MockRules(), CornerMode.MITERED_45)
        val lines = (0 until count).map { i ->
            val y = i * 500_000
            Line(Polyline(listOf(Point(0, y), Point(40_000_000, y))), 200_000, LayerRange.of(0), i + 1).also(world::add)
        }
        return world to lines
    }

    private fun World.pathOf(net: Int): Polyline {
        val piece = itemsOfNet(net, Kinds.TRACK).first() as LinkedItem
        return lineOf(piece).path
    }

    @Test
    fun tracksGoAsFarAwayAsAsked() {
        val (world, lines) = tracks(3)
        val spreader = TrackSpreader(world, settings, lines.drop(1).flatMap { it.links })
        assertTrue(spreader.start(Point(15_000_000, 0), lines[0].links[0]))
        assertTrue(spreader.move(Point(25_000_000, 100_000), null))
        val now = assertNotNull(spreader.result())
        val paths = (1..3).map { now.pathOf(it) }
        assertEquals(lines[0].path.length, paths[0].length)
        val middle = Point(20_000_000, 0)
        assertTrue(paths[1].distanceTo(middle) >= wide + 200_000 - 10, "${paths[1].distanceTo(middle)}")
        assertTrue(paths[2].distanceTo(middle) >= 2 * (wide + 200_000) - 20, "${paths[2].distanceTo(middle)}")
        for (i in 1..2) {
            assertEquals(setOf(lines[i].path.first(), lines[i].path.last()), setOf(paths[i].first(), paths[i].last()))
            assertEquals(null, now.firstObstacle(Line(paths[i], 200_000, LayerRange.of(0), i + 1)))
        }
    }

    @Test
    fun theyGoBackWhenThePointerDoes() {
        val (world, lines) = tracks(2)
        val spreader = TrackSpreader(world, settings, lines[1].links)
        spreader.start(Point(10_000_000, 0), lines[0].links[0])
        assertTrue(spreader.move(Point(30_000_000, 0), null))
        val long = assertNotNull(spreader.result()).pathOf(2)
        assertTrue(spreader.move(Point(12_000_000, 0), null))
        val short = assertNotNull(spreader.result()).pathOf(2)
        val far = Point(29_000_000, 0)
        assertTrue(long.distanceTo(far) > 1_100_000)
        assertEquals(500_000, short.distanceTo(far))
    }

    @Test
    fun whatCanNotMoveStays() {
        val (world, lines) = tracks(2)
        val spreader = TrackSpreader(world, settings, emptyList())
        assertFalse(spreader.start(Point(10_000_000, 0), lines[0].links[0]))
        assertEquals(null, spreader.result())
    }
}
