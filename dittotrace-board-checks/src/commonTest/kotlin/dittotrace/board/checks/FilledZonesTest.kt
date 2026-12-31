package dittotrace.board.checks

import dittotrace.board.Footprint
import dittotrace.board.TrackArc
import dittotrace.board.moved
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.intersect
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The fills that the kernel makes keep the rules of their boards. */
class FilledZonesTest {
    private fun assertKept(path: String, vararg checks: BoardCheck) =
        assertEquals(emptyList(), kicadBook(path).filled().faults(*checks).map { it.text }, path)

    /** Three pads and two curved tracks come 6 \u00B5m nearer to their fill, which counts as a fault for each of them alone. */
    @Test
    fun whatComesNearerToAFillIsAtFault() {
        val filled = kicadBook("zone_filler").filled()
        val step = 6_000
        val changed = HashSet<Uuid>()
        val board = filled.board.edited {
            var arcs = 0
            val part = filled.board.all<Footprint>().first()
            filled.board.items.forEach { handle, item ->
                if (item is TrackArc && ++arcs in listOf(8, 12)) {
                    set(handle, if (arcs == 8) item.copy(width = item.width + 2 * step) else item.moved(Point(-step, -step)))
                    changed += item.id
                }
                if (item == part) {
                    val pads = part.pads.map { pad ->
                        val shapes = pad.stack.shapes.mapValues { (_, shape) -> shape.copy(size = shape.size + Point(step, step)) }
                        if (pad.number in listOf("2", "4", "6")) pad.copy(stack = pad.stack.copy(shapes = shapes)) else pad
                    }
                    set(handle, part.copy(pads = pads))
                    changed += pads.filter { it.number in listOf("2", "4", "6") }.map { it.id }
                }
            }
        }
        assertEquals(5, changed.size)
        val faults = filled.after(board).faults(BoardCheck.CLEARANCE)
        assertEquals(changed, faults.flatMap { fault -> fault.ids.filter(changed::contains) }.toSet())
        assertTrue(faults.all { fault -> fault.ids.any(changed::contains) })
    }

    @Test
    fun fillsKeepTheirClearance() {
        val paths = listOf(
            "issue18", "issue2568", "issue3812", "issue5102", "issue5313", "issue5320", "issue5567", "issue5830", "issue6039", "issue6260",
            "issue6284", "issue7086", "issue14294", "fill_bad",
        )
        for (path in paths) assertKept(path, BoardCheck.CLEARANCE)
    }

    @Test
    fun fillsKeepOffTheArrowsOfLines() = assertKept("line_ending_zone_flood/line_ending_zone_flood", BoardCheck.CLEARANCE, BoardCheck.SHORT)

    @Test
    fun fillsHaveNoSlivers() = assertKept("issue16182", BoardCheck.COPPER_SLIVER)

    @Test
    fun fillsKeepOffEachOtherAndVias() {
        assertEquals(emptyList(), zoneFaults("issue23053/issue23053") { it.size == 2 })
        assertEquals(emptyList(), zoneFaults("connect/connect") { it.isNotEmpty() })
    }

    private fun zoneFaults(path: String, isMeant: (zones: List<Uuid>) -> Boolean): List<String> {
        val filled = kicadBook(path).filled()
        val zones = filled.facts.zones.map { it.item.id }.toSet()
        return filled.faults(BoardCheck.CLEARANCE).filter { isMeant(it.ids.filter(zones::contains)) }.map { it.text }
    }

    @Test
    fun fillsHaveNoNarrowPlaces() {
        assertKept("issue24312/issue24312", BoardCheck.CONNECTION_WIDTH)
        val book = kicadBook("issue24835/issue24835-min")
        val settings = book.settings.copy(least = book.settings.least.copy(connection = 101_600))
        val filled = RuleBook(book.facts, settings, book.userRules).filled()
        assertEquals(emptyList(), filled.faults(BoardCheck.CONNECTION_WIDTH).map { it.text })
        val bridge = Point(104_220_616, 103_646_866)
        for (layer in listOf(Layer.inner(1), Layer.inner(4))) {
            val copper = filled.facts.zones.mapNotNull { it.item.fills[layer]?.polygons }.maxOf { fill ->
                PolygonSet(Box(bridge.x, bridge.y, bridge.x, bridge.y).inflated(MM / 5)).also { it.intersect(fill) }.area
            }
            assertTrue(copper > 0.05 * MM * MM, "$layer: $copper")
        }
    }
}
