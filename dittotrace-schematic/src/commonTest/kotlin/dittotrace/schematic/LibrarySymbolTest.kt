package dittotrace.schematic

import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibrarySymbolTest {
    private fun pin(number: String, unit: Int = 0, bodyStyle: Int = 0) =
        LibraryPin(number, "", PinType.PASSIVE, unit = unit, bodyStyle = bodyStyle)

    private fun symbol(vararg pins: LibraryPin) = LibrarySymbol(LibraryId("L", "S"), items = pins.asList(), unitCount = 2)

    @Test
    fun getUnitItems() {
        val pins = listOf(pin("1"), pin("2", unit = 1), pin("3", bodyStyle = 1), pin("4", 2, 2))
        val symbol = symbol(*pins.toTypedArray())
        fun numbers(unit: Int, style: Int) = symbol.items(unit, style).map { (it as LibraryPin).number }
        assertEquals(listOf("1", "2", "3"), numbers(1, 1))
        assertEquals(listOf("1", "2"), numbers(1, 2))
        assertEquals(listOf("1", "3"), numbers(2, 1))
        assertEquals(listOf("1", "4"), numbers(2, 2))
        assertEquals(emptyList(), symbol().items(1, 1))
    }

    @Test
    fun subReference() {
        val names = mapOf(1 to "A", 2 to "B", 26 to "Z", 27 to "AA", 28 to "AB", 702 to "ZZ", 703 to "AAA")
        for ((unit, name) in names) {
            assertEquals(name, PlacedSymbols.unitName(unit))
            assertEquals(unit, PlacedSymbols.unitNumber(name))
        }
    }

    @Test
    fun hiddenPowerPinMakesNoPowerSymbol() {
        val symbol = symbol(pin("1").copy(type = PinType.POWER_INPUT, isVisible = false))
        assertFalse(symbol.isPower)
        assertTrue(symbol.copy(power = PowerScope.GLOBAL).isPower)
    }

    @Test
    fun idsOfPinsStayWithTheirNumbers() {
        val ids = List(5) { Uuid(0, it + 1L) }
        val placed = Symbol(
            Uuid.NIL,
            LibraryId("L", "S"),
            at = Point.ZERO,
            pins = listOf(PlacedPin("2", ids[0]), PlacedPin("1", ids[1]), PlacedPin("2", ids[2]), PlacedPin("9", ids[3])),
        )
        fun pinsOf(vararg numbers: String) =
            placed.pinsOf(symbol(*numbers.map { pin(it) }.toTypedArray())) { ids[4 + it] }.map { it.second.id }
        assertEquals(listOf(ids[1], ids[0], ids[2]), pinsOf("1", "2", "2"))
        assertEquals(listOf(ids[0], ids[2], ids[1]), pinsOf("2", "2", "1"))
        assertEquals(listOf(ids[0], ids[1]), pinsOf("2", "3"))
        assertEquals(listOf(ids[1], ids[0], ids[2], ids[3], ids[4]), pinsOf("1", "2", "2", "2", "2"))
    }

    @Test
    fun pinsWithPropertiesComeLastAndTheLaterPropertiesFirst() {
        val pins = arrayOf(
            pin("1").copy(properties = mapOf("a" to "1")),
            pin("2").copy(properties = mapOf("b" to "1")),
            pin("3").copy(properties = mapOf("a" to "1", "c" to "1")),
            pin("4"),
            pin("5").copy(properties = mapOf("a" to "")),
        )
        assertEquals(listOf("4", "5", "2", "1", "3"), symbol(*pins).ordered().items.map { (it as LibraryPin).number })
    }
}
