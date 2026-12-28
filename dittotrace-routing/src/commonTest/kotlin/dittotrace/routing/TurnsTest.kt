package dittotrace.routing

import dittotrace.board.project.openBoard
import dittotrace.geometry.CornerMode
import dittotrace.geometry.Point
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TurnsTest {
    private fun track(y: Double, net: String) = "(segment (start 0 $y) (end 30 $y) (width 0.2) (layer \"F.Cu\") (net \"$net\"))"

    /** The world of a board with a track of net A at y = 0 and what else there is in [items]. */
    private fun world(items: String = ""): World {
        val layers = """(0 "F.Cu" signal) (2 "B.Cu" signal)"""
        val text = "(kicad_pcb (version 20261217) (generator \"test\") (layers $layers) ${track(0.0, "A")} $items)"
        val opened = assertNotNull(openBoard("a.kicad_pcb", StillWorld) { if (it == "a.kicad_pcb") text.encodeToByteArray() else null })
        return BoardWorld(BoardRoutingRules(opened.rules)).world(CornerMode.MITERED_45)
    }

    private val neighbours = track(-0.45, "B") + track(0.45, "B")

    private fun World.track(): RoutedSegment = at(Point(MM, 0)).filterIsInstance<RoutedSegment>().single()

    @Test
    fun aTrackGetsAsMuchLongerAsWanted() {
        val world = world()
        val track = world.track()
        val turns = assertNotNull(TurnMaker(world).of(track, 7L * MM, 2 * MM))
        val path = turns.line.path
        assertTrue(abs(turns.gain - 7L * MM) < MM / 10, "${turns.gain}")
        assertEquals(turns.gain, path.length - track.segment.length)
        assertEquals(setOf(track.segment.a, track.segment.b), setOf(path[0], path[path.segmentCount]))
        assertEquals(emptySet(), turns.pushed)
    }

    @Test
    fun turnsNeedRoom() {
        val world = world(neighbours)
        assertNull(TurnMaker(world).of(world.track(), 7L * MM, 2 * MM))
    }

    @Test
    fun whatCanGoIsPushedOut() {
        val world = world(neighbours)
        val turns = assertNotNull(TurnMaker(world) { true }.of(world.track(), 7L * MM, 2 * MM))
        assertTrue(turns.pushed.isNotEmpty())
    }

    private companion object {
        const val MM = 1_000_000
    }
}
