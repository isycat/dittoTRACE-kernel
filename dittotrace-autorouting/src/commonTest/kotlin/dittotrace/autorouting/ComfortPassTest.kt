package dittotrace.autorouting

import dittotrace.board.Board
import dittotrace.board.Track
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.checks.BoardReport
import dittotrace.board.files.readBoard
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.nets.NetClasses
import dittotrace.routing.ComfortPass
import dittotrace.routing.RoutingBench
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class ComfortPassTest {
    /** Three tracks side by side, 0.4 mm from middle to middle, that all make the same way round nothing. */
    private val detour = (0 until 3).joinToString("") { i ->
        val y = 10 + i * PITCH
        val low = y + 1
        val shift = i * SLOPE
        pad("N$i", 2.0, y) + pad("N$i", 38.0, y) +
            track("N$i", 2.0 to y, 6 - shift to y, 7 - shift to low, 33 + shift to low, 34 + shift to y, 38.0 to y)
    }

    @Test
    fun aBundleLosesItsBendsTogether() {
        val now = eased(detour)
        assertEquals(List(3) { 1 }, (0 until 3).map { now.tracks("N$it").size })
        assertEquals(List(3) { mm(10 + it * PITCH) }, (0 until 3).map { now.tracks("N$it").single().start.y })
    }

    @Test
    fun aViaMakesWayForABundle() {
        // It is where the first track is to go, and has room beside it.
        val via = "(via (at 20 10) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"B.Cu\") (net \"V\"))"
        val now = eased(
            detour + pad("V", 20.0, 4.0) + pad("V", 28.0, 4.0, "B") + via + track("V", 20.0 to 4.0, 20.0 to 10.0) +
                track("V", 20.0 to 10.0, 22.0 to 10.0, 28.0 to 4.0, layer = "B"),
        )
        assertEquals(List(3) { 1 }, (0 until 3).map { now.tracks("N$it").size })
        assertEquals(1, now.all<Via>().size)
    }

    @Test
    fun aBundleStaysWhereThereIsNoRoom() {
        val wall = "(gr_rect (start 15 9.8) (end 25 10.2) (stroke (width 0.1) (type solid)) (fill no) (layer \"Edge.Cuts\"))"
        assertEquals(true, eased(detour + wall).tracks("N0").size > 1)
    }

    @Test
    fun tracksEndInTheMiddleOfPads() {
        val now = eased(pad("A", 5.0, 5.0, size = 2.0) + pad("A", 30.0, 5.0, size = 2.0) + track("A", 5.8 to 5.6, 29.2 to 5.6))
        val ends = now.tracks("A").flatMap { listOf(it.start, it.end) }
        assertEquals(setOf(Point(mm(5.0), mm(5.0)), Point(mm(30.0), mm(5.0))), ends.toSet())
    }

    private fun Board.tracks(net: String): List<TrackSegment> = all<TrackSegment>().filter { nets.name(it.net) == net }

    /** The board with [items], once its tracks are comfortable, which breaks no rule and leaves nothing open. */
    private fun eased(items: String): Board {
        val layers = "(0 \"F.Cu\" signal) (2 \"B.Cu\" signal) (1 \"F.Mask\" user) (3 \"B.Mask\" user) (25 \"Edge.Cuts\" user)"
        val outline = "(gr_rect (start 0 0) (end 40 25) (stroke (width 0.1) (type solid)) (fill no) (layer \"Edge.Cuts\"))"
        val text = "(kicad_pcb (version 20261217) (generator \"test\") (layers $layers) $outline $items)"
        val book = bookOf(readBoard(text.encodeToByteArray()).value)
        val bench = RoutingBench(book)
        val branch = bench.world.branch()
        ComfortPass(branch, { it.item is Track || it.item is Via }, keepsBundles = true).run()
        val board = bench.boardWith(branch, Random(1))
        assertEquals(emptyList(), BoardReport.of(bookOf(board)).violations.map { "${it.check} ${it.text} at ${it.at}" })
        return board
    }

    private fun bookOf(board: Board) = RuleBook(BoardFacts(BoardView(BoardTexts(board, StillWorld)), NetClasses()))

    private fun pad(net: String, x: Double, y: Double, side: String = "F", size: Double = 0.2): String =
        "(footprint \"P\" (layer \"$side.Cu\") (at $x $y) (attr smd) " +
            "(pad \"1\" smd rect (at 0 0) (size $size $size) (layers \"$side.Cu\" \"$side.Mask\") (net \"$net\")))"

    private fun track(net: String, vararg points: Pair<Double, Double>, layer: String = "F"): String =
        points.toList().zipWithNext { (x, y), (nextX, nextY) ->
            "(segment (start $x $y) (end $nextX $nextY) (width 0.2) (layer \"$layer.Cu\") (net \"$net\"))"
        }.joinToString("")

    private fun mm(length: Double): Int = kotlin.math.round(length * 1_000_000).toInt()

    private object StillWorld : Surroundings {
        override fun now(): Long = 0

        override fun clockOffset(time: Long): Int = 0

        override fun random(): Double = 0.5
    }

    private companion object {
        const val PITCH = 0.4

        /** How much farther out each next track turns, so that they are as near to each other on the slope. */
        const val SLOPE = 0.2
    }
}
