package dittotrace.board.checks

import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.LeastSizes
import dittotrace.board.rules.RuleSettings
import dittotrace.board.view.FootprintItem
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Copper where it may not be, and slivers of it, on boards of KiCad. */
class CopperFaultsTest {
    @Test
    fun tracksAndViasStayOutOfKeepouts() {
        val book = kicadBook("keepout_disallow/keepout_disallow")
        val kinds = book.faults(BoardCheck.NOT_ALLOWED).map { book.board.items[it.items[0].handle]::class }
        assertEquals(
            mapOf<KClass<*>, Int>(Via::class to 2, TrackSegment::class to 1),
            kinds.groupingBy<KClass<*>, KClass<*>> {
                it
            }.eachCount(),
        )
    }

    @Test
    fun aFootprintMayBeInItsOwnKeepout() {
        val book = kicadBook("issue24924/keepout_self_exclude")
        assertEquals(0, book.faults(BoardCheck.NOT_ALLOWED).count { book.facts.view[it.items[0]] is FootprintItem })
    }

    @Test
    fun aTrackBesideAKeepoutIsAllowed() =
        assertEquals(0, kicadBook("keepout_no_clearance/keepout_no_clearance").faults(BoardCheck.NOT_ALLOWED).size)

    @Test
    fun sliversAreFoundWhereTheyAre() {
        val expected = mapOf("sliver" to 1, "issue14449" to 0, "issue14549" to 0, "issue14549_2" to 0, "issue14559" to 0)
        val found = expected.mapValues { (path, _) -> kicadBook(path).filled().faults(BoardCheck.COPPER_SLIVER) }
        assertEquals(expected, found.mapValues { it.value.size })
        val sliver = found.getValue("sliver").single()
        assertTrue(sliver.layer.isCopper)
        assertTrue(sliver.items.isEmpty())
    }

    private val tooClose = arrayOf(BoardCheck.CLEARANCE, BoardCheck.SHORT)

    @Test
    fun drawingsOnCopperKeepTheirDistance() {
        assertEquals(4, kicadBook("test_copper_graphics").faults(BoardCheck.SHORT, BoardCheck.CLEARANCE).size)
        assertEquals(123, kicadBook("line_ending_drc/line_ending_drc_fail").faults(*tooClose).size)
        assertEquals(0, kicadBook("line_ending_drc/line_ending_drc_pass").faults(*tooClose).size)
    }

    @Test
    fun theEndingOfALineIsCopperToo() {
        fun pad(at: String, net: String) = "(footprint \"f\" (layer \"F.Cu\") (at $at) (pad \"1\" smd circle (at 0 0) (size 0.4 0.4) " +
            "(layers \"F.Cu\") (net \"$net\")))"
        val items = "(gr_line (start 0 0) (end 0 4) (stroke (width 0.1) (type solid)) (start_shape square (length 1) (width 1)) " +
            "(layer \"F.Cu\") (net \"A\")) ${pad("0 4", "A")} " +
            "(segment (start -4 0) (end 0.4 0) (width 0.05) (layer \"F.Cu\") (net \"B\")) ${pad("-4 0", "B")}"
        assertTrue(book(items, RuleSettings(LeastSizes(clearance = MM / 2))).faults(*tooClose).isNotEmpty())
    }
}
