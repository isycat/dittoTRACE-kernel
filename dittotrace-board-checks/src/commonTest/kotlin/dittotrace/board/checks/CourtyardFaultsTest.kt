package dittotrace.board.checks

import dittotrace.board.Footprint
import dittotrace.board.moved
import dittotrace.board.rotated
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.rotated
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertEquals

private typealias Faults = Set<Pair<BoardCheck, Set<String?>>>

class CourtyardFaultsTest {
    private val checks = arrayOf(BoardCheck.COURTYARDS_OVERLAP, BoardCheck.MISSING_COURTYARD, BoardCheck.MALFORMED_COURTYARD)

    private fun faults(path: String, checks: Array<BoardCheck>): Faults {
        val book = kicadBook("drc_courtyard/$path")
        return book.faults(*checks).map { fault -> fault.check to fault.items.map(book::referenceOf).toSet() }.toSet()
    }

    @Test
    fun footprintsNeedAClosedCourtyard() {
        val expected = mapOf<String, Faults>(
            "empty_board" to emptySet(),
            "single_footprint_no_courtyard" to setOf(BoardCheck.MISSING_COURTYARD to setOf("U1")),
            "single_footprint_unclosed_courtyard" to setOf(BoardCheck.MALFORMED_COURTYARD to setOf("U1")),
            "single_footprint_disjoint_courtyard" to setOf(BoardCheck.MALFORMED_COURTYARD to setOf("U1")),
            "two_footprints_one_malformed" to setOf(BoardCheck.MALFORMED_COURTYARD to setOf("U2")),
        )
        assertEquals<Map<String, Faults>>(expected, expected.mapValues { (path, _) -> faults("invalid/$path", checks) })
    }

    @Test
    fun courtyardsOnOneSideDoNotOverlap() {
        val both: Faults = setOf(BoardCheck.COURTYARDS_OVERLAP to setOf("U1", "U2"))
        val expected = mapOf<String, Faults>(
            "empty_board" to emptySet(),
            "single_empty_footprint" to emptySet(),
            "single_footprint_single_courtyard" to emptySet(),
            "two_footprints_no_overlap" to emptySet(),
            "two_footprints_touching" to emptySet(),
            "two_footprints_overlap" to both,
            "two_footprints_overlap_different_sides" to emptySet(),
            "two_footprints_multiple_courtyards_overlap" to both,
            "two_footprints_bbox_overlap_only" to emptySet(),
        )
        assertEquals<Map<String, Faults>>(
            expected,
            expected.mapValues { (path, _) ->
                faults("overlap/$path", arrayOf(BoardCheck.COURTYARDS_OVERLAP))
            },
        )
    }

    @Test
    fun aFootprintThatIsTurnedCanOverlapAnother() {
        fun part(name: String, y: Double) = "(footprint \"f\" (layer \"F.Cu\") (at 0 $y) (property \"Reference\" \"$name\" (at 0 0) " +
            "(layer \"F.SilkS\")) (fp_rect (start -1 -0.25) (end 1 0.25) (stroke (width 0.05) (type solid)) (fill none) (layer \"F.CrtYd\")))"
        val before = book("${part("C1", 0.0)} ${part("C2", 0.6)}")
        val report = before.report()
        assertEquals(0, report.of(BoardCheck.COURTYARDS_OVERLAP).size)
        val handle = before.board.items.handles.last()
        val moving = before.board.items[handle] as Footprint
        val turned = report.after(before.after(before.board.edited { set(handle, moving.rotated(moving.at, Angle.QUARTER)) }))
        assertEquals(1, turned.of(BoardCheck.COURTYARDS_OVERLAP).size)
    }

    @Test
    fun aHoleStaysInACourtyardWhenAThirdFootprintMoves() {
        fun yard(left: Int, right: Int) =
            "(fp_rect (start $left -1.5) (end $right 1.5) (stroke (width 0.05) (type solid)) (fill no) (layer \"F.CrtYd\"))"
        fun part(x: Int, pad: String, yard: String) = "(footprint \"f\" (layer \"F.Cu\") (at $x 10) $pad $yard)"
        val hole = "(pad \"1\" thru_hole circle (at 0 0) (size 2 2) (drill 1) (layers \"*.Cu\" \"*.Mask\"))"
        val flat = "(pad \"1\" smd rect (at 0 0) (size 1 1) (layers \"F.Cu\"))"
        // The hole of the first is in the courtyard of the second. The third comes near the first alone.
        val before = book(part(10, hole, yard(-8, 1)) + part(14, flat, yard(-5, 5)) + part(0, flat, yard(-1, 1)))
        val report = before.report()
        assertEquals(1, report.of(BoardCheck.PLATED_HOLE_IN_COURTYARD).size)
        val handle = before.board.items.handles.last()
        val third = before.board.items[handle] as Footprint
        val after = before.after(before.board.edited { set(handle, third.moved(Point(MM, 0))) })
        assertEquals(after.report().of(BoardCheck.PLATED_HOLE_IN_COURTYARD), report.after(after).of(BoardCheck.PLATED_HOLE_IN_COURTYARD))
        assertEquals(1, report.after(after).of(BoardCheck.PLATED_HOLE_IN_COURTYARD).size)
    }

    @Test
    fun aRuleForACourtyardHoldsForViasOnItsSide() {
        val book = kicadBook("courtyard_via_layers/courtyard_via_layers")
        val judge = Judge(book)
        val (one, other) = listOf("3dabf713-a4fc-42a1-a89e-031a79420612", "2cba258f-5364-4baa-aec7-aa46feab491d").map { book.item(it) }
        judge.verdict(ConstraintKind.CLEARANCE, one, other, Layer.inner(2))
        assertEquals(MM / 10, judge.verdict(ConstraintKind.CLEARANCE, one, other, Layer.FRONT_COPPER).least)
    }
}
