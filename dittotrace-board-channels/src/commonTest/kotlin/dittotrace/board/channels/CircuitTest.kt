package dittotrace.board.channels

import dittotrace.board.Board
import dittotrace.board.Footprint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

class CircuitTest {
    private fun Board.beside(own: Array<String>, others: Array<String>): CircuitMatch {
        val a = parts(*own)
        val b = parts(*others)
        return Circuit.beside(a, b.values).match(Circuit.beside(b, a.values))
    }

    private fun Board.matched(own: String, other: String): CircuitMatch = Circuit(parts(own)).match(Circuit(parts(other)))

    private fun Board.pairs(match: CircuitMatch): Map<String, String> = when (match) {
        is CircuitMatch.Same -> match.pairs.entries.associate { (own, other) ->
            (items[own] as Footprint).reference to
                (items[other] as Footprint).reference
        }
        is CircuitMatch.Different -> fail(match.reasons.joinToString("\n") { it.text })
    }

    @Test
    fun numbersAfterADotAreTheSameKind() {
        val board = boardOf(part("TRIM_1.1", "a", "b"), part("TRIM_2.1", "c", "d"))
        assertEquals(mapOf("TRIM_1.1" to "TRIM_2.1"), board.pairs(board.matched("TRIM_1.1", "TRIM_2.1")))
    }

    @Test
    fun partsWithoutANumberMatchAnyReference() {
        val board = boardOf(part("REF**", "a", "b"), part("SW1", "c", "d"))
        assertEquals(mapOf("REF**" to "SW1"), board.pairs(board.matched("REF**", "SW1")))
    }

    @Test
    fun otherPrefixesAndFootprintsAreOtherKinds() {
        val board = boardOf(part("U1A", "a"), part("SW1", "b"), part("REF**", "c", source = "TestLib:Other"))
        assertEquals("SW1", (board.matched("U1A", "SW1") as CircuitMatch.Different).reasons.first().candidate)
        assertIs<CircuitMatch.Different>(board.matched("REF**", "SW1"))
    }

    /** The net that leaves one circuit is the one that comes into the other, so it is not a supply. */
    @Test
    fun netBetweenTheCircuitsIsNotLeftOut() {
        val board = boardOf(
            part("D1", "bridge", "GND", "in", "+5V"),
            part("D2", "", "GND", "in", "+5V"),
            part("D3", "x", "GND", "in", "+5V"),
            part("D4", "out", "GND", "bridge", "+5V"),
            part("D5", "y", "GND", "bridge", "+5V"),
            part("D6", "z", "GND", "bridge", "+5V"),
        )
        assertEquals(3, board.pairs(board.beside(arrayOf("D1", "D2", "D3"), arrayOf("D4", "D5", "D6"))).size)
    }

    @Test
    fun partWithAnotherFootprintIsNamed() {
        val same = (600..607).map { "C$it" }
        val small = "Capacitor_SMD:C_0201_0603Metric"
        val block = boardOf((same + "C619").map { part(it, "+3V3", "GND", source = small) })
        val large = part("C619", "+3V3", "GND", source = "Capacitor_SMD:C_0402_1005Metric")
        val group = boardOf(same.map { part(it, "+3V3", "GND", source = small) } + large)
        val names = same + "C619"
        val result = Circuit.beside(
            block.parts(names),
            group.parts(names).values,
        ).match(Circuit.beside(group.parts(names), block.parts(names).values))
        val reason = assertIs<CircuitMatch.Different>(result).reasons.first()
        assertEquals("C619" to "C619", reason.reference to reason.candidate)
    }

    @Test
    fun identicalPartsArePairedByValue() {
        val values = mapOf("J3" to "NC_0", "J5" to "NC_1", "J6" to "NO_0", "J7" to "NO_1")
        val others = mapOf("J20" to "NO_1", "J21" to "NO_0", "J22" to "NC_1", "J23" to "NC_0")
        val board = boardOf(
            values.map { (name, value) -> part(name, "net_$name", value = value) } +
                others.map { (name, value) -> part(name, "net_$name", value = value, path = "/${idOf("symbol $name")}") },
        )
        val match = Circuit(board.parts(values.keys)).match(Circuit(board.parts(others.keys)))
        assertEquals(mapOf("J3" to "J23", "J5" to "J22", "J6" to "J21", "J7" to "J20"), board.pairs(match))
    }

    @Test
    fun identicalPartsArePairedByTheSheetsTheyAreOn() {
        fun path(outer: String, inner: String) = "/${idOf(outer)}/${idOf(inner)}/${idOf("symbol")}"
        val board = boardOf(
            part("R101", "a", value = "10k", path = path("one", "first")),
            part("R201", "b", value = "10k", path = path("one", "second")),
            part("R301", "c", value = "10k", path = path("two", "second")),
            part("R401", "d", value = "10k", path = path("two", "first")),
        )
        val match = Circuit(board.parts("R101", "R201")).match(Circuit(board.parts("R301", "R401")))
        assertEquals(mapOf("R101" to "R401", "R201" to "R301"), board.pairs(match))
    }

    @Test
    fun channelsWithSheetPinsOnSuppliesMatch() {
        val channels = channelsOf(kicadBoard("issue21739/topology_mismatch"))
        val first = channels.areaFor("/i2c_thingy_ch0/")
        val second = channels.areaFor("/i2c_thingy_ch1/")
        assertEquals(first.parts.size, second.parts.size)
        assertEquals(first.parts.size, channels.match(first, second).pairs().size)
    }

    @Test
    fun differentWiringIsExplained() {
        val board = kicadBoard("issue24192/issue24192")
        val channels = channelsOf(board)
        assertEquals(2, channels.areas.size)
        val own = channels.areas.first { "Untitled Sheet/" in it.name }
        val other = channels.areas.first { "Untitled Sheet1/" in it.name }
        assertEquals(own.parts.size, other.parts.size)
        fun footprints(channel: Channel) = channel.parts.associateWith { board.items[it] as Footprint }
        val result = Circuit.beside(
            footprints(own),
            footprints(other).values,
        ).match(Circuit.beside(footprints(other), footprints(own).values))
        val reasons = assertIs<CircuitMatch.Different>(result).reasons
        assertTrue(reasons.none { "No compatible component" in it.text })
        val wiring = reasons.filter { "connects to" in it.text || "connectivity" in it.text }
        assertTrue(wiring.isNotEmpty())
        for (reason in wiring) {
            assertTrue(footprints(own).values.any { it.reference == reason.reference })
            assertTrue(footprints(other).values.any { it.reference == reason.candidate })
        }
    }

    /** Pairing up many equal parts in a ring would take very long if every way was tried. */
    @Test
    fun manyInterchangeablePartsArePairedAtOnce() {
        val count = 60
        fun ring(name: String, first: Int) =
            (0 until count).map { part("$name${first + it}", "$first-$it", "$first-${(it + 1) % count}", "GND") }
        val board = boardOf(ring("R", 100) + ring("R", 500))
        fun names(first: Int) = Array(count) { "R${first + it}" }
        assertEquals(count, board.pairs(board.beside(names(100), names(500))).size)
    }
}
