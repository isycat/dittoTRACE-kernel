package dittotrace.board.checks

import dittotrace.board.PadStack
import dittotrace.board.Via
import dittotrace.board.clearedWidth
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertEquals

/** Holes that are drilled or milled wider from a side, which takes the copper there away. */
class MachinedHolesTest {
    private fun via(machining: String, net: String = "A") =
        "(via (at 10 10) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"B.Cu\") $machining (net \"$net\")) "

    private fun pad(machining: String) = "(footprint \"f\" (layer \"F.Cu\") (at 10 10) (pad \"1\" thru_hole circle (at 0 0) " +
        "(size 1.5 1.5) (drill 0.8) $machining (layers \"*.Cu\" \"*.Mask\") (net \"A\"))) "

    private fun backDrill(from: String, to: String, size: Double = 0.5) = "(backdrill (size $size) (layers \"$from\" \"$to\"))"

    private fun board(items: String) = book(items, copper = 6)

    private fun cleared(book: RuleBook, stack: PadStack): Set<Layer> =
        book.board.layers.enabled.copper.filter { stack.clearedWidth(it, book.board) > 0 }.toSet()

    private fun ofVia(machining: String) = board(via(machining)).let { cleared(it, it.board.all<Via>().single().stack) }

    private fun padOf(book: RuleBook): PadItem {
        val pads = ArrayList<PadItem>()
        book.facts.view.forEach { if (it is PadItem) pads += it }
        return pads.single()
    }

    private fun ofPad(machining: String) = board(pad(machining)).let { cleared(it, padOf(it).item.stack) }

    private val front = listOf(Layer.FRONT_COPPER, Layer.inner(1), Layer.inner(2)).toSet()
    private val back = listOf(Layer.inner(3), Layer.inner(4), Layer.BACK_COPPER).toSet()

    @Test
    fun aBackDrillClearsTheLayersThatItGoesThrough() {
        assertEquals(front, ofVia(backDrill("F.Cu", "In2.Cu")))
        assertEquals(back, ofVia(backDrill("B.Cu", "In3.Cu")))
        assertEquals(front, ofPad(backDrill("F.Cu", "In2.Cu", 1.0)))
    }

    @Test
    fun aMilledMouthClearsTheLayersThatItReaches() {
        val f = setOf(Layer.FRONT_COPPER)
        val b = setOf(Layer.BACK_COPPER)
        val ends = f + b
        assertEquals(f, ofVia("(front_post_machining countersink (size 1) (depth 0.5) (angle 90))") intersect ends)
        assertEquals(f, ofPad("(front_post_machining counterbore (size 1.5) (depth 0.4))") intersect ends)
        assertEquals(b, ofPad("(back_post_machining countersink (size 1.5) (depth 0.4) (angle 90))") intersect ends)
        val both = ofVia(backDrill("B.Cu", "In2.Cu") + "(front_post_machining counterbore (size 1) (depth 0.2))")
        assertEquals(ends, both intersect ends)
    }

    @Test
    fun theHoleIsAsWideAsTheDrillOfEachLayer() {
        val book = board(via(backDrill("F.Cu", "In2.Cu", 1.0)))
        val stack = book.board.all<Via>().single().stack
        assertEquals(MM, stack.clearedWidth(Layer.FRONT_COPPER, book.board))
        assertEquals(0, stack.clearedWidth(Layer.BACK_COPPER, book.board))
        val pads = board(pad(backDrill("F.Cu", "In2.Cu", 2.0)))
        assertEquals(2 * MM, padOf(pads).item.stack.clearedWidth(Layer.inner(1), pads.board))
    }

    private fun trackFaults(item: String, layer: String, ending: String = "") =
        board("$item(segment (start 10 10) (end 20 10) (width 0.25) (layer \"$layer\") (net \"A\"))$ending")
            .faults(BoardCheck.TRACK_ON_POST_MACHINED_LAYER).size

    @Test
    fun aTrackCannotEndWhereTheCopperIsAway() {
        assertEquals(1, trackFaults(via("(front_post_machining counterbore (size 1.2) (depth 0.3))"), "F.Cu"))
        assertEquals(1, trackFaults(via(backDrill("F.Cu", "In2.Cu")), "In1.Cu"))
        assertEquals(0, trackFaults(via(backDrill("F.Cu", "In2.Cu")), "B.Cu"))
        assertEquals(1, trackFaults(pad(backDrill("F.Cu", "In2.Cu", 1.0)), "In1.Cu"))
    }
}
