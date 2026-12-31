package dittotrace.autorouting

import dittotrace.board.TrackSegment
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.files.readBoard
import dittotrace.geometry.Point
import kotlin.test.Test
import kotlin.test.assertEquals

class PruningTest {
    @Test
    fun aTrackIsCutBackToWhatOnlyTouchesIt() {
        // The copper of the second track begins beside the first one, further off than half of the width of that.
        val pruned = pruned(track("5 5", "15 5") + track("10 5.15", "10 15"))
        assertEquals(listOf(Point(5 * MM, 5 * MM) to Point(10 * MM, 5 * MM), Point(10 * MM, 5_150_000) to Point(10 * MM, 15 * MM)), pruned)
    }

    @Test
    fun tracksAreCutBackToWhereTheyCross() {
        val pruned = pruned(track("5 5", "15 5") + track("10 2", "10 15"))
        assertEquals(listOf(Point(5 * MM, 5 * MM) to Point(10 * MM, 5 * MM), Point(10 * MM, 15 * MM) to Point(10 * MM, 5 * MM)), pruned)
    }

    @Test
    fun whatLeadsNowhereGoes() {
        assertEquals(emptyList(), pruned(track("5 5", "15 5") + track("15 5", "15 20")))
    }

    /** Where the tracks lead from and to that are left of [items], which are to join two pads. */
    private fun pruned(items: String): List<Pair<Point, Point>> {
        val pads = pad("5 5") + pad("10 15")
        val text = "(kicad_pcb (version 20261217) (generator \"test\") (layers (0 \"F.Cu\" signal) (2 \"B.Cu\" signal)) $pads $items)"
        val board = readBoard(text.encodeToByteArray()).value
        val connectivity = Connectivity.of(board)
        val tracks = board.all<TrackSegment>().map { board.handles.getValue(it.id) }.toSet()
        return connectivity.pruned(tracks).board.all<TrackSegment>().map { it.start to it.end }
    }

    private fun pad(at: String): String = "(footprint \"P\" (layer \"F.Cu\") (at $at) (attr smd) " +
        "(pad \"1\" smd rect (at 0 0) (size 1 1) (layers \"F.Cu\") (net \"A\")))"

    private fun track(from: String, to: String): String = "(segment (start $from) (end $to) (width 0.2) (layer \"F.Cu\") (net \"A\"))"

    private companion object {
        const val MM = 1_000_000
    }
}
