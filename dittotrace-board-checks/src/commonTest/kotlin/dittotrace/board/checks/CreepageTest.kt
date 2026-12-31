package dittotrace.board.checks

import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.LeastSizes
import dittotrace.board.rules.RuleSettings
import dittotrace.board.view.PadItem
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.distanceTo
import dittotrace.model.Layer
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Ways over the surface of KiCad's boards. */
class CreepageTest {
    private fun ways(path: String): List<Double> = kicadBook(path).faults(BoardCheck.CREEPAGE).map { fault ->
        fault.text.substringAfter("actual ").substringBefore(" mm").toDouble()
    }

    private fun checkWays(path: String, range: ClosedFloatingPointRange<Double>) {
        val ways = ways(path)
        assertTrue(ways.isNotEmpty() && ways.all { it in range }, "$path $ways")
    }

    @Test
    fun aWayGoesRoundSlotsAndCirclesThatOverlap() {
        checkWays("issue24875/issue24875", 3.0..4.0)
        checkWays("issue24875_fullround/issue24875_fullround", 3.0..4.5)
        checkWays("issue24875_capstraight/issue24875_capstraight", 2.0..2.6)
        checkWays("issue24885/issue24885", 2.5..4.5)
    }

    @Test
    fun aWayGoesRoundAHoleThatIsLargerThanItsPad() {
        checkWays("issue25439/issue25439", 3.5..4.0)
        assertEquals(1, ways("issue25439/issue25439").size)
    }

    @Test
    fun eachRuleThatIsBrokenIsReported() {
        val rules = kicadBook("issue25458/issue25458").faults(BoardCheck.CREEPAGE).mapNotNull { it.rule?.name }
        val expected = listOf(
            "D1 direct violation",
            "E1 EdgeCuts relevant violation",
            "IDX per-net candidate-index stress",
            "N1 NPTH relevant violation",
            "STRESS large-zone localization violation",
            "ZN localized zone plus NPTH violation",
        )
        assertEquals(expected, rules.sorted())
    }

    @Test
    fun narrowGroovesDoNotCount() {
        fun pad(x: Int, net: String) = "(footprint \"$net\" (layer \"F.Cu\") (at $x 0) (pad \"1\" smd rect (at 0 0) (size 1 1) " +
            "(layers \"F.Cu\") (net \"$net\")))"
        fun edge(left: Double, top: Int, right: Double, bottom: Int) = "(gr_rect (start $left $top) (end $right $bottom) " +
            "(stroke (width 0.05) (type solid)) (fill no) (layer \"Edge.Cuts\"))"
        val items = edge(-10.0, -10, 20.0, 10) + edge(3.0, -5, 3.4, 5) + edge(6.0, -5, 6.4, 5) + pad(0, "a") + pad(10, "b")
        fun way(groove: Int): Double {
            val settings = RuleSettings(LeastSizes(groove = groove))
            val fault = book(items, settings, rules = "(rule a (constraint creepage (min 40mm)))").faults(BoardCheck.CREEPAGE).single()
            return fault.text.substringAfter("actual ").substringBefore(" mm").toDouble()
        }
        assertEquals(9.0, way(400_000), 1e-3)
        assertTrue(way(390_000) > 10.0)
        assertEquals(way(0), way(390_000))
    }

    private val anyWay = 0.0..100.0

    @Test
    fun waysAreFoundRoundSlotsOfAllKinds() {
        for (name in listOf("creepage/creepage", "creepage/creepage_malformed_edge", "issue20480/issue20480")) checkWays(name, anyWay)
        for (name in listOf("creepage_slots/creepage_slots", "issue23578/issue23578")) checkWays(name, anyWay)
        checkWays("issue24597/issue24597", 2.78..100.0)
        assertTrue(ways("issue23658/issue23658").size >= 3)
        assertTrue(ways("issue24523/issue24523").min() < 4.0)
        val between = ways("issue23389/issue23389")
        assertEquals(4, between.size)
        assertTrue(between.max() > 4.0)
    }

    @Test
    fun aRuleForAnAreaHoldsForWaysInIt() {
        val faults = kicadBook("issue24853/issue24853").faults(BoardCheck.CREEPAGE)
        assertTrue(faults.isNotEmpty())
        assertEquals(setOf("creep"), faults.map { it.rule?.name }.toSet())
    }

