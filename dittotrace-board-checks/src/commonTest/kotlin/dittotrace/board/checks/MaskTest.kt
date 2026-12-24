package dittotrace.board.checks

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Openings in the solder mask: how large they are, and what is wrong with them. */
class MaskTest {
    private fun RuleBook.growth(item: PlacedItem): Int =
        MaskOpenings(CheckScope(this, BoardSurroundings()), Judge(this)).growth(item, Layer.FRONT_MASK)

    private fun Board.with(expansion: Int) = copy(setup = setup.copy(maskExpansion = expansion))

    private fun items(margin: String, rules: String): RuleBook = book(
        "(via (at 0 0) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"B.Cu\") (net \"\")) " +
            "(segment (start 5 0) (end 9 0) (width 0.6) (layers \"F.Cu\" \"F.Mask\") $margin (net \"\")) " +
            "(gr_line (start 15 0) (end 19 0) (stroke (width 0.6) (type solid)) (layers \"F.Cu\" \"F.Mask\") $margin)",
        rules = rules,
    ).let { it.after(it.board.with(MM / 20)) }

    /** How far the openings of a via, a track and a line go around them. */
    private fun growths(rules: String = "", margin: String = ""): List<Double> {
        val book = items(margin, rules)
        val found = DoubleArray(3)
        book.facts.view.forEach {
            when (it) {
                is ViaItem -> found[0] = book.growth(it).toDouble() / MM
                is TrackItem -> found[1] = book.growth(it).toDouble() / MM
                is DrawnItem -> found[2] = book.growth(it).toDouble() / MM
                else -> Unit
            }
        }
        return found.toList()
    }

    private fun rule(size: String, type: String? = null) =
        "(rule r (constraint solder_mask_expansion (opt $size))" + (type?.let { "(condition \"A.Type == '$it'\")" } ?: "") + ")"

    @Test
    fun openingsAreAsWideAsTheRulesSay() {
        assertEquals(listOf(0.05, 0.05, 0.05), growths())
        assertEquals(listOf(0.0, 0.05, 0.05), growths(rule("0mm", "Via")))
        assertEquals(listOf(0.2, 0.2, 0.2), growths(rule("0.2mm")))
        assertEquals(listOf(0.05, 0.05, 0.05), growths(rule("0mm", "Pad")))
        assertEquals(listOf(0.05, 0.2, 0.05), growths(rule("0.2mm", "Track")))
        assertEquals(listOf(-0.3, -0.3, -0.3), growths(rule("-9mm")))
        assertEquals(listOf(-0.25, -0.25, -0.25), growths(rule("-0.25mm")))
    }

    @Test
    fun anItemWithItsOwnMarginKeepsIt() = assertEquals(listOf(0.05, 0.1, 0.1), growths(margin = "(solder_mask_margin 0.1)"))

    @Test
    fun aPadTakesTheMarginOfItsFootprintBeforeThatOfTheBoard() {
        val book = kicadBook("issue22751/issue22751")
        val found = HashMap<String, Int>()
        book.facts.view.forEach {
            if (it is PadItem && it.item.number == "1") found[(it.footprint as Footprint).source.toString()] = book.growth(it)
        }
        val expected = mapOf("WithSolderMaskMargin" to 100_000, "NoSolderMaskMargin" to 50_000, "PadOverridesSolderMaskMargin" to 200_000)
        for ((name, growth) in expected) assertEquals(growth, found.entries.single { it.key.endsWith("TestFootprint_$name") }.value)
    }

    @Test
    fun silkInAnOpeningIsReported() {
        fun faults(from: Int, to: Int, y: Double): Int {
            val book = book(
                "(setup (pad_to_mask_clearance 0.1) (tenting (front no) (back no))) " +
                    "(footprint \"f\" (layer \"F.Cu\") (at 0 0) (pad \"1\" thru_hole circle (at 0 0) (size 1 1) (drill 0.5) " +
                    "(layers \"F.Cu\" \"B.Cu\" \"F.Mask\" \"B.Mask\"))) " +
                    "(via (at 10 0) (size 0.8) (drill 0.4) (layers \"F.Cu\" \"B.Cu\") (net \"\")) " +
                    "(gr_line (start $from $y) (end $to $y) (stroke (width 0.15) (type solid)) (layer \"F.SilkS\"))",
            )
            return book.faults(BoardCheck.SILK_OVER_MASK).size
        }
        assertEquals(1, faults(8, 12, -0.525))
        assertEquals(1, faults(-2, 2, -0.625))
        assertEquals(0, faults(-2, 2, 0.75))
    }

    private fun bridges(name: String) = kicadBook(name).filled().faults(BoardCheck.MASK_BRIDGE)

    @Test
    fun anOpeningOverTwoNetsIsABridge() {
        assertEquals(0, bridges("npth_mask_bridge_test").size)
        val toPad = kicadBook("soldermask_track_to_pad")
        assertTrue(toPad.faults(BoardCheck.MASK_BRIDGE).any { fault -> fault.items.any { toPad.facts.view[it] is TrackItem } })
        val tracks = kicadBook("soldermask_bridge_all_tracks").faults(BoardCheck.MASK_BRIDGE)
        assertTrue(tracks.size > 5)
        assertTrue(tracks.mapNotNull { it.ids.getOrNull(1) }.toSet().size >= 4)
    }

    @Test
    fun bridgesComeInTheSameOrderEachTime() {
        val book = kicadBook("issue24951/issue24951").filled()
        val found = book.faults(BoardCheck.MASK_BRIDGE).map { it.copy(rule = null) }
        assertTrue(found.size > 100)
        assertEquals(found, book.faults(BoardCheck.MASK_BRIDGE).map { it.copy(rule = null) })
    }

    @Test
    fun aBoardWithBridgesHasNoOtherFaults() {
        val unwanted = listOf(BoardCheck.COPPER_SLIVER, BoardCheck.STARVED_THERMAL, BoardCheck.SILK_OVER_MASK)
        val found = kicadBook("solder_mask_bridge_test").filled().report().violations.filter { !it.isExcluded && it.check !in unwanted }
        assertEquals(4, found.size, found.joinToString { it.text })
    }
}
