package dittotrace.routing

import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.distanceTo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BlockDragTest {
    private val rules = MockRules()
    private val down = Point(0, 2_000_000)

    private fun p(x: Int, y: Int) = Point(x, y)
    private fun track(ax: Int, ay: Int, bx: Int, by: Int, width: Int = 250_000) = track(p(ax, ay), p(bx, by), 1, width)
    private fun arc() = RoutedArc(Arc(p(0, 0), p(1_000_000, 1_000_000), p(2_000_000, 0), 250_000), FRONT, 1)

    private fun drag(world: World, by: Point, vararg items: RoutedItem): BlockDrag {
        val drag = BlockDrag(world, RoutingSettings())
        assertTrue(drag.start(Point.ZERO, items.toList()))
        assertTrue(drag.move(by))
        return drag
    }

    private fun BlockDrag.touches(at: Point, isTrackOnly: Boolean = true): Boolean = dragged.any { item ->
        when {
            isTrackOnly && (item is Solid || item is RoutedVia) -> false
            item is Line -> item.path.indices.any { item.path[it].distanceTo(at) <= 1000 }
            else -> (0 until item.anchorCount).any { item.anchor(it).distanceTo(at) <= 1000 }
        }
    }

    private fun assertTouches(drag: BlockDrag, places: List<Point>) {
        for (place in places) assertTrue(drag.touches(place), "nothing at $place")
    }

    private fun assertMissing(drag: BlockDrag, places: List<Point>) {
        for (place in places) assertFalse(drag.touches(place), "something at $place")
    }

    private fun assertChanged(drag: BlockDrag, vararg items: RoutedItem) {
        for (item in items) assertTrue(drag.world.isGone(item))
    }

    @Test
    fun aPadTakesItsTrackAlong() {
        val pad = pad(0, 0, 1)
        val track = track(0, 0, 2_500_000, 0)
        val by = p(1_000_000, 1_000_000)
        val drag = drag(worldOf(rules, pad, track), by, pad, track)
        assertTouches(drag, listOf(by, p(2_500_000, 0) + by))
        assertChanged(drag, pad, track)
    }

    @Test
    fun aTrackThatEndsOffTheMiddleOfAPadFollows() {
        val pad = pad(0, 0, 1)
        val track = track(300_000, 0, 3_000_000, 0)
        val drag = drag(worldOf(rules, pad, track), down, pad)
        assertTouches(drag, listOf(p(300_000, 0) + down, p(3_000_000, 0)))
        assertChanged(drag, track)
    }

    @Test
    fun aPadThatStaysHoldsATrack() {
        val pad = pad(0, 0, 1)
        val track = track(300_000, 0, 3_000_000, 0)
        val drag = drag(worldOf(rules, pad, track), down, track)
        assertTouches(drag, listOf(p(300_000, 0), p(3_000_000, 0) + down))
        assertMissing(drag, listOf(p(300_000, 0) + down))
        assertChanged(drag, track)
        assertFalse(drag.world.isGone(pad))
    }

    @Test
    fun aJointInsideAPadMovesWithIt() {
        val pad = pad(0, 0, 1, radius = 1_500_000)
        val chosen = track(6_000_000, 0, 4_000_000, 0)
        val run = track(4_000_000, 0, 800_000, 0)
        val branches = listOf(track(800_000, 0, 800_000, 2_500_000), track(800_000, 0, 800_000, -2_500_000))
        val by = p(0, 3_000_000)
        val drag = drag(worldOf(rules, pad, chosen, run, branches[0], branches[1]), by, pad, chosen)
        assertTouches(drag, listOf(p(800_000, 0) + by))
        assertMissing(drag, listOf(p(800_000, 0)))
        assertChanged(drag, run)
    }

    @Test
    fun aFreeArcMovesAsItIs() {
        val arc = arc()
        val drag = drag(worldOf(rules, arc), down, arc)
        assertTrue(drag.heldArcs.isEmpty())
        assertTouches(drag, listOf(down, p(2_000_000, 0) + down))
        assertChanged(drag, arc)
    }

    @Test
    fun anArcHeldAtOneEndStaysAnArc() {
        val arc = arc()
        val drag = drag(worldOf(rules, pad(0, 0, 1, radius = 300_000), arc), down, arc)
        assertTrue(drag.heldArcs.isEmpty())
        assertTouches(drag, listOf(Point.ZERO))
        assertMissing(drag, listOf(down))
        assertChanged(drag, arc)
        for (line in drag.dragged.filterIsInstance<Line>()) assertTrue(line.path.arcs.isNotEmpty())
    }

    @Test
    fun anArcHeldAtBothEndsStays() {
        val arc = arc()
        val drag = drag(worldOf(rules, pad(0, 0, 1, radius = 300_000), pad(2_000_000, 0, 1, radius = 300_000), arc), down, arc)
        assertEquals(listOf(arc), drag.heldArcs)
        assertFalse(drag.world.isGone(arc))
    }

    @Test
    fun aTrackBetweenTwoPadsMovesWithThem() {
        val pads = listOf(pad(0, 0, 1), pad(5_000_000, 0, 1))
        val track = track(0, 0, 5_000_000, 0)
        val drag = drag(worldOf(rules, pads[0], pads[1], track), down, pads[0], pads[1])
        assertTouches(drag, listOf(down, p(5_000_000, 0) + down))
        assertMissing(drag, listOf(p(5_000_000, 0)))
        assertChanged(drag, pads[0], pads[1], track)
    }

    @Test
    fun aTrackToAPadThatStaysIsStretched() {
        val pad = pad(0, 0, 1)
        val held = pad(5_000_000, 0, 1)
        val track = track(0, 0, 5_000_000, 0)
        val drag = drag(worldOf(rules, pad, held, track), down, pad, track)
        assertTouches(drag, listOf(down, p(5_000_000, 0)))
        assertChanged(drag, track)
        assertFalse(drag.world.isGone(held))
    }

    @Test
    fun tracksThatWereNotChosenAreBent() {
        val pad = pad(0, 0, 1)
        val tracks = listOf(track(0, 0, 3_000_000, 0), track(3_000_000, 0, 3_000_000, 3_000_000))
        val by = p(0, 1_000_000)
        val drag = drag(worldOf(rules, pad, tracks[0], tracks[1]), by, pad)
        assertTouches(drag, listOf(by, p(3_000_000, 3_000_000)))
        assertChanged(drag, tracks[0], tracks[1])
    }

    @Test
    fun onlyWhatIsChosenMovesWhole() {
        val pad = pad(0, 0, 1)
        val chosen = track(0, 0, 3_000_000, 0)
        val other = track(3_000_000, 0, 3_000_000, 3_000_000)
        val by = p(0, 1_000_000)
        val drag = drag(worldOf(rules, pad, chosen, other), by, pad, chosen)
        assertTouches(drag, listOf(p(3_000_000, 0) + by, p(3_000_000, 3_000_000)))
        assertMissing(drag, listOf(p(3_000_000, 3_000_000) + by, Point.ZERO))
        assertChanged(drag, chosen, other)
    }

    @Test
    fun whatLiesBetweenChosenTracksMovesToo() {
        val tracks = listOf(
            track(0, 0, 3_000_000, 0),
            track(3_000_000, 0, 3_000_000, 3_000_000),
            track(3_000_000, 3_000_000, 6_000_000, 3_000_000),
        )
        val by = p(0, 1_000_000)
        val drag = drag(worldOf(rules, *tracks.toTypedArray()), by, tracks[0], tracks[2])
        assertTouches(drag, listOf(by, p(3_000_000, 0) + by, p(3_000_000, 3_000_000) + by, p(6_000_000, 3_000_000) + by))
        assertChanged(drag, *tracks.toTypedArray())
    }

    @Test
    fun aViaThatStaysHoldsATrack() {
        val via = via(0, 0, 1, diameter = 800_000, drill = 400_000)
        val held = via(5_000_000, 0, 1, diameter = 800_000, drill = 400_000)
        val track = track(0, 0, 5_000_000, 0)
        val drag = drag(worldOf(rules, via, held, track), down, via, track)
        assertTouches(drag, listOf(down, p(5_000_000, 0)))
        assertMissing(drag, listOf(p(5_000_000, 0) + down))
        assertChanged(drag, via, track)
        assertFalse(drag.world.isGone(held))
    }

    @Test
    fun lockedTracksStay() {
        val pad = pad(0, 0, 1)
        val locked = track(0, 0, 2_500_000, 0).also { it.mark(Marks.LOCKED) }
        val drag = drag(worldOf(rules, pad, locked), p(1_000_000, 1_000_000), pad)
        assertTrue(drag.touches(p(1_000_000, 1_000_000), isTrackOnly = false))
        assertMissing(drag, listOf(p(3_500_000, 1_000_000), p(2_500_000, 0)))
        assertChanged(drag, pad)
        assertFalse(drag.world.isGone(locked))
    }

    @Test
    fun whereTheWidthChangesTracksStayTogether() {
        val thin = track(0, 0, 2_000_000, 0)
        val thick = track(2_000_000, 0, 4_000_000, 0, width = 500_000)
        val world = worldOf(rules, thin, thick)
        world.addVirtualVias(world.allJoints)
        val by = p(0, 1_000_000)
        assertTouches(drag(world, by, thin, thick), listOf(by, p(2_000_000, 0) + by, p(4_000_000, 0) + by))
    }

    @Test
    fun aPadCanBeDraggedOnAndOn() {
        val pad = pad(0, 0, 1)
        val world = worldOf(rules, pad, track(0, 0, 2_500_000, 2_500_000))
        val drag = BlockDrag(world, RoutingSettings())
        assertTrue(drag.start(Point.ZERO, listOf(pad)))
        for (to in listOf(p(100_000, 100_000), p(500_000, 500_000), p(1_000_000, 1_000_000), p(500_000, 200_000), p(0, 0))) {
            assertTrue(drag.move(to))
            assertTrue(drag.dragged.isNotEmpty())
        }
        assertNotNull(drag.result())
        assertEquals(1, drag.world.all.count { it is Solid })
    }
}
