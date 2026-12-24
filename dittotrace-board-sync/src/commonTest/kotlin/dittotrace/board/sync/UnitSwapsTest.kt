package dittotrace.board.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What KiCad's tests check of units that a board has exchanged. */
class UnitSwapsTest {
    private fun unit(number: Int, vararg nets: Pair<String, String>) = UnitPins(number, nets.map { it.first }, nets.toMap())

    @Test
    fun unitsThatAreInPlaceStay() {
        val units = listOf(unit(1, "1" to "Aout", "2" to "Net-(U1A--)", "3" to "A+"), unit(2, "5" to "B+", "6" to "B-", "7" to "Bout"))
        assertEquals(listOf(1, 2), unitsAsOnBoard(units, units[0].nets + units[1].nets))
    }

    @Test
    fun twoUnitsAreExchanged() {
        val units = listOf(unit(1, "1" to "A1", "2" to "A2", "3" to "A3"), unit(2, "4" to "B1", "5" to "B2", "6" to "B3"))
        val onBoard = mapOf("1" to "B1", "2" to "B2", "3" to "B3", "4" to "A1", "5" to "A2", "6" to "A3")
        assertEquals(listOf(2, 1), unitsAsOnBoard(units, onBoard))
    }

    private val diodes = listOf(unit(1, "6" to "K1", "1" to "A1"), unit(2, "5" to "K2", "2" to "A2"), unit(3, "4" to "K3", "3" to "A3"))

    @Test
    fun unitsGoAround() {
        val onBoard = mapOf("6" to "K2", "1" to "A2", "5" to "K3", "2" to "A3", "4" to "K1", "3" to "A1")
        assertEquals(listOf(3, 1, 2), unitsAsOnBoard(diodes, onBoard))
        val resistors =
            listOf(unit(1, "1" to "R1", "2" to "R1.2"), unit(2, "1" to "R1", "3" to "R2.2"), unit(3, "1" to "R1", "4" to "R3.2"))
        assertEquals(listOf(3, 1, 2), unitsAsOnBoard(resistors, mapOf("1" to "R1", "2" to "R2.2", "3" to "R3.2", "4" to "R1.2")))
    }

    @Test
    fun unitsWithPinsExchangedAsWellAreNotUnderstood() {
        val onBoard = mapOf("1" to "A1", "2" to "K3", "3" to "A2", "4" to "K2", "5" to "A3", "6" to "K1")
        assertNull(unitsAsOnBoard(diodes, onBoard))
    }
}
