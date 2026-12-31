package dittotrace.board.checks

import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.LeastSizes
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.RuleSettings
import dittotrace.files.readDrawingSheet
import dittotrace.geometry.Point
import dittotrace.geometry.distanceTo
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val CLEARANCE = "(rule c (constraint clearance (min 0.2mm)))"

private fun id(n: Int): String = "00000000-0000-4000-8000-" + "$n".padStart(12, '0')

private fun track(id: Int, net: String, from: String, to: String, width: String = "0.2", layer: String = "F.Cu") =
    "(segment (start $from) (end $to) (width $width) (layer \"$layer\") (net \"$net\") (uuid \"${id(id)}\"))"

private fun line(id: Int, from: String, to: String, layer: String = "Edge.Cuts", width: String = "0.1") =
    "(gr_line (start $from) (end $to) (stroke (width $width) (type solid)) (layer \"$layer\") (uuid \"${id(id)}\"))"

/** A zone that is filled with one piece, whose [corners] are in millimetres. */
private fun filledZone(id: Int, net: String, corners: String, layer: String = "F.Cu"): String {
    val points = corners.split(", ").joinToString(" ") { "(xy $it)" }
    val ofNet = if (net.isEmpty()) "" else "(net \"$net\")"
    return "(zone $ofNet (layer \"$layer\") (uuid \"${id(id)}\") (fill yes) (polygon (pts $points)) " +
        "(filled_polygon (layer \"$layer\") (pts $points)))"
}

/** Where the checks find something else than KiCad's do, as `parity/differences.tsv` says. */
class KnownDifferencesTest {
    @Test
    fun allFaultsOfAKindAreReported() {
        val count = 600
        val across = (1..count).joinToString("") { track(it, "N$it", "$it -1", "$it 1") }
        assertEquals(count, book(across + track(count + 1, "A", "0 0", "${count + 1} 0")).faults(BoardCheck.TRACKS_CROSSING).size)
    }

    @Test
    fun twoZonesAreReportedWhereTheyAreNearest() {
        val left = filledZone(1, "A", "0 0, 10 0, 10 20, 0 20")
        val right = filledZone(2, "B", "12 0, 20 0, 20 20, 12 20, 12 17, 10.05 17, 10.05 15, 12 15, 12 4, 10.15 4, 10.15 2, 12 2")
        val fault = book(left + right, rules = CLEARANCE).faults(BoardCheck.CLEARANCE).single()
        assertContains(fault.text, "actual 0.0500 mm")
        assertTrue(fault.at.y in 15 * MM..17 * MM, "${fault.at}")
    }

