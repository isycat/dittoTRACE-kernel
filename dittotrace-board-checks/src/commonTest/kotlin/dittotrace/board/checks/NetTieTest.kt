package dittotrace.board.checks

import dittotrace.board.rules.BoardCheck
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** Footprints that join nets on purpose. */
class NetTieTest {
    private fun pad(number: String, x: Int, layer: String) =
        "(pad \"$number\" smd rect (at $x 0) (size 1 1) (layers \"$layer\") (net \"N$number\"))"

    private fun tie(groups: String, vararg items: String, attributes: String = "") =
        book("(footprint \"tie\" (layer \"F.Cu\") (at 0 0) $attributes (net_tie_pad_groups $groups) ${items.joinToString(" ")})")

    private fun line(to: Int, layer: String) = "(fp_line (start 90 0) (end $to 0) (stroke (width 0.25) (type solid)) (layer \"$layer\"))"

    private fun shorts(groups: String, layer: String, attributes: String = "") =
        tie(groups, pad("1", 90, layer), pad("2", 110, layer), line(110, layer), attributes = attributes).faults(BoardCheck.SHORT)

    private val custom = "(stackup (layer \"F.Cu\") (layer \"In1.Cu\") (layer \"In2.Cu\") (layer \"B.Cu\"))"

    @Test
    fun copperMayNotJoinPadsOfTwoGroups() {
        for (found in listOf(shorts("\"1\" \"2\"", "F.Cu"), shorts("\"1\" \"2\"", "In1.Cu"), shorts("\"1\" \"2\"", "In2.Cu", custom))) {
            val fault = found.single()
            assertEquals(3, fault.items.toSet().size)
            assertEquals(0, fault.at.y / MM)
        }
        assertEquals(0, shorts("\"1, 2\"", "In2.Cu", custom).size)
    }

    @Test
    fun aPadOnAnotherLayerIsNotJoined() {
        val book = tie("\"1\" \"2\"", pad("1", 90, "In2.Cu"), pad("2", 100, "In1.Cu"), line(100, "In2.Cu"), attributes = custom)
        assertEquals(0, book.faults(BoardCheck.SHORT).size)
    }

    private fun groupFaults(groups: String, vararg numbers: String): List<String> =
        tie(groups, *Array(numbers.size) { pad(numbers[it], 90 + 10 * it, "F.Cu") }).faults(BoardCheck.FOOTPRINT).map { it.text }

    @Test
    fun aPadIsInOneGroupOnly() {
        assertEquals(emptyList(), groupFaults("\"1, 2\" \"3, 4\"", "1", "2", "3", "4"))
        assertContains(groupFaults("\"1, 2\" \"2,3\"", "1", "2", "3").single(), "pad 2")
        assertContains(groupFaults("\"A\\\\,1, 2\" \"3, A\\\\,1\"", "A,1", "2", "3").single(), "A,1")
        assertContains(groupFaults("\"1, 2\" \"2, 3\" \"2\"", "1", "2", "3").single(), "pad 2")
        assertEquals(emptyList(), groupFaults("\"1,1,2\"", "1", "2"))
        assertContains(groupFaults("\"1, 99\" \"99\"", "1").single(), "99")
    }
}