    /** The way between pads 1 and 2 of C4 on the front starts and ends at their edges. */
    @Test
    fun aWayStartsAtTheEdgeOfTheCopper() {
        for (name in listOf("issue24543/issue24543", "issue24544/issue24544", "issue24286/issue24286")) {
            val book = kicadBook(name)
            val fault = book.faults(BoardCheck.CREEPAGE).first { fault ->
                val pads = fault.items.map { book.facts.view[it] as? PadItem }
                fault.layer == Layer.FRONT_COPPER && pads.all { it?.footprint?.reference == "C4" }
            }
            val span = assertNotNull(fault.span)
            for ((item, at) in fault.items.zip(listOf(span.from, span.to))) {
                val outline = assertNotNull(book.facts.view[item]).let { pad ->
                    PolygonSet().also { pad.addTo(it, Layer.FRONT_COPPER, 0, 1000, ErrorSide.INSIDE) }
                }
                assertTrue(outline.polygons.minOf { sqrt(it.outline.squaredDistanceTo(at).toDouble()) } < MM / 20, name)
            }
            if (name.startsWith("issue24286")) {
                val length = fault.text.substringAfter("actual ").substringBefore(" mm").toDouble()
                assertTrue(length < 4.0 && length >= span.from.distanceTo(span.to) / MM - 0.1)
            }
        }
    }

    private val limit = "(rule creep (constraint creepage (min 9mm)))"

    private fun dot(x: Double, y: Double, net: String) =
        "(footprint \"$net\" (layer \"F.Cu\") (at $x $y) (pad \"1\" smd circle (at 0 0) (size 0.2 0.2) (layers \"F.Cu\") (net \"$net\"))) "

    private fun slotted(slot: String, x: Double, above: Double, below: Double): Double {
        val board = "(gr_rect (start -30 -30) (end 30 30) (stroke (width 0.05) (type solid)) (fill no) (layer \"Edge.Cuts\")) "
        val fault = book(board + slot + dot(x, above, "A") + dot(x, below, "B"), rules = limit).faults(BoardCheck.CREEPAGE).single()
        return fault.text.substringAfter("actual ").substringBefore(" mm").toDouble()
    }

    @Test
    fun aWayBendsRoundTheRoundEndOfASlot() {
        val slot = "(gr_rect (start 0 0) (end 20 2) (radius 1) (stroke (width 0) (type solid)) (fill no) (layer \"Edge.Cuts\")) "
        // Two lines that touch the end, and the part of a circle between them.
        assertEquals(2 * sqrt(8.0) + PI - 2 * acos(1.0 / 3.0) - 0.2, slotted(slot, 1.0, -2.0, 4.0), 0.02)
    }

    @Test
    fun aWayGoesRoundASlotLikeAnEllipse() {
        val slot = "(gr_ellipse (center 0 0) (major_radius 3) (minor_radius 0.5) (rotation_angle 0) (stroke (width 0) (type solid)) " +
            "(fill no) (layer \"Edge.Cuts\")) "
        assertTrue(slotted(slot, 0.0, -1.0, 1.0) in 6.1..6.9)
    }

    @Test
    fun aRuleAreaIsNoCopper() {
        val items = "(gr_rect (start 100 80) (end 170 130) (stroke (width 0.05) (type solid)) (fill no) (layer \"Edge.Cuts\")) " +
            "(zone (net 0) (net_name \"\") (layers \"F.Cu\" \"B.Cu\") (hatch edge 0.5) (keepout (tracks allowed) (vias allowed) " +
            "(pads allowed) (copperpour allowed) (footprints allowed)) (fill (thermal_gap 0.5) (thermal_bridge_width 0.5)) " +
            "(polygon (pts (xy 117 97) (xy 153 97) (xy 153 103) (xy 117 103)))) " +
            "(segment (start 120 100) (end 150 100) (width 0.2) (layer \"F.Cu\") (net \"HV\")) " +
            "(segment (start 103 127) (end 167 127) (width 0.2) (layer \"F.Cu\") (net \"\")) " +
            "(segment (start 167 127) (end 167 83) (width 0.2) (layer \"F.Cu\") (net \"\"))"
        assertEquals(0, book(items, rules = "(rule r (constraint creepage (min 5.5mm)))").faults(BoardCheck.CREEPAGE).size)
    }
}
