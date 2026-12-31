package dittotrace.board.zones

import dittotrace.board.Zone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

private fun zone(from: Int, size: Int, net: String, priority: Int = 0, layers: String = "\"F.Cu\"") =
    zoneText("$from $from, ${from + size} $from, ${from + size} ${from + size}, $from ${from + size}", net, more = "(priority $priority)")
        .replace("(layer \"F.Cu\")", "(layers $layers)")

private fun via(net: String, x: Int, y: Int) =
    "(via (at $x $y) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"B.Cu\") (net \"$net\") (uuid \"${nextId()}\"))"

/** The new priorities of the zones in [items], in their order. */
private fun priorities(vararg items: String): List<Int> =
    prioritized(book(items.joinToString(" ")).facts.view).all<Zone>().map { it.priority }.toList()

class ZonePrioritiesTest {
    @Test
    fun zonesThatDoNotMeetKeepTheirPriorities() = assertEquals(listOf(5, 10), priorities(zone(0, 10, "A", 5), zone(20, 10, "B", 10)))

    @Test
    fun theZoneWithMoreToJoinGoesFirst() {
        val vias = Array(5) { via("A", 7 + it, 10) }
        val (a, b) = priorities(zone(0, 20, "A"), zone(5, 10, "B"), *vias, via("B", 10, 7))
        assertTrue(a > b)
    }

    @Test
    fun theSmallerZoneGoesFirstWhereBothJoinAboutAsMuch() {
        val (a, b) = priorities(zone(0, 30, "A"), zone(5, 10, "B"), via("A", 8, 8), via("A", 12, 8), via("B", 8, 12), via("B", 12, 12))
        assertTrue(b > a)
    }

    @Test
    fun aViaCountsOnceForAllLayers() {
        val both = "\"F.Cu\" \"B.Cu\""
        val vias = arrayOf(via("A", 8, 8), via("A", 12, 8), via("B", 8, 12), via("B", 10, 10), via("B", 12, 12))
        val (a, b) = priorities(zone(0, 20, "A", layers = both), zone(5, 10, "B", layers = both), *vias)
        assertTrue(b > a)
    }

    @Test
    fun zonesOfOneNetThatMeetGetOnePriority() {
        val (a, b) = priorities(zone(0, 30, "A"), zone(5, 10, "A"), via("A", 8, 8), via("A", 12, 12))
        assertEquals(a, b)
        val vias = Array(4) { via("GND", 8 + 2 * it, 10) }
        val (big, small, other) = priorities(zone(0, 40, "GND"), zone(25, 10, "GND"), zone(5, 10, "VCC"), *vias, via("VCC", 10, 8))
        assertTrue(big > other)
        assertEquals(big, small)
    }

    @Test
    fun nothingChangesBetweenZonesOfOneSize() {
        val view = book(zone(0, 20, "A", 50) + zone(0, 20, "B", 50)).facts.view
        assertSame(view.board, prioritized(view))
    }
}