    @Test
    fun viasThatAreTooCloseAreReportedOnEachInnerLayer() {
        fun via(id: Int, net: String, x: Int) = "(via (at $x 0) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"B.Cu\") " +
            "(padstack (mode front_inner_back) (layer \"Inner\" (size 0.9)) (layer \"B.Cu\" (size 0.6))) (net \"$net\") (uuid \"${id(
                id,
            )}\"))"
        val faults = book(via(1, "A", 0) + via(2, "B", 1), rules = CLEARANCE).faults(BoardCheck.CLEARANCE)
        assertEquals(listOf(Layer.inner(1), Layer.inner(2)), faults.map { it.layer }.sortedBy { it.id })
    }

    @Test
    fun aDrawingIsReportedOnceWhereItIsNearestToTheEdge() {
        val edges = line(1, "0 0", "0 10") + line(2, "20 0", "20 10")
        val fault = book(edges + line(3, "0.4 5", "19.8 5", "F.Cu", "0.2")).faults(BoardCheck.EDGE_CLEARANCE).single()
        assertEquals(listOf(id(2), id(3)), fault.ids.map { it.toString() })
        assertContains(fault.text, "actual 0.1000 mm")
    }

    @Test
    fun ofEdgesAtOneDistanceTheOneWithTheLowerIdIsNamed() {
        val via = "(via (at 0.5 0.5) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"B.Cu\") (net \"A\") (uuid \"${id(3)}\"))"
        val edges = listOf(line(1, "0 0", "0 10"), line(2, "0 0", "10 0"))
        for (order in listOf(edges, edges.reversed())) {
            val fault = book(order.joinToString("") + via).faults(BoardCheck.EDGE_CLEARANCE).single()
            assertEquals(id(1), fault.ids.first().toString())
        }
    }

    @Test
    fun aHiddenTextOnCopperKeepsNoDistance() {
        fun faults(more: String): Int {
            val part = "(footprint \"f\" (layer \"F.Cu\") (at 0 0) (uuid \"${id(1)}\") (property \"Reference\" \"R1\" (at 0 0 0) " +
                "(layer \"F.Cu\") $more (uuid \"${id(2)}\") (effects (font (size 1 1) (thickness 0.15)))))"
            return book(part + track(3, "A", "-3 0", "3 0"), rules = CLEARANCE).faults(BoardCheck.CLEARANCE, BoardCheck.SHORT).size
        }
        assertEquals(1, faults(""))
        assertEquals(0, faults("(hide yes)"))
    }

    @Test
    fun aZoneOnTheMaskCanBridgeTwoNets() {
        val tracks = track(1, "A", "0 1", "10 1") + track(2, "B", "0 2", "10 2")
        assertEquals(0, book(tracks).faults(BoardCheck.MASK_BRIDGE).size)
        val open = filledZone(3, "", "2 0, 8 0, 8 3, 2 3", "F.Mask")
        assertTrue(book(tracks + open).faults(BoardCheck.MASK_BRIDGE).isNotEmpty())
    }

    @Test
    fun lettersWithHolesCanBeTooThin() {
        fun square(from: Double, to: Double) = "(pts (xy $from $from) (xy $to $from) (xy $to $to) (xy $from $to))"
        fun faults(width: Double): Int {
            val drawn = "(render_cache \"O\" 0 (polygon ${square(0.0, 4.0)} ${square(width, 4 - width)}))"
            val text = "(gr_text \"O\" (at 0 0 0) (layer \"F.SilkS\") (uuid \"${id(
                1,
            )}\") (effects (font (face \"None\") (size 4 4))) $drawn)"
            return book(text, rules = "(rule t (constraint text_thickness (min 0.3mm)))").faults(BoardCheck.LINE_WIDTH).size
        }
        assertEquals(1, faults(0.1))
        assertEquals(0, faults(0.5))
    }

    @Test
    fun narrowCopperNamesOnlyItemsOfItsNet() {
        val narrow = track(1, "A", "0 0", "5 0", "1") + track(2, "A", "5 0", "6.3 0", "0.1") + track(3, "A", "6.3 0", "11 0", "1")
        val other = track(4, "B", "5.65 0.2", "5.65 3", "0.1")
        val settings = RuleSettings(LeastSizes(connection = MM / 5))
        val faults = book(narrow + other, settings).faults(BoardCheck.CONNECTION_WIDTH)
        assertTrue(faults.isNotEmpty())
        for (fault in faults) assertTrue(id(4) !in fault.ids.map { it.toString() }, fault.text)
    }

    @Test
    fun theDistanceToAFillIsNotThatToItsSlits() {
        // The hole is joined to the border by a slit that comes in at an angle.
        val fill = filledZone(1, "A", "0 0, 10 0, 10 10, 0 10, 0 3.3, 4 4, 4 6, 6 6, 6 4, 4 4, 0 3.3")
        val fault = book(fill + track(2, "B", "4.2 4.3", "4.2 4.4"), rules = CLEARANCE).faults(BoardCheck.CLEARANCE).single()
        assertContains(fault.text, "actual 0.1000 mm")
    }

    @Test
    fun aDrawingSheetKnowsTheVariablesOfTheBoard() {
        fun faults(variable: String): Int {
            val sheet = "(kicad_wks (version 20231118) (generator \"test\") (tbtext \"\${$variable}\" (name \"\") (pos 50 50)))"
            val surroundings = BoardSurroundings(readDrawingSheet(sheet.encodeToByteArray()))
            return book("(property \"OWN\" \"text\")").report(surroundings).of(BoardCheck.UNRESOLVED_VARIABLE).size
        }
        assertEquals(0, faults("OWN"))
        assertEquals(1, faults("OTHER"))
    }

    @Test
    fun theGapOfAPairMayBeOffByHalfAMicrometre() {
        fun faults(y: String): Int = book(
            track(1, "D_P", "0 0", "10 0") + track(2, "D_N", "0 $y", "10 $y"),
            rules = "(rule g (constraint diff_pair_gap (min 0.2mm)) (condition \"A.inDiffPair('*')\"))",
        ).faults(BoardCheck.PAIR_GAP).size
        assertEquals(0, faults("0.3996"))
        assertEquals(1, faults("0.3994"))
    }

    @Test
    fun creepageIsTheSameWhateverTheNetsAreCalled() {
        fun pad(x: Int, net: String) = "(footprint \"$x\" (layer \"F.Cu\") (at $x 0) (uuid \"${id(x + 1)}\") " +
            "(pad \"1\" smd rect (at 0 0) (size 1 1) (layers \"F.Cu\") (net \"$net\") (uuid \"${id(x + 101)}\")))"
        fun ways(first: String, second: String): List<Pair<Point, Point>> {
            val rules = "(rule a (constraint creepage (min 40mm)))"
            val book: RuleBook = book("(net 1 \"A\") (net 2 \"B\")" + pad(0, first) + pad(10, second), rules = rules)
            return book.faults(BoardCheck.CREEPAGE).map { fault -> checkNotNull(fault.span).let { it.from to it.to } }
        }
        val (way, turned) = listOf(ways("A", "B"), ways("B", "A")).map { it.single() }
        assertEquals(setOf(way.first, way.second), setOf(turned.first, turned.second))
        assertEquals(9 * MM, way.first.distanceTo(way.second).toInt())
    }
}
