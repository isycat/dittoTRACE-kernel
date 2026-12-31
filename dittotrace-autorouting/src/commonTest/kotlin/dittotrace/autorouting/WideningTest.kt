package dittotrace.autorouting

import dittotrace.board.Board
import dittotrace.board.TrackSegment
import dittotrace.board.files.readBoard
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.RuleSettings
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.nets.NetClasses
import dittotrace.work.StopSign
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class WideningTest {
    @Test
    fun aTrackThatOnlyTouchesAViaIsLedToItsMiddle() {
        // One track ends in the middle of the via, the other one 0.01 mm inside its edge.
        val pads = pad(4) + pad(16)
        val via = "(via (at 10 10) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"B.Cu\") (net \"A\"))"
        val tracks = track("4 10", "10 10") + track("16 10", "10.39 10")
        val scope = Scope(book(pads), AutoRouteOptions(movesOld = true))
        val before = scope.first().after(scope.book.after(board(pads + via + tracks)))
        assertEquals(listOf(BoardCheck.CONNECTION_WIDTH), before.faults.map { it.check }.distinct())
        val after = Widening(scope, StopSign.NEVER, Random(1)).of(before)
        assertEquals(emptyList(), after.faults.map { it.text })
        assertEquals(emptyList(), after.allGaps)
        val middle = Point(10_000_000, 10_000_000)
        assertEquals(2, after.book.facts.board.all<TrackSegment>().count { it.start == middle || it.end == middle })
    }

    private fun pad(x: Int) = "(footprint \"P\" (layer \"F.Cu\") (at $x 10) (attr smd) " +
        "(pad \"1\" smd rect (at 0 0) (size 1 1) (layers \"F.Cu\") (net \"A\")))"

    private fun track(from: String, to: String) = "(segment (start $from) (end $to) (width 0.2) (layer \"F.Cu\") (net \"A\"))"

    private fun board(items: String): Board {
        val layers = "(0 \"F.Cu\" signal) (2 \"B.Cu\" signal) (25 \"Edge.Cuts\" user)"
        return readBoard("(kicad_pcb (version 20261217) (generator \"test\") (layers $layers) $items)".encodeToByteArray()).value
    }

    private fun book(items: String): RuleBook {
        val settings = RuleSettings()
        val facts = BoardFacts(BoardView(BoardTexts(board(items), StillWorld)), NetClasses())
        return RuleBook(facts, settings.copy(least = settings.least.copy(connection = 180_000)), emptyList())
    }

    private object StillWorld : Surroundings {
        override fun now(): Long = 0

        override fun clockOffset(time: Long): Int = 0

        override fun random(): Double = 0.5
    }
}
