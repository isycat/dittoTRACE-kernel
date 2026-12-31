package dittotrace.board.checks

import dittotrace.board.Barcode
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.Dimension
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleBook
import dittotrace.drawing.Figure
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The outline of the board and what is near it or on its layer, on boards of KiCad. */
class EdgeFaultsTest {
    @Test
    fun copperOutsideTheBoardIsReported() {
        val book = kicadBook("issue14650/KiCAD_Fiducial")
        val fault = book.faults(BoardCheck.COPPER_OUTSIDE_BOARD).single()
        assertEquals("FID2", book.referenceOf(fault.items[0]))
    }

    @Test
    fun whatIsNoLineOfTheOutlineIsReportedOnItsLayer() {
        val book = kicadBook("issue24525/issue24525")
        val kinds = book.faults(BoardCheck.ON_BOARD_EDGE).map {
            book.facts.view[it.items[0]]!!.item::class
        }.groupingBy<KClass<*>, KClass<*>> { it }.eachCount()
        assertEquals(
            mapOf<KClass<*>, Int>(BoardText::class to 1, Dimension::class to 1, BoardTable::class to 2, Barcode::class to 1),
            kinds,
        )
    }

    @Test
    fun aSlotOfCurvesThatCrossesItselfIsMalformed() =
        assertTrue(kicadBook("issue24078/issue24078").faults(BoardCheck.INVALID_OUTLINE).isNotEmpty())

    @Test
    fun anArcOfNoLengthIsReportedWhereItIs() {
        val book = kicadBook("issue24241/issue24241")
        val arc = book.board.all<BoardShape>().first { shape ->
            shape.layer == Layer.EDGE_CUTS &&
                (shape.graphic.figure as? Figure.Arc)?.let { it.start == it.end && it.start == it.mid } == true
        }
        val at = (arc.graphic.figure as Figure.Arc).start
        assertTrue(book.faults(BoardCheck.INVALID_OUTLINE).any { arc.id in it.ids && it.at == at })
    }

    @Test
    fun anArcInsideAnotherIsAsNearToItAsTheyAreApart() {
        val pair = listOf("e918352c-937f-4a75-aac0-7856db5d052e", "b9bfe430-49e3-430b-b86f-c88b7c1be60e").map { Uuid.parse(it)!! }
        val faults = kicadBook("drc_arc_arc_edge_clearance/drc_arc_arc_edge_clearance").faults(BoardCheck.EDGE_CLEARANCE)
        assertTrue(faults.any { it.ids.containsAll(pair) })
    }

    @Test
    fun aRuleForTheReferenceOfAFootprintAppliesToItsPads() {
        val case = KicadCase("issue23469/issue23469")

        fun count(book: RuleBook, check: BoardCheck, least: Int) =
            book.faults(check).count { fault -> fault.items.count { book.referenceOf(it) == "J1" } >= least }
        val ruled = case.book()
        assertEquals(0, count(ruled, BoardCheck.EDGE_CLEARANCE, 1))
        assertEquals(0, count(ruled, BoardCheck.HOLE_CLEARANCE, 2))
        val plain = case.book(rules = null)
        assertTrue(count(plain, BoardCheck.EDGE_CLEARANCE, 1) > 0)
        assertTrue(count(plain, BoardCheck.HOLE_CLEARANCE, 2) > 0)
    }

    @Test
    fun ruleAreasAreNoDrawings() {
        val checks = arrayOf(BoardCheck.SILK_CLEARANCE, BoardCheck.SILK_OVER_MASK, BoardCheck.SILK_EDGE_CLEARANCE, BoardCheck.MASK_BRIDGE)
        val book = kicadBook("issue24177/silk_rule_area")
        assertTrue(book.board.all<BoardShape>().any { it.layer == Layer.FRONT_SILK })
        assertEquals(emptyList(), book.report().of(*checks))
    }
}
