package dittotrace.schematic

import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VariantSymbolsTest {
    private fun pin(number: String, x: Int, y: Int, type: PinType = PinType.PASSIVE, unit: Int = 1, bodyStyle: Int = 1) =
        LibraryPin(number, "", type, at = Point(x, y), unit = unit, bodyStyle = bodyStyle)

    private fun symbol(vararg pins: LibraryPin, units: Int = 1, styles: BodyStyles = BodyStyles.One) =
        LibrarySymbol(LibraryId("", "S"), items = pins.asList(), unitCount = units, bodyStyles = styles)

    private val first = pin("1", 0, 0)
    private val second = pin("2", 0, 50800)
    private val third = pin("3", 25400, 25400)
    private val resistor = symbol(first, second)

    @Test
    fun symbolsWithTheSamePinsFit() {
        assertTrue(resistor.mismatchesWith(symbol(second, first)).isEmpty())
        assertTrue(symbol().mismatchesWith(symbol()).isEmpty())
        val other = resistor.copy(footprints = listOf(AssociatedFootprint(LibraryId("", "R_0603"))))
        assertTrue(resistor.mismatchesWith(other).isEmpty())
    }

    @Test
    fun pinsOfOneNumberAreTakenByTheirPlaces() {
        val stacked = symbol(first, pin("1", 0, 25400))
        assertTrue(stacked.mismatchesWith(symbol(pin("1", 0, 25400), first)).isEmpty())
        assertEquals(1, stacked.mismatchesWith(symbol(first)).size)
    }

    @Test
    fun everyDifferenceIsNamed() {
        assertEquals(listOf<SymbolMismatch>(SymbolMismatch.ExtraPin(third)), resistor.mismatchesWith(symbol(first, second, third)))
        assertEquals(listOf<SymbolMismatch>(SymbolMismatch.MissingPin(third)), symbol(first, second, third).mismatchesWith(resistor))
        val far = pin("2", 0, 76200)
        assertEquals(listOf<SymbolMismatch>(SymbolMismatch.MovedPin(second, far)), resistor.mismatchesWith(symbol(first, far)))
        val driver = pin("1", 0, 0, PinType.OUTPUT)
        assertEquals(listOf<SymbolMismatch>(SymbolMismatch.OtherType(first, driver)), resistor.mismatchesWith(symbol(driver, second)))
        val all = symbol(first, second, third).mismatchesWith(symbol(driver, far))
        assertEquals(
            listOf(SymbolMismatch.OtherType(first, driver), SymbolMismatch.MovedPin(second, far), SymbolMismatch.MissingPin(third)),
            all,
        )
    }

    @Test
    fun allUnitsAndBodyStylesAreNeeded() {
        val one = pin("1", 0, 0, unit = 1)
        val two = pin("5", 0, 0, unit = 2)
        val dual = symbol(one, two, units = 2)
        assertTrue(dual.mismatchesWith(symbol(one, two, units = 2)).isEmpty())
        val small = dual.mismatchesWith(symbol(one))
        assertEquals(listOf(SymbolMismatch.TooFewUnits(1, 2), SymbolMismatch.MissingPin(two)), small)
        assertTrue(symbol(one).mismatchesWith(dual).isNotEmpty())
        val turned = pin("1", 0, 0, bodyStyle = 2)
        val gate = symbol(first, turned, styles = BodyStyles.DeMorgan)
        assertTrue(gate.mismatchesWith(gate.copy(keywords = "x")).isEmpty())
        assertEquals(SymbolMismatch.TooFewBodyStyles(1, 2), gate.mismatchesWith(symbol(first)).first())
    }
}
