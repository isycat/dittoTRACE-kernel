package dittotrace.board.checks

import dittotrace.board.Nets
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle
import dittotrace.board.rules.BoardCheck
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is loose, too thin or not joined well enough, on boards of KiCad. */
class JointFaultsTest {
    @Test
    fun onlyTheViaThatARuleDoesNotAllowDangles() {
        val faults = kicadBook("via_dangling").report().violations.filter { !it.isExcluded }
        assertEquals(listOf(BoardCheck.DANGLING_VIA), faults.map { it.check })
    }

    @Test
    fun copperIsAsWideAsItIsAskedToBe() {
        val expected = mapOf("issue9870" to 12, "connection_width_rules" to 3, "issue12831" to 0, "issue14130" to 0)
        assertEquals(expected, expected.mapValues { (path, _) -> kicadBook(path).filled().faults(BoardCheck.CONNECTION_WIDTH).size })
    }

    @Test
    fun padsNeedEnoughSpokes() {
        val faults = kicadBook("test_starved_thermal").filled().faults(BoardCheck.STARVED_THERMAL)
        assertEquals(List(2) { "board setup constraints zone fill strategy" }, faults.map { it.rule?.name })
        assertEquals(0, kicadBook("issue19090/issue19090").filled().faults(BoardCheck.STARVED_THERMAL).size)
    }

    @Test
    fun padsOfTheOldNetOfAZoneAreNotShortOfSpokes() {
        val before = kicadBook("test_starved_thermal").filled()
        val report = before.report()
        val pads = report.of(BoardCheck.STARVED_THERMAL)
        assertEquals(2, pads.size)
        val zones = pads.mapTo(HashSet()) { it.items.first().handle }
        val after = before.after(
            before.board.edited { for (handle in zones) set(handle, (before.board.items[handle] as Zone).copy(net = Nets.NONE)) },
        )
        assertEquals(after.report().of(BoardCheck.STARVED_THERMAL), report.after(after).of(BoardCheck.STARVED_THERMAL))
        assertEquals(0, report.after(after).of(BoardCheck.STARVED_THERMAL).size)
    }

    @Test
    fun thievingCopperIsNotLoose() {
        val book = kicadBook("drc_copper_thieving/copper_thieving")
        val zone = book.board.all<Zone>().single()
        assertEquals(ZoneStyle.Mode.THIEVING, zone.style.mode)
        assertTrue(zone.fills.getValue(Layer.FRONT_COPPER).pieces.size > 1)
        assertEquals(0, book.faults(BoardCheck.ISOLATED_COPPER).size)
    }

    @Test
    fun onlyZonesOfANetHaveIslands() {
        fun square(x: Int) = "(polygon (pts (xy $x 300) (xy ${x + 10} 300) (xy ${x + 10} 310) (xy $x 310)))"
        val fill = "(layer \"F.Cu\") (min_thickness 0.25) (fill yes (island_removal_mode 1))"
        val zones = "(zone $fill (uuid \"00000000-0000-0000-0000-000000000001\") ${square(300)}) " +
            "(zone (net \"LONELY\") $fill (uuid \"00000000-0000-0000-0000-000000000002\") ${square(350)}) " +
            "(zone $fill (uuid \"00000000-0000-0000-0000-000000000003\") ${square(400)} ${square(420)})"
        val filled = book(zones).filled()
        assertEquals(listOf(1, 1, 1), filled.board.all<Zone>().map { zone -> minOf(1, zone.fills.values.sumOf { it.pieces.size }) })
        val faults = filled.faults(BoardCheck.ISOLATED_COPPER)
        assertEquals(listOf(filled.item("00000000-0000-0000-0000-000000000002").key), faults.flatMap { it.items })
    }
}
