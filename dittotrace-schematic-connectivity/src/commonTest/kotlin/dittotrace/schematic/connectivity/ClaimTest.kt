package dittotrace.schematic.connectivity

import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.BusAlias
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClaimTest {
    private val place = NetPlace(UuidPath())
    private val buses = BusSchemas(listOf(BusAlias("A", listOf("D0")), BusAlias("B", listOf("D1")), BusAlias("C", listOf("D0", "D2"))))

    private fun claim(name: String) = Claim(NameSource.LOCAL_LABEL, PlacedId(place, Uuid.NIL), "", name, bus = buses.parse(name))

    @Test
    fun whatABusHoldsDoesNotDecideTheOrder() {
        val claims = listOf(claim("{A}"), claim("{B}"), claim("{C}"))
        val orders = listOf(listOf(0, 1, 2), listOf(0, 2, 1), listOf(1, 0, 2), listOf(1, 2, 0), listOf(2, 0, 1), listOf(2, 1, 0))
        for (order in orders) assertEquals(claims, order.map { claims[it] }.sortedWith(Claim.BEST_FIRST))
        val deeper = claims[2].copy(depth = 2)
        assertTrue(claims[0].copy(depth = 1).compareStrength(deeper) > 0)
        assertTrue(claims[0].copy(depth = 1).compareStrength(deeper.copy(source = NameSource.GLOBAL_LABEL)) < 0)
    }

    @Test
    fun aBusThatHoldsMoreNamesTheNet() {
        val claims = listOf(claim("{A}"), claim("{B}"), claim("{C}"))
        assertEquals(2, Claim.strongest(claims) { it })
        assertEquals(0, Claim.strongest(claims.take(2)) { it })
        assertEquals(-1, Claim.strongest(emptyList<Claim>()) { it })
    }

    @Test
    fun namesGoByTheirCharacters() {
        assertTrue(compareNames("A", "B") < 0)
        assertTrue(compareNames("A", "AB") < 0)
        assertTrue(compareNames("\uFFFD", "\uD83D\uDE00") < 0)
    }
}
